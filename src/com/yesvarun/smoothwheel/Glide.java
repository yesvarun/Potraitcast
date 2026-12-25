package com.yesvarun.smoothwheel;

/**
 * Android's own fling curve (same constants as OverScroller), inverted: given a distance,
 * find the flick speed that makes an app glide exactly that far. All units px and ms.
 */
final class Glide {
    static final double DECEL = Math.log(0.78) / Math.log(0.9);
    static final int FLICK_MS = 24;

    final double coeff, slop, vMin, vMax;   // speeds in px/s

    Glide(float density, float slopPx, float minFling, float maxFling, float maxTravel) {
        coeff = 0.015 * 9.80665 * 39.37 * density * 160 * 0.84;
        slop = slopPx;
        vMin = Math.max(slopPx * 1.4 * 1000 / FLICK_MS, minFling * 1.3);
        vMax = Math.max(vMin * 1.5, Math.min(maxFling * 0.95, maxTravel * 1000 / FLICK_MS));
    }

    private double l(double v) { return Math.log(0.35 * v / coeff); }
    double flingDistance(double v) { return coeff * Math.exp(DECEL / (DECEL - 1) * l(v)); }
    double flingMs(double v) { return 1000 * Math.exp(l(v) / (DECEL - 1)); }
    double dragDistance(double v, double ms) { return Math.max(0, v * ms / 1000 - slop); }
    double total(double v) { return dragDistance(v, FLICK_MS) + flingDistance(v); }

    double speedFor(double distance) {
        double lo = vMin, hi = vMax;
        if (total(lo) >= distance) return lo;
        if (total(hi) <= distance) return hi;
        for (int i = 0; i < 40; i++) {
            double m = (lo + hi) / 2;
            if (total(m) < distance) lo = m; else hi = m;
        }
        return (lo + hi) / 2;
    }

    /** How much of a glide started {@code ms} ago is still to come. */
    double remaining(double v, double ms) {
        if (ms <= 0) return total(v);
        if (ms < FLICK_MS) return total(v) - dragDistance(v, ms);
        double t = (ms - FLICK_MS) / flingMs(v);
        return t >= 1 ? 0 : flingDistance(v) * Math.pow(1 - t, DECEL);
    }
}
