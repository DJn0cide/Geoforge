package com.geoforge.mod.compat.dh;

import com.geoforge.core.math.Hash;
import com.geoforge.core.model.ColumnSampler;
import com.geoforge.core.model.WorldModel;
import com.geoforge.mod.Geoforge;
import com.geoforge.mod.biome.BiomePicker;
import com.geoforge.mod.world.GeoChunkGenerator;
import com.geoforge.mod.world.Perf;
import com.geoforge.mod.world.SurfaceBuilder;
import com.seibel.distanthorizons.api.DhApi;
import com.seibel.distanthorizons.api.enums.worldGeneration.EDhApiDistantGeneratorMode;
import com.seibel.distanthorizons.api.enums.worldGeneration.EDhApiWorldGeneratorReturnType;
import com.seibel.distanthorizons.api.interfaces.block.IDhApiBiomeWrapper;
import com.seibel.distanthorizons.api.interfaces.block.IDhApiBlockStateWrapper;
import com.seibel.distanthorizons.api.interfaces.override.worldGenerator.IDhApiWorldGenerator;
import com.seibel.distanthorizons.api.interfaces.world.IDhApiLevelWrapper;
import com.seibel.distanthorizons.api.objects.data.DhApiTerrainDataPoint;
import com.seibel.distanthorizons.api.objects.data.IDhApiFullDataSource;
import net.minecraft.core.Holder;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.function.Consumer;

/**
 * LOD columns straight from the Geoforge model (ColumnSampler + biome classifier + surface rules): no chunk
 * pipeline, no features. Forest biomes get a simple leaf canopy so wooded regions read as wooded from afar.
 * Y values are relative to the level's minimum height, as DH expects.
 */
public final class GeoDhGenerator implements IDhApiWorldGenerator {
    private static final int W = 64;
    public static final java.util.concurrent.atomic.AtomicLong PREP_NS = new java.util.concurrent.atomic.AtomicLong();
    private final IDhApiLevelWrapper level;
    private final GeoChunkGenerator gen;
    private final Map<BlockState, IDhApiBlockStateWrapper> blockCache = new ConcurrentHashMap<>();
    private final Map<Holder<Biome>, IDhApiBiomeWrapper> biomeCache = new ConcurrentHashMap<>();
    private final LodTrees trees = new LodTrees();
    private final IDhApiBlockStateWrapper air;

    private static final class Scratch {
        ColumnSampler cs; WorldModel model;
        final int[] surf = new int[W * W], water = new int[W * W];
        final byte[] kind = new byte[W * W];
        final BlockState[] mat = new BlockState[2], bmat = new BlockState[2], smat = new BlockState[2];
        final float[] snow = new float[1];
        final List<DhApiTerrainDataPoint> col = new ArrayList<>(8);
        final LodTrees.Column tree = new LodTrees.Column();
        byte[] trees;   // dev: tree flag per column
        byte[] snowCols;   // dev: white ground per column
        BlockState[] tops; int[] topY;   // dev: what is seen from above
    }
    private final ThreadLocal<Scratch> scratch = ThreadLocal.withInitial(Scratch::new);

    public GeoDhGenerator(IDhApiLevelWrapper level, GeoChunkGenerator gen) {
        this.level = level;
        this.gen = gen;
        this.air = level == null ? null : DhApi.Delayed.wrapperFactory.getAirBlockStateWrapper();
    }

    // detail 0 must be offered: with N-sized generation off (DH's default) DH asks every generator for full detail and
    // refuses generators that cannot provide it. Detail 0 is filled from 2-block samples (see fill), so it stays cheap.
    @Override public byte getSmallestDataDetailLevel() { return 0; }
    @Override public byte getLargestDataDetailLevel() { return 12; }
    @Override public EDhApiWorldGeneratorReturnType getReturnType() { return EDhApiWorldGeneratorReturnType.API_DATA_SOURCES; }
    @Override public boolean runApiValidation() { return true; } // DH checks columns are ordered and gap-free
    @Override public void preGeneratorTaskStart() {}
    @Override public void close() {}

