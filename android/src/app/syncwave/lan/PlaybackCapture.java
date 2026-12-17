package app.syncwave.lan;

import android.media.*;
import android.media.projection.MediaProjection;
import android.os.Process;
import android.os.SystemClock;
import java.io.Closeable;
import syncwave.SyncServer;

/** Playback-only Android capture. No microphone source, virtual display or screen buffers. */
final class PlaybackCapture implements Closeable {
    static final int RATE = 48000, CHANNELS = AudioFormat.CHANNEL_IN_STEREO, PCM = AudioFormat.ENCODING_PCM_16BIT;
    static final int PACKET = RATE / 200 * 4; // 5ms = 240 stereo frames = 960 bytes (MTU-safe)
    private final SyncServer server;
    private final AudioManager audioManager;
    private final Runnable onFailure;
    private final AudioRecord record;
    private volatile boolean running;
    private Thread thread;

    PlaybackCapture(MediaProjection projection, SyncServer server, AudioManager audioManager, Runnable onFailure) {
        this.server = server;
        this.audioManager = audioManager;
        this.onFailure = onFailure;
        AudioPlaybackCaptureConfiguration allowed = new AudioPlaybackCaptureConfiguration.Builder(projection)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .excludeUid(Process.myUid())
            .build();
        AudioFormat audio = new AudioFormat.Builder().setSampleRate(RATE).setEncoding(PCM).setChannelMask(CHANNELS).build();
        int size = Math.max(PACKET * 6, AudioRecord.getMinBufferSize(RATE,CHANNELS,PCM));
        record = new AudioRecord.Builder().setAudioPlaybackCaptureConfig(allowed).setAudioFormat(audio)
            .setBufferSizeInBytes(size).build();
        if (record.getState() != AudioRecord.STATE_INITIALIZED) {
            record.release();
            throw new IllegalStateException("AudioRecord unavailable");
        }
    }

    void start() {
        record.startRecording();
        if (record.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) throw new IllegalStateException();
        running = true;
        thread = new Thread(this::pump,"sw-playback");
        thread.start();
    }

    private void pump() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO);
        byte[] pcm = new byte[PACKET];
        long lastSound = SystemClock.elapsedRealtime();
        boolean signal = false, warned = false;
        try {
            while (running) {
                int n = record.read(pcm,0,pcm.length,AudioRecord.READ_BLOCKING);
                if (!running || n < 0) break;
                if (n == 0) continue;
                long now = SystemClock.elapsedRealtime();
                boolean active = false;
                for (int i=0; i+1<n; i+=2) {
                    int value = (pcm[i+1]<<8) | (pcm[i]&255);
                    if (Math.abs(value) > 24) { active = true; break; }
                }
                if (active) {
                    if (!signal) server.liveStatus("正在转播媒体声音");
                    lastSound = now;
                    signal = true;
                    warned = false;
                } else if (now - lastSound >= 3500 && !warned) {
                    signal = false;
                    warned = true;
                    boolean mutedHost = audioManager != null && audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) == 0;
                    server.liveStatus(mutedHost
                        ? "建房机媒体音量为 0 导致采集到静音，请略调高音量或改用空音频转接头"
                        : "未检测到声音，请播放音乐或检查 App 是否允许采集");
                }
                if (signal || now - lastSound < 500) server.audio(pcm, n);
            }
        } catch (RuntimeException ignored) {
        } finally {
            record.release();
            if (running) onFailure.run();
        }
    }

    @Override public void close() {
        running = false;
        try { record.stop(); } catch (RuntimeException ignored) {}
        if (thread == null) record.release();
    }
}
