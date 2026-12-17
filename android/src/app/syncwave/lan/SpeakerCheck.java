package app.syncwave.lan;

import android.media.*;
import android.os.SystemClock;
import java.util.Arrays;
import syncwave.Acoustic;
import syncwave.SyncServer;

/** User-initiated, foreground-only. Raw microphone samples are never handed to the room. */
final class SpeakerCheck implements Runnable {
    private final SyncServer server;
    private final Runnable complete;
    private volatile boolean cancelled;
    SpeakerCheck(SyncServer server, Runnable complete) {
        this.server=server;
        this.complete=complete;
    }
    void cancel() { cancelled=true; }
    @Override public void run() {
        short[] data = new short[Acoustic.SAMPLES];
        boolean startedAny = false;
        try {
            int min = AudioRecord.getMinBufferSize(Acoustic.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            if (min <= 0 || cancelled) return;
            AudioRecord record = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, Acoustic.RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(min * 2, 16384));
            try {
                if (record.getState() != AudioRecord.STATE_INITIALIZED || cancelled) return;
                record.startRecording();
                if (record.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) return;
                String id = server.beginProbe();
                while (id != null && !cancelled) {
                    startedAny = true;
                    Arrays.fill(data, (short) 0);
                    long end = SystemClock.elapsedRealtime() + 5200;
                    int n = 0;
                    while (!cancelled && n < data.length && SystemClock.elapsedRealtime() < end) {
                        int r = record.read(data, n, Math.min(960, data.length - n), AudioRecord.READ_NON_BLOCKING);
                        if (r < 0) break;
                        if (r == 0) SystemClock.sleep(5);
                        n += r;
                    }
                    Integer delay = (!cancelled && n == data.length) ? Acoustic.estimate(data) : null;
                    server.finishProbe(id, delay);
                    if (cancelled || delay == null) break;
                    SystemClock.sleep(250);
                    id = server.nextProbe();
                }
            } finally {
                try { record.stop(); } catch (RuntimeException ignored) {}
                record.release();
            }
        } catch (RuntimeException ignored) {
        } finally {
            Arrays.fill(data, (short) 0);
            if (!startedAny && !cancelled) server.notice("校准无法开始，请检查设备音量、已解锁设备数和麦克风权限");
            complete.run();
        }
    }
}
