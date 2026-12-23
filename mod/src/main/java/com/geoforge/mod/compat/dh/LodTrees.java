package com.geoforge.mod.compat.dh;

import com.geoforge.core.math.Hash;
import net.minecraft.core.Holder;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Tree cover for LODs. Trees sit on a jittered grid (one candidate per cell, kept with the biome's density); each
 * has a species with its own trunk height and crown shape. At fine LOD detail a column gets a real trunk and a
 * crown slice; at coarse detail the column becomes canopy mass with the right coverage (no visible trunks).
 */
final class LodTrees {
    enum Shape { ROUND, CONE, FLAT, WIDE }

    /**
     * A tree type. tol: the steepest ground (rise per block) the tree still fits on - vanilla refuses a tree when the
     * ground inside its clearance box (TreeConfiguration.minimumSize) rises into it, so mega jungle trees and spruces
     * fail on slopes where oaks still grow.
     */
    record Species(BlockState log, BlockState leaves, int hMin, int hMax, double radius, Shape shape, double tol) {
        Species(BlockState log, BlockState leaves, int hMin, int hMax, double radius, Shape shape) { this(log, leaves, hMin, hMax, radius, shape, 1.0); }

        /**
         * Share of placements that succeed on ground with gradient g (blocks per block). A negative tol holds a measured
         * success rate (-tol, see TreeCalibration) in place of the clearance model.
         */
        double success(double g) {
            if (tol < 0) return -tol * com.geoforge.core.math.Noise.smoothstep(1.75, 1.2, g);
            return 1 - com.geoforge.core.math.Noise.smoothstep(0.2 * tol, 1.1 * tol, g);
        }
    }

    /** One position-dependent contribution to a biome's tree count (see TreeFeatures.CountNoise). */
    record Term(int species, double base, TreeFeatures.CountNoise noise) {}

    /**
     * Tree cover of a biome. terms (null when the count does not depend on position) give the local count at a
     * chunk: groves and glades where the biome's own features put them; total is the mean trees per chunk.
     */
    record Cover(double density, double cell, Species[] species, double[] weights, Term[] terms, double total) {
        Cover(double density, double cell, Species[] species, double[] weights) { this(density, cell, species, weights, null, 0); }

        /** Local tree count relative to the mean, at the chunk holding (x, z) (vanilla evaluates it at the chunk origin). */
        double local(int x, int z) {
            if (terms == null) return 1;
            int x0 = x & ~15, z0 = z & ~15;
            double s = 0;
            for (Term t : terms) s += t.base * (t.noise == null ? 1 : t.noise.at(x0, z0));
            return s / total;
        }

        /** Species pick with the local mix (one grove's species where the noise favours it). */
        Species pick(long h, int x, int z) {
            if (terms == null) return pickSpecies(this, h);
            int x0 = x & ~15, z0 = z & ~15;
            double tot = 0;
            for (Term t : terms) tot += t.base * (t.noise == null ? 1 : t.noise.at(x0, z0));
            if (tot <= 0) return pickSpecies(this, h);
            double u = Hash.unit(h) * tot;
            for (Term t : terms) if ((u -= t.base * (t.noise == null ? 1 : t.noise.at(x0, z0))) < 0) return species[t.species];
            return species[terms[terms.length - 1].species];
        }
    }

    static final Species OAK = new Species(Blocks.OAK_LOG.defaultBlockState(), Blocks.OAK_LEAVES.defaultBlockState(), 5, 7, 2.6, Shape.ROUND);
    static final Species BIG_OAK = new Species(Blocks.OAK_LOG.defaultBlockState(), Blocks.OAK_LEAVES.defaultBlockState(), 8, 12, 4.0, Shape.ROUND);
    static final Species BIRCH = new Species(Blocks.BIRCH_LOG.defaultBlockState(), Blocks.BIRCH_LEAVES.defaultBlockState(), 6, 8, 2.2, Shape.ROUND);
    static final Species TALL_BIRCH = new Species(Blocks.BIRCH_LOG.defaultBlockState(), Blocks.BIRCH_LEAVES.defaultBlockState(), 10, 14, 2.3, Shape.ROUND);
    static final Species SPRUCE = new Species(Blocks.SPRUCE_LOG.defaultBlockState(), Blocks.SPRUCE_LEAVES.defaultBlockState(), 7, 11, 3.0, Shape.CONE);
    static final Species GIANT_SPRUCE = new Species(Blocks.SPRUCE_LOG.defaultBlockState(), Blocks.SPRUCE_LEAVES.defaultBlockState(), 18, 28, 4.5, Shape.CONE);
    static final Species PINE = new Species(Blocks.SPRUCE_LOG.defaultBlockState(), Blocks.SPRUCE_LEAVES.defaultBlockState(), 14, 22, 2.5, Shape.ROUND);
    static final Species JUNGLE = new Species(Blocks.JUNGLE_LOG.defaultBlockState(), Blocks.JUNGLE_LEAVES.defaultBlockState(), 12, 24, 4.5, Shape.WIDE);
    static final Species SMALL_JUNGLE = new Species(Blocks.JUNGLE_LOG.defaultBlockState(), Blocks.JUNGLE_LEAVES.defaultBlockState(), 5, 8, 2.5, Shape.ROUND);
    static final Species ACACIA = new Species(Blocks.ACACIA_LOG.defaultBlockState(), Blocks.ACACIA_LEAVES.defaultBlockState(), 6, 8, 3.5, Shape.FLAT);
    static final Species DARK_OAK = new Species(Blocks.DARK_OAK_LOG.defaultBlockState(), Blocks.DARK_OAK_LEAVES.defaultBlockState(), 7, 9, 4.0, Shape.WIDE);
    static final Species CHERRY = new Species(Blocks.CHERRY_LOG.defaultBlockState(), Blocks.CHERRY_LEAVES.defaultBlockState(), 6, 8, 4.0, Shape.WIDE);
    static final Species MANGROVE = new Species(Blocks.MANGROVE_LOG.defaultBlockState(), Blocks.MANGROVE_LEAVES.defaultBlockState(), 7, 11, 3.5, Shape.ROUND);
    static final Species SWAMP_OAK = new Species(Blocks.OAK_LOG.defaultBlockState(), Blocks.OAK_LEAVES.defaultBlockState(), 5, 7, 3.5, Shape.WIDE);

    static final Cover NONE = new Cover(0, 10, new Species[0], new double[0]);

    private static Cover c(double density, double cell, Object... sw) {
        Species[] s = new Species[sw.length / 2];
        double[] w = new double[sw.length / 2];
        for (int i = 0; i < s.length; i++) { s[i] = (Species) sw[2 * i]; w[i] = ((Number) sw[2 * i + 1]).doubleValue(); }
        return new Cover(density, cell, s, w);
    }

    private final Map<Holder<Biome>, Built> cache = new ConcurrentHashMap<>();

    /** Tree cover for a biome, read from its own tree features (vanilla and modded); built-in guesses as fallback. */
    Cover cover(Holder<Biome> b) {
        // rebuilt as the calibration of this biome grows (first measurement, then each doubling)
        double area = com.geoforge.mod.world.TreeCalibration.area(b);
        Built built = cache.get(b);
        if (built != null && !(area >= TreeFeatures.MIN_CAL_AREA && area >= 2 * built.area)) return built.cover;
        Cover c;
        try { c = TreeFeatures.cover(b); } catch (RuntimeException e) { c = null; }
        c = c != null && (c != NONE || !hasGuess(b)) ? c : classify(b);
        cache.put(b, new Built(c, Math.max(area, built == null ? 0 : built.area)));
        return c;
    }

    private record Built(Cover cover, double area) {}

    /** Biomes the guesses consider wooded (used when the feature reader found nothing it understands). */
    private static boolean hasGuess(Holder<Biome> h) { return classify(h) != NONE; }

    private static BlockState state(String id, BlockState def) {
        if (id == null) return def;
        net.minecraft.resources.ResourceLocation rl = net.minecraft.resources.ResourceLocation.tryParse(id);
        if (rl == null) return def;
        net.minecraft.world.level.block.Block bl = net.minecraft.core.registries.BuiltInRegistries.BLOCK.get(rl);
        return bl == Blocks.AIR ? def : bl.defaultBlockState();
    }

    private static Cover classify(Holder<Biome> h) {
        String id = h.unwrapKey().map(k -> k.location().getPath()).orElse("");
        // vanilla first (exact), then keywords / tags for modded biomes
        switch (id) {
            case "plains": return c(0.05, 14, OAK, 1);
            case "sunflower_plains": return c(0.03, 14, OAK, 1);
            case "meadow": return c(0.03, 14, OAK, 1, BIRCH, 1);
            case "forest": return c(0.55, 7, OAK, 4, BIRCH, 1, BIG_OAK, 0.4);
            case "flower_forest": return c(0.4, 7, OAK, 2, BIRCH, 1);
            case "birch_forest": return c(0.55, 7, BIRCH, 1);
            case "old_growth_birch_forest": return c(0.55, 7, TALL_BIRCH, 1);
            case "dark_forest": return c(0.85, 8, DARK_OAK, 4, BIG_OAK, 0.4);
            case "taiga": return c(0.5, 7, SPRUCE, 3, PINE, 1);
            case "snowy_taiga": return c(0.4, 7, SPRUCE, 1);
            case "old_growth_pine_taiga": return c(0.55, 8, GIANT_SPRUCE, 1, SPRUCE, 2, PINE, 1);
            case "old_growth_spruce_taiga": return c(0.55, 8, GIANT_SPRUCE, 2, SPRUCE, 2);
            case "grove": return c(0.35, 8, SPRUCE, 1);
            case "windswept_forest": return c(0.35, 8, SPRUCE, 2, OAK, 1);
            case "windswept_hills", "windswept_gravelly_hills": return c(0.04, 12, SPRUCE, 1, OAK, 1);
            case "jungle": return c(0.85, 8, JUNGLE, 2, SMALL_JUNGLE, 3);
            case "sparse_jungle": return c(0.3, 9, SMALL_JUNGLE, 3, JUNGLE, 1);
            case "bamboo_jungle": return c(0.5, 8, SMALL_JUNGLE, 2, JUNGLE, 1);
            case "savanna", "savanna_plateau": return c(0.07, 13, ACACIA, 4, OAK, 1);
            case "windswept_savanna": return c(0.05, 13, ACACIA, 1);
            case "swamp": return c(0.3, 9, SWAMP_OAK, 1);
            case "mangrove_swamp": return c(0.65, 8, MANGROVE, 1);
            case "cherry_grove": return c(0.35, 9, CHERRY, 1);
            case "wooded_badlands": return c(0.1, 10, OAK, 1);
            case "desert", "badlands", "eroded_badlands", "ice_spikes", "snowy_plains", "beach", "snowy_beach", "stony_shore",
                 "frozen_peaks", "jagged_peaks", "stony_peaks", "snowy_slopes", "mushroom_fields", "river", "frozen_river":
                return NONE;
            default: break;
        }
        if (h.is(BiomeTags.IS_JUNGLE)) return c(0.7, 8, JUNGLE, 1, SMALL_JUNGLE, 2);
        if (h.is(BiomeTags.IS_TAIGA) || id.contains("spruce") || id.contains("pine") || id.contains("conifer")) return c(0.45, 7, SPRUCE, 3, PINE, 1);
        if (id.contains("cherry")) return c(0.35, 9, CHERRY, 1);
        if (id.contains("birch") || id.contains("aspen")) return c(0.5, 7, BIRCH, 1);
        if (id.contains("swamp") || id.contains("marsh") || id.contains("bayou") || id.contains("fen")) return c(0.3, 9, SWAMP_OAK, 1);
        if (id.contains("dark") || id.contains("rainforest")) return c(0.8, 8, DARK_OAK, 1, BIG_OAK, 1);
        if (h.is(BiomeTags.IS_SAVANNA) || id.contains("savanna") || id.contains("shrub") || id.contains("steppe")) return c(0.06, 13, ACACIA, 1, OAK, 1);
        if (h.is(BiomeTags.IS_FOREST) || id.contains("forest") || id.contains("wood") || id.contains("grove")) return c(0.5, 7, OAK, 3, BIRCH, 1, BIG_OAK, 0.5);
        if (id.contains("plain") || id.contains("field") || id.contains("meadow") || id.contains("prairie")) return c(0.04, 14, OAK, 1);
        // unknown: lightly wooded if humid
        float down = h.value().climateSettings.downfall();
        return down > 0.6f ? c(0.15, 10, OAK, 1) : NONE;
    }

    /** Result of a column query (reused per thread). */
    static final class Column {
        int trunkTop = -1;      // relative to ground: log from ground+1 .. trunkTop (inclusive), -1 = none
        int leafBottom = -1, leafTop = -1; // relative to ground, -1 = none
        Species species;
    }

    /**
     * Up to columns of 4 blocks: trunk/crown slice for the block column at (gx,gz) (ground = surface y), so a tree keeps its place from level to level.
     * Wider, or asked for with 3 (a surface without trunks): canopy mass at the right coverage.
     */
    static void query(Cover cov, long seed, int gx, int gz, int columnSize, double factor, double grad, Column out) {
        out.trunkTop = -1; out.leafBottom = -1; out.leafTop = -1; out.species = null;
        if (cov.density <= 0 || factor <= 0.01) return;
        double dens = cov.density * Math.min(1, factor);    // treeline, stand age, burns, windthrow, avalanche tracks, walls
        if (columnSize > 4 || columnSize == 3) { coarse(cov, dens, seed, gx, gz, columnSize, grad, out); return; }
        double cell = cov.cell, trunk = Math.max(0.75, columnSize * 0.3);
        int ci = (int) Math.floor(gx / cell), cj = (int) Math.floor(gz / cell);
        for (int dj = -1; dj <= 1; dj++) for (int di = -1; di <= 1; di++) for (int c2 = 0; c2 < 2; c2++) {
            int i = ci + di, j = cj + dj;
            long h = Hash.hash(seed ^ (0x7EE5L + c2 * 0x9E37L), i, j);
            // two candidates anywhere in the cell, kept with the local stand density: groves, thickets and glades
            double tx = (i + Hash.unit(Hash.mix(h ^ 1))) * cell, tz = (j + Hash.unit(Hash.mix(h ^ 2))) * cell;
            double keep = 0.5 * dens * cellLocal(cov, i, j, cell, tx, tz);
            if (Hash.unit(h) >= keep) continue;
            Species sp = cov.pick(Hash.mix(h), (int) Math.floor(tx), (int) Math.floor(tz));
            if (Hash.unit(Hash.mix(h ^ 9)) >= sp.success(grad)) continue;      // would not fit on this slope
            int height = sp.hMin + (int) (Hash.unit(Hash.mix(h ^ 3)) * (sp.hMax - sp.hMin + 1));
            double dx = gx + 0.5 - tx, dz = gz + 0.5 - tz;
            double d = Math.sqrt(dx * dx + dz * dz);
            double R = sp.radius * (0.85 + 0.3 * Hash.unit(Hash.mix(h ^ 4)));
            if (d < trunk && height > out.trunkTop) { out.trunkTop = height - (sp.shape == Shape.CONE ? 1 : 2); out.species = sp; }
            if (d >= R) continue;
            int lb, lt;
            double q = d / R;
            switch (sp.shape) {
                case CONE -> { int base = Math.max(2, height / 4); lt = height + 1 - (int) Math.round((height - base) * q); lb = base + (int) (q * 1.5); }
                case FLAT -> { lt = height + 1; lb = height - 1; }
                case WIDE -> { double hh = 2.2 * Math.sqrt(1 - q * q); lt = height + (int) Math.round(hh * 0.6); lb = height - 1 - (int) Math.round(hh); }
                default -> { double cy = height - R * 0.5, hh = R * 1.05 * Math.sqrt(1 - q * q); lt = (int) Math.round(cy + hh); lb = (int) Math.round(cy - hh); }
            }
            lb = Math.max(1, lb);
            if (lt < lb) continue;
            if (out.leafTop < 0) { out.leafBottom = lb; out.leafTop = lt; out.species = out.species == null ? sp : out.species; }
            else { out.leafBottom = Math.min(out.leafBottom, lb); out.leafTop = Math.max(out.leafTop, lt); }
            if (out.species == null) out.species = sp;
        }
        if (out.trunkTop >= 0 && out.leafBottom > 0) out.trunkTop = Math.min(out.trunkTop, Math.max(out.leafBottom, out.trunkTop));
    }

    private static void coarse(Cover cov, double dens, long seed, int gx, int gz, int columnSize, double grad, Column out) {
        // fraction of ground under crowns, from density and crown size relative to the cell
        // mean crown footprint of the biome's tree mix
        double ca = 0, cw = 0;
        for (int i = 0; i < cov.species.length; i++) { ca += cov.weights[i] * Math.PI * cov.species[i].radius * cov.species[i].radius; cw += cov.weights[i]; }
        double crown = (cw > 0 ? ca / cw : 0) / (cov.cell * cov.cell);
        int cx = gx + columnSize / 2, cz = gz + columnSize / 2;
        double ok = 0, wt = 0;
        for (int i = 0; i < cov.species.length; i++) { ok += cov.weights[i] * cov.species[i].success(grad); wt += cov.weights[i]; }
        double coverage = 1 - StrictMath.exp(-dens * crown * cov.local(cx, cz) * (wt > 0 ? ok / wt : 1));   // overlapping crowns (Poisson)
        long h = Hash.hash(seed ^ 0xC0A5L, Math.floorDiv(gx, columnSize), Math.floorDiv(gz, columnSize));
        if (Hash.unit(h) >= coverage) return;
        Species sp = cov.pick(Hash.mix(h), cx, cz);
        int height = sp.hMin + (int) (Hash.unit(Hash.mix(h ^ 3)) * (sp.hMax - sp.hMin + 1));
        out.species = sp;
        // a coarse column is many trees seen from afar: one canopy mass from the ground up (no trunk pillars)
        out.leafBottom = 1;
        out.leafTop = height + (sp.shape == Shape.CONE ? 1 : 0) - (int) (Hash.unit(Hash.mix(h ^ 5)) * 2);
    }

    // per-thread direct-mapped cache of the local count factor per tree cell (shared by all columns near that cell)
    private static final ThreadLocal<long[]> CK = ThreadLocal.withInitial(() -> { long[] a = new long[2048]; java.util.Arrays.fill(a, Long.MIN_VALUE); return a; });
    private static final ThreadLocal<double[]> CV = ThreadLocal.withInitial(() -> new double[2048]);
    private static final ThreadLocal<Cover[]> CC = ThreadLocal.withInitial(() -> new Cover[2048]);

    private static double cellLocal(Cover cov, int i, int j, double cell, double tx, double tz) {
        if (cov.terms == null) return 1;
        long key = (((long) i) << 32) ^ (j & 0xFFFFFFFFL) ^ ((long) Double.hashCode(cell) << 52);
        int slot = (int) (Hash.mix(key ^ System.identityHashCode(cov)) & 2047);
        long[] k = CK.get();
        double[] v = CV.get();
        Cover[] c = CC.get();
        if (k[slot] == key && c[slot] == cov) return v[slot];
        double f = cov.local((int) Math.floor(tx), (int) Math.floor(tz));
        k[slot] = key; v[slot] = f; c[slot] = cov;
        return f;
    }

    private static Species pickSpecies(Cover cov, long h) {
        double tot = 0;
        for (double w : cov.weights) tot += w;
        double x = Hash.unit(h) * tot;
        for (int i = 0; i < cov.species.length; i++) if ((x -= cov.weights[i]) < 0) return cov.species[i];
        return cov.species[cov.species.length - 1];
    }
}
