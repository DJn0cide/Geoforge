package com.geoforge.mod.compat.dh;

import com.geoforge.mod.mixin.CountPlacementAccessor;
import com.geoforge.mod.mixin.NoiseThresholdCountAccessor;
import com.geoforge.mod.mixin.RarityFilterAccessor;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.feature.ConfiguredFeature;
import net.minecraft.world.level.levelgen.feature.WeightedPlacedFeature;
import net.minecraft.world.level.levelgen.feature.configurations.RandomBooleanFeatureConfiguration;
import net.minecraft.world.level.levelgen.feature.configurations.RandomFeatureConfiguration;
import net.minecraft.world.level.levelgen.feature.configurations.SimpleRandomFeatureConfiguration;
import net.minecraft.world.level.levelgen.feature.configurations.TreeConfiguration;
import net.minecraft.world.level.levelgen.placement.CountPlacement;
import net.minecraft.world.level.levelgen.placement.NoiseBasedCountPlacement;
import net.minecraft.world.level.levelgen.placement.NoiseThresholdCountPlacement;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import net.minecraft.world.level.levelgen.placement.PlacementModifier;
import net.minecraft.world.level.levelgen.placement.RarityFilter;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * Tree cover of a biome read straight from its tree features (vanilla and modded), no world generation needed:
 * expected trees per chunk from the placement modifiers (count, rarity, noise-threshold count) and random
 * selectors; per tree configuration the trunk height, crown radius/depth, leaf and log blocks and crown shape.
 */
public final class TreeFeatures {
    private TreeFeatures() {}

    /**
     * A tree count that depends on where the chunk is: vanilla's biome-info noise placements (noise_threshold_count,
     * noise_based_count), which modded biomes use for groves and glades. Evaluated at the chunk origin like vanilla.
     */
    interface CountNoise { double at(int x, int z); }

    record Found(TreeConfiguration cfg, double perChunk, CountNoise noise) {}

    /** Chunks of a biome's ground decorated before its measured tree counts replace the estimate. */
    static final double MIN_CAL_AREA = 6;

    /** Mean of a count noise over a large area (normalises the local factor). */
    private static double mean(CountNoise n) {
        double s = 0;
        int k = 0;
        for (int j = 0; j < 40; j++) for (int i = 0; i < 40; i++) { s += n.at(i * 16 * 37 - 300_000, j * 16 * 41 + 200_000); k++; }
        return s / k;
    }

    static LodTrees.Cover cover(Holder<Biome> biome) {
        List<Found> trees = new ArrayList<>();
        List<net.minecraft.core.HolderSet<PlacedFeature>> steps = biome.value().getGenerationSettings().features();
        int veg = GenerationStep.Decoration.VEGETAL_DECORATION.ordinal();
        if (steps.size() > veg) for (Holder<PlacedFeature> pf : steps.get(veg)) walkPlaced(pf.value(), 1.0, null, trees, 0);
        if (trees.isEmpty()) return LodTrees.NONE;
        // merge identical configs, build species weighted by expected trees per chunk
        Map<TreeConfiguration, Double> merged = new IdentityHashMap<>();
        Map<CountNoise, Double> means = new IdentityHashMap<>();
        for (Found f : trees) {
            double avg = f.noise == null ? 1 : means.computeIfAbsent(f.noise, TreeFeatures::mean);
            merged.merge(f.cfg, f.perChunk * avg, Double::sum);
        }
        RandomSource rnd = RandomSource.create(0x6E0F0E57L);
        List<LodTrees.Species> sp = new ArrayList<>();
        List<Double> w = new ArrayList<>();
        Map<TreeConfiguration, Integer> index = new IdentityHashMap<>();
        double total = 0;
        for (var e : merged.entrySet()) {
            if (e.getValue() < 0.01) continue;
            LodTrees.Species s = species(e.getKey(), rnd);
            if (s == null || s.hMax() < 6) continue; // bushes: no canopy at LOD scale
            index.put(e.getKey(), sp.size());
            sp.add(s); w.add(e.getValue()); total += e.getValue();
        }
        if (sp.isEmpty() || total < 0.02) return LodTrees.NONE;
        // calibration: what real decoration of this biome has measured per tree type replaces the estimate (scaled
        // per type, so the spatial pattern of noise counts is kept)
        Map<TreeConfiguration, Double> scale = new IdentityHashMap<>();
        if (com.geoforge.mod.world.TreeCalibration.area(biome) >= MIN_CAL_AREA) {
            Map<String, Double> expByKey = new java.util.HashMap<>();
            for (var e : merged.entrySet()) if (index.containsKey(e.getKey()))
                expByKey.merge(com.geoforge.mod.world.TreeCalibration.key(e.getKey()), e.getValue(), Double::sum);
            Map<String, Double> measured = new java.util.HashMap<>();
            for (var e : merged.entrySet()) if (index.containsKey(e.getKey())) {
                String k = com.geoforge.mod.world.TreeCalibration.key(e.getKey());
                measured.computeIfAbsent(k, kk -> com.geoforge.mod.world.TreeCalibration.perChunk(biome, e.getKey(), MIN_CAL_AREA));
            }
            total = 0;
            for (var e : merged.entrySet()) {
                Integer si = index.get(e.getKey());
                if (si == null) continue;
                String k = com.geoforge.mod.world.TreeCalibration.key(e.getKey());
                double f = Math.min(4, measured.get(k) / Math.max(1e-6, expByKey.get(k)));
                scale.put(e.getKey(), f);
                double ok = com.geoforge.mod.world.TreeCalibration.success(biome, e.getKey());
                if (!Double.isNaN(ok)) {
                    LodTrees.Species o = sp.get(si);
                    sp.set(si, new LodTrees.Species(o.log(), o.leaves(), o.hMin(), o.hMax(), o.radius(), o.shape(), -Math.max(0.001, ok)));
                }
                w.set(si, w.get(si) * f);
                total += w.get(si);
            }
            if (total < 0.02) return LodTrees.NONE;
        }
        // position-dependent counts: per-species terms so groves of one species show where the noise puts them
        List<LodTrees.Term> terms = new ArrayList<>();
        boolean anyNoise = false;
        for (Found f : trees) {
            Integer si = index.get(f.cfg);
            if (si == null || f.perChunk <= 0) continue;
            terms.add(new LodTrees.Term(si, f.perChunk * scale.getOrDefault(f.cfg, 1.0), f.noise));
            anyNoise |= f.noise != null;
        }
        double cell = Math.max(2.5, Math.min(40, 16 / Math.sqrt(total)));
        double[] ww = new double[w.size()];
        for (int i = 0; i < ww.length; i++) ww[i] = w.get(i);
        return new LodTrees.Cover(Math.min(1, total * cell * cell / 256.0), cell, sp.toArray(new LodTrees.Species[0]), ww,
                anyNoise ? terms.toArray(new LodTrees.Term[0]) : null, total);
    }

