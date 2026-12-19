package syncwave;

import okhttp3.*;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.Closeable;
import java.io.IOException;
import java.net.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static syncwave.Util.*;

/**
 * Shared native receiver session (Android & Windows):
 * - Pairs via HTTP /pair (if PIN provided) and connects WS /socket for room presence, volume & calibration.
 * - Runs independent UDP PTP-style clock sync (ClockFilter) and 5ms UDP audio streaming (SyncResampler).
 */
public final class UdpReceiverSession implements Closeable {
    public interface Listener {
        void onState(String status, boolean connected, double rttMs, double driftMs, double liveDelayMs);
        default void onProbe(double atRoomMs, boolean up) {}
        default void onCalibrated(int delayMs) {}
        default void onError(String message) {}
    }

    private final String host, deviceName;
    private final int httpPort;
    private final Listener listener;
    private final OkHttpClient http = new OkHttpClient.Builder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .connectTimeout(6, TimeUnit.SECONDS).build();
    private final ClockFilter clock = new ClockFilter();
    private final SyncResampler resampler = new SyncResampler();
    private final ScheduledExecutorService sched = Executors.newSingleThreadScheduledExecutor(threads("sw-rx-t"));
    private final AtomicInteger pingSeq = new AtomicInteger();
    private final Object wsLock = new Object();

    private volatile String key;
    private volatile long keyHash;
    private volatile int udpPort;
    private volatile DatagramSocket udpSocket;
    private volatile InetSocketAddress udpTarget;
    private volatile WebSocket ws;
    private ScheduledFuture<?> reconnectFuture;
    private boolean udpTimersStarted;
    private volatile boolean closed, connected, muted, playbackEnabled = true;
    private volatile String selfId = "";
    private volatile int roomLevel = 65;
    private volatile float localTrim = 1.0f;
    private volatile double outputLatencyMs = 25.0;
    private volatile double acousticOffsetMs = 0.0;
    private volatile int codecPref = UdpSync.CODEC_PCM16;
    private volatile String activeProbeId;

    public UdpReceiverSession(String host, int httpPort, String deviceName, Listener listener) {
        this.host = host;
        this.httpPort = httpPort;
        this.deviceName = deviceName;
        this.listener = listener;
    }

    public ClockFilter clock() { return clock; }
    public SyncResampler resampler() { return resampler; }
    public float gain() { return (muted || !playbackEnabled) ? 0f : (roomLevel / 100f) * localTrim; }
    public double outputLatencyMs() { return outputLatencyMs; }
    public double acousticOffsetMs() { return acousticOffsetMs; }
    public void setOutputLatencyMs(double ms) { outputLatencyMs = limit(ms, 0, 400); }
    public void setAcousticOffsetMs(double ms) { acousticOffsetMs = limit(ms, -250, 250); }
    public void setLocalTrim(float trim) { localTrim = (float) limit(trim, 0, 1); }
    public void setCodecPref(int pref) { codecPref = pref == UdpSync.CODEC_ADPCM ? UdpSync.CODEC_ADPCM : UdpSync.CODEC_PCM16; }

    public void startWithKey(String roomKey) {
        if (closed) return;
        this.key = roomKey;
        this.keyHash = UdpSync.hashKey(roomKey);
        connectWs();
    }

    public void startWithPin(String pin) {
        if (closed) return;
        try {
            sched.execute(() -> {
                if (closed) return;
                try {
                    Request req = new Request.Builder()
                        .url("http://" + host + ":" + httpPort + "/pair")
                        .post(RequestBody.create(pin.trim(), MediaType.get("application/json")))
                        .build();
                    OkHttpClient pairHttp = http.newBuilder()
                        .readTimeout(8, TimeUnit.SECONDS)
                        .callTimeout(10, TimeUnit.SECONDS).build();
                    try (Response res = pairHttp.newCall(req).execute()) {
                        if (closed) return;
                        String body = res.body() != null ? res.body().string() : "";
                        if (!res.isSuccessful()) { listener.onError(body.isEmpty() ? "配对失败" : body); return; }
                        startWithKey(new JSONObject(body).getString("key"));
                    }
                } catch (Exception e) {
                    if (!closed) listener.onError("无法连接房间：" + e.getMessage());
                }
            });
        } catch (RejectedExecutionException ignored) {}
    }

