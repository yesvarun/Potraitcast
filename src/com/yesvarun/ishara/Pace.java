package com.yesvarun.ishara;

import android.os.SystemClock;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.function.BooleanSupplier;

/** Free keys allow only so many questions a minute, for each model. Helpers that work at the same time share that here. */
final class Pace {
    private static final int FREE_A_MINUTE = 9, BIG_A_MINUTE = 4;
    private static final Map<String, ArrayDeque<Long>> USED = new HashMap<>();
    private static final Map<String, Long> SHUT = new HashMap<>();
    private Pace() {}

    static synchronized void note(String model) { USED.computeIfAbsent(model, k -> new ArrayDeque<>()).add(SystemClock.elapsedRealtime()); }
    /** Google says this model's allowance is used up for now. */
    static synchronized void full(String model, long ms) { SHUT.put(model, SystemClock.elapsedRealtime() + ms); }
    static synchronized boolean isFull(String model) { Long t = SHUT.get(model); return t != null && t > SystemClock.elapsedRealtime(); }

    /** The strong models: few questions, taken in their order. The light ones share the work evenly. */
    static boolean big(String m) { return m.equals(Brain.BEST) || m.equals(Brain.SMART); }

    static synchronized void fresh() { USED.clear(); SHUT.clear(); }

    private static synchronized String free(String[] models, boolean paid, boolean wait) {
        long now = SystemClock.elapsedRealtime();
        String best = null;
        int least = Integer.MAX_VALUE;
        boolean soon = false;
        for (String m : models) {
            if (isFull(m)) continue;
            ArrayDeque<Long> q = USED.computeIfAbsent(m, k -> new ArrayDeque<>());
            while (!q.isEmpty() && now - q.peek() > 60000) q.poll();
            if (paid || big(m) && q.size() < BIG_A_MINUTE) { note(m); return m; }
            if (big(m)) { soon = true; continue; }
            if (soon && wait) return null;                            // a strong one has room again within a minute, and a good plan is worth that
            if (q.size() < FREE_A_MINUTE && q.size() < least) { least = q.size(); best = m; }
        }
        if (best != null) note(best);
        return best;
    }

    /** Waits for room and says which model to ask. Null when none has room within the time. */
    static String take(String[] models, boolean paid, long patience, BooleanSupplier stop) {
        long begin = SystemClock.elapsedRealtime(), end = begin + patience;
        do {
            String m = free(models, paid, SystemClock.elapsedRealtime() - begin < 62000);
            if (m != null) return m;
            SystemClock.sleep(400);
        } while (SystemClock.elapsedRealtime() < end && !stop.getAsBoolean());
        return null;
    }
}
