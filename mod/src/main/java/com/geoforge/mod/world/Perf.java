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

    /** Dev: -Dgeoforge.profileFeatures=true times every placed feature (by registry id). */
    public static final boolean PROFILE_FEATURES = Boolean.getBoolean("geoforge.profileFeatures");
    private static final java.util.concurrent.ConcurrentHashMap<Object, java.util.concurrent.atomic.AtomicLong> FEAT = new java.util.concurrent.ConcurrentHashMap<>();

    public static void feature(Object pf, long nanos) { FEAT.computeIfAbsent(pf, k -> new java.util.concurrent.atomic.AtomicLong()).addAndGet(nanos); }

    /** Top-n features by total time, ids resolved through the given registry lookup. */
    public static String topFeatures(int n, java.util.function.Function<Object, String> name) {
        StringBuilder sb = new StringBuilder();
        FEAT.entrySet().stream().sorted((a, b) -> Long.compare(b.getValue().get(), a.getValue().get())).limit(n)
                .forEach(e -> sb.append(String.format("%n  %8.1f ms  %s", e.getValue().get() / 1e6, name.apply(e.getKey()))));
        return sb.toString();
    }

    public static void reset() {
        FEAT.clear();
        for (int i = 0; i < NAMES.length; i++) { SUM.set(i, 0); COUNT.set(i, 0); }
    }
}
