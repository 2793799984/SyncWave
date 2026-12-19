package app.syncwave.lan;

import android.media.*;
import android.os.Process;
import java.io.Closeable;
import syncwave.*;

/**
 * Low-latency native Android UDP receiver using AudioTrack PERFORMANCE_MODE_LOW_LATENCY
 * with hardware AudioTimestamp output-latency tracking and continuous SyncResampler PLL.
 */
final class NativeReceiver implements Closeable {
    private static final int RATE = SyncResampler.RATE, BLOCK = 240; // 5ms stereo block
    private final UdpReceiverSession.Listener ui;
    private final Runnable onStop;
    private final UdpReceiverSession session;
    private final AudioTrack track;
    private volatile boolean running;
    private volatile double probeAt = -1;
    private volatile boolean probeUp;
    private Thread thread;

    NativeReceiver(String host, int port, String pinOrKey, boolean isPin, String name,
                   double savedOffsetMs, UdpReceiverSession.Listener ui, Runnable onStop) {
        this.ui = ui;
        this.onStop = onStop;
        AudioFormat fmt = new AudioFormat.Builder()
            .setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build();
        AudioAttributes attrs = new AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build();
        int minBuf = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT);
        int bufBytes = Math.max(minBuf, BLOCK * 4 * 6);
        track = new AudioTrack.Builder()
            .setAudioAttributes(attrs).setAudioFormat(fmt).setBufferSizeInBytes(bufBytes)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY).build();
        if (track.getState() != AudioTrack.STATE_INITIALIZED) {
            track.release();
            throw new IllegalStateException("AudioTrack unavailable");
        }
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
        try {
            running = true;
            track.play();
            thread = new Thread(this::renderLoop, "sw-android-rx");
            thread.start();
        } catch (RuntimeException | Error e) {
            running = false;
            try { track.stop(); } catch (RuntimeException ignored) {}
            track.release();
            session.close();
            throw e;
        }
        if (isPin) session.startWithPin(pinOrKey); else session.startWithKey(pinOrKey);
    }

    UdpReceiverSession session() { return session; }

    private void renderLoop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO);
        short[] pcm = new short[BLOCK * 2];
        AudioTimestamp ts = new AudioTimestamp();
        long writtenFrames = 0;
        double smoothLatency = 25.0;
        try {
            while (running) {
                if (track.getTimestamp(ts)) {
                    long queued = writtenFrames - ts.framePosition;
                    double ageMs = (System.nanoTime() - ts.nanoTime) / 1_000_000.0;
                    double est = queued / 48.0 - ageMs;
                    if (est > 2.0 && est < 250.0) {
                        smoothLatency = smoothLatency * 0.92 + est * 0.08;
                        session.setOutputLatencyMs(smoothLatency);
                    }
                }
                double roomNow = session.clock().nowMs();
                double speakerRoomMs = roomNow + smoothLatency - session.acousticOffsetMs();
                session.resampler().render(pcm, BLOCK, speakerRoomMs, session.gain());
                mixProbe(pcm, roomNow + smoothLatency);
                int wrote = track.write(pcm, 0, pcm.length, AudioTrack.WRITE_BLOCKING);
                if (wrote < 0) {
                    if (running) {
                        running = false;
                        ui.onError("音频输出中断，请重试");
                        if (onStop != null) onStop.run();
                    }
                    break;
                }
                if (wrote > 0) writtenFrames += wrote / 2;
            }
        } catch (RuntimeException e) {
            if (running) {
                running = false;
                ui.onError("音频输出中断，请重试");
                if (onStop != null) onStop.run();
            }
        } finally {
            try { track.release(); } catch (RuntimeException ignored) {}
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
                    int l = Math.max(-32768, Math.min(32767, pcm[i * 2] + s));
                    int r = Math.max(-32768, Math.min(32767, pcm[i * 2 + 1] + s));
                    pcm[i * 2] = (short) l;
                    pcm[i * 2 + 1] = (short) r;
                }
            }
        }
    }

    @Override public void close() {
        running = false;
        session.close();
        try { track.pause(); track.flush(); track.stop(); } catch (RuntimeException ignored) {}
        Thread t = thread;
        if (t != null && t != Thread.currentThread()) {
            try { t.join(500); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        }
    }
}
