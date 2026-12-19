package syncwave;

import java.io.Closeable;
import java.io.IOException;
import java.net.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static syncwave.Util.*;

/**
 * Dedicated UDP transport for sub-millisecond PTP-style clock sync and jitter-free
 * 5ms live audio streaming (PCM16LE lossless or 4:1 IMA-ADPCM) without TCP HoL blocking.
 */
public final class UdpSync implements Closeable {
    public static final byte M0 = 'S', M1 = 'W', VER = 2;
    public static final byte PING = 1, PONG = 2, SUB = 3, AUDIO = 4, UNSUB = 6;
    public static final byte CODEC_PCM16 = 0, CODEC_ADPCM = 1;
    private static final int CHUNK_FRAMES = 240, CHUNK_BYTES = CHUNK_FRAMES * 4; // 5ms @ 48kHz stereo

    private static final class Sub {
        final InetSocketAddress addr;
        volatile double lastSeen, outputLatency, rtt, acousticOffset;
        volatile int codecPref, flags;
        Sub(InetSocketAddress addr) { this.addr = addr; }
    }

    private final DatagramSocket socket;
    private final long keyHash, ownerKeyHash;
    private final Room room;
    private final ConcurrentHashMap<InetSocketAddress, Sub> subs = new ConcurrentHashMap<>();
    private final AtomicInteger seq = new AtomicInteger();
    private final ImaAdpcm.State adpcmState = new ImaAdpcm.State();
    private volatile boolean closed;

    public UdpSync(Room room, String key, String ownerKey, boolean localOnly, int preferredPort) throws IOException {
        this.room = room;
        this.keyHash = hashKey(key);
        this.ownerKeyHash = hashKey(ownerKey);
        InetAddress bind = InetAddress.getByName(localOnly ? "127.0.0.1" : "0.0.0.0");
        DatagramSocket s;
        try { s = new DatagramSocket(new InetSocketAddress(bind, preferredPort)); }
        catch (BindException busy) { s = new DatagramSocket(new InetSocketAddress(bind, 0)); }
        s.setSendBufferSize(262144);
        s.setReceiveBufferSize(131072);
        this.socket = s;
        threads("sw-udp").newThread(this::loop).start();
    }

    public int port() { return socket.getLocalPort(); }

