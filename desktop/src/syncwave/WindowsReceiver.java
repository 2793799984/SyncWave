package syncwave;

import javax.sound.sampled.*;
import java.io.Closeable;

/**
 * Low-latency Windows native UDP receiver using javax.sound.sampled SourceDataLine
 * with continuous SyncResampler PI clock lock and acoustic probe support.
 */
final class WindowsReceiver implements Closeable {
    private static final int RATE = SyncResampler.RATE, BLOCK = 240; // 5ms stereo
    private final UdpReceiverSession session;
    private final SourceDataLine line;
    private final Thread renderThread;
    private final UdpReceiverSession.Listener ui;
    private volatile boolean running;
    private volatile double probeAt = -1;
    private volatile boolean probeUp;

    WindowsReceiver(String host, int port, String pinOrKey, boolean isPin, String name,
                    double savedOffsetMs, UdpReceiverSession.Listener ui) throws LineUnavailableException {
        this.ui = ui;
        AudioFormat fmt = new AudioFormat(RATE, 16, 2, true, false);
        DataLine.Info info = new DataLine.Info(SourceDataLine.class, fmt);
        line = (SourceDataLine) AudioSystem.getLine(info);
        line.open(fmt, BLOCK * 4 * 8); // 40ms kernel output buffer for crisp low latency
        try {
            line.start();
            UdpReceiverSession.Listener wrapped = new UdpReceiverSession.Listener() {
                @Override public void onState(String s, boolean c, double rtt, double drift, double delay) {
                    ui.onState(s, c, rtt, drift, delay);
                }
                @Override public void onProbe(double atRoomMs, boolean up) {
                    probeUp = up; probeAt = atRoomMs;
                    ui.onProbe(atRoomMs, up);
                }
                @Override public void onCalibrated(int delayMs) { ui.onCalibrated(delayMs); }
                @Override public void onError(String message) { ui.onError(message); }
            };
            session = new UdpReceiverSession(host, port, name, wrapped);
            session.setAcousticOffsetMs(savedOffsetMs);
            running = true;
            renderThread = new Thread(this::renderLoop, "sw-win-rx");
            renderThread.setPriority(Thread.MAX_PRIORITY);
            renderThread.setDaemon(true);
            renderThread.start();
            if (isPin) session.startWithPin(pinOrKey); else session.startWithKey(pinOrKey);
        } catch (Throwable t) {
            running = false;
            try { line.stop(); } catch (Exception ignored) {}
            try { line.close(); } catch (Exception ignored) {}
            throw t;
        }
    }

    UdpReceiverSession session() { return session; }

    private void renderLoop() {
        short[] pcm = new short[BLOCK * 2];
        byte[] raw = new byte[BLOCK * 4];
        long writtenFrames = 0;
        double smoothLatency = 32.0;
        while (running) {
            long queued;
            try {
                queued = Math.max(0, writtenFrames - line.getLongFramePosition());
            } catch (Exception e) {
                break;
            }
            double est = queued / 48.0 + 14.0;
            if (est > 5.0 && est < 250.0) {
                smoothLatency = smoothLatency * 0.9 + est * 0.1;
                session.setOutputLatencyMs(smoothLatency);
            }
            double roomNow = session.clock().nowMs();
            double speakerRoomMs = roomNow + smoothLatency - session.acousticOffsetMs();
            session.resampler().render(pcm, BLOCK, speakerRoomMs, session.gain());
            mixProbe(pcm, roomNow + smoothLatency);
            for (int i = 0; i < pcm.length; i++) {
                raw[i * 2] = (byte) (pcm[i] & 0xFF);
                raw[i * 2 + 1] = (byte) ((pcm[i] >>> 8) & 0xFF);
            }
            try {
                int wrote = line.write(raw, 0, raw.length);
                if (wrote <= 0) break;
                writtenFrames += wrote / 4;
            } catch (Exception e) {
                break;
            }
        }
        if (running) {
            running = false;
            session.close();
            try { line.stop(); } catch (Exception ignored) {}
            try { line.close(); } catch (Exception ignored) {}
            ui.onError("音频输出设备已断开，请重新连接");
        }
    }

    private void mixProbe(short[] pcm, double rawSpeakerRoomMs) {
        double start = probeAt;
        if (start < 0) return;
        if (rawSpeakerRoomMs > start + 2100) { probeAt = -1; return; }
        boolean up = probeUp;
        float gain = Math.max(0.25f, session.gain());
        for (int i = 0; i < BLOCK; i++) {
            double t = rawSpeakerRoomMs + i / 48.0;
            for (int k = 0; k < 3; k++) {
                double rel = (t - (start + k * 900.0)) / 1000.0;
                if (rel >= 0.0 && rel < 0.045) {
                    int s = (int) Math.round(Acoustic.chirp(rel, up) * 0.56 * gain * 32767.0);
                    pcm[i * 2] = (short) Math.max(-32768, Math.min(32767, pcm[i * 2] + s));
                    pcm[i * 2 + 1] = (short) Math.max(-32768, Math.min(32767, pcm[i * 2 + 1] + s));
                }
            }
        }
    }

    @Override public void close() {
        running = false;
        session.close();
        try { line.stop(); line.flush(); } catch (Exception ignored) {}
        try { renderThread.join(300); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        try { line.close(); } catch (Exception ignored) {}
    }
}
