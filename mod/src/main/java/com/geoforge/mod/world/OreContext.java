package com.geoforge.mod.world;

import com.geoforge.core.model.WorldModel;
import com.geoforge.core.ore.OreProvinces;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.levelgen.feature.ConfiguredFeature;
import net.minecraft.world.level.levelgen.feature.configurations.OreConfiguration;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Per-thread decoration context so the ore wrapper knows which chunk/model it is decorating. */
public final class OreContext {
    /** Dev switch -Dgeoforge.ores=off: vanilla ore counts (for comparison runs). */
    public static final boolean DISABLED = "off".equals(System.getProperty("geoforge.ores"));
    private static final ThreadLocal<OreContext> CURRENT = new ThreadLocal<>();
    private static final Map<PlacedFeature, Object> CATEGORY = new ConcurrentHashMap<>();
    private static final Object NOT_ORE = new Object();

    public final WorldModel model;
    public final double mapX, mapZ;

    private OreContext(WorldModel model, double mapX, double mapZ) { this.model = model; this.mapX = mapX; this.mapZ = mapZ; }

    public static void set(WorldModel m, int gameX, int gameZ) { CURRENT.set(new OreContext(m, m.toMapX(gameX), m.toMapZ(gameZ))); }
    public static void clear() { CURRENT.remove(); }
    public static OreContext get() { return CURRENT.get(); }

    private static final Map<PlacedFeature, Boolean> SURFACE_LAVA = new ConcurrentHashMap<>();

    /** True for the vanilla (and look-alike) surface lava lake placed features. */
    public static boolean isSurfaceLavaLake(PlacedFeature pf, net.minecraft.world.level.WorldGenLevel level) {
        return SURFACE_LAVA.computeIfAbsent(pf, f -> {
            var key = level.registryAccess().registryOrThrow(net.minecraft.core.registries.Registries.PLACED_FEATURE).getKey(f);
            return key != null && key.getPath().contains("lava") && key.getPath().contains("surface");
        });
    }

    /** Ore category of a placed feature, or null when it is not an ore feature. */
    public static OreProvinces.Category categoryOf(PlacedFeature pf) {
        Object o = CATEGORY.computeIfAbsent(pf, OreContext::compute);
        return o == NOT_ORE ? null : (OreProvinces.Category) o;
    }

    private static Object compute(PlacedFeature pf) {
        ConfiguredFeature<?, ?> cf = pf.feature().value();
        if (!(cf.config() instanceof OreConfiguration oc) || oc.targetStates.isEmpty()) return NOT_ORE;
        String path = BuiltInRegistries.BLOCK.getKey(oc.targetStates.get(0).state.getBlock()).getPath();
        return OreProvinces.categorize(path);
    }

    /** Ore attempt multiplier for this chunk (orePerOre overrides applied by OreOverrides). */
    public double multiplier(OreProvinces.Category c) {
        return OreProvinces.richness(model.l0, c, mapX, mapZ, model.settings.oreStrength()) * OreOverrides.factor(c);
    }
}