    public static long hashKey(String key) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(utf8(key));
            return ByteBuffer.wrap(d, 0, 8).order(ByteOrder.LITTLE_ENDIAN).getLong();
        } catch (Exception e) { throw new IllegalStateException(e); }
    }

    private boolean authed(long h) { return h == keyHash || h == ownerKeyHash; }

    public double requiredDelayMs() {
        double t = now(), maxNeed = 65.0;
        for (Iterator<Map.Entry<InetSocketAddress, Sub>> it = subs.entrySet().iterator(); it.hasNext(); ) {
            Sub s = it.next().getValue();
            if (t - s.lastSeen > 8000) { it.remove(); continue; }
            double negOffset = Math.max(0.0, -s.acousticOffset);
            double need = s.outputLatency + Math.min(80.0, s.rtt * 0.5) + 24.0 + negOffset;
            if (need > maxNeed) maxNeed = need;
        }
        return Math.min(350.0, maxNeed);
    }

    public int subscriberCount() { return subs.size(); }

    private void loop() {
        byte[] buf = new byte[128];
        DatagramPacket pkt = new DatagramPacket(buf, buf.length);
        ByteBuffer pong = ByteBuffer.allocate(36).order(ByteOrder.LITTLE_ENDIAN);
        while (!closed) {
            try {
                pkt.setLength(buf.length);
                socket.receive(pkt);
                double s1 = now();
                if (!lan(pkt.getAddress()) || pkt.getLength() < 12) continue;
                ByteBuffer in = ByteBuffer.wrap(buf, 0, pkt.getLength()).order(ByteOrder.LITTLE_ENDIAN);
                if (in.get(0) != M0 || in.get(1) != M1 || in.get(2) != VER) continue;
                byte type = in.get(3);
                InetSocketAddress from = (InetSocketAddress) pkt.getSocketAddress();
                if (type == PING && pkt.getLength() >= 28) {
                    if (!authed(in.getLong(16))) continue;
                    pong.clear();
                    pong.put(M0).put(M1).put(VER).put(PONG);
                    pong.putInt(in.getInt(4)).putDouble(in.getDouble(8)).putDouble(s1).putDouble(now());
                    pong.putFloat((float) room.liveDelayMs());
                    socket.send(new DatagramPacket(pong.array(), 36, from));
                } else if (type == SUB && pkt.getLength() >= 32) {
                    if (!authed(in.getLong(4))) continue;
                    if (!subs.containsKey(from) && subs.size() >= 24) continue;
                    int codec = in.getInt(12), flags = in.getInt(28);
                    double outLat = limit(in.getFloat(16), 0, 400), rtt = limit(in.getFloat(20), 0, 600),
                        offset = limit(in.getFloat(24), -250, 250);
                    subs.compute(from, (k, existing) -> {
                        Sub sub = existing != null ? existing : new Sub(k);
                        sub.codecPref = codec;
                        sub.outputLatency = outLat;
                        sub.rtt = rtt;
                        sub.acousticOffset = offset;
                        sub.flags = flags;
                        sub.lastSeen = s1;
                        return sub;
                    });
                } else if (type == UNSUB && pkt.getLength() >= 12 && authed(in.getLong(4))) {
                    subs.remove(from);
                }
            } catch (IOException ignored) {
            }
        }
    }

    public synchronized void broadcastAudio(byte[] pcm16le, int count, double captureStartMs, double playDelayMs) {
        if (closed || subs.isEmpty() || count <= 0 || count % 4 != 0) return;
        double t = now();
        int active = 0;
        for (Iterator<Map.Entry<InetSocketAddress, Sub>> it = subs.entrySet().iterator(); it.hasNext(); ) {
            if (t - it.next().getValue().lastSeen > 8000) it.remove(); else active++;
        }
        if (active == 0) return;
        boolean manyPeers = active >= 4;
        for (int off = 0; off < count; off += CHUNK_BYTES) {
            int bytes = Math.min(CHUNK_BYTES, count - off);
            int frames = bytes / 4;
            int id = seq.getAndIncrement();
            double capMs = captureStartMs + off / 192.0;
            byte[] pcmPkt = null, adpcmPkt = null;
            for (Sub sub : subs.values()) {
                boolean useAdpcm = manyPeers || sub.codecPref == CODEC_ADPCM;
                byte[] wire;
                if (useAdpcm) {
                    if (adpcmPkt == null) {
                        byte[] enc = ImaAdpcm.encodeStereo(pcm16le, off, bytes, adpcmState);
                        adpcmPkt = packAudio(id, capMs, playDelayMs, CODEC_ADPCM, frames, enc, 0, enc.length);
                    }
                    wire = adpcmPkt;
                } else {
                    if (pcmPkt == null) {
                        pcmPkt = packAudio(id, capMs, playDelayMs, CODEC_PCM16, frames, pcm16le, off, bytes);
                    }
                    wire = pcmPkt;
                }
                try {
                    socket.send(new DatagramPacket(wire, wire.length, sub.addr));
                    if ((sub.flags & 2) != 0 && useAdpcm) socket.send(new DatagramPacket(wire, wire.length, sub.addr));
                } catch (IOException ignored) {}
            }
        }
    }

    private static byte[] packAudio(int seq, double capMs, double delayMs, byte codec, int frames,
                                    byte[] payload, int off, int len) {
        ByteBuffer b = ByteBuffer.allocate(28 + len).order(ByteOrder.LITTLE_ENDIAN);
        b.put(M0).put(M1).put(VER).put(AUDIO).putInt(seq).putInt(48000).putDouble(capMs)
            .putFloat((float) delayMs).put(codec).put((byte) 2).putShort((short) frames);
        b.put(payload, off, len);
        return b.array();
    }

    @Override public void close() {
        closed = true;
        socket.close();
        subs.clear();
    }
}
