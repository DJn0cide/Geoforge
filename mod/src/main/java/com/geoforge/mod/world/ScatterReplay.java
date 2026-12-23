package com.geoforge.mod.world;

import com.geoforge.mod.mixin.CountPlacementAccessor;
import com.geoforge.mod.mixin.HeightmapPlacementAccessor;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderSet;
import net.minecraft.core.Vec3i;
import net.minecraft.util.RandomSource;
import net.minecraft.util.valueproviders.IntProvider;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.levelgen.Xoroshiro128PlusPlus;
import net.minecraft.world.level.levelgen.XoroshiroRandomSource;
import net.minecraft.world.level.levelgen.blockpredicates.AllOfPredicate;
import net.minecraft.world.level.levelgen.blockpredicates.AnyOfPredicate;
import net.minecraft.world.level.levelgen.blockpredicates.BlockPredicate;
import net.minecraft.world.level.levelgen.blockpredicates.MatchingBlocksPredicate;
import net.minecraft.world.level.levelgen.blockpredicates.NotPredicate;
import net.minecraft.world.level.levelgen.feature.RandomPatchFeature;
import net.minecraft.world.level.levelgen.feature.RandomSelectorFeature;
import net.minecraft.world.level.levelgen.feature.SimpleBlockFeature;
import net.minecraft.world.level.levelgen.feature.configurations.RandomFeatureConfiguration;
import net.minecraft.world.level.levelgen.feature.configurations.RandomPatchConfiguration;
import net.minecraft.world.level.levelgen.feature.configurations.SimpleBlockConfiguration;
import net.minecraft.world.level.levelgen.feature.stateproviders.SimpleStateProvider;
import net.minecraft.world.level.levelgen.placement.*;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * "Throw tens of thousands of darts, place a block where a test over the blocks around holds" (Nature's Spirit cliffs: 256 x 256 tries a
 * chunk, Meadow's limestone boulders: 128 x 256). The replay throws the same darts (same random sequence, same order) at a map of the
 * positions where the test holds now and where the block would change; the map is kept up to date around every placed block, and when it is
 * empty the rest of the darts cannot change anything. The blocks are the ones the original places.
 * The window is kept as bits, one row of them per column of blocks and class of block: the test then answers for 64 heights at a time.
 */
final class ScatterReplay {
    /** Compiled test: matching_blocks = bit test at an offset; negative kinds are combinations. */
    private static final class Node { int kind, dx, dy, dz, bit; Node[] sub; }
    private static final int MATCH = 0, ALL = 1, ANY = 2, NOT = 3;

    private final int outer, inner;
    private final Heightmap.Types map;
    private final boolean patch;                    // random_patch: difference of two draws; else uniform offsets
    private final int xzMin, xzN, yMin, yN;         // offset = min + nextInt(n)  (patch: nextInt(n) - nextInt(n))
    private final int rXZ, yLo, yHi;                // reach of a dart around its origin
    private final Node test;
    private final BlockState place;
    private final List<HolderSet<Block>> sets = new ArrayList<>();
    private int nXZ, nLo, nHi;                      // reach of the test around a position
    private final Set<Long> looks = new LinkedHashSet<>(List.of(0L));   // the columns it looks at, as offsets (dx << 32 | dz)
    private final int[] lookX, lookZ;
    private final Map<Block, Integer> masks = new ConcurrentHashMap<>();
    private final PlacedFeature feature;

    private static final class No extends RuntimeException { No() { super(null, null, false, false); } }

    /** The replay of a feature, or null if it is not of this kind. */
    static ScatterReplay of(PlacedFeature pf) {
        try { return new ScatterReplay(pf); } catch (No e) { return null; }
    }

    private ScatterReplay(PlacedFeature pf) {
        feature = pf;
        List<PlacementModifier> p = pf.placement();
        int i = 0;
        if (p.size() < 4 || !(p.get(i++) instanceof CountPlacement c) || !(p.get(i++) instanceof InSquarePlacement) || !(p.get(i++) instanceof HeightmapPlacement h)) throw new No();
        if (p.get(i) instanceof RandomOffsetPlacement ro && ro.xzSpread.getMinValue() == 0 && ro.xzSpread.getMaxValue() == 0
                && ro.ySpread.getMinValue() == 0 && ro.ySpread.getMaxValue() == 0 && p.size() == 5) i++;
        if (i != p.size() - 1 || !(p.get(i) instanceof BiomeFilter)) throw new No();
        outer = constant(c);
        map = ((HeightmapPlacementAccessor) h).geoforge$heightmap();
        var cf = pf.feature().value();
        PlacedFeature leaf;
        BlockPredicate pred;
        if (cf.feature() instanceof RandomPatchFeature && cf.config() instanceof RandomPatchConfiguration rc) {
            patch = true;
            inner = rc.tries(); xzN = rc.xzSpread() + 1; yN = rc.ySpread() + 1; xzMin = yMin = 0;
            rXZ = rc.xzSpread(); yLo = -rc.ySpread(); yHi = rc.ySpread();
            leaf = rc.feature().value();
            if (leaf.placement().size() != 1 || !(leaf.placement().get(0) instanceof BlockPredicateFilter f)) throw new No();
            pred = f.predicate;
        } else if (cf.feature() instanceof RandomSelectorFeature && cf.config() instanceof RandomFeatureConfiguration rf && rf.features.isEmpty()) {
            patch = false;
            leaf = rf.defaultFeature.value();
            List<PlacementModifier> q = leaf.placement();
            if (q.size() != 3 || !(q.get(0) instanceof CountPlacement c2) || !(q.get(1) instanceof RandomOffsetPlacement o) || !(q.get(2) instanceof BlockPredicateFilter f)) throw new No();
            inner = constant(c2);
            xzMin = uniform(o.xzSpread); xzN = o.xzSpread.getMaxValue() - xzMin + 1;
            yMin = uniform(o.ySpread); yN = o.ySpread.getMaxValue() - yMin + 1;
            rXZ = Math.max(Math.abs(xzMin), Math.abs(xzMin + xzN - 1)); yLo = yMin; yHi = yMin + yN - 1;
            pred = f.predicate;
        } else throw new No();
        if (rXZ > 8 || !(leaf.feature().value().feature() instanceof SimpleBlockFeature) || !(leaf.feature().value().config() instanceof SimpleBlockConfiguration sb)
                || !(sb.toPlace() instanceof SimpleStateProvider sp)) throw new No();
        place = sp.getState(null, BlockPos.ZERO);
        if (place.getBlock() instanceof DoublePlantBlock || !place.isSolid() || outer * (long) inner < 2000) throw new No();
        test = compile(pred);
        if (sets.size() > 30 || nXZ > 3 || nHi - nLo > 62) throw new No();
        lookX = looks.stream().mapToInt(l -> (int) (l >> 32)).toArray();
        lookZ = looks.stream().mapToInt(Long::intValue).toArray();
    }

    private static int constant(CountPlacement c) {
        IntProvider ip = ((CountPlacementAccessor) c).geoforge$count();
        if (ip.getMinValue() != ip.getMaxValue()) throw new No();
        return ip.getMinValue();
    }

    private static int uniform(IntProvider p) {
        if (!(p instanceof net.minecraft.util.valueproviders.UniformInt)) throw new No();
        return p.getMinValue();
    }

    private Node compile(BlockPredicate p) {
        Node n = new Node();
        if (p instanceof MatchingBlocksPredicate m) {
            Vec3i o = m.offset;
            n.kind = MATCH; n.dx = o.getX(); n.dy = o.getY(); n.dz = o.getZ();
            looks.add((long) n.dx << 32 | n.dz & 0xFFFFFFFFL);
            nXZ = Math.max(nXZ, Math.max(Math.abs(n.dx), Math.abs(n.dz)));
            nLo = Math.min(nLo, n.dy); nHi = Math.max(nHi, n.dy);
            n.bit = -1;
            for (int i = 0; i < sets.size(); i++) if (sets.get(i).equals(m.blocks)) n.bit = i;
            if (n.bit < 0) { n.bit = sets.size(); sets.add(m.blocks); }
        } else if (p instanceof AllOfPredicate || p instanceof AnyOfPredicate) {
            n.kind = p instanceof AllOfPredicate ? ALL : ANY;
            n.sub = ((net.minecraft.world.level.levelgen.blockpredicates.CombiningPredicate) p).predicates.stream().map(this::compile).toArray(Node[]::new);
        } else if (p instanceof NotPredicate q) {
            n.kind = NOT; n.sub = new Node[]{compile(q.predicate)};
        } else throw new No();
        return n;
    }

    @SuppressWarnings("deprecation")
    private int mask(BlockState s) {
        Integer m = masks.get(s.getBlock());
        if (m != null) return m;
        int v = 0;
        for (int i = 0; i < sets.size(); i++) if (sets.get(i).contains(s.getBlock().builtInRegistryHolder())) v |= 1 << i;
        if (s.getBlock() == place.getBlock()) v |= PLACED;
        masks.put(s.getBlock(), v);
        return v;
    }

    private static final int PLACED = 1 << 31;

    /** Reused per thread: the window of block classes around the chunk, and the open positions. */
    private static final class Win {
        long[] bit = new long[0], open = new long[0];       // [class][column][height / 64], the last class = the block to place itself; [column][height / 64]
        final int[] top = new int[256], lo = new int[38 * 38], hi = new int[38 * 38], rowLo = new int[32 * 16], rowHi = new int[32 * 16], palette = new int[256];
        final byte[] biome = new byte[256];
        ChunkAccess[] near = new ChunkAccess[9];
        boolean read;
        int side, x0, z0, y0, h, words, cx, cz, minY, placed;
    }
    private static final ThreadLocal<Win> WIN = ThreadLocal.withInitial(Win::new);

    /** Reads the blocks of the window into its bits. */
    private void read(Win w) {
        int classes = sets.size() + 1, cols = w.side * w.side;
        Arrays.fill(w.bit, 0, classes * cols * w.words, 0L);
        for (int z = w.z0; z < w.z0 + w.side; z = (z | 15) + 1) for (int x = w.x0; x < w.x0 + w.side; x = (x | 15) + 1) {
            LevelChunkSection[] secs = w.near[((z >> 4) - w.cz + 1) * 3 + (x >> 4) - w.cx + 1].getSections();
            int x1 = Math.min(x | 15, w.x0 + w.side - 1), z1 = Math.min(z | 15, w.z0 + w.side - 1);
            for (int y = w.y0; y < w.y0 + w.h; y = (y - w.minY | 15) + w.minY + 1) {
                LevelChunkSection sec = secs[y - w.minY >> 4];
                int ly0 = y - w.minY & 15, ly1 = Math.min(15, w.y0 + w.h - 1 - y + ly0), at = y - ly0 - w.y0;
                var data = sec.getStates().data;
                var ids = data.storage();
                int bits = ids.getBits();
                if (bits == 0) {                                          // one block throughout
                    int c = mask(data.palette().valueFor(0));
                    if (c != 0) for (int zz = z; zz <= z1; zz++) for (int xx = x; xx <= x1; xx++) for (int yy = ly0; yy <= ly1; yy++) put(w, (zz - w.z0) * w.side + xx - w.x0, at + yy, c);
                    continue;
                }
                int[] palette = w.palette;
                Arrays.fill(palette, UNKNOWN);
                for (int yy = ly0; yy <= ly1; yy++) for (int zz = z; zz <= z1; zz++) for (int xx = x; xx <= x1; xx++) {
                    int c;
                    if (bits > 8) c = mask(sec.getBlockState(xx & 15, yy, zz & 15));
                    else {
                        int id = ids.get(yy << 8 | (zz & 15) << 4 | xx & 15);
                        c = palette[id];
                        if (c == UNKNOWN) palette[id] = c = mask(data.palette().valueFor(id));
                    }
                    if (c != 0) put(w, (zz - w.z0) * w.side + xx - w.x0, at + yy, c);
                }
            }
        }
    }

    private static final int UNKNOWN = 1 << 30;

    /** Adds the classes c to the block at height y (from the window's floor) of column q. */
    private void put(Win w, int q, int y, int c) {
        int cols = w.side * w.side, i = q * w.words + (y >> 6);
        long b = 1L << y;
        if (c < 0) { w.bit[sets.size() * cols * w.words + i] |= b; c &= ~PLACED; }
        for (; c != 0; c &= c - 1) w.bit[Integer.numberOfTrailingZeros(c) * cols * w.words + i] |= b;
    }

    /** 64 bits of a row, from height y on. */
    private static long bits(long[] a, int row, int y) {
        int i = row + (y >> 6), s = y & 63;
        return s == 0 ? a[i] : a[i] >>> s | a[i + 1] << 64 - s;
    }

    /** The test for the 64 heights from y on of column q, one bit each. */
    private long holds(Node n, Win w, int q, int y) {
        switch (n.kind) {
            case MATCH: return bits(w.bit, (n.bit * w.side * w.side + q + n.dz * w.side + n.dx) * w.words, y + n.dy);
            case ALL: { long m = -1L; for (Node s : n.sub) if ((m &= holds(s, w, q, y)) == 0) return 0; return m; }
            case ANY: { long m = 0; for (Node s : n.sub) if ((m |= holds(s, w, q, y)) == -1L) return m; return m; }
            default: return ~holds(n.sub[0], w, q, y);
        }
    }

    /** Where the block would be placed and change something, for the n (up to 64) heights from y on of column q. */
    private long open(Win w, int q, int y, int n) {
        long m = ~bits(w.bit, (sets.size() * w.side * w.side + q) * w.words, y) & (n >= 64 ? -1L : (1L << n) - 1);
        return m == 0 ? 0 : m & holds(test, w, q, y);
    }

    /** Runs the feature for the chunk at origin; false = not possible here, run the original. */
    boolean run(WorldGenLevel level, BlockPos origin, RandomSource random, net.minecraft.world.level.chunk.ChunkGenerator gen) {
        if (!(random instanceof WorldgenRandom wr) || !(wr.randomSource instanceof XoroshiroRandomSource xo)) return false;
        double prev = FeatureBudget.enter(feature, level), budget = FeatureBudget.current();
        FeatureBudget.set(prev);
        Win w = WIN.get();
        w.placed = 0; w.h = 0; w.read = false;
        int bx = origin.getX(), bz = origin.getZ(), m = rXZ + nXZ;
        w.cx = bx >> 4; w.cz = bz >> 4; w.minY = level.getMinBuildHeight();
        ChunkAccess c = level.getChunk(w.cx, w.cz);
        int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
        for (int k = 0; k < 256; k++) { int t = w.top[k] = c.getHeight(map, k & 15, k >> 4) + 1; lo = Math.min(lo, t); hi = Math.max(hi, t); }
        int y0 = lo + yLo + nLo, y1 = hi + yHi + nHi;
        if (y0 < w.minY || y1 >= level.getMaxBuildHeight()) return false;
        w.side = 16 + 2 * m; w.x0 = bx - m; w.z0 = bz - m; w.y0 = y0; w.h = y1 - y0 + 1;
        int cells = w.side * w.side * w.h, cols = w.side * w.side;
        w.words = (w.h >> 6) + 3;                                       // reading 64 heights at a time runs over the top
        if (cells > 1 << 20) return false;                             // a 1000 block wall
        if (w.bit.length < (sets.size() + 1) * cols * w.words) w.bit = new long[(sets.size() + 1) * cols * w.words];
        if (w.open.length < cols * w.words) w.open = new long[cols * w.words];
        Arrays.fill(w.open, 0, cols * w.words, 0L);
        for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) w.near[(dz + 1) * 3 + dx + 1] = level.getChunk(w.cx + dx, w.cz + dz);
        // the biome filter, per column
        boolean any = false;
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        for (int k = 0; k < 256; k++) {
            boolean ok = gen.getBiomeGenerationSettings(level.getBiome(p.set(bx + (k & 15), w.top[k], bz + (k >> 4)))).hasFeature(feature);
            w.biome[k] = (byte) (ok ? 1 : 0);
            any |= ok;
        }
        if (!any) return true;
        read(w);
        w.read = true;
        // where darts can land: per column the heights reached from the columns around it
        // (lowest and highest along x first, then along z: the same as over the whole square)
        int left = 0, wide = 16 + 2 * rXZ;
        for (int zz = 0; zz < 16; zz++) for (int x = 0; x < wide; x++) {
            int a = Integer.MAX_VALUE, b = Integer.MIN_VALUE;
            for (int xx = Math.max(0, x - 2 * rXZ); xx <= Math.min(15, x); xx++) {
                int k = zz * 16 + xx;
                if (w.biome[k] == 0) continue;
                a = Math.min(a, w.top[k] + yLo); b = Math.max(b, w.top[k] + yHi);
            }
            w.rowLo[zz * wide + x] = a; w.rowHi[zz * wide + x] = b;
        }
        for (int z = bz - rXZ; z < bz + 16 + rXZ; z++) for (int x = bx - rXZ; x < bx + 16 + rXZ; x++) {
            int a = Integer.MAX_VALUE, b = Integer.MIN_VALUE;
            for (int zz = Math.max(bz, z - rXZ); zz <= Math.min(bz + 15, z + rXZ); zz++) {
                int k = (zz - bz) * wide + x - bx + rXZ;
                a = Math.min(a, w.rowLo[k]); b = Math.max(b, w.rowHi[k]);
            }
            int q = (z - w.z0) * w.side + (x - w.x0);
            w.lo[q] = a; w.hi[q] = b;
            for (int y = a; y <= b; y += 64) {
                long o = open(w, q, y - y0, b - y + 1);
                if (o == 0) continue;
                left += Long.bitCount(o);
                int i = q * w.words + (y - y0 >> 6), sh = y - y0 & 63;
                w.open[i] |= o << sh;
                if (sh != 0) w.open[i + 1] |= o >>> 64 - sh;
            }
        }
        if (left == 0) return true;
        Xoroshiro128PlusPlus g = xo.randomNumberGenerator;
        long s0 = g.seedLo, s1 = g.seedHi;
        final int xzN = this.xzN, yN = this.yN, draws = patch ? 6 : 3, yDraws = patch ? 0b001100 : 0b010;
        final long xzM = Long.divideUnsigned(-1L, xzN) + 1, yM = Long.divideUnsigned(-1L, yN) + 1;       // 2^64 / n rounded up: bits / n is the high half of bits * this, exactly
        int d0 = 0, d1 = 0, d2 = 0, d3 = 0, d4 = 0, d5 = 0;
        int outer = this.outer;
        long r;
        if (budget < 1) {                                               // CountPlacementMixin: floor(count * budget + nextFloat())
            r = Long.rotateLeft(s0 + s1, 17) + s0; s1 ^= s0; s0 = Long.rotateLeft(s0, 49) ^ s1 ^ (s1 << 21); s1 = Long.rotateLeft(s1, 28);
            outer = (int) Math.floor(outer * budget + (int) (r >>> 40) * 5.9604645E-8F);
        }
        for (int o = 0; o < outer; o++) {
            // in_square: two draws of 16
            r = Long.rotateLeft(s0 + s1, 17) + s0; s1 ^= s0; s0 = Long.rotateLeft(s0, 49) ^ s1 ^ (s1 << 21); s1 = Long.rotateLeft(s1, 28);
            int ox = (int) (r >>> 60);
            r = Long.rotateLeft(s0 + s1, 17) + s0; s1 ^= s0; s0 = Long.rotateLeft(s0, 49) ^ s1 ^ (s1 << 21); s1 = Long.rotateLeft(s1, 28);
            int oz = (int) (r >>> 60), k = oz * 16 + ox;
            if (w.biome[k] == 0) continue;
            int px = bx + ox, pz = bz + oz, py = w.top[k];
            int inner = this.inner;
            if (budget < 1 && !patch) {
                r = Long.rotateLeft(s0 + s1, 17) + s0; s1 ^= s0; s0 = Long.rotateLeft(s0, 49) ^ s1 ^ (s1 << 21); s1 = Long.rotateLeft(s1, 28);
                inner = (int) Math.floor(inner * budget + (int) (r >>> 40) * 5.9604645E-8F);
            }
            for (int t = 0; t < inner; t++) {
                for (int q = 0; q < draws; q++) {
                    boolean up = (yDraws >> q & 1) != 0;
                    int n = up ? yN : xzN, v;
                    while (true) {                                           // BitRandomSource.nextInt
                        r = Long.rotateLeft(s0 + s1, 17) + s0; s1 ^= s0; s0 = Long.rotateLeft(s0, 49) ^ s1 ^ (s1 << 21); s1 = Long.rotateLeft(s1, 28);
                        int bits = (int) (r >>> 33);
                        if ((n & n - 1) == 0) { v = (int) ((long) n * bits >> 31); break; }
                        v = bits - n * (int) Math.unsignedMultiplyHigh(bits, up ? yM : xzM);           // bits % n
                        if (bits - v + (n - 1) >= 0) break;
                    }
                    switch (q) { case 0 -> d0 = v; case 1 -> d1 = v; case 2 -> d2 = v; case 3 -> d3 = v; case 4 -> d4 = v; default -> d5 = v; }
                }
                int x, y, z;
                if (patch) { x = px + d0 - d1; y = py + d2 - d3; z = pz + d4 - d5; }
                else { x = px + xzMin + d0; y = py + yMin + d1; z = pz + xzMin + d2; }
                int i = (z - w.z0) * w.side + (x - w.x0), up = y - y0;
                if ((w.open[i * w.words + (up >> 6)] >>> up & 1) == 0) continue;
                p.set(x, y, z);
                if (!place.canSurvive(level, p)) continue;
                if (!CHECK) level.setBlock(p, place, 2);
                w.placed++;
                for (int u = 0; u <= sets.size(); u++) w.bit[(u * cols + i) * w.words + (up >> 6)] &= ~(1L << up);
                put(w, i, up, mask(place));
                left += update(w, x, y, z);
                if (left == 0) return true;
            }
        }
        return true;
    }

    // ------------------------------------------------------------------ dev check
    /** -Dgeoforge.scatterCheck=true: replay on paper, run the original with the same random state, compare every block in the window. */
    static final boolean CHECK = Boolean.getBoolean("geoforge.scatterCheck");
    static final java.util.concurrent.atomic.AtomicLong CHECKED = new java.util.concurrent.atomic.AtomicLong(), PLACED_N = new java.util.concurrent.atomic.AtomicLong(), WRONG = new java.util.concurrent.atomic.AtomicLong();

    boolean check(WorldGenLevel level, BlockPos origin, RandomSource random, net.minecraft.world.level.chunk.ChunkGenerator gen) {
        XoroshiroRandomSource xo = (XoroshiroRandomSource) ((WorldgenRandom) random).randomSource;
        WorldgenRandom copy = new WorldgenRandom(new XoroshiroRandomSource(xo.randomNumberGenerator.seedLo, xo.randomNumberGenerator.seedHi));
        if (!run(level, origin, random, gen)) return false;
        double prev = FeatureBudget.enter(feature, level);
        try { feature.placeWithBiomeCheck(level, gen, copy, origin); } finally { FeatureBudget.set(prev); }
        Win w = WIN.get();
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        long bad = 0;
        int cols = w.side * w.side;
        if (w.h > 0 && w.read) for (int i = 0; i < cols * w.h; i++) {
            int q = i / w.h, y = i % w.h, c = 0;
            for (int k = 0; k <= sets.size(); k++) if ((w.bit[(k * cols + q) * w.words + (y >> 6)] >>> y & 1) != 0) c |= k == sets.size() ? PLACED : 1 << k;
            if (mask(level.getBlockState(p.set(w.x0 + q % w.side, w.y0 + y, w.z0 + q / w.side))) != c) bad++;
        }
        WRONG.addAndGet(bad); PLACED_N.addAndGet(w.placed); CHECKED.incrementAndGet();
        return true;
    }

    /** Tests the positions again that look at (x,y,z); returns the change in open positions. */
    private int update(Win w, int x, int y, int z) {
        int d = 0;
        for (int l = 0; l < lookX.length; l++) {
            int cz = z - lookZ[l] - w.z0, cx = x - lookX[l] - w.x0;
            if (cx < nXZ || cz < nXZ || cx >= w.side - nXZ || cz >= w.side - nXZ) continue;
            int q = cz * w.side + cx;
            if (w.hi[q] < w.lo[q]) continue;                         // out of reach of every dart
            int a = Math.max(w.lo[q], y - nHi), n = Math.min(w.hi[q], y - nLo) - a + 1;
            if (n <= 0) continue;
            int at = a - w.y0, i = q * w.words + (at >> 6), sh = at & 63;
            long now = open(w, q, at, n), was = bits(w.open, q * w.words, at) & (1L << n) - 1, flip = now ^ was;
            if (flip == 0) continue;
            w.open[i] ^= flip << sh;
            if (sh != 0) w.open[i + 1] ^= flip >>> 64 - sh;
            d += Long.bitCount(now) - Long.bitCount(was);
        }
        return d;
    }
}