    private void connectWs() {
        if (closed) return;
        String base = "http://" + host + ":" + httpPort;
        Request req = new Request.Builder()
            .url("ws://" + host + ":" + httpPort + "/socket")
            .header("Origin", base)
            .header("Sec-WebSocket-Protocol", "sw1, key." + key)
            .build();
        WebSocket old;
        synchronized (wsLock) {
            if (closed) return;
            if (reconnectFuture != null) {
                reconnectFuture.cancel(false);
                reconnectFuture = null;
            }
            old = ws;
            ws = http.newWebSocket(req, new WebSocketListener() {
                @Override public void onMessage(WebSocket webSocket, String text) {
                    synchronized (wsLock) {
                        if (ws != webSocket || closed) return;
                    }
                    try { handleWs(new JSONObject(text)); } catch (Exception ignored) {}
                }
                @Override public void onFailure(WebSocket webSocket, Throwable t, Response response) {
                    if (response != null && response.code() == 403) {
                        synchronized (wsLock) {
                            if (ws != webSocket || closed) return;
                            connected = false;
                        }
                        listener.onError("配对已失效，请重新输入房间码");
                        return;
                    }
                    handleWsDisconnect(webSocket);
                }
                @Override public void onClosed(WebSocket webSocket, int code, String reason) {
                    handleWsDisconnect(webSocket);
                }
            });
        }
        if (old != null) try { old.cancel(); } catch (Exception ignored) {}
    }

    private void handleWsDisconnect(WebSocket webSocket) {
        synchronized (wsLock) {
            if (ws != webSocket || closed) return;
            connected = false;
            if (reconnectFuture == null || reconnectFuture.isDone()) {
                try {
                    reconnectFuture = sched.schedule(this::connectWs, 1500, TimeUnit.MILLISECONDS);
                } catch (RejectedExecutionException ignored) {}
            }
        }
        listener.onState("连接断开，正在重连…", false, clock.rtt(), resampler.errorMs(), resampler.playDelayMs());
    }

    private void handleWs(JSONObject m) {
        String type = m.optString("type", "");
        if (type.equals("welcome")) {
            connected = true;
            selfId = m.optString("id", "");
            clock.reset(m.optDouble("now", 0) - Util.now());
            udpPort = m.optInt("udpPort", 0);
            sendWs(obj("type", "hello", "name", deviceName, "unlocked", true));
            if (udpPort > 0) startUdp();
            listener.onState("已连接 · 正在 UDP 对时", true, 0, 0, resampler.playDelayMs());
        } else if (type.equals("state")) {
            roomLevel = m.optInt("level", roomLevel);
            muted = m.optBoolean("muted", muted);
            JSONArray devices = m.optJSONArray("devices");
            if (devices != null && !selfId.isEmpty()) {
                for (int i = 0; i < devices.length(); i++) {
                    JSONObject d = devices.optJSONObject(i);
                    if (d != null && selfId.equals(d.optString("id", ""))) {
                        playbackEnabled = d.optBoolean("playback", true);
                        break;
                    }
                }
            }
            boolean live = m.optBoolean("live", false);
            String st = !playbackEnabled ? "本机不播放" :
                live ? (clock.locked() ? "UDP 实时同步中" : "正在对时…") : "等待建房端开启实时转播";
            listener.onState(st, true, clock.rtt(), resampler.errorMs(), m.optDouble("liveDelay", resampler.playDelayMs()));
        } else if (type.equals("probe")) {
            activeProbeId = m.optString("id", "");
            listener.onProbe(m.optDouble("at", 0), m.optBoolean("up", false));
        } else if (type.equals("calibrated")) {
            if (m.optString("id", "").equals(activeProbeId)) {
                int d = m.optInt("delay", 0);
                acousticOffsetMs = d;
                activeProbeId = null;
                listener.onCalibrated(d);
            }
        } else if (type.equals("error") || type.equals("notice")) {
            listener.onError(m.optString("message", ""));
        }
    }

    private void sendWs(JSONObject o) {
        WebSocket w = ws;
        if (w != null && !closed) w.send(o.toString());
    }

    private void startUdp() {
        if (closed) return;
        try {
            InetSocketAddress target = new InetSocketAddress(InetAddress.getByName(host), udpPort);
            synchronized (this) {
                if (closed) return;
                udpTarget = target;
                if (udpSocket == null) {
                    DatagramSocket s = new DatagramSocket();
                    s.setReceiveBufferSize(262144);
                    udpSocket = s;
                    threads("sw-udp-rx").newThread(() -> udpLoop(s)).start();
                }
                if (!udpTimersStarted) {
                    udpTimersStarted = true;
                    sched.scheduleAtFixedRate(this::sendPing, 450, 450, TimeUnit.MILLISECONDS);
                    sched.scheduleAtFixedRate(this::sendSubAndStatus, 100, 1200, TimeUnit.MILLISECONDS);
                } else {
                    sched.execute(this::sendSubAndStatus);
                }
                // Rapid initial 10-packet burst for <300ms sub-ms lock.
                for (int i = 0; i < 10; i++) sched.schedule(this::sendPing, i * 35L, TimeUnit.MILLISECONDS);
            }
        } catch (RejectedExecutionException ignored) {
        } catch (IOException e) {
            listener.onError("UDP 初始化失败：" + e.getMessage());
        }
    }