    /** Dev: the top-level vegetation features that lead to trees, with their expected trees per chunk. */
    public static String sources(Holder<Biome> biome, net.minecraft.core.RegistryAccess ra) {
        var reg = ra.registryOrThrow(net.minecraft.core.registries.Registries.PLACED_FEATURE);
        StringBuilder sb = new StringBuilder();
        List<net.minecraft.core.HolderSet<PlacedFeature>> steps = biome.value().getGenerationSettings().features();
        int veg = GenerationStep.Decoration.VEGETAL_DECORATION.ordinal();
        if (steps.size() > veg) for (Holder<PlacedFeature> pf : steps.get(veg)) {
            List<Found> f = new ArrayList<>();
            walkPlaced(pf.value(), 1.0, null, f, 0);
            if (f.isEmpty()) continue;
            double t = 0;
            for (Found x : f) t += x.perChunk;
            sb.append(String.format(" %s=%.2f%s [%s]", reg.getKey(pf.value()), t, f.get(0).noise != null ? "(noise)" : "",
                    pf.value().placement().stream().map(m -> m.getClass().getSimpleName()).reduce((a, b) -> a + "," + b).orElse("")));
        }
        return sb.toString();
    }

    /** One-line description of a biome's LOD tree cover (dev/self-test). */
    public static String describe(Holder<Biome> b) {
        LodTrees.Cover c = cover(b);
        String id = b.unwrapKey().map(k -> k.location().toString()).orElse("?");
        if (c == LodTrees.NONE) return id + ": no trees";
        StringBuilder sb = new StringBuilder(String.format("%s: cell %.1f cover %.2f", id, c.cell(), c.density()));
        for (int i = 0; i < c.species().length; i++) {
            LodTrees.Species s = c.species()[i];
            sb.append(String.format(" | %s h%d-%d r%.1f %s w%.2f", net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(s.leaves().getBlock()).getPath(),
                    s.hMin(), s.hMax(), s.radius(), s.shape(), c.weights()[i]));
        }
        return sb.toString();
    }

    private static void walkPlaced(PlacedFeature pf, double w, CountNoise noise, List<Found> out, int depth) {
        if (depth > 6 || w <= 0) return;
        CountNoise[] nz = {noise};
        double c = expectedCount(pf.placement(), nz);
        walk(pf.feature().value(), w * c, nz[0], out, depth + 1);
    }

