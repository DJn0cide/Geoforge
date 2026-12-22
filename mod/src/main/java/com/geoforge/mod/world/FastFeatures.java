package com.geoforge.mod.world;

import com.geoforge.core.math.Hash;
import com.geoforge.core.math.Noise;
import com.geoforge.mod.mixin.CountPlacementAccessor;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.MultifaceBlock;
import net.minecraft.world.level.block.SculkShriekerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.feature.OreFeature;
import net.minecraft.world.level.levelgen.feature.configurations.OreConfiguration;
import net.minecraft.world.level.levelgen.feature.configurations.ReplaceSphereConfiguration;
import net.minecraft.world.level.levelgen.feature.configurations.SimpleRandomFeatureConfiguration;
import net.minecraft.world.level.levelgen.placement.*;

import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Direct versions of the few decoration features that cost the most. They reach their look by brute force - thousands of
 * overlapping blobs, noisy spheres or simulated spreading per chunk; the result (a lined cave, a replaced rock layer,
 * sculk patches) is drawn here in one pass over the chunk's own blocks. Each pass runs where the feature would first run.
 */
public final class FastFeatures {
    private FastFeatures() {}

    /** Dev switch -Dgeoforge.fastFeatures=false: the original features, for comparison. */
    static final boolean ON = !"false".equals(System.getProperty("geoforge.fastFeatures"));

    private enum Kind { NONE, LOST_CAVES, SCULK, SCULK_VEIN, LAYER, ORE_LAYER, SCATTER }

    private record Plan(Kind kind, Map<Block, BlockState> swap, PlacementModifier range, OreConfiguration ore) {}
    private static final Map<PlacedFeature, ScatterReplay> SCATTERS = new ConcurrentHashMap<>();
    private static final boolean SCATTER_ON = !"false".equals(System.getProperty("geoforge.scatterReplay"));
    private static final Plan NONE = new Plan(Kind.NONE, null, null, null);
    private static final Map<PlacedFeature, Plan> PLANS = new ConcurrentHashMap<>();

    /** Per chunk being decorated: what is done already, and the cave air of the chunk and one column around it. */
    private static final class Work {
        ChunkAccess chunk;
        int split;                                // y below which the deep decoration pass is responsible
        int lost, sculk;                          // bit 0: upper part done, bit 1: deep part done
        boolean masked;
        final int[] ids = new int[4096], cols = new int[256], isAir = new int[256];
        int base, words;                          // y of bit 0, longs per column
        long[] air = new long[0];
    }
    private static final ThreadLocal<Work> WORK = ThreadLocal.withInitial(Work::new);

    static void begin(ChunkAccess chunk, int datum) {
        Work w = WORK.get();
        w.chunk = chunk;
        w.split = datum - 127;
        w.lost = w.sculk = 0;
        w.masked = false;
    }
    /** After the deep decoration: deep parts whose slab was skipped there. */
    static void finish(WorldGenLevel level) {
        Work w = WORK.get();
        if (w.lost == 1) lostCaves(w, level, true);
        if (w.sculk == 1) sculk(w, level, true);
    }

    static void end() { WORK.get().chunk = null; }

    /**
     * Runs the direct version if there is one; true = the original must not run. Cave passes do the part of the column the
     * caller decorates, so they keep their order with the other features there (dripstone pillars don't stand on sand).
     */
    public static boolean handle(PlacedFeature pf, WorldGenLevel level, BlockPos origin, RandomSource random, boolean deep) {
        if (!ON) return false;
        Plan p = PLANS.computeIfAbsent(pf, f -> plan(f, level));
        if (p == NONE) return false;
        Work w = WORK.get();
        if (w.chunk == null || w.chunk.getPos().getMinBlockX() != origin.getX() || w.chunk.getPos().getMinBlockZ() != origin.getZ()) return false;
        switch (p.kind) {
            case LOST_CAVES -> { int b = deep ? 2 : 1; if ((w.lost & b) == 0) { w.lost |= b; lostCaves(w, level, deep); } }
            case SCULK -> { int b = deep ? 2 : 1; if ((w.sculk & b) == 0) { w.sculk |= b; sculk(w, level, deep); } }
            case SCULK_VEIN -> {}                                     // part of the sculk pass
            case LAYER -> layer(w, level, pf, p);
            case ORE_LAYER -> oreLayer(w, level, p, random);
            case SCATTER -> {
                var gen = ((net.minecraft.server.level.WorldGenRegion) level).getLevel().getChunkSource().getGenerator();
                ScatterReplay s = SCATTERS.get(pf);
                return ScatterReplay.CHECK ? s.check(level, origin, random, gen) : s.run(level, origin, random, gen);
            }
            default -> { return false; }
        }
        return true;
    }

