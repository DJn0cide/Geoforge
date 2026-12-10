package com.geoforge.mod.world;

import com.geoforge.core.math.Hash;

import com.geoforge.mod.Geoforge;
import com.geoforge.mod.biome.BiomePicker;
import com.geoforge.mod.biome.BiomeTable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.levelgen.RandomSupport;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.levelgen.XoroshiroRandomSource;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;

import java.util.*;

/**
 * Cave-biome decoration below the vanilla column. Vanilla features resolve their height ranges against a virtual
 * 384-block vanilla column around the datum, but Geoforge's underground is ~1000 blocks deep, so lush caves,
 * dripstone, deep dark and modded cave biomes deeper than ~130 blocks below the datum stayed bare. Here the features
 * that belong only to cave biomes are placed again with the virtual column stacked further down (datum - 384 k),
 * for the cave biomes present in each slab. Surface features, ores and shared features (springs, lichen...) are not
 * repeated.
 */
public final class DeepDecoration {
    private DeepDecoration() {}

    public static final int STEP = 384;
    public static final boolean DEBUG = Boolean.getBoolean("geoforge.selftest.deepdebug") || System.getProperty("geoforge.selftest") != null;
    public static final java.util.concurrent.ConcurrentHashMap<String, Integer> STATS = new java.util.concurrent.ConcurrentHashMap<>();

    private record Plan(BiomePicker picker, Map<Holder<Biome>, List<List<PlacedFeature>>> perBiome) {}
    private static volatile Plan plan;

    private static Plan plan(GeoChunkGenerator gen, WorldGenLevel level) {
        BiomePicker picker = gen.geoBiomes().picker();
        Plan p = plan;
        if (p != null && p.picker == picker) return p;
        synchronized (DeepDecoration.class) {
            if (plan != null && plan.picker == picker) return plan;
            Set<PlacedFeature> surface = Collections.newSetFromMap(new IdentityHashMap<>());
            List<Holder<Biome>> caves = new ArrayList<>();
            for (Holder<Biome> h : picker.holders()) {
                BiomeTable.Entry e = picker.entryFor(h);
                boolean cave = (e != null && e.role() == BiomeTable.Role.CAVE)
                        || h.is(net.minecraft.world.level.biome.Biomes.DEEP_DARK);
                if (cave) { caves.add(h); continue; }
                for (HolderSet<PlacedFeature> step : gen.getBiomeGenerationSettings(h).features())
                    for (Holder<PlacedFeature> f : step) surface.add(f.value());
            }
            var reg = level.registryAccess().registryOrThrow(Registries.PLACED_FEATURE);
            Map<Holder<Biome>, List<List<PlacedFeature>>> per = new IdentityHashMap<>();
            int total = 0;
            for (Holder<Biome> h : caves) {
                List<List<PlacedFeature>> steps = new ArrayList<>();
                for (HolderSet<PlacedFeature> step : gen.getBiomeGenerationSettings(h).features()) {
                    List<PlacedFeature> own = new ArrayList<>();
                    for (Holder<PlacedFeature> f : step) {
                        String id = String.valueOf(reg.getKey(f.value()));
                        if (surface.contains(f.value()) || OreContext.isSurfaceLavaLake(f.value(), level) || id.contains("ore") || OreContext.categoryOf(f.value()) != null || id.contains("tree") || id.contains("flower")
                                || id.contains("grass") || id.contains("plains")) continue;
                        own.add(f.value());
                    }
                    steps.add(own);
                    total += own.size();
                }
                per.put(h, steps);
            }
            if (DEBUG) per.forEach((h, l) -> Geoforge.LOG.info("  deep features of {}: {}", h.unwrapKey().map(Object::toString).orElse("?"),
                    l.stream().flatMap(List::stream).map(f -> String.valueOf(reg.getKey(f))).toList()));
            Geoforge.LOG.info("Geoforge: {} cave-only features in {} cave biomes get deep decoration passes", total, caves.size());
            plan = new Plan(picker, per);
            return plan;
        }
    }

