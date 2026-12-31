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
    static final class Cover {
        private final double density, cell, total;
        private final Species[] species;
        private final double[] weights;
        private final Term[] terms;
        /** Sum of the weights; crowns per block of ground when every place had its tree. */
        private final double weight, crown;

        Cover(double density, double cell, Species[] species, double[] weights, Term[] terms, double total) {
            this.density = density; this.cell = cell; this.species = species; this.weights = weights; this.terms = terms; this.total = total;
            double ca = 0, cw = 0;
            for (int i = 0; i < species.length; i++) { ca += weights[i] * Math.PI * species[i].radius * species[i].radius; cw += weights[i]; }
            weight = cw;
            crown = (cw > 0 ? ca / cw : 0) / (cell * cell);
        }
        Cover(double density, double cell, Species[] species, double[] weights) { this(density, cell, species, weights, null, 0); }

        double density() { return density; }
        double cell() { return cell; }
        Species[] species() { return species; }
        double[] weights() { return weights; }

        /** The terms at the chunk holding (x, z) (vanilla evaluates it at the chunk origin) into {@code out.terms}; their sum. */
        private double at(int x, int z, Column out) {
            int x0 = x & ~15, z0 = z & ~15;
            if (out.terms.length < terms.length) out.terms = new double[terms.length];
            double s = 0, v = 1;
            TreeFeatures.CountNoise last = null;
            for (int i = 0; i < terms.length; i++) {
                Term t = terms[i];
                if (t.noise != null && t.noise != last) { last = t.noise; v = last.at(x0, z0); }       // the trees of one feature share its noise
                s += out.terms[i] = t.base * (t.noise == null ? 1 : v);
            }
            return s;
        }

        /** Species pick with the local mix (one grove's species where the noise favours it): {@code sum} and {@code out.terms} from {@link #at}. */
        private Species pick(long h, double sum, Column out) {
            if (terms == null || sum <= 0) return pickSpecies(this, h);
            double u = Hash.unit(h) * sum;
            for (int i = 0; i < terms.length; i++) if ((u -= out.terms[i]) < 0) return species[terms[i].species];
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
        var used = com.geoforge.mod.world.TreeCalibration.used(b);
        Built built = cache.get(b);
        if (built != null && built.used == used) return built.cover;
        Cover c;
        try { c = TreeFeatures.cover(b, used); } catch (RuntimeException e) { c = null; }
        c = c != null && (c != NONE || !hasGuess(b)) ? c : classify(b);
        cache.put(b, new Built(c, used));
        return c;
    }

    /** used: the counts it was made with; new ones, a new cover. */
    private record Built(Cover cover, com.geoforge.mod.world.TreeCalibration.Used used) {}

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

        // ---- kept from query to query
        private double[] terms = new double[8];
        /** Trees by cell (two places each, null: none ever stands there), and those around the last column asked for. */
        private final Cover[] cellOf = new Cover[CELLS];
        private final long[] cellAt = new long[CELLS];
        private final Tree[] cells = new Tree[2 * CELLS], near = new Tree[18];
        private Cover nearOf;
        private int nearI, nearJ, nears;
        private long seed;
    }
    private static final int CELLS = 1024;

    /** One place for a tree: it stands if {@code chance} is below what the stand's density leaves, and the slope is no steeper than it bears. */
    private record Tree(double x, double z, double chance, double local, double slope, Species species, int height, double radius, double far) {}

    private static Tree tree(Cover cov, long h, double tx, double tz, double local, Column out) {
        double u = Hash.unit(h);
        if (u >= 0.5 * cov.density * local) return null;
        double sum = cov.terms == null ? 0 : cov.at((int) Math.floor(tx), (int) Math.floor(tz), out);
        Species sp = cov.pick(Hash.mix(h), sum, out);
        double r = sp.radius * (0.85 + 0.3 * Hash.unit(Hash.mix(h ^ 4))), reach = Math.max(r, 0.3 * 4) + 1e-6;
        return new Tree(tx, tz, u, local, Hash.unit(Hash.mix(h ^ 9)), sp, sp.hMin + (int) (Hash.unit(Hash.mix(h ^ 3)) * (sp.hMax - sp.hMin + 1)), r, reach * reach);
    }

    /** Fills {@code out.near} with the trees of the 3 x 3 cells around (ci, cj), in the order they are looked at. */
    private static void around(Cover cov, long seed, int ci, int cj, Column out) {
        if (out.seed != seed) { java.util.Arrays.fill(out.cellOf, null); out.seed = seed; }
        out.nearOf = cov; out.nearI = ci; out.nearJ = cj;
        int n = 0;
        double cell = cov.cell;
        for (int j = cj - 1; j <= cj + 1; j++) for (int i = ci - 1; i <= ci + 1; i++) {
            long key = (long) i << 32 | j & 0xFFFFFFFFL;
            int slot = (int) Hash.mix(key) & CELLS - 1;
            if (out.cellOf[slot] != cov || out.cellAt[slot] != key) {
                out.cellOf[slot] = cov; out.cellAt[slot] = key;
                // two candidates anywhere in the cell, kept with the local stand density: groves, thickets and glades
                double local = 1;
                for (int c = 0; c < 2; c++) {
                    long h = Hash.hash(seed ^ (0x7EE5L + c * 0x9E37L), i, j);
                    double tx = (i + Hash.unit(Hash.mix(h ^ 1))) * cell, tz = (j + Hash.unit(Hash.mix(h ^ 2))) * cell;
                    if (c == 0 && cov.terms != null) local = cov.at((int) Math.floor(tx), (int) Math.floor(tz), out) / cov.total;
                    out.cells[2 * slot + c] = tree(cov, h, tx, tz, local, out);
                }
            }
            for (int c = 0; c < 2; c++) if (out.cells[2 * slot + c] != null) out.near[n++] = out.cells[2 * slot + c];
        }
        out.nears = n;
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
        if (out.nearOf != cov || out.nearI != ci || out.nearJ != cj || out.seed != seed) around(cov, seed, ci, cj, out);
        for (int n = 0; n < out.nears; n++) {
            Tree t = out.near[n];
            double dx = gx + 0.5 - t.x, dz = gz + 0.5 - t.z, dd = dx * dx + dz * dz;
            if (dd > t.far || t.chance >= 0.5 * dens * t.local) continue;
            Species sp = t.species;
            if (t.slope >= sp.success(grad)) continue;      // would not fit on this slope
            int height = t.height;
            double d = Math.sqrt(dd), R = t.radius;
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
        long h = Hash.hash(seed ^ 0xC0A5L, Math.floorDiv(gx, columnSize), Math.floorDiv(gz, columnSize));
        double u = Hash.unit(h), sum = 0, local = 1, ok = 0;
        for (int i = 0; i < cov.species.length; i++) ok += cov.weights[i] * cov.species[i].success(grad);
        if (cov.terms != null) local = (sum = cov.at(gx + columnSize / 2, gz + columnSize / 2, out)) / cov.total;
        // fraction of ground under crowns, overlapping (Poisson): 1 - e^-a. It lies between a / (1 + a) and a, which settles most columns
        double a = dens * cov.crown * local * (cov.weight > 0 ? ok / cov.weight : 1);
        if (u >= a + 1e-9 || u >= a / (1 + a) - 1e-9 && u >= 1 - StrictMath.exp(-a)) return;
        Species sp = cov.pick(Hash.mix(h), sum, out);
        int height = sp.hMin + (int) (Hash.unit(Hash.mix(h ^ 3)) * (sp.hMax - sp.hMin + 1));
        out.species = sp;
        // a coarse column is many trees seen from afar: one canopy mass from the ground up (no trunk pillars)
        out.leafBottom = 1;
        out.leafTop = height + (sp.shape == Shape.CONE ? 1 : 0) - (int) (Hash.unit(Hash.mix(h ^ 5)) * 2);
    }

    /** How much of the ground around a place lies under crowns (0 to 1), and one of its trees in {@code out.species}: for looks from so far that a place is many trees. */
    static double share(Cover cov, long seed, int gx, int gz, double factor, double grad, Column out) {
        out.species = null;
        if (cov.density <= 0 || factor <= 0.01 || cov.species.length == 0) return 0;
        double sum = 0, local = 1, ok = 0;
        for (int i = 0; i < cov.species.length; i++) ok += cov.weights[i] * cov.species[i].success(grad);
        if (cov.terms != null) local = (sum = cov.at(gx, gz, out)) / cov.total;
        out.species = cov.pick(Hash.hash(seed ^ 0xC0A5L, gx, gz), sum, out);
        return 1 - Math.exp(-cov.density * Math.min(1, factor) * cov.crown * local * (cov.weight > 0 ? ok / cov.weight : 1));
    }

    private static Species pickSpecies(Cover cov, long h) {
        double x = Hash.unit(h) * cov.weight;
        for (int i = 0; i < cov.species.length; i++) if ((x -= cov.weights[i]) < 0) return cov.species[i];
        return cov.species[cov.species.length - 1];
    }
}