    private static Plan plan(PlacedFeature pf, WorldGenLevel level) {
        var key = level.registryAccess().registryOrThrow(Registries.PLACED_FEATURE).getKey(pf);
        String id = key == null ? "" : key.toString();
        if (id.equals("yungscavebiomes:lost_caves/lost_caves_surface_replace")) return LOST == null ? NONE : new Plan(Kind.LOST_CAVES, null, null, null);
        if (id.equals("minecraft:sculk_patch_deep_dark")) return new Plan(Kind.SCULK, null, null, null);
        if (id.equals("minecraft:sculk_vein")) return new Plan(Kind.SCULK_VEIN, null, null, null);
        ScatterReplay scatter = SCATTER_ON ? ScatterReplay.of(pf) : null;
        if (scatter != null) {
            com.geoforge.mod.Geoforge.LOG.info("Geoforge: {} runs as a replay", id);
            SCATTERS.put(pf, scatter);
            return new Plan(Kind.SCATTER, null, null, null);
        }
        // rock layers: hundreds of overlapping replace_blobs or huge "ore" blobs per chunk
        int count = 1;
        PlacementModifier range = null;
        boolean heightmap = false;
        for (PlacementModifier m : pf.placement()) {
            if (m instanceof CountPlacement c) {
                var ip = ((CountPlacementAccessor) c).geoforge$count();
                if (ip.getMinValue() != ip.getMaxValue()) return NONE;
                count *= ip.getMinValue();
            } else if (m instanceof HeightRangePlacement) range = m;
            else if (m instanceof HeightmapPlacement) heightmap = true;
            else if (!(m instanceof InSquarePlacement) && !(m instanceof BiomeFilter)) return NONE;
        }
        var cf = pf.feature().value();
        if (cf.config() instanceof SimpleRandomFeatureConfiguration sel && count >= 1000 && (heightmap || range != null)) {
            Map<Block, BlockState> swap = new IdentityHashMap<>();
            for (Holder<PlacedFeature> h : sel.features) {
                if (!h.value().placement().isEmpty() || !(h.value().feature().value().config() instanceof ReplaceSphereConfiguration r)) return NONE;
                swap.putIfAbsent(r.targetState.getBlock(), r.replaceState);
            }
            return swap.isEmpty() ? NONE : new Plan(Kind.LAYER, swap, range, null);
        }
        if (cf.feature() instanceof OreFeature && cf.config() instanceof OreConfiguration oc && heightmap && oc.size >= 48 && count >= 60)
            return new Plan(Kind.ORE_LAYER, null, null, oc);
        return NONE;
    }

    // ------------------------------------------------------------------ rock layers
    /** Replaces the target rocks from the surface down (about 30 blocks, uneven), or around a fixed level. */
    private static void layer(Work w, WorldGenLevel level, PlacedFeature pf, Plan p) {
        ChunkAccess c = w.chunk;
        int bx = c.getPos().getMinBlockX(), bz = c.getPos().getMinBlockZ();
        long seed = level.getSeed() ^ 0x1A7E5L;
        int lo = 0, hi = 0;
        if (p.range != null) {
            lo = Integer.MAX_VALUE; hi = Integer.MIN_VALUE;
            PlacementContext ctx = new PlacementContext(level, ((net.minecraft.server.level.WorldGenRegion) level).getLevel().getChunkSource().getGenerator(), java.util.Optional.empty());
            RandomSource rnd = RandomSource.create(seed);
            for (int i = 0; i < 8; i++) {
                int y = p.range.getPositions(ctx, rnd, new BlockPos(bx, 0, bz)).findFirst().map(BlockPos::getY).orElse(0);
                lo = Math.min(lo, y); hi = Math.max(hi, y);
            }
            lo -= 10; hi += 10;
        }
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        LevelChunkSection[] secs = c.getSections();
        int minY = c.getMinBuildHeight();
        for (int q = 0; q < 16; q++) {
            int qx = (q & 3) * 4, qz = (q >> 2) * 4;
            int ys = c.getHeight(Heightmap.Types.WORLD_SURFACE_WG, qx + 2, qz + 2);
            Holder<Biome> b = level.getBiome(pos.set(bx + qx + 2, p.range != null ? (lo + hi) / 2 : ys, bz + qz + 2));
            if (!b.value().getGenerationSettings().hasFeature(pf)) continue;
            for (int z = qz; z < qz + 4; z++) for (int x = qx; x < qx + 4; x++) {
                int top = c.getHeight(Heightmap.Types.WORLD_SURFACE_WG, x, z), bottom;
                double n = Noise.fbm(seed, (bx + x) / 19.0, (bz + z) / 19.0, 2);
                if (p.range != null) { top = Math.min(top, hi + (int) (5 * n)); bottom = lo + (int) (5 * n); }
                else bottom = top - 30 - (int) (14 * n);
                bottom = Math.max(bottom, minY + 6);
                for (int y = top; y >= bottom; y--) {
                    LevelChunkSection sec = secs[y - minY >> 4];
                    if (sec.hasOnlyAir()) { y = (y & ~15); continue; }
                    BlockState to = p.swap.get(sec.getBlockState(x, y & 15, z).getBlock());
                    if (to != null) sec.setBlockState(x, y & 15, z, to, false);
                }
            }
        }
    }