    @Override
    public CompletableFuture<Void> generateLod(int chunkMinX, int chunkMinZ, int lodX, int lodZ, byte detail,
                                               IDhApiFullDataSource out, EDhApiDistantGeneratorMode mode,
                                               ExecutorService pool, Consumer<IDhApiFullDataSource> done) {
        return CompletableFuture.runAsync(() -> {
            try {
                fill(chunkMinX * 16, chunkMinZ * 16, detail, out);
                done.accept(out);
            } catch (Throwable t) {
                Geoforge.LOG.error("Geoforge DH generation failed at chunk {},{} detail {}", chunkMinX, chunkMinZ, detail, t);
                throw t;
            }
        }, pool);
    }

    /** Dev benchmark: run the LOD computation for one data source without handing it to DH. */
    public void benchFill(int x0, int z0, int detail, int w) { fill(x0, z0, detail, null, w); }

    /** Dev: like benchTrees at full block resolution for one chunk (bit 2 = trunk column). */
    public byte[] benchTreesFull(int x0, int z0) {
        Scratch s = scratch.get();
        s.trees = new byte[256];
        try { fill(x0, z0, 0, null, 16, true); return s.trees; } finally { s.trees = null; }
    }

    private BlockState devTop;

    /** Dev: top block and its height for one chunk's LOD at detail 0 (generators without a DH level only). */
    public BlockState[] benchTops(int x0, int z0, int[] heights) {
        Scratch s = scratch.get();
        s.tops = new BlockState[256]; s.topY = heights;
        try { fill(x0, z0, 0, null, 16); return s.tops; } finally { s.tops = null; s.topY = null; }
    }

    /** Dev: which columns of a w x w LOD have a white (snow) ground. */
    public byte[] benchSnow(int x0, int z0, int detail, int w) {
        Scratch s = scratch.get();
        s.snowCols = new byte[w * w];
        try { fill(x0, z0, detail, null, w); return s.snowCols; } finally { s.snowCols = null; }
    }

    /** Dev: which columns of a w x w LOD at the given detail carry a trunk or leaves (1 = tree). */
    public byte[] benchTrees(int x0, int z0, int detail, int w) {
        Scratch s = scratch.get();
        s.trees = new byte[w * w];
        try { fill(x0, z0, detail, null, w); return s.trees; } finally { s.trees = null; }
    }

    private void fill(int x0, int z0, int detail, IDhApiFullDataSource out) { fill(x0, z0, detail, out, out.getWidthInDataColumns()); }

    private void fill(int x0, int z0, int detail, IDhApiFullDataSource out, int w) { fill(x0, z0, detail, out, w, false); }