    public static void apply(GeoChunkGenerator gen, WorldGenLevel level, ChunkAccess chunk, int datum) {
        Plan p = plan(gen, level);
        if (p.perBiome.isEmpty()) return;
        ChunkPos cp = chunk.getPos();
        var reg = level.registryAccess().registryOrThrow(Registries.PLACED_FEATURE);
        BlockPos origin = new BlockPos(cp.getMinBlockX(), level.getMinBuildHeight(), cp.getMinBlockZ());
        WorldgenRandom rnd = new WorldgenRandom(new XoroshiroRandomSource(RandomSupport.generateUniqueSeed()));
        LevelChunkSection[] secs = chunk.getSections();
        int minY = chunk.getMinBuildHeight();
        // the lava zone (see Geothermal / createBiomes) keeps one biome per column and is not decorated
        var wm = gen.model();
        int yLava = Geothermal.lavaY(wm, cp.getMinBlockX() + 8, cp.getMinBlockZ() + 8);
        // survey the slabs first: cave biomes present (with their share) and whether there is open space at all
        List<int[]> slabs = new ArrayList<>();                         // {k, d, total}
        List<Map<Holder<Biome>, int[]>> presents = new ArrayList<>();
        Map<Holder<Biome>, int[]> bestSlab = new IdentityHashMap<>();  // biome -> {slab index, count}
        for (int k = 1; ; k++) {
            int d = datum - STEP * k;
            int lo = d - 127, hi = d + 256;
            if (hi < minY + 16) break;
            if (lo + 192 < yLava) break;                     // mostly in the lava zone
            Map<Holder<Biome>, int[]> present = new IdentityHashMap<>();
            int quarts = 0;
            for (int si = Math.max(0, (lo - minY) >> 4); si <= Math.min(secs.length - 1, (hi - minY) >> 4); si++) {
                var bc = secs[si].getBiomes();
                for (int qy = 0; qy < 4; qy++) for (int qz = 0; qz < 4; qz++) for (int qx = 0; qx < 4; qx++) {
                    Holder<Biome> h = bc.get(qx, qy, qz);
                    quarts++;
                    if (p.perBiome.containsKey(h)) present.computeIfAbsent(h, kk -> new int[1])[0]++;
                }
            }
            if (present.isEmpty()) continue;
            // nearly solid slab (geothermal zone, few caves): nothing for the features to decorate - skip it
            int air = 0;
            for (int q = 0; q < 96; q++) {
                long hq = Hash.hash(level.getSeed() ^ 0xA1EL, cp.x * 97 + q, k, cp.z);
                int yy = lo + (int) ((hq >>> 33) % Math.max(1, hi - lo));
                if (yy < minY || yy >= minY + secs.length * 16) continue;
                if (chunk.getBlockState(new BlockPos(cp.getMinBlockX() + (int) (hq & 15), yy, cp.getMinBlockZ() + (int) ((hq >>> 4) & 15))).isAir()) air++;
            }
            if (air < 2) continue;
            int si = slabs.size();
            slabs.add(new int[]{k, d, quarts});
            presents.add(present);
            for (Map.Entry<Holder<Biome>, int[]> be : present.entrySet()) {
                int[] b = bestSlab.get(be.getKey());
                if (b == null || be.getValue()[0] > b[1]) bestSlab.put(be.getKey(), new int[]{si, be.getValue()[0]});
            }
        }
        for (int si = 0; si < slabs.size(); si++) {
            int k = slabs.get(si)[0], d = slabs.get(si)[1], total = slabs.get(si)[2];
            Map<Holder<Biome>, int[]> present = presents.get(si);
            int prev = Datum.set(d);
            try {
                long seed = rnd.setDecorationSeed(level.getSeed() ^ (0x9E3779B97F4A7C15L * k), origin.getX(), origin.getZ());
                int steps = 0;
                for (Holder<Biome> h : present.keySet()) steps = Math.max(steps, p.perBiome.get(h).size());
                for (int s = 0; s < steps; s++) {
                    // union of this step's features over the present biomes, in a stable order
                    TreeMap<String, PlacedFeature> fs = new TreeMap<>();
                    for (Map.Entry<Holder<Biome>, int[]> be : present.entrySet()) {
                        List<List<PlacedFeature>> l = p.perBiome.get(be.getKey());
                        // heavy whole-slab features (sculk spreading, block-replacing passes): once per chunk, in the
                        // slab where that biome is most extensive (and only if it fills a good part of it)
                        boolean heavyHere = bestSlab.get(be.getKey())[0] == si && be.getValue()[0] >= total / 5;
                        if (s < l.size()) for (PlacedFeature f : l.get(s)) {
                            String fid = String.valueOf(reg.getKey(f));
                            if (!heavyHere && (fid.contains("sculk_patch") || fid.contains("replace"))) continue;
                            // YUNG ships its replace passes twice (*_2, same settings): one is enough down here
                            if (fid.endsWith("_replace_2")) continue;
                            fs.put(fid, f);
                        }
                    }
                    int idx = 0;
                    for (Map.Entry<String, PlacedFeature> fe : fs.entrySet()) {
                        PlacedFeature f = fe.getValue();
                        rnd.setFeatureSeed(seed, idx++, s);
                        try {
                            long t0 = Perf.PROFILE_FEATURES ? System.nanoTime() : 0;
                            boolean ok;
                            String key = fe.getKey();
                            FeatureBudget.set(key.contains("sculk_patch") ? 0.25 : key.contains("brittle") ? 0.12 : key.contains("lost_caves_surface_replace") ? 0.22
                                    : key.contains("replace") ? 0.4 : key.contains("ceiling_patch") ? 0.4 : 0.6);   // far below ground a thinner cover does
                            if (FastFeatures.handle(f, level, origin, rnd, true)) ok = true;
                            else try { ok = f.placeWithBiomeCheck(level, gen, rnd, origin); } finally { FeatureBudget.set(1.0); }
                            if (Perf.PROFILE_FEATURES) Perf.feature("deep " + reg.getKey(f), System.nanoTime() - t0);
                            if (DEBUG) STATS.merge(String.valueOf(reg.getKey(f)) + (ok ? " ok" : " no"), 1, Integer::sum);
                        } catch (Exception e) {
                            Geoforge.LOG.debug("Geoforge: deep decoration feature failed: {}", e.toString());
                        }
                    }
                }
            } finally {
                Datum.restore(prev);
            }
        }
    }
}