    /** Big "ore" blobs strewn on the surface to change the bedrock: an uneven skin of the new rock. */
    private static void oreLayer(Work w, WorldGenLevel level, Plan p, RandomSource random) {
        ChunkAccess c = w.chunk;
        int bx = c.getPos().getMinBlockX(), bz = c.getPos().getMinBlockZ(), minY = c.getMinBuildHeight();
        long seed = level.getSeed() ^ 0x0AE1L;
        LevelChunkSection[] secs = c.getSections();
        for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
            int depth = (int) (7.5 + 7 * Noise.fbm(seed, (bx + x) / 13.0, (bz + z) / 13.0, 2));
            int top = c.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, x, z);
            for (int y = top; y > top - depth && y > minY + 6; y--) {
                LevelChunkSection sec = secs[y - minY >> 4];
                BlockState st = sec.getBlockState(x, y & 15, z);
                if (st.isAir()) continue;
                for (OreConfiguration.TargetBlockState t : p.ore.targetStates)
                    if (t.target.test(st, random)) { sec.setBlockState(x, y & 15, z, t.state, false); break; }
            }
        }
    }

    // ------------------------------------------------------------------ caves
    private static final int SIDE = 18;                       // the chunk and one column around it

    private static int col(int x, int z) { return (z + 1) * SIDE + x + 1; }

    /** One bit per block of underground air, for the chunk and the columns next to it (read only). */
    private static void mask(Work w, WorldGenLevel level) {
        if (w.masked) return;
        w.masked = true;
        ChunkAccess c = w.chunk;
        int minY = c.getMinBuildHeight(), top = Integer.MIN_VALUE;
        for (int z = 0; z < 16; z += 5) for (int x = 0; x < 16; x += 5) top = Math.max(top, c.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, x, z));
        w.base = minY;
        w.words = (top - minY >> 6) + 1;
        int len = SIDE * SIDE * w.words;
        if (w.air.length < len) w.air = new long[len]; else Arrays.fill(w.air, 0, len, 0);
        int nSec = Math.min(c.getSections().length, w.words * 4);
        for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) {
            if (dx != 0 && dz != 0) continue;                   // corners touch no block face
            ChunkAccess n = dx == 0 && dz == 0 ? c : level.getChunk(c.getPos().x + dx, c.getPos().z + dz);
            int xa = dx < 0 ? 15 : 0, xb = dx > 0 ? 0 : 15, za = dz < 0 ? 15 : 0, zb = dz > 0 ? 0 : 15;
            LevelChunkSection[] secs = n.getSections();
            for (int si = 0; si < nSec; si++) {
                LevelChunkSection sec = secs[si];
                boolean all = sec.hasOnlyAir();
                if (!all && !sec.maybeHas(BlockState::isAir)) continue;
                int shift = (si & 3) * 16;
                if (n == c && !all && airColumns(sec, w)) {
                    for (int q = 0; q < 256; q++) if (w.cols[q] != 0)
                        w.air[col(q & 15, q >> 4) * w.words + (si >> 2)] |= (long) w.cols[q] << shift;
                    continue;
                }
                for (int z = za; z <= zb; z++) for (int x = xa; x <= xb; x++) {
                    long bits = 0;
                    if (all) bits = 0xFFFF;
                    else for (int y = 0; y < 16; y++) if (sec.getBlockState(x, y, z).isAir()) bits |= 1L << y;
                    if (bits != 0) w.air[col(x + dx * 16, z + dz * 16) * w.words + (si >> 2)] |= bits << shift;
                }
            }
        }
    }

    /** Air of a whole section as 16 bits per column, read in storage order; false if it has a global palette. */
    private static boolean airColumns(LevelChunkSection sec, Work w) {
        var data = sec.getStates().data;
        int bits = data.storage().getBits();
        if (bits == 0 || bits > 8) return false;
        data.storage().unpack(w.ids);
        int size = data.palette().getSize();
        for (int i = 0; i < size; i++) w.isAir[i] = data.palette().valueFor(i).isAir() ? 1 : 0;
        Arrays.fill(w.cols, 0);
        for (int y = 0, i = 0; y < 16; y++) for (int q = 0; q < 256; q++, i++) w.cols[q] |= w.isAir[w.ids[i]] << y;
        return true;
    }

    /** 16 bits of a column starting at bit {@code y0} (may be negative or past the end: no air there). */
    private static int bits(Work w, int col, int y0) {
        int i = y0 >> 6, s = y0 & 63;
        long v = i >= 0 && i < w.words ? w.air[col * w.words + i] >>> s : 0;
        if (s > 48 && i + 1 >= 0 && i + 1 < w.words) v |= w.air[col * w.words + i + 1] << (64 - s);
        return (int) v & 0xFFFF;
    }

    private static final BlockState[] LOST = lostBlocks();

    private static BlockState[] lostBlocks() {
        BlockState[] s = new BlockState[3];
        String[] n = {"ancient_sand", "ancient_sandstone", "layered_ancient_sandstone"};
        for (int i = 0; i < 3; i++) {
            var b = BuiltInRegistries.BLOCK.getOptional(ResourceLocation.fromNamespaceAndPath("yungscavebiomes", n[i]));
            if (b.isEmpty()) return null;
            s[i] = b.get().defaultBlockState();
        }
        return s;
    }

    /** YUNG's lost caves: sand on the floors with sandstone below, layered sandstone in walls and ceilings. */
    private static void lostCaves(Work w, WorldGenLevel level, boolean deep) {
        ChunkAccess c = w.chunk;
        LevelChunkSection[] secs = c.getSections();
        long seed = level.getSeed() ^ 0x105CL;
        int bx = c.getPos().getMinBlockX(), bz = c.getPos().getMinBlockZ();
        Noise.Cell3 noise = new Noise.Cell3(seed);
        Holder<Biome> lost = biome(level, ResourceLocation.fromNamespaceAndPath("yungscavebiomes", "lost_caves"));
        if (lost == null) return;
        int cut = Math.max(0, Math.min(secs.length, w.split - c.getMinBuildHeight() >> 4));
        for (int si = deep ? 0 : cut; si < (deep ? cut : secs.length); si++) {
            LevelChunkSection sec = secs[si];
            if (sec.hasOnlyAir() || !sec.getBiomes().maybeHas(h -> h == lost)) continue;
            mask(w, level);
            int y0 = si * 16;
            for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
                int k = col(x, z), own = bits(w, k, y0);
                if (own == 0xFFFF) continue;
                int side = bits(w, k - 1, y0) | bits(w, k + 1, y0) | bits(w, k - SIDE, y0) | bits(w, k + SIDE, y0);
                int up1 = bits(w, k, y0 + 1), down1 = bits(w, k, y0 - 1);
                int up = up1, sandy = up1;
                for (int d = 2; d <= 5; d++) { up |= bits(w, k, y0 + d); if (d <= 2) sandy = up; }
                int near = (side | down1 | bits(w, k, y0 - 2)
                        | (x > 0 ? bits(w, k - 2, y0) : 0) | (x < 15 ? bits(w, k + 2, y0) : 0) | (z > 0 ? bits(w, k - 2 * SIDE, y0) : 0) | (z < 15 ? bits(w, k + 2 * SIDE, y0) : 0));
                for (int todo = (up | near) & ~own; todo != 0; todo &= todo - 1) {
                    int y = Integer.numberOfTrailingZeros(todo), bit = 1 << y;
                    BlockState st = sec.getBlockState(x, y, z);
                    if (!st.is(Blocks.DEEPSLATE) && !st.is(Blocks.STONE)) continue;
                    if (sec.getNoiseBiome(x >> 2, y >> 2, z >> 2) != lost) continue;
                    // bare rock shows through in places, more and more of it towards the heat (there it glows as magma)
                    double heat = Noise.smoothstep(Geothermal.magmaTop, Geothermal.lavaLine, w.base + y0 + y);
                    if (noise.at((bx + x) / 11.0, (y0 + y) / 8.0, (bz + z) / 11.0) > 0.38 - 0.4 * heat) continue;
                    sec.setBlockState(x, y, z, (sandy & bit) != 0 ? LOST[0] : (up & bit) != 0 ? LOST[1] : LOST[2], false);
                }
            }
        }
    }

    private static Holder<Biome> biome(WorldGenLevel level, ResourceLocation id) {
        return level.registryAccess().registryOrThrow(Registries.BIOME).getHolder(id).orElse(null);
    }

    private static final Direction[] DIRS = Direction.values();

    /** Deep dark: patches of sculk on floors, walls and ceilings, veins around them, sensors, shriekers and catalysts. */
    private static void sculk(Work w, WorldGenLevel level, boolean deep) {
        ChunkAccess c = w.chunk;
        LevelChunkSection[] secs = c.getSections();
        long seed = level.getSeed() ^ 0x5C01CL;
        int bx = c.getPos().getMinBlockX(), bz = c.getPos().getMinBlockZ(), minY = c.getMinBuildHeight();
        Noise.Cell3 n1 = new Noise.Cell3(seed), n2 = new Noise.Cell3(seed ^ 0x77L);
        BlockState sculk = Blocks.SCULK.defaultBlockState();
        Holder<Biome> dark = biome(level, Biomes.DEEP_DARK.location());
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int cut = Math.max(0, Math.min(secs.length, w.split - c.getMinBuildHeight() >> 4));
        for (int si = deep ? 0 : cut; si < (deep ? cut : secs.length); si++) {
            LevelChunkSection sec = secs[si];
            if (sec.hasOnlyAir() || !sec.getBiomes().maybeHas(h -> h == dark)) continue;
            mask(w, level);
            int y0 = si * 16;
            for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
                int k = col(x, z), own = bits(w, k, y0);
                if (own == 0xFFFF) continue;
                int up = bits(w, k, y0 + 1);
                int open = up | bits(w, k, y0 - 1) | bits(w, k - 1, y0) | bits(w, k + 1, y0) | bits(w, k - SIDE, y0) | bits(w, k + SIDE, y0);
                for (int todo = open & ~own; todo != 0; todo &= todo - 1) {
                    int y = Integer.numberOfTrailingZeros(todo);
                    double v = n1.at((bx + x) / 13.0, (y0 + y) / 13.0, (bz + z) / 13.0) + 0.4 * n2.at((bx + x) / 4.0, (y0 + y) / 4.0, (bz + z) / 4.0);
                    if (v < 0.31) continue;
                    if (sec.getNoiseBiome(x >> 2, y >> 2, z >> 2) != dark) continue;
                    BlockState st = sec.getBlockState(x, y, z);
                    if (!st.is(BlockTags.SCULK_REPLACEABLE_WORLD_GEN)) continue;
                    long h = Hash.hash(seed, bx + x, y0 + y, bz + z);
                    double u = Hash.unit(h);
                    if (v < 0.4) { if (u < 0.75) veins(w, secs, x, y0 + y, z); continue; }
                    sec.setBlockState(x, y, z, sculk, false);
                    if ((up >> y & 1) == 0) continue;
                    if (u < 0.004) level.setBlock(pos.set(bx + x, minY + y0 + y, bz + z), Blocks.SCULK_CATALYST.defaultBlockState(), 2);
                    else if (u < 0.0115 && level.isEmptyBlock(pos.set(bx + x, minY + y0 + y + 1, bz + z)))
                        level.setBlock(pos, u < 0.0107 ? Blocks.SCULK_SENSOR.defaultBlockState()
                                : Blocks.SCULK_SHRIEKER.defaultBlockState().setValue(SculkShriekerBlock.CAN_SUMMON, true), 2);
                }
            }
        }
    }

    /** Veins on the open faces of a block (they sit in the air next to it); only inside the chunk. */
    private static void veins(Work w, LevelChunkSection[] secs, int x, int yy, int z) {
        for (Direction d : DIRS) {
            int ax = x + d.getStepX(), ay = yy + d.getStepY(), az = z + d.getStepZ();
            if (((ax | az) & ~15) != 0 || ay < 0 || ay >> 4 >= secs.length) continue;
            LevelChunkSection s = secs[ay >> 4];
            BlockState a = s.getBlockState(ax, ay & 15, az);
            if (a.isAir()) a = Blocks.SCULK_VEIN.defaultBlockState();
            else if (!a.is(Blocks.SCULK_VEIN)) continue;
            s.setBlockState(ax, ay & 15, az, a.setValue(MultifaceBlock.getFaceProperty(d.getOpposite()), true), false);
        }
    }
}
