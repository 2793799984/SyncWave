package syncwave;

import java.util.*;

/**
 * Local-only estimation of relative speaker onset. An ascending and a descending
 * sweep alternate 450 ms apart, three times. The common microphone latency cancels.
 */
public final class Acoustic {
    public static final int RATE = 48000;
    public static final int SAMPLES = RATE * 4;
    private static final int DOWN = 4, HZ = RATE / DOWN, PER_MS = HZ / 1000;
    private static final int PERIOD = 900 * PER_MS, SEPARATION = 450 * PER_MS;
    private static final int WIDTH = 45 * PER_MS;
    private static final double MIN_SCORE = 0.18;
    private Acoustic() {}

    public static double chirp(double seconds, boolean up) {
        double length = 0.045;
        double a = up ? 900 : 3300, b = up ? 3300 : 900;
        double phase = 2 * Math.PI * (a * seconds + (b - a) * seconds * seconds / (2 * length));
        double window = Math.sin(Math.PI * seconds / length);
        return Math.sin(phase) * window * window;
    }

    private static final class Peak {
        final int at;
        final double score;
        Peak(int at, double score) { this.at = at; this.score = score; }
    }

    private static List<Peak> peaks(float[] samples, boolean up) {
        float[] ref = new float[WIDTH];
        double energyRef = 0;
        for (int i=0;i<WIDTH;i++) {
            ref[i] = (float) chirp((i + 0.375) / HZ,up);
            energyRef += ref[i] * ref[i];
        }
        List<Peak> list = new ArrayList<>();
        double energy = 0;
        for (int j=0;j<WIDTH;j++) energy += samples[j] * samples[j];
        for (int i=0; i+WIDTH<samples.length; i++) {
            if (energy > WIDTH * 25) {
                float sum = 0;
                for (int j=0; j<WIDTH; j++) sum += samples[i+j] * ref[j];
                double score = Math.abs(sum) / Math.sqrt(energyRef * energy);
                if (score >= MIN_SCORE) {
                    int last = list.size()-1;
                    if (last < 0 || i - list.get(last).at > 80 * PER_MS) list.add(new Peak(i, score));
                    else if (score > list.get(last).score) list.set(last, new Peak(i,score));
                }
            }
            energy += (double) samples[i+WIDTH]*samples[i+WIDTH] - (double) samples[i]*samples[i];
        }
        return list;
    }

    /** Returns the remote delay to apply (positive is later), or null if agreement is poor. */
    public static Integer estimate(short[] mono) {
        if (mono.length < RATE * 2 || mono.length > RATE * 5) return null;
        float[] audio = new float[mono.length / DOWN];
        for (int i=0;i<audio.length;i++) {
            int p = i * DOWN;
            audio[i] = (mono[p] + mono[p+1] + mono[p+2] + mono[p+3]) * 0.25f;
        }
        List<Peak> local = peaks(audio,true), remote = peaks(audio,false);
        Arrays.fill(audio,0);
        double bestScore = 0;
        Integer answer = null;
        for (Peak a : local) for (Peak b : remote) {
            int skew = b.at - a.at - SEPARATION;
            if (Math.abs(skew) > 250 * PER_MS) continue;
            for (Peak c : local) {
                int periods = (int) Math.round((c.at - a.at) / (double) PERIOD);
                if (periods < 1 || periods > 2 || Math.abs(c.at-a.at-periods*PERIOD) > 14*PER_MS) continue;
                for (Peak d : remote) {
                    int second = d.at - c.at - SEPARATION;
                    if (Math.abs(d.at-b.at-periods*PERIOD) > 14*PER_MS || Math.abs(second)>250*PER_MS
                        || Math.abs(second-skew) > 6*PER_MS) continue;
                    double score = Math.min(a.score,b.score) + Math.min(c.score,d.score)
                        - Math.abs(second-skew) / (double) (PER_MS*50);
                    if (score > bestScore) {
                        bestScore = score;
                        answer = -(int) Math.round((skew+second)/(2.0*PER_MS));
                    }
                }
            }
        }
        return answer;
    }
}
