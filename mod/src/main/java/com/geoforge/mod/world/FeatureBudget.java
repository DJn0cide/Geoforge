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
            if (id.startsWith("natures_spirit:") && id.contains("cliff")) return 0.36;  // nested counts: ~0.13 of the tries
            return 1.0;
        });
        return prev;
    }

    private static final Map<PlacedFeature, Boolean> NEEDS_MUD = new ConcurrentHashMap<>();

    /**
     * True if the feature cannot place anything in this chunk: Blooming Nature's puddles make 3744 tries per chunk, each
     * looking for mud, in biomes that mostly have none.
     */
    public static boolean pointless(PlacedFeature pf, WorldGenLevel level, net.minecraft.core.BlockPos pos) {
        boolean mud = NEEDS_MUD.computeIfAbsent(pf, f -> {
            var key = level.registryAccess().registryOrThrow(Registries.PLACED_FEATURE).getKey(f);
            return key != null && key.toString().equals("bloomingnature:wet/water_puddle_placed");
        });
        if (!mud) return false;
        var chunk = level.getChunk(pos);
        var secs = chunk.getSections();
        for (int i = secs.length - 1; i >= 0; i--) {
            if (secs[i].hasOnlyAir()) continue;
            if (secs[i].maybeHas(s -> s.is(net.minecraft.world.level.block.Blocks.MUD))) return false;
            if (chunk.getMinBuildHeight() + i * 16 < GeoChunkGenerator.SEA - 32) break;
        }
        return true;
    }

    public static void set(double f) { CURRENT.get()[0] = f; }
}
