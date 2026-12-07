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

    record Found(TreeConfiguration cfg, double perChunk) {}

    static LodTrees.Cover cover(Holder<Biome> biome) {
        List<Found> trees = new ArrayList<>();
        List<net.minecraft.core.HolderSet<PlacedFeature>> steps = biome.value().getGenerationSettings().features();
        int veg = GenerationStep.Decoration.VEGETAL_DECORATION.ordinal();
        if (steps.size() > veg) for (Holder<PlacedFeature> pf : steps.get(veg)) walkPlaced(pf.value(), 1.0, trees, 0);
        if (trees.isEmpty()) return LodTrees.NONE;
        // merge identical configs, build species weighted by expected trees per chunk
        Map<TreeConfiguration, Double> merged = new IdentityHashMap<>();
        for (Found f : trees) merged.merge(f.cfg, f.perChunk, Double::sum);
        RandomSource rnd = RandomSource.create(0x6E0F0E57L);
        List<LodTrees.Species> sp = new ArrayList<>();
        List<Double> w = new ArrayList<>();
        double total = 0, crownArea = 0;
        for (var e : merged.entrySet()) {
            if (e.getValue() < 0.01) continue;
            LodTrees.Species s = species(e.getKey(), rnd);
            if (s == null || s.hMax() < 6) continue; // bushes: no canopy at LOD scale
            sp.add(s); w.add(e.getValue()); total += e.getValue();
            crownArea += e.getValue() * Math.PI * s.radius() * s.radius();
        }
        if (sp.isEmpty() || total < 0.02) return LodTrees.NONE;
        double cell = Math.max(2.5, Math.min(40, 16 / Math.sqrt(total)));
        double[] ww = new double[w.size()];
        for (int i = 0; i < ww.length; i++) ww[i] = w.get(i);
        return new LodTrees.Cover(Math.min(1, total * cell * cell / 256.0), cell, sp.toArray(new LodTrees.Species[0]), ww);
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

    private static void walkPlaced(PlacedFeature pf, double w, List<Found> out, int depth) {
        if (depth > 6 || w <= 0) return;
        walk(pf.feature().value(), w * expectedCount(pf.placement()), out, depth + 1);
    }

    private static void walk(ConfiguredFeature<?, ?> cf, double w, List<Found> out, int depth) {
        Object c = cf.config();
        if (c instanceof TreeConfiguration tc) { out.add(new Found(tc, w)); return; }
        if (c instanceof RandomFeatureConfiguration rc) {
            double rest = 1;
            for (WeightedPlacedFeature wpf : rc.features) {
                double p = rest * wpf.chance;
                walkPlaced(wpf.feature.value(), w * p, out, depth);
                rest *= 1 - wpf.chance;
            }
            walkPlaced(rc.defaultFeature.value(), w * rest, out, depth);
        } else if (c instanceof SimpleRandomFeatureConfiguration sc) {
            int n = sc.features.size();
            for (Holder<PlacedFeature> h : sc.features) walkPlaced(h.value(), w / Math.max(1, n), out, depth);
        } else if (c instanceof RandomBooleanFeatureConfiguration bc) {
            walkPlaced(bc.featureTrue.value(), w * 0.5, out, depth);
            walkPlaced(bc.featureFalse.value(), w * 0.5, out, depth);
        }
    }

    private static double expectedCount(List<PlacementModifier> mods) {
        double n = 1;
        RandomSource r = RandomSource.create(0x5EEDL);
        for (PlacementModifier m : mods) {
            if (m instanceof CountPlacement cp) {
                var p = ((CountPlacementAccessor) cp).geoforge$count();
                double s = 0;
                for (int i = 0; i < 64; i++) s += p.sample(r);
                n *= s / 64;
            } else if (m instanceof RarityFilter rf) {
                n /= Math.max(1, ((RarityFilterAccessor) rf).geoforge$chance());
            } else if (m instanceof NoiseThresholdCountPlacement nt) {
                var a = (NoiseThresholdCountAccessor) nt;
                n *= (a.geoforge$below() + a.geoforge$above()) / 2.0;
            }
        }
        return n;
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
            return new LodTrees.Species(log, leaf, lo, hi, rad, shape);
        } catch (RuntimeException e) {
            return null; // exotic modded placer that needs a world: fall back to the built-in guesses
        }
    }
}
