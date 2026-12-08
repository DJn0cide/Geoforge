package com.geoforge.mod.world;

import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Per-feature try budget in Geoforge worlds. A few decoration features are extremely expensive for what they show
 * (Nature's Spirit's cliff outcrops nest 256 tries inside 256 tries); while one of them runs, every count placement
 * inside it is scaled by {@link #current()} (see CountPlacementMixin), so they still appear everywhere, just thinner.
 */
public final class FeatureBudget {
    private FeatureBudget() {}

    private static final ThreadLocal<double[]> CURRENT = ThreadLocal.withInitial(() -> new double[]{1});
    private static final Map<PlacedFeature, Double> FACTORS = new ConcurrentHashMap<>();

    public static double current() { return CURRENT.get()[0]; }

    /** Sets the factor for the feature about to run; returns the previous one (restore in finally). */
    public static double enter(PlacedFeature pf, WorldGenLevel level) {
        double[] c = CURRENT.get();
        double prev = c[0];
        c[0] = FACTORS.computeIfAbsent(pf, f -> {
            var key = level.registryAccess().registryOrThrow(Registries.PLACED_FEATURE).getKey(f);
            String id = key == null ? "" : key.toString();
            if (id.startsWith("natures_spirit:") && id.contains("cliff")) return 0.6;   // nested counts: ~0.36 of the tries
            return 1.0;
        });
        return prev;
    }

    public static void set(double f) { CURRENT.get()[0] = f; }
}
