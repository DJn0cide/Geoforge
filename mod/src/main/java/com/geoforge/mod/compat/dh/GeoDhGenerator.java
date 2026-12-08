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
        final BlockState[] mat = new BlockState[2];
        final List<DhApiTerrainDataPoint> col = new ArrayList<>(8);
        final LodTrees.Column tree = new LodTrees.Column();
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

    private void fill(int x0, int z0, int detail, IDhApiFullDataSource out) { fill(x0, z0, detail, out, out.getWidthInDataColumns()); }

    private void fill(int x0, int z0, int detail, IDhApiFullDataSource out, int w) {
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
        boolean up = detail == 0;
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
                int depth = Math.abs(SurfaceBuilder.column(m, spec, cs, k, gx, gz, slope, s.mat, seed,
                        Math.max(Math.abs(dhdx), Math.abs(dhdz)), curv, dhdz, null));
                IDhApiBiomeWrapper bw = biome(biome);
                int ry = y - minY + 1;               // first layer above the surface block (relative)
                int fillerBottom = Math.max(1, ry - 1 - depth);
                col.clear();
                pt(col, out, (byte) 0, 0, 15, 0, fillerBottom, block(Blocks.STONE.defaultBlockState()), bw);
                if (ry - 1 > fillerBottom) pt(col, out, (byte) 0, 0, 15, fillerBottom, ry - 1, block(s.mat[1]), bw);
                pt(col, out, (byte) 0, 0, 15, ry - 1, ry, block(s.mat[0]), bw);
                int cursor = ry;
                int wy = cs.waterY[k];
                if (wy != ColumnSampler.NO_WATER && wy > y) {
                    int rw = wy - minY + 1;
                    BlockState water = cs.kind[k] == ColumnSampler.LAVA ? Blocks.LAVA.defaultBlockState()
                            : wy - y <= 1 && temperatureBelowFreezing(m, gx, gz, wy) ? Blocks.ICE.defaultBlockState() : Blocks.WATER.defaultBlockState();
                    pt(col, out, (byte) 0, 0, 15, cursor, rw, block(water), bw);
                    cursor = rw;
                } else if (slope < 3 && (s.mat[0].is(Blocks.GRASS_BLOCK) || s.mat[0].is(Blocks.PODZOL) || s.mat[0].is(Blocks.MYCELIUM)
                        || s.mat[0].is(Blocks.DIRT) || s.mat[0].is(Blocks.COARSE_DIRT) || s.mat[0].is(Blocks.MUD) || s.mat[0].is(Blocks.SNOW_BLOCK))) {
                    LodTrees.query(trees.cover(biome), seed, gx, gz, step, cs.treeF[k], tc);
                    if (tc.leafTop > 0 || tc.trunkTop > 0) {
                        int c0 = cursor;
                        int trunkH = Math.max(0, tc.trunkTop);
                        int leafB = tc.leafTop > 0 ? tc.leafBottom - 1 : -1;   // offsets from c0
                        int leafT = tc.leafTop > 0 ? tc.leafTop : -1;
                        if (leafB >= 0) trunkH = Math.min(trunkH, leafB);
                        int at = c0;
                        if (trunkH > 0) { pt(col, out, (byte) 0, 0, 15, at, c0 + trunkH, block(tc.species.log()), bw); at = c0 + trunkH; }
                        if (leafB >= 0 && leafT > leafB) {
                            if (c0 + leafB > at) pt(col, out, (byte) 0, 0, 15, at, c0 + leafB, air, bw);
                            pt(col, out, (byte) 0, 0, 15, c0 + leafB, c0 + leafT, block(tc.species.leaves()), bw);
                            at = c0 + leafT;
                        }
                        cursor = at;
                    }
                }
                pt(col, out, (byte) 0, 0, 15, cursor, top, air, bw);
                if (out != null) out.setApiDataPointColumn(ox, oz, col);
            }
        }
        Perf.record(Perf.DH, System.nanoTime() - t0);
    }

    private static boolean temperatureBelowFreezing(WorldModel m, int gx, int gz, int y) {
        return m.l0.temperature(m.toMapX(gx), m.toMapZ(gz), y - GeoChunkGenerator.SEA) < -2;
    }

    private static void pt(List<DhApiTerrainDataPoint> col, IDhApiFullDataSource out, byte detail, int blockLight, int skyLight,
                           int bottom, int top, IDhApiBlockStateWrapper b, IDhApiBiomeWrapper bw) {
        if (out != null) col.add(DhApiTerrainDataPoint.create(detail, blockLight, skyLight, bottom, top, b, bw));
    }

    private IDhApiBlockStateWrapper block(BlockState st) {
        if (level == null) return null;
        return blockCache.computeIfAbsent(st, b -> DhApi.Delayed.wrapperFactory.getBlockStateWrapper(new Object[]{b}, level));
    }

    private IDhApiBiomeWrapper biome(Holder<Biome> b) {
        if (level == null) return null;
        return biomeCache.computeIfAbsent(b, h -> DhApi.Delayed.wrapperFactory.getBiomeWrapper(new Object[]{h}, level));
    }
}
