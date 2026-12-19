package syncwave;

import java.util.Arrays;

/**
 * Timestamp-indexed 48 kHz stereo ring buffer with PI-controlled fractional resampling.
 * Holds sub-2ms lock to the room timeline without hard clicks or AudioBufferSource GC churn.
 */
public final class SyncResampler {
    public static final int RATE = 48000;
    private static final int RING = 65536;
    private static final int MASK = RING - 1;

    private final float[] left = new float[RING];
    private final float[] right = new float[RING];
    private double originRoomMs;
    private double playDelayMs = 80.0;
    private long maxWrittenIdx = Long.MIN_VALUE;
    private double readPos;
    private double integral;
    private double lastErrorMs;
    private double lastRate = 1.0;
    private boolean hasOrigin;
    private boolean primed;
    private long lastPushAt;
    private float fadeLevel;

    public synchronized void reset() {
        Arrays.fill(left, 0f);
        Arrays.fill(right, 0f);
        hasOrigin = false;
        primed = false;
        maxWrittenIdx = Long.MIN_VALUE;
        readPos = 0;
        integral = 0;
        lastErrorMs = 0;
        lastRate = 1.0;
        fadeLevel = 0f;
    }

    public synchronized double errorMs() { return lastErrorMs; }
    public synchronized double rate() { return lastRate; }
    public synchronized double playDelayMs() { return playDelayMs; }
    synchronized long maxWrittenIdx() { return maxWrittenIdx; }
    synchronized boolean hasOrigin() { return hasOrigin; }

    public synchronized void pushPcm16(double captureRoomMs, double targetDelayMs, byte[] pcm, int off, int frames) {
        if (!Double.isFinite(captureRoomMs) || frames <= 0 || frames > 4800
            || pcm == null || off < 0 || frames > (pcm.length - off) / 4) return;
        long startIdx = prepareWrite(captureRoomMs, targetDelayMs, frames);
        if (startIdx < 0) return;
        for (int i = 0; i < frames; i++) {
            int p = off + i * 4;
            int idx = (int) ((startIdx + i) & MASK);
            short l = (short) ((pcm[p] & 255) | (pcm[p + 1] << 8));
            short r = (short) ((pcm[p + 2] & 255) | (pcm[p + 3] << 8));
            left[idx] = l / 32768f;
            right[idx] = r / 32768f;
        }
    }

    public synchronized void pushShort(double captureRoomMs, double targetDelayMs, short[] stereo, int frames) {
        if (!Double.isFinite(captureRoomMs) || frames <= 0 || frames > 4800
            || stereo == null || frames > stereo.length / 2) return;
        long startIdx = prepareWrite(captureRoomMs, targetDelayMs, frames);
        if (startIdx < 0) return;
        for (int i = 0; i < frames; i++) {
            int idx = (int) ((startIdx + i) & MASK);
            left[idx] = stereo[i * 2] / 32768f;
            right[idx] = stereo[i * 2 + 1] / 32768f;
        }
    }

    private long prepareWrite(double captureRoomMs, double targetDelayMs, int frames) {
        long nowNs = System.nanoTime();
        if (Double.isFinite(targetDelayMs) && targetDelayMs >= 30 && targetDelayMs <= 400) {
            playDelayMs = hasOrigin ? playDelayMs * 0.9 + targetDelayMs * 0.1 : targetDelayMs;
        }
        if (!hasOrigin || (nowNs - lastPushAt) > 600_000_000L) {
            reset();
            originRoomMs = captureRoomMs;
            hasOrigin = true;
            maxWrittenIdx = 0;
        }
        lastPushAt = nowNs;
        double deltaSamples = (captureRoomMs - originRoomMs) * (RATE / 1000.0);
        long startIdx;
        if (Double.isFinite(deltaSamples) && deltaSamples < (double) maxWrittenIdx - RING / 2.0) {
            return -1;
        }
        if (!Double.isFinite(deltaSamples) || Math.abs(deltaSamples) > 1e14
            || Math.abs(deltaSamples - (double) maxWrittenIdx) > RING / 2.0) {
            reset();
            originRoomMs = captureRoomMs;
            hasOrigin = true;
            startIdx = 0;
            maxWrittenIdx = 0;
        } else {
            startIdx = Math.round(deltaSamples);
        }
        if (startIdx > maxWrittenIdx) {
            long gap = Math.min(startIdx - maxWrittenIdx, RING);
            for (long g = 0; g < gap; g++) {
                int idx = (int) ((maxWrittenIdx + g) & MASK);
                left[idx] = 0f; right[idx] = 0f;
            }
        }
        if (startIdx + frames > maxWrittenIdx) maxWrittenIdx = startIdx + frames;
        return startIdx;
    }

    /** Renders stereo 16-bit PCM frames aligned so sample[0] exits the speaker at speakerRoomMs. */
    public synchronized boolean render(short[] outStereo, int frames, double speakerRoomMs, float gain) {
        if (frames <= 0 || outStereo == null || frames > outStereo.length / 2) return false;
        if (!Double.isFinite(speakerRoomMs) || !hasOrigin || (System.nanoTime() - lastPushAt) > 350_000_000L) {
            Arrays.fill(outStereo, 0, frames * 2, (short) 0);
            primed = false;
            fadeLevel = 0f;
            lastErrorMs = 0;
            return false;
        }
        double desiredIdx = (speakerRoomMs - originRoomMs - playDelayMs) * (RATE / 1000.0);
        if (!(desiredIdx >= 0 && desiredIdx <= maxWrittenIdx - 2)) {
            Arrays.fill(outStereo, 0, frames * 2, (short) 0);
            primed = false;
            fadeLevel = 0f;
            return false;
        }
        double errMs = primed ? (desiredIdx - readPos) / (RATE / 1000.0) : 0.0;
        if (!primed || Math.abs(errMs) > 35.0) {
            readPos = desiredIdx;
            integral = 0;
            primed = true;
            fadeLevel = 0f;
            errMs = 0;
        }
        double e = Math.abs(errMs) < 0.4 ? 0.0 : errMs;
        integral = Math.max(-40.0, Math.min(40.0, integral + e * (frames / (double) RATE)));
        double rate = 1.0 + Math.max(-0.003, Math.min(0.003, e * 0.00030 + integral * 0.00004));
        lastErrorMs = errMs;
        lastRate = rate;
        float stepFade = 1f / 192f;
        for (int i = 0; i < frames; i++) {
            long i0 = (long) Math.floor(readPos);
            if (i0 < 0 || i0 + 1 >= maxWrittenIdx) {
                outStereo[i * 2] = 0;
                outStereo[i * 2 + 1] = 0;
                fadeLevel = Math.max(0f, fadeLevel - stepFade * 2f);
            } else {
                float frac = (float) (readPos - i0);
                int p0 = (int) (i0 & MASK), p1 = (int) ((i0 + 1) & MASK);
                fadeLevel = Math.min(1f, fadeLevel + stepFade);
                float g = gain * fadeLevel;
                float l = (left[p0] + (left[p1] - left[p0]) * frac) * g;
                float r = (right[p0] + (right[p1] - right[p0]) * frac) * g;
                outStereo[i * 2] = (short) Math.max(-32768, Math.min(32767, Math.round(l * 32767f)));
                outStereo[i * 2 + 1] = (short) Math.max(-32768, Math.min(32767, Math.round(r * 32767f)));
            }
            readPos += rate;
        }
        return true;
    }
}