    private void sendPing() {
        DatagramSocket s = udpSocket;
        InetSocketAddress target = udpTarget;
        if (closed || s == null || target == null) return;
        try {
            ByteBuffer b = ByteBuffer.allocate(28).order(ByteOrder.LITTLE_ENDIAN);
            b.put(UdpSync.M0).put(UdpSync.M1).put(UdpSync.VER).put(UdpSync.PING)
                .putInt(pingSeq.incrementAndGet()).putDouble(Util.now()).putLong(keyHash).putInt(0);
            s.send(new DatagramPacket(b.array(), 28, target));
        } catch (IOException ignored) {}
    }

    private void sendSubAndStatus() {
        DatagramSocket s = udpSocket;
        InetSocketAddress target = udpTarget;
        if (closed || s == null || target == null) return;
        try {
            ByteBuffer b = ByteBuffer.allocate(32).order(ByteOrder.LITTLE_ENDIAN);
            b.put(UdpSync.M0).put(UdpSync.M1).put(UdpSync.VER).put(UdpSync.SUB)
                .putLong(keyHash).putInt(codecPref).putFloat((float) outputLatencyMs)
                .putFloat((float) clock.rtt()).putFloat((float) acousticOffsetMs).putInt(1);
            s.send(new DatagramPacket(b.array(), 32, target));
        } catch (IOException ignored) {}
        if (connected) {
            sendWs(obj("type", "status", "rtt", clock.rtt(), "latency", outputLatencyMs,
                "drift", resampler.errorMs(), "delay", acousticOffsetMs, "udp", true, "unlocked", true));
        }
    }

    private void sendUnsub(DatagramSocket s) throws IOException {
        InetSocketAddress target = udpTarget;
        if (target == null) return;
        ByteBuffer b = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN);
        b.put(UdpSync.M0).put(UdpSync.M1).put(UdpSync.VER).put(UdpSync.UNSUB).putLong(keyHash);
        s.send(new DatagramPacket(b.array(), 12, target));
    }

    private void udpLoop(DatagramSocket s) {
        byte[] buf = new byte[2048];
        DatagramPacket pkt = new DatagramPacket(buf, buf.length);
        while (!closed && !s.isClosed()) {
            try {
                pkt.setLength(buf.length);
                s.receive(pkt);
                double t3 = Util.now();
                int len = pkt.getLength();
                InetSocketAddress target = udpTarget;
                if (len < 12 || target == null || !target.equals(pkt.getSocketAddress())) continue;
                ByteBuffer in = ByteBuffer.wrap(buf, 0, len).order(ByteOrder.LITTLE_ENDIAN);
                if (in.get(0) != UdpSync.M0 || in.get(1) != UdpSync.M1 || in.get(2) != UdpSync.VER) continue;
                byte type = in.get(3);
                if (type == UdpSync.PONG && len >= 36) {
                    double t0 = in.getDouble(8), s1 = in.getDouble(16), s2 = in.getDouble(24);
                    if (Double.isFinite(t0) && Double.isFinite(s1) && Double.isFinite(s2) && Double.isFinite(t3)) {
                        clock.observe(t0, s1, s2, t3);
                    }
                } else if (type == UdpSync.AUDIO && len > 28 && clock.locked()) {
                    double capMs = in.getDouble(12);
                    double delayMs = in.getFloat(20);
                    byte codec = in.get(24);
                    int frames = in.getShort(26) & 0xFFFF;
                    if (!Double.isFinite(capMs) || !Double.isFinite(delayMs) || frames <= 0 || frames > 4800) continue;
                    if (codec == UdpSync.CODEC_PCM16 && len >= 28 + frames * 4) {
                        resampler.pushPcm16(capMs, delayMs, buf, 28, frames);
                    } else if (codec == UdpSync.CODEC_ADPCM && len >= 28 + 8 + frames) {
                        short[] pcm = ImaAdpcm.decodeStereo(buf, 28, len - 28, frames);
                        resampler.pushShort(capMs, delayMs, pcm, frames);
                    }
                }
            } catch (IOException ignored) {}
        }
    }

    @Override public void close() {
        DatagramSocket s;
        WebSocket w;
        synchronized (this) {
            if (closed) return;
            closed = true;
            connected = false;
            s = udpSocket;
            udpSocket = null;
        }
        synchronized (wsLock) {
            if (reconnectFuture != null) {
                reconnectFuture.cancel(false);
                reconnectFuture = null;
            }
            w = ws;
            ws = null;
        }
        sched.shutdownNow();
        http.dispatcher().cancelAll();
        if (w != null) try { w.cancel(); } catch (Exception ignored) {}
        if (s != null) {
            threads("sw-udp-close").newThread(() -> {
                try { sendUnsub(s); } catch (Exception ignored) {}
                finally { s.close(); }
            }).start();
        }
        resampler.reset();
        http.dispatcher().executorService().shutdown();
        http.connectionPool().evictAll();
    }
}