    private void fill(int x0, int z0, int detail, IDhApiFullDataSource out, int w, boolean fullRes) {
        long t0 = System.nanoTime();
        int step = 1 << detail;
        WorldModel m = gen.model();
        Scratch s = scratch.get();
        if (s.model != m) { s.model = m; s.cs = new ColumnSampler(m, GeoChunkGenerator.MIN_Y, GeoChunkGenerator.MIN_Y + GeoChunkGenerator.HEIGHT); }
        ColumnSampler cs = s.cs;
        int half = step >> 1;
        // one sampling pass for the whole data source (shared region setup: rivers, drainage, lakes, volcanoes).
        // Detail 0 (block columns) is sampled every 2 blocks and each sample fills a 2x2 group: DH only shows these
        // beyond the real chunks, where it looks the same, at ~1/4 of the cost.
        if (w > ColumnSampler.MAX) throw new IllegalStateException("LOD width " + w);
        boolean up = detail == 0 && !fullRes;
        int sw = up ? (w + 1) / 2 : w, sstep = up ? 2 : step;
        long tp = System.nanoTime();
        cs.prepare(x0 + half, z0 + half, sw, sstep);
        PREP_NS.addAndGet(System.nanoTime() - tp);
        System.arraycopy(cs.surfaceY, 0, s.surf, 0, sw * sw);
        BiomePicker picker = gen.geoBiomes().picker();
        long seed = m.settings.seed();
        int minY = GeoChunkGenerator.MIN_Y, top = GeoChunkGenerator.HEIGHT;
        List<DhApiTerrainDataPoint> col = s.col;
        LodTrees.Column tc = s.tree;
        // villages and roads (same sites and routes as the chunks)
        LodSettlements.Area area = LodSettlements.gather(gen, seed, x0, z0, x0 + w * step, z0 + w * step, step);
        boolean towns = !area.isEmpty();
        // real structures (templates of the starts the chunks will make)
        List<com.geoforge.mod.structure.LodStructures.Foot> feet = com.geoforge.mod.structure.LodStructures.gather(x0, z0, x0 + w * step, z0 + w * step, step);
        double colHalf = step * 0.5;
        // materials + biome + trees straight from the prepared sampler
        {
            for (int oz = 0; oz < w; oz++) for (int ox = 0; ox < w; ox++) {
                int o = oz * w + ox;
                int sx = up ? ox >> 1 : ox, sz = up ? oz >> 1 : oz;
                int k = sz * sw + sx;                       // sample index (= o except for upsampled detail 0)
                int gx = x0 + ox * step + half, gz = z0 + oz * step + half;
                int y = cs.surfaceY[k];
                int slope = 0;
                if (sx > 0) slope = Math.max(slope, Math.abs(y - s.surf[k - 1]));
                if (sx < sw - 1) slope = Math.max(slope, Math.abs(y - s.surf[k + 1]));
                if (sz > 0) slope = Math.max(slope, Math.abs(y - s.surf[k - sw]));
                if (sz < sw - 1) slope = Math.max(slope, Math.abs(y - s.surf[k + sw]));
                slope = slope / sstep;
                Holder<Biome> biome = gen.geoBiomes().surface(m, cs, k, gx, gz);
                SurfaceBuilder.Spec spec = SurfaceBuilder.spec(biome, picker);
                int oxl = sx > 0 ? k - 1 : k, oxr = sx < sw - 1 ? k + 1 : k, ozl = sz > 0 ? k - sw : k, ozr = sz < sw - 1 ? k + sw : k;
                double dhdx = (s.surf[oxr] - s.surf[oxl]) / (double) (Math.max(1, oxr - oxl) * sstep);
                double dhdz = (s.surf[ozr] - s.surf[ozl]) / (double) (Math.max(1, (ozr - ozl) / sw) * sstep);
                double curv = (s.surf[oxl] + s.surf[oxr] + s.surf[ozl] + s.surf[ozr] - 4.0 * y) / ((double) sstep * sstep);
                s.snow[0] = 0;
                int depth = Math.abs(SurfaceBuilder.column(m, spec, cs, k, gx, gz, slope, s.mat, seed,
                        Math.max(Math.abs(dhdx), Math.abs(dhdz)), curv, dhdz, s.snow));
                IDhApiBiomeWrapper bw = biome(biome);
                int ry = y - minY + 1;               // first layer above the surface block (relative)
                byte form = cs.special[k];
                if (form == ColumnSampler.SP_HORN || form == ColumnSampler.SP_CRAG) depth = Math.max(depth, 8 + 5 * step);   // bare rock all the way down the face
                int fillerBottom = Math.max(1, ry - 1 - depth);
                col.clear();
                int aLo = cs.archLo[k], aHi = cs.archHi[k];
                if (aHi != ColumnSampler.NO_WATER && aHi - minY + 1 < fillerBottom) {     // rock arch: rock, the opening, rock
                    int lo = aLo - minY + 1, hi = aHi - minY + 1, wTop = Math.min(hi, Math.max(lo, cs.waterY[k] - minY + 1));
                    pt(col, out, (byte) 0, 0, 15, 0, lo, block(Blocks.STONE.defaultBlockState()), bw);
                    if (wTop > lo) pt(col, out, (byte) 0, 0, 15, lo, wTop, block(Blocks.WATER.defaultBlockState()), bw);
                    if (hi > wTop) pt(col, out, (byte) 0, 0, 15, wTop, hi, air, bw);
                    pt(col, out, (byte) 0, 0, 15, hi, fillerBottom, block(Blocks.STONE.defaultBlockState()), bw);
                } else
                pt(col, out, (byte) 0, 0, 15, 0, fillerBottom, block(Blocks.STONE.defaultBlockState()), bw);
                if (ry - 1 > fillerBottom) pt(col, out, (byte) 0, 0, 15, fillerBottom, ry - 1, block(s.mat[1]), bw);
                int wy = cs.waterY[k];
                boolean dryCol = wy == ColumnSampler.NO_WATER || wy <= y;
                int bld = 0;
                if (towns && dryCol) {
                    bld = LodSettlements.building(area, gx - half + step * 0.5, gz - half + step * 0.5, colHalf, s.bmat);
                    if (bld == 0 && LodSettlements.road(area, gx - half + step * 0.5, gz - half + step * 0.5, colHalf))
                        s.mat[0] = LodSettlements.PATH;
                }
                // snow layers lie on the ground (and on the trees) in real chunks: show them as a white top block
                BlockState ground = s.mat[0];
                boolean snowy = dryCol && s.snow[0] >= com.geoforge.mod.world.SnowModel.LAYER;
                if (snowy && ground != LodSettlements.PATH) s.mat[0] = SNOW;
                if (s.snowCols != null && s.mat[0] == SNOW) s.snowCols[o] = 1;
                pt(col, out, (byte) 0, 0, 15, ry - 1, ry, block(s.mat[0]), bw);
                int cursor = ry;
                int[] sc = feet.isEmpty() ? null : com.geoforge.mod.structure.LodStructures.column(feet, gx - half, gz - half, step, s.smat);
                if (sc != null && sc[0] >= y) {
                    int tTop = sc[0] - minY + 1, tBase = sc[1] - minY;
                    if (tBase > cursor + com.geoforge.mod.structure.StructureGround.MAX_FILL) { pt(col, out, (byte) 0, 0, 15, cursor, tBase, air, bw); cursor = tBase; }   // floating
                    if (tTop - 1 > cursor) pt(col, out, (byte) 0, 0, 15, cursor, tTop - 1, block(s.smat[1]), bw);
                    if (tTop > cursor) { pt(col, out, (byte) 0, 0, 15, Math.max(cursor, tTop - 1), tTop, block(s.smat[0]), bw); cursor = tTop; }
                    if (wy != ColumnSampler.NO_WATER && wy > y && wy - minY + 1 > cursor) {
                        pt(col, out, (byte) 0, 0, 15, cursor, wy - minY + 1, block(Blocks.WATER.defaultBlockState()), bw);
                        cursor = wy - minY + 1;
                    }
                } else if (bld > 0) {
                    int wallH = bld / 100, ridge = bld % 100;
                    pt(col, out, (byte) 0, 0, 15, cursor, cursor + wallH, block(s.bmat[0]), bw);
                    pt(col, out, (byte) 0, 0, 15, cursor + wallH, cursor + wallH + 1 + ridge, block(s.bmat[1]), bw);
                    cursor += wallH + 1 + ridge;
                } else if (wy != ColumnSampler.NO_WATER && wy > y) {
                    int rw = wy - minY + 1;
                    boolean lava = cs.kind[k] == ColumnSampler.LAVA;
                    // frozen over where the chunks are: cold water (buildSurface) and cold biomes (vanilla's freeze step)
                    boolean frozen = !lava && (biome.value().getBaseTemperature() < 0.15f || frozen(m, gx, gz, wy));
                    BlockState water = lava ? Blocks.LAVA.defaultBlockState() : Blocks.WATER.defaultBlockState();
                    if (!frozen || rw - 1 > cursor) pt(col, out, (byte) 0, 0, 15, cursor, frozen ? rw - 1 : rw, block(water), bw);
                    if (frozen) pt(col, out, (byte) 0, 0, 15, rw - 1, rw, block(Blocks.ICE.defaultBlockState()), bw);
                    cursor = rw;
                } else if (slope < 3 && (ground.is(Blocks.GRASS_BLOCK) || ground.is(Blocks.PODZOL) || ground.is(Blocks.MYCELIUM)
                        || ground.is(Blocks.DIRT) || ground.is(Blocks.COARSE_DIRT) || ground.is(Blocks.MUD))) {
                    // same cover factor as the tree mixin in real chunks: the column's treeF and no trees on walls
                    // plus the share of tree placements that succeed there: vanilla trees fail when the ground around the
                    // trunk rises into their crown space (measured: ~93% on flat ground, ~50% at 1 block per block)
                    double g = Math.max(Math.abs(dhdx), Math.abs(dhdz));
                    double wall = com.geoforge.core.math.Noise.smoothstep(1.75, 1.0, g);
                    LodTrees.query(trees.cover(biome), seed, gx, gz, step, cs.treeF[k] * wall, g, tc);
                    if (tc.leafTop > 0 || tc.trunkTop > 0) {
                        if (s.trees != null && Math.max(tc.leafTop, tc.trunkTop) >= 4) s.trees[o] = 1;
                        if (s.trees != null && tc.trunkTop > 0 && step == 1 && !up) s.trees[o] |= 2;   // trunk column
                        int c0 = cursor;
                        int trunkH = Math.max(0, tc.trunkTop);
                        int leafB = tc.leafTop > 0 ? tc.leafBottom - 1 : -1;   // offsets from c0
                        int leafT = tc.leafTop > 0 ? tc.leafTop : -1;
                        if (leafB >= 0) trunkH = Math.min(trunkH, leafB);
                        int at = c0;
                        if (trunkH > 0) { pt(col, out, (byte) 0, 0, 15, at, c0 + trunkH, block(tc.species.log()), bw); at = c0 + trunkH; }
                        if (leafB >= 0 && leafT > leafB) {
                            if (c0 + leafB > at) pt(col, out, (byte) 0, 0, 15, at, c0 + leafB, air, bw);
                            boolean cap = snowy && leafT - leafB >= 2;
                            pt(col, out, (byte) 0, 0, 15, c0 + leafB, cap ? c0 + leafT - 1 : c0 + leafT, block(tc.species.leaves()), bw);
                            if (cap) pt(col, out, (byte) 0, 0, 15, c0 + leafT - 1, c0 + leafT, block(SNOW), bw);
                            at = c0 + leafT;
                        }
                        cursor = at;
                    }
                }
                pt(col, out, (byte) 0, 0, 15, cursor, top, air, bw);
                if (s.tops != null) { s.tops[o] = devTop; s.topY[o] = cursor - 1 + minY; }
                if (out != null) out.setApiDataPointColumn(ox, oz, col);
            }
        }
        Perf.record(Perf.DH, System.nanoTime() - t0);
    }

    private static final BlockState SNOW = Blocks.SNOW_BLOCK.defaultBlockState();

    private static boolean frozen(WorldModel m, int gx, int gz, int y) {
        return m.l0.temperature(m.toMapX(gx), m.toMapZ(gz), y - GeoChunkGenerator.SEA) < -6;
    }

    private static void pt(List<DhApiTerrainDataPoint> col, IDhApiFullDataSource out, byte detail, int blockLight, int skyLight,
                           int bottom, int top, IDhApiBlockStateWrapper b, IDhApiBiomeWrapper bw) {
        if (out != null) col.add(DhApiTerrainDataPoint.create(detail, blockLight, skyLight, bottom, top, b, bw));
    }

    private IDhApiBlockStateWrapper block(BlockState st) {
        if (level == null) { if (!st.isAir()) devTop = st; return null; }
        return blockCache.computeIfAbsent(st, b -> DhApi.Delayed.wrapperFactory.getBlockStateWrapper(new Object[]{b}, level));
    }

    private IDhApiBiomeWrapper biome(Holder<Biome> b) {
        if (level == null) return null;
        return biomeCache.computeIfAbsent(b, h -> DhApi.Delayed.wrapperFactory.getBiomeWrapper(new Object[]{h}, level));
    }
}