    private static void walk(ConfiguredFeature<?, ?> cf, double w, CountNoise noise, List<Found> out, int depth) {
        Object c = cf.config();
        if (c instanceof TreeConfiguration tc) { out.add(new Found(tc, w, noise)); return; }
        if (c instanceof RandomFeatureConfiguration rc) {
            double rest = 1;
            for (WeightedPlacedFeature wpf : rc.features) {
                double p = rest * wpf.chance;
                walkPlaced(wpf.feature.value(), w * p, noise, out, depth);
                rest *= 1 - wpf.chance;
            }
            walkPlaced(rc.defaultFeature.value(), w * rest, noise, out, depth);
        } else if (c instanceof SimpleRandomFeatureConfiguration sc) {
            int n = sc.features.size();
            for (Holder<PlacedFeature> h : sc.features) walkPlaced(h.value(), w / Math.max(1, n), noise, out, depth);
        } else if (c instanceof RandomBooleanFeatureConfiguration bc) {
            walkPlaced(bc.featureTrue.value(), w * 0.5, noise, out, depth);
            walkPlaced(bc.featureFalse.value(), w * 0.5, noise, out, depth);
        }
    }

    /** Constant expected count of a placement chain; a position-dependent noise count goes to noise[0] (multiplied in). */
    private static double expectedCount(List<PlacementModifier> mods, CountNoise[] noise) {
        double n = 1;
        RandomSource r = RandomSource.create(0x5EEDL);
        for (PlacementModifier m : mods) {
            CountNoise add = null;
            if (m instanceof CountPlacement cp) {
                var p = ((CountPlacementAccessor) cp).geoforge$count();
                double s = 0;
                for (int i = 0; i < 64; i++) s += p.sample(r);
                n *= s / 64;
            } else if (m instanceof RarityFilter rf) {
                n /= Math.max(1, ((RarityFilterAccessor) rf).geoforge$chance());
            } else if (m instanceof NoiseThresholdCountPlacement nt) {
                var a = (NoiseThresholdCountAccessor) nt;
                double lvl = a.geoforge$level();
                int below = a.geoforge$below(), above = a.geoforge$above();
                add = (x, z) -> Biome.BIOME_INFO_NOISE.getValue(x / 200.0, z / 200.0, false) < lvl ? below : above;
            } else if (m instanceof NoiseBasedCountPlacement nb) {
                var a = (com.geoforge.mod.mixin.NoiseBasedCountAccessor) nb;
                int ratio = a.geoforge$ratio();
                double f = a.geoforge$factor(), off = a.geoforge$offset();
                add = (x, z) -> Math.max(0, Math.ceil((Biome.BIOME_INFO_NOISE.getValue(x / f, z / f, false) + off) * ratio));
            }
            if (add != null) {
                CountNoise prev = noise[0], nw = add;
                noise[0] = prev == null ? nw : (x, z) -> prev.at(x, z) * nw.at(x, z);
            }
        }
        return n;
    }

    /** An empty world for growing a tree in: air above y 0, grass below. */
    private static final net.minecraft.world.level.LevelSimulatedReader EMPTY = new net.minecraft.world.level.LevelSimulatedReader() {
        @Override public boolean isStateAtPosition(BlockPos p, java.util.function.Predicate<BlockState> pr) {
            return pr.test(p.getY() < 0 ? net.minecraft.world.level.block.Blocks.GRASS_BLOCK.defaultBlockState() : net.minecraft.world.level.block.Blocks.AIR.defaultBlockState());
        }
        @Override public boolean isFluidAtPosition(BlockPos p, java.util.function.Predicate<net.minecraft.world.level.material.FluidState> pr) {
            return pr.test(net.minecraft.world.level.material.Fluids.EMPTY.defaultFluidState());
        }
        @Override public <T extends net.minecraft.world.level.block.entity.BlockEntity> java.util.Optional<T> getBlockEntity(BlockPos p,
                net.minecraft.world.level.block.entity.BlockEntityType<T> t) { return java.util.Optional.empty(); }
        @Override public BlockPos getHeightmapPos(net.minecraft.world.level.levelgen.Heightmap.Types t, BlockPos p) { return new BlockPos(p.getX(), 0, p.getZ()); }
    };

