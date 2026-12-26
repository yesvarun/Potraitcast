package com.yesvarun.ishara;

/** Lifts a distant voice to a comfortable level, without distorting a near one. */
final class Boost {
    private static final double GOAL = 2800, MOST = 6;
    private double level, gain = 1;

    double gain() { return gain; }

    void apply(byte[] b, double rms, boolean voice) {
        if (voice) {
            level = level == 0 ? rms : level + 0.06 * (rms - level);
            double want = Math.max(1, Math.min(MOST, GOAL / Math.max(1, level)));
            gain += (want < gain ? 0.25 : 0.05) * (want - gain);
        }
        if (gain < 1.05) return;
        for (int i = 0; i + 1 < b.length; i += 2) {
            double v = ((short) ((b[i] & 0xFF) | b[i + 1] << 8)) * gain;
            if (v > 24000) v = 24000 + 8000 * Math.tanh((v - 24000) / 8000);          // round off, never crackle
            else if (v < -24000) v = -24000 + 8000 * Math.tanh((v + 24000) / 8000);
            int s = (int) v;
            b[i] = (byte) s;
            b[i + 1] = (byte) (s >> 8);
        }
    }
}
