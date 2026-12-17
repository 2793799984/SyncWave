package syncwave;

/**
 * Zero-lookahead 4:1 stereo IMA-ADPCM codec for high-density / weak Wi-Fi LAN streaming.
 * Block layout: [leftPred:i16, leftIdx:u8, 0, rightPred:i16, rightIdx:u8, 0] + 1 byte/stereo frame.
 */
public final class ImaAdpcm {
    private static final int[] STEP = {
        7,8,9,10,11,12,13,14,16,17,19,21,23,25,28,31,34,37,41,45,50,55,60,66,73,80,88,97,107,118,
        130,143,157,173,190,209,230,253,279,307,337,371,408,449,494,544,598,658,724,796,876,963,
        1060,1166,1282,1411,1552,1707,1878,2066,2272,2499,2749,3024,3327,3660,4026,4428,4871,5358,
        5894,6484,7132,7845,8630,9493,10442,11487,12635,13899,15289,16818,18500,20350,22385,24623,
        27086,29794,32767
    };
    private static final int[] IDX = {-1,-1,-1,-1,2,4,6,8,-1,-1,-1,-1,2,4,6,8};

    public static final class State {
        int lp, li, rp, ri;
    }

    public static byte[] encodeStereo(byte[] pcm16le, int offset, int bytes, State st) {
        int frames = bytes / 4;
        byte[] out = new byte[8 + frames];
        putShort(out, 0, st.lp); out[2] = (byte) st.li; out[3] = 0;
        putShort(out, 4, st.rp); out[6] = (byte) st.ri; out[7] = 0;
        for (int i = 0; i < frames; i++) {
            int p = offset + i * 4;
            int l = (short) ((pcm16le[p] & 255) | (pcm16le[p + 1] << 8));
            int r = (short) ((pcm16le[p + 2] & 255) | (pcm16le[p + 3] << 8));
            int nl = enc(l, st, true);
            int nr = enc(r, st, false);
            out[8 + i] = (byte) ((nl & 15) | ((nr & 15) << 4));
        }
        return out;
    }

    private static int enc(int sample, State st, boolean left) {
        int pred = left ? st.lp : st.rp, idx = left ? st.li : st.ri;
        int step = STEP[idx], diff = sample - pred, code = 0;
        if (diff < 0) { code = 8; diff = -diff; }
        int delta = step >> 3;
        if (diff >= step) { code |= 4; diff -= step; delta += step; }
        step >>= 1;
        if (diff >= step) { code |= 2; diff -= step; delta += step; }
        step >>= 1;
        if (diff >= step) { code |= 1; delta += step; }
        pred = clamp16(pred + ((code & 8) != 0 ? -delta : delta));
        idx = Math.max(0, Math.min(88, idx + IDX[code]));
        if (left) { st.lp = pred; st.li = idx; } else { st.rp = pred; st.ri = idx; }
        return code;
    }

    public static short[] decodeStereo(byte[] data, int offset, int len, int frames) {
        short[] pcm = new short[frames * 2];
        if (len < 8 + frames) return pcm;
        int lp = (short) ((data[offset] & 255) | (data[offset + 1] << 8));
        int li = Math.max(0, Math.min(88, data[offset + 2] & 255));
        int rp = (short) ((data[offset + 4] & 255) | (data[offset + 5] << 8));
        int ri = Math.max(0, Math.min(88, data[offset + 6] & 255));
        for (int i = 0; i < frames; i++) {
            int b = data[offset + 8 + i] & 255;
            int nl = b & 15, nr = (b >>> 4) & 15;
            lp = clamp16(lp + stepDelta(STEP[li], nl)); li = Math.max(0, Math.min(88, li + IDX[nl]));
            rp = clamp16(rp + stepDelta(STEP[ri], nr)); ri = Math.max(0, Math.min(88, ri + IDX[nr]));
            pcm[i * 2] = (short) lp;
            pcm[i * 2 + 1] = (short) rp;
        }
        return pcm;
    }

    private static int stepDelta(int step, int code) {
        int d = step >> 3;
        if ((code & 4) != 0) d += step;
        if ((code & 2) != 0) d += step >> 1;
        if ((code & 1) != 0) d += step >> 2;
        return (code & 8) != 0 ? -d : d;
    }

    private static int clamp16(int v) { return Math.max(-32768, Math.min(32767, v)); }
    private static void putShort(byte[] b, int i, int v) { b[i] = (byte) v; b[i + 1] = (byte) (v >>> 8); }
}
