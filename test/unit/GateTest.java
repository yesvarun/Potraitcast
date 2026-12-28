package com.yesvarun.ishara;

import java.util.Random;

/** Ishara talks, its voice comes back from a TV, and sometimes the owner talks over it. Speech is imitated by syllables. */
public final class GateTest {
    static final double F = 0.032;
    static double[] speech(Random r, double sec, double loud) {
        double[] e = new double[(int) (sec / F)];
        for (int i = 0; i < e.length; ) {
            int n = 3 + r.nextInt(6), gap = r.nextInt(5) == 0 ? 6 + r.nextInt(10) : r.nextInt(3);
            double a = loud * (0.35 + r.nextDouble());
            for (int k = 0; k < n && i < e.length; k++, i++) e[i] = a * Math.sin(Math.PI * (k + 0.7) / (n + 0.4)) * (0.85 + 0.3 * r.nextDouble());
            i += gap;
        }
        return e;
    }
    public static void main(String[] a) {
        int bad = 0;
        for (int lagMs : new int[]{40, 160, 350, 700, 1200}) for (double gain : new double[]{0.02, 0.2, 0.6, 1.2, 2.5}) {
            double leak = 0, total = 0, caught = 0, tries = 0, late = 0, after = 0, afterAll = 0;
            for (int seed = 0; seed < 25; seed++) {
                Random r = new Random(seed * 31 + lagMs);
                MicGate.forget();
                MicGate g = new MicGate();
                double[] own = new double[0];
                int lag = (int) Math.round(lagMs / 1000.0 / F);
                for (int turn = 0; turn < 6; turn++) {
                    double[] v = speech(r, 7, 3000);
                    int len = v.length + 95, from = turn >= 2 && turn % 2 == 0 ? 60 + r.nextInt(60) : -1, answer = v.length + lag + 25;     // talks over it, or answers after it
                    double[] me = speech(r, 1.6, Math.max(1500, 1.6 * gain * 3000));
                    boolean got = false; int when = -1, sent = 0;
                    double echo = 0;
                    for (int i = 0; i < len; i++) {
                        double lv = i < v.length ? v[i] : 0, e = i - lag >= 0 && i - lag < v.length ? v[i - lag] * gain : 0;
                        echo = Math.max(e, echo * 0.72);                                            // the room rings on a little
                        int s = from >= 0 ? from : answer;
                        double o = i >= s && i < s + me.length ? me[i - s] : 0;
                        double rms = Math.sqrt(echo * echo * (0.8 + 0.4 * r.nextDouble()) + o * o + Math.pow(60 + 30 * r.nextDouble(), 2));
                        boolean[] passed = {false};
                        g.push(new byte[2], rms, lv, false, 0.85, false, x -> { });
                        boolean through = g.isOpen() || !g.isActive();
                        boolean mine = i >= s && i < s + me.length + 32;
                        if (!mine && echo > 250) { total++; if (through) leak++; }
                        if (i >= s && i < s + me.length && through && o > 100) { if (when < 0) when = i - s; got = true; }
                    }
                    if (from >= 0) { tries++; if (got) { caught++; late += when * F; } } else { afterAll++; if (got) after++; }
                }
            }
            double l = 100 * leak / Math.max(1, total);
            boolean fine = l < 2 && caught / tries > 0.85 && after / afterAll > 0.97;
            if (!fine) bad++;
            System.out.printf("%s delay %4d ms strength %.2f: echo let through %.1f%%, talking over heard %.0f%% after %.2f s, answers heard %.0f%%%n", fine ? "ok " : "BAD", lagMs, gain, l, 100 * caught / tries, late / Math.max(1, caught), 100 * after / afterAll);
        }
        System.out.println(bad == 0 ? "GATE OK" : "GATE BAD " + bad);
        if (bad > 0) System.exit(1);
    }
}
