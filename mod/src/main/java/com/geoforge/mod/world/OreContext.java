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
    /**
     * Random fluid features that Geoforge replaces with its own, placed where they form: lakes of any fluid (vanilla
     * lava/water lakes and modded ones) and single-block springs. Lakes come from the terrain model, springs and lava
     * from Springs, volcanoes and the geothermal zone.
     */
    public static boolean isSurfaceLavaLake(PlacedFeature pf, net.minecraft.world.level.WorldGenLevel level) {
        return SURFACE_LAVA.computeIfAbsent(pf, f -> {
            var feat = f.feature().value().feature();
            if (feat instanceof net.minecraft.world.level.levelgen.feature.LakeFeature
                    || feat instanceof net.minecraft.world.level.levelgen.feature.SpringFeature) return true;
            var key = level.registryAccess().registryOrThrow(net.minecraft.core.registries.Registries.PLACED_FEATURE).getKey(f);
            if (key == null) return false;
            String p = key.getPath();
            // YUNG ships its cave surface passes twice with the same settings; one covers the caves
            if (key.getNamespace().equals("yungscavebiomes") && p.endsWith("_replace_2")) return true;
            return (p.contains("lava") && (p.contains("surface") || p.contains("lake") || p.contains("spring")))
                    || p.startsWith("spring_") || p.startsWith("lake_");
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

    private int limestone = -1;
    private static final Map<PlacedFeature, Boolean> CLIFF_PAINT = new ConcurrentHashMap<>();

    /**
     * Features that paint other rock onto exposed cliffs (Nature's Spirit's *_cliff: terracotta, granite, kaolin...) are left
     * out where the rock is limestone or chalk, and so are vanilla's granite blobs: gorge walls and limestone massifs keep their own rock.
     */
    public boolean skipCliffPaint(PlacedFeature pf, net.minecraft.world.level.WorldGenLevel level) {
        boolean paint = CLIFF_PAINT.computeIfAbsent(pf, f -> {
            var key = level.registryAccess().registryOrThrow(net.minecraft.core.registries.Registries.PLACED_FEATURE).getKey(f);
            return key != null && ((key.getNamespace().equals("natures_spirit") && key.getPath().endsWith("_cliff"))
                    || key.toString().startsWith("minecraft:ore_granite"));          // pink blobs on pale limestone faces
        });
        if (!paint) return false;
        if (limestone < 0) {
            double[] gf = new double[com.geoforge.core.model.Geology.NF];
            new com.geoforge.core.model.Geology(model.l0).sample(mapX, mapZ, gf, 0);
            int p = SurfaceBuilder.rockProvince(gf[com.geoforge.core.model.Geology.F_LITH], gf[com.geoforge.core.model.Geology.F_HARD], gf[com.geoforge.core.model.Geology.F_ARC]);
            limestone = p == 0 || p == 4 ? 1 : 0;
        }
        return limestone == 1;
    }

    /** Ore attempt multiplier for this chunk (orePerOre overrides applied by OreOverrides). */
    public double multiplier(OreProvinces.Category c) {
        return OreProvinces.richness(model.l0, c, mapX, mapZ, model.settings.oreStrength()) * OreOverrides.factor(c);
    }
}
