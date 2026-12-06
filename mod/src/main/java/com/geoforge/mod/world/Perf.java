package com.geoforge.mod.world;

import java.util.concurrent.atomic.AtomicLongArray;

/** Lightweight per-stage timing counters (nanoseconds). */
public final class Perf {
    private Perf() {}

    public static final int FILL = 0, SURFACE = 1, CARVE = 2, FEATURES = 3, GEOTHERMAL = 4, DH = 5, CAVERNS = 6;
    public static final String[] NAMES = {"fill", "surface", "carvers", "features(+geothermal)", "geothermal", "dh-lod(64x64 cols)", "deep caverns"};
    private static final AtomicLongArray SUM = new AtomicLongArray(NAMES.length);
    private static final AtomicLongArray COUNT = new AtomicLongArray(NAMES.length);

    public static void record(int stage, long nanos) {
        SUM.addAndGet(stage, nanos);
        COUNT.incrementAndGet(stage);
    }

    public static String report() {
        StringBuilder sb = new StringBuilder();
        double total = 0;
        for (int i = 0; i < NAMES.length; i++) {
            long c = COUNT.get(i);
            double avg = c == 0 ? 0 : SUM.get(i) / 1e6 / c;
            if (i != GEOTHERMAL) total += avg;
            sb.append(String.format("%s: %.2f ms avg over %d chunks%n", NAMES[i], avg, c));
        }
        sb.append(String.format("sum of Geoforge stages: %.2f ms/chunk (vanilla feature placement included in 'features')", total));
        return sb.toString();
    }

    public static void reset() {
        for (int i = 0; i < NAMES.length; i++) { SUM.set(i, 0); COUNT.set(i, 0); }
    }
}
