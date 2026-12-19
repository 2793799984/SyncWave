package syncwave;

import java.util.*;

/**
 * Min-RTT filtered clock synchronizer with linear clock-skew (drift) tracking.
 * Converts local monotonic milliseconds to authoritative room clock milliseconds.
 */
public final class ClockFilter {
    private static final class Sample {
        final double local, offset, rtt;
        Sample(double local, double offset, double rtt) {
            this.local = local; this.offset = offset; this.rtt = rtt;
        }
    }

    private final List<Sample> window = new ArrayList<>();
    private double anchorLocal, anchorOffset, skew; // skew in ms/ms (e.g. 5e-5 = 50 ppm)
    private double rttMs;
    private boolean locked;

    public synchronized void reset(double estimate) {
        window.clear();
        anchorLocal = Util.now();
        anchorOffset = Double.isFinite(estimate) ? estimate : 0;
        skew = 0;
        rttMs = 0;
        locked = false;
    }

    public synchronized boolean locked() { return locked; }
    public synchronized double rtt() { return rttMs; }
    public synchronized double skewPpm() { return skew * 1_000_000.0; }

    public synchronized double nowMs(double localMs) {
        return localMs + anchorOffset + (localMs - anchorLocal) * skew;
    }

    public synchronized double nowMs() { return nowMs(Util.now()); }

    public synchronized void observe(double t0, double s1, double s2, double t3) {
        if (!Double.isFinite(t0) || !Double.isFinite(s1) || !Double.isFinite(s2) || !Double.isFinite(t3)) return;
        double delay = (t3 - t0) - (s2 - s1);
        if (!Double.isFinite(delay) || delay < -1.0 || delay > 600.0 || s2 < s1) return;
        double offset = ((s1 - t0) + (s2 - t3)) * 0.5;
        double mid = (t0 + t3) * 0.5;
        if (!Double.isFinite(offset) || !Double.isFinite(mid)) return;
        if (!window.isEmpty() && mid - window.get(window.size() - 1).local > 15000) reset(offset);
        window.add(new Sample(mid, offset, Math.max(0, delay)));
        while (window.size() > 48 || (!window.isEmpty() && mid - window.get(0).local > 45000)) {
            window.remove(0);
        }
        List<Sample> sorted = new ArrayList<>(window);
        sorted.sort(Comparator.comparingDouble(s -> s.rtt));
        int keep = Math.max(1, Math.min(12, (int) Math.ceil(sorted.size() / 3.0)));
        List<Sample> best = sorted.subList(0, keep);
        double[] rtts = new double[keep], offs = new double[keep];
        for (int i = 0; i < keep; i++) { rtts[i] = best.get(i).rtt; offs[i] = best.get(i).offset; }
        rttMs = median(rtts);
        double medOff = median(offs);
        double est = anchorOffset + (mid - anchorLocal) * skew;
        double err = medOff - est;
        if (!locked || Math.abs(err) > 25.0) {
            anchorLocal = mid;
            anchorOffset = medOff;
            skew = 0;
        } else {
            double alpha = window.size() <= 8 ? 0.45 : 0.20;
            anchorOffset = est + err * alpha;
            anchorLocal = mid;
            if (keep >= 6) fitSkew(best);
        }
        locked = window.size() >= 4;
    }

    private void fitSkew(List<Sample> best) {
        double mx = 0, my = 0;
        for (Sample s : best) { mx += s.local; my += s.offset; }
        mx /= best.size(); my /= best.size();
        double num = 0, den = 0;
        for (Sample s : best) {
            double dx = s.local - mx;
            num += dx * (s.offset - my);
            den += dx * dx;
        }
        if (den > 2_000_000.0) { // require >= ~2s time spread
            double slope = Math.max(-0.0005, Math.min(0.0005, num / den)); // +-500 ppm bound
            skew = skew * 0.75 + slope * 0.25;
        }
    }

    private static double median(double[] a) {
        Arrays.sort(a);
        int m = a.length / 2;
        return a.length % 2 == 1 ? a[m] : (a[m - 1] + a[m]) * 0.5;
    }
}