    /**
     * Grows the tree a few times in an empty world with its own trunk and foliage placers (as TreeFeature does) and
     * measures it: crown footprint (columns under leaves or logs), top height, lowest leaves. {area, top, minTop,
     * maxTop, bottom}, or null when a placer needs a real world.
     */
    static double[] measure(TreeConfiguration tc, RandomSource r) {
        double area = 0, top = 0, bottom = 0;
        int minTop = Integer.MAX_VALUE, maxTop = 0, n = 0;
        for (int it = 0; it < 12; it++) {
            java.util.Set<Long> cols = new java.util.HashSet<>();
            java.util.Set<BlockPos> leaves = new java.util.HashSet<>();
            int[] ext = {0, Integer.MAX_VALUE};     // highest block, lowest leaf
            int height = tc.trunkPlacer.getTreeHeight(r);
            int fh = tc.foliagePlacer.foliageHeight(r, height, tc);
            int fr = tc.foliagePlacer.foliageRadius(r, height - fh);
            java.util.function.BiConsumer<BlockPos, BlockState> trunk = (p, st) -> {
                if (p.getY() < 0) return;
                cols.add(((long) p.getX() << 32) ^ (p.getZ() & 0xFFFFFFFFL));
                ext[0] = Math.max(ext[0], p.getY() + 1);
            };
            net.minecraft.world.level.levelgen.feature.foliageplacers.FoliagePlacer.FoliageSetter fs =
                    new net.minecraft.world.level.levelgen.feature.foliageplacers.FoliagePlacer.FoliageSetter() {
                @Override public void set(BlockPos p, BlockState st) {
                    BlockPos q = p.immutable();
                    leaves.add(q);
                    cols.add(((long) q.getX() << 32) ^ (q.getZ() & 0xFFFFFFFFL));
                    ext[0] = Math.max(ext[0], q.getY() + 1);
                    ext[1] = Math.min(ext[1], q.getY());
                }
                @Override public boolean isSet(BlockPos p) { return leaves.contains(p); }
            };
            var atts = tc.trunkPlacer.placeTrunk(EMPTY, trunk, r, height, BlockPos.ZERO, tc);
            for (var att : atts) tc.foliagePlacer.createFoliage(EMPTY, fs, r, tc, height, att, fh, fr);
            if (cols.isEmpty()) continue;
            area += cols.size(); top += ext[0]; bottom += ext[1] == Integer.MAX_VALUE ? ext[0] : ext[1];
            minTop = Math.min(minTop, ext[0]); maxTop = Math.max(maxTop, ext[0]);
            n++;
        }
        if (n == 0) return null;
        return new double[]{area / n, top / n, minTop, maxTop, bottom / n};
    }

    private static LodTrees.Species species(TreeConfiguration tc, RandomSource r) {
        try {
            double h = 0, rad = 0, fh = 0;
            for (int i = 0; i < 24; i++) {
                int th = tc.trunkPlacer.getTreeHeight(r);
                h += th;
                rad += tc.foliagePlacer.foliageRadius(r, th);
                fh += tc.foliagePlacer.foliageHeight(r, th, tc);
            }
            h /= 24; rad = Math.max(1, rad / 24 + 0.5); fh = Math.max(1, fh / 24);
            BlockState log = tc.trunkProvider.getState(r, BlockPos.ZERO), leaf = tc.foliageProvider.getState(r, BlockPos.ZERO);
            String placer = tc.foliagePlacer.getClass().getSimpleName().toLowerCase() + " "
                    + net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(leaf.getBlock()).getPath();
            LodTrees.Shape shape;
            if (placer.contains("acacia") || placer.contains("flat")) shape = LodTrees.Shape.FLAT;
            else if (placer.contains("spruce") || placer.contains("pine") || placer.contains("fir") || placer.contains("larch") || placer.contains("cone")) shape = LodTrees.Shape.CONE;
            else if (placer.contains("darkoak") || placer.contains("dark_oak") || placer.contains("mega") || placer.contains("jungle") || placer.contains("cherry") || rad >= 3.5) shape = LodTrees.Shape.WIDE;
            else shape = LodTrees.Shape.ROUND;
            int top = (int) Math.round(h + (shape == LodTrees.Shape.CONE ? 1 : 0.5 * fh));
            int lo = Math.max(3, top - 1), hi = top + 2;
            // the grown tree, when its placers can run without a world: true footprint (branching crowns, narrow
            // cones) and height
            double[] g = null;
            try { g = measure(tc, RandomSource.create(0x6E0F0E58L)); } catch (RuntimeException | LinkageError ignored) {}
            if (g != null && g[0] >= 1) {
                rad = Math.max(0.8, Math.sqrt(g[0] / Math.PI));
                lo = Math.max(2, (int) g[2]);
                hi = Math.max(lo, (int) g[3]);
                if (rad >= 3.5 && shape == LodTrees.Shape.ROUND) shape = LodTrees.Shape.WIDE;
            }
            // clearance box: the tree fails where the ground within radius r(i) rises i blocks or more
            double tol = 9;
            int hh = Math.max(lo, 6);
            for (int i = 1; i <= 6; i++) {
                int rr = tc.minimumSize.getSizeAtHeight(hh, i);
                if (rr > 0) tol = Math.min(tol, i / (double) rr);
            }
            return new LodTrees.Species(log, leaf, lo, hi, rad, shape, tol);
        } catch (RuntimeException e) {
            return null; // exotic modded placer that needs a world: fall back to the built-in guesses
        }
    }
}
