package syncwave;

import org.json.JSONObject;
import java.io.*;
import java.net.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;

import static syncwave.Util.*;

/** WebSocket transport for this app's small, unfragmented control messages and live PCM. */
final class Wire implements Room.Peer, Closeable {
    private final Socket socket;
    private final Room room;
    private final boolean owner;
    private final String id = token(6);
    private final ArrayBlockingQueue<Frame> control = new ArrayBlockingQueue<>(48);
    private final ArrayBlockingQueue<Frame> pcmQueue = new ArrayBlockingQueue<>(8);
    private final Object txLock = new Object();
    private volatile boolean closed;
    private static final class Frame {
        final int op;
        final byte[] bytes;
        final int pongId;
        final double s1;
        Frame(int op, byte[] bytes) { this(op, bytes, -1, 0); }
        Frame(int op, byte[] bytes, int pongId, double s1) {
            this.op = op; this.bytes = bytes; this.pongId = pongId; this.s1 = s1;
        }
    }

    Wire(Socket socket, Room room, boolean owner) {
        this.socket = socket;
        this.room = room;
        this.owner = owner;
    }

    public String id() { return id; }
    public InetAddress address() { return socket.getInetAddress(); }
    public boolean owner() { return owner; }
    public void send(JSONObject obj) { offer(1, utf8(obj.toString())); }
    public void pcm(byte[] frame) {
        if (closed) return;
        if (pcmQueue.size() >= 6) pcmQueue.poll();
        if (pcmQueue.offer(new Frame(2, frame))) signalTx();
    }

    private void offer(int op, byte[] bytes) {
        if (closed) return;
        if (!control.offer(new Frame(op, bytes))) close();
        else signalTx();
    }

    private void offerPong(int pingId, double s1) {
        if (closed) return;
        if (!control.offer(new Frame(1, null, pingId, s1))) close();
        else signalTx();
    }

    private void signalTx() { synchronized (txLock) { txLock.notify(); } }

    static void upgrade(Http.Request req, OutputStream out) throws Exception {
        req.require("GET");
        String key = req.get("sec-websocket-key");
        if (!req.get("upgrade").equalsIgnoreCase("websocket") || !req.get("sec-websocket-version").equals("13")
                || !key.matches("[a-zA-Z0-9+/]{22}==")) throw new Http.Bad(400, "协议无效");
        String accept = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1")
                .digest(utf8(key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11")));
        out.write(utf8("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n" +
            "Sec-WebSocket-Accept: " + accept + "\r\nSec-WebSocket-Protocol: sw1\r\n\r\n"));
        out.flush();
    }

    void run(InputStream input, OutputStream output, JSONObject welcome) throws IOException {
        socket.setSoTimeout(30000);
        if (!room.attach(this, welcome)) { close(); return; }
        Thread writer = threads("sw-tx").newThread(() -> writeFrames(output));
        writer.start();
        try {
            DataInputStream in = new DataInputStream(input);
            int count = 0;
            double since = now();
            while (!closed) {
                int first = in.readUnsignedByte(), second = in.readUnsignedByte();
                if ((first & 240) != 128 || (second & 128) == 0) break;
                int op = first & 15, size = second & 127;
                if (size == 127 || (op >= 8 && size > 125)) break;
                if (size == 126) size = in.readUnsignedShort();
                if (size > 8192) break;
                byte[] mask = new byte[4], data = new byte[size];
                in.readFully(mask);
                in.readFully(data);
                double arrival = now();
                if (arrival - since > 1000) { since = arrival; count = 0; }
                if (++count > 110) break;
                for (int i = 0; i < size; i++) data[i] ^= mask[i & 3];
                if (op == 8) break;
                if (op == 9) { offer(10, data); continue; }
                if (op == 10) continue;
                if (op != 1) break;
                try {
                    String json = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(data)).toString();
                    if (!flat(json)) break;
                    JSONObject m = new JSONObject(json);
                    if (m.optString("type").equals("ping")) {
                        offerPong(m.optInt("id", 0), arrival);
                    } else room.handle(this, m);
                } catch (Exception ignored) { Room.error(this, "指令无效"); }
            }
        } finally {
            room.detach(this);
            close();
            writer.interrupt();
        }
    }

    private static boolean flat(String s) {
        boolean quoted = false;
        int depth = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (quoted && c == '\\') { i++; continue; }
            if (c == '"') quoted = !quoted;
            else if (!quoted && (c == '[' || c == '{')) { if (++depth > 2) return false; }
            else if (!quoted && (c == ']' || c == '}')) { if (--depth < 0) return false; }
        }
        return !quoted && depth == 0;
    }

    private void writeFrames(OutputStream output) {
        DataOutputStream out = new DataOutputStream(output);
        long lastPingAt = System.nanoTime();
        try {
            while (!closed) {
                Frame f = nextFrame();
                if (closed) break;
                long nowNs = System.nanoTime();
                if (f == null) { f = new Frame(9, new byte[0]); lastPingAt = nowNs; }
                else if (nowNs - lastPingAt >= 9_000_000_000L) {
                    lastPingAt = nowNs;
                    out.writeByte(128 | 9);
                    out.writeByte(0);
                }
                byte[] payload = f.pongId >= 0
                    ? utf8(obj("type", "pong", "id", f.pongId, "s1", f.s1, "s2", now()).toString())
                    : f.bytes;
                int len = payload.length;
                out.writeByte(128 | f.op);
                if (len < 126) out.writeByte(len);
                else if (len < 65536) { out.writeByte(126); out.writeShort(len); }
                else { out.writeByte(127); out.writeLong(len); }
                out.write(payload);
                out.flush();
            }
        } catch (IOException | InterruptedException ignored) {
        } finally { close(); }
    }

    private Frame nextFrame() throws InterruptedException {
        Frame f = control.poll();
        if (f != null) return f;
        f = pcmQueue.poll();
        if (f != null) return f;
        synchronized (txLock) {
            f = control.poll();
            if (f != null) return f;
            f = pcmQueue.poll();
            if (f != null) return f;
            if (!closed) txLock.wait(9000);
        }
        f = control.poll();
        return f != null ? f : pcmQueue.poll();
    }

    @Override public void close() {
        closed = true;
        signalTx();
        Util.close(socket);
    }
}
