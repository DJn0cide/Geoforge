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
        this.air = DhApi.Delayed.wrapperFactory.getAirBlockStateWrapper();
    }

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
                com.geoforge.mod.world.TreeAtlas.awaitSurvey(120); // first LODs wait for the real-tree atlas
                fill(chunkMinX * 16, chunkMinZ * 16, detail, out);
                done.accept(out);
            } catch (Throwable t) {
                Geoforge.LOG.error("Geoforge DH generation failed at chunk {},{} detail {}", chunkMinX, chunkMinZ, detail, t);
                throw t;
            }
        }, pool);
    }

    private void fill(int x0, int z0, int detail, IDhApiFullDataSource out) {
        long t0 = System.nanoTime();
        int w = out.getWidthInDataColumns();
        int step = 1 << detail;
        WorldModel m = gen.model();
        Scratch s = scratch.get();
        if (s.model != m) { s.model = m; s.cs = new ColumnSampler(m, GeoChunkGenerator.MIN_Y, GeoChunkGenerator.MIN_Y + GeoChunkGenerator.HEIGHT); }
        ColumnSampler cs = s.cs;
        int half = step >> 1;
        // pass 1: heights for slopes across block borders
        for (int bz = 0; bz < w; bz += 16) for (int bx = 0; bx < w; bx += 16) {
            cs.prepare(x0 + bx * step + half, z0 + bz * step + half, 16, step);
            for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) s.surf[(bz + z) * w + bx + x] = cs.surfaceY[z * 16 + x];
        }
        BiomePicker picker = gen.geoBiomes().picker();
        long seed = m.settings.seed();
        int minY = GeoChunkGenerator.MIN_Y, top = GeoChunkGenerator.HEIGHT;
        List<DhApiTerrainDataPoint> col = s.col;
        LodTrees.Column tc = s.tree;
        // pass 2: per 16x16 block of columns, materials + biome + trees straight from the prepared sampler
        for (int bz = 0; bz < w; bz += 16) for (int bx = 0; bx < w; bx += 16) {
            cs.prepare(x0 + bx * step + half, z0 + bz * step + half, 16, step);
            for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
                int k = z * 16 + x;
                int ox = bx + x, oz = bz + z, o = oz * w + ox;
                int gx = x0 + ox * step + half, gz = z0 + oz * step + half;
                int y = cs.surfaceY[k];
                int slope = 0;
                if (ox > 0) slope = Math.max(slope, Math.abs(y - s.surf[o - 1]));
                if (ox < w - 1) slope = Math.max(slope, Math.abs(y - s.surf[o + 1]));
                if (oz > 0) slope = Math.max(slope, Math.abs(y - s.surf[o - w]));
                if (oz < w - 1) slope = Math.max(slope, Math.abs(y - s.surf[o + w]));
                slope = slope / step;
                Holder<Biome> biome = gen.geoBiomes().surface(m, cs, k, gx, gz);
                SurfaceBuilder.Spec spec = SurfaceBuilder.spec(biome, picker);
                int oxl = ox > 0 ? o - 1 : o, oxr = ox < w - 1 ? o + 1 : o, ozl = oz > 0 ? o - w : o, ozr = oz < w - 1 ? o + w : o;
                double dhdx = (s.surf[oxr] - s.surf[oxl]) / (double) (Math.max(1, oxr - oxl) * step);
                double dhdz = (s.surf[ozr] - s.surf[ozl]) / (double) (Math.max(1, (ozr - ozl) / w) * step);
                double curv = (s.surf[oxl] + s.surf[oxr] + s.surf[ozl] + s.surf[ozr] - 4.0 * y) / ((double) step * step);
                int depth = Math.abs(SurfaceBuilder.column(m, spec, cs, k, gx, gz, slope, s.mat, seed,
                        Math.max(Math.abs(dhdx), Math.abs(dhdz)), curv, dhdz, null));
                IDhApiBiomeWrapper bw = biome(biome);
                int ry = y - minY + 1;               // first layer above the surface block (relative)
                int fillerBottom = Math.max(1, ry - 1 - depth);
                col.clear();
                col.add(DhApiTerrainDataPoint.create((byte) 0, 0, 15, 0, fillerBottom, block(Blocks.STONE.defaultBlockState()), bw));
                if (ry - 1 > fillerBottom) col.add(DhApiTerrainDataPoint.create((byte) 0, 0, 15, fillerBottom, ry - 1, block(s.mat[1]), bw));
                col.add(DhApiTerrainDataPoint.create((byte) 0, 0, 15, ry - 1, ry, block(s.mat[0]), bw));
                int cursor = ry;
                int wy = cs.waterY[k];
                if (wy != ColumnSampler.NO_WATER && wy > y) {
                    int rw = wy - minY + 1;
                    BlockState water = wy - y <= 1 && temperatureBelowFreezing(m, gx, gz, wy) ? Blocks.ICE.defaultBlockState() : Blocks.WATER.defaultBlockState();
                    col.add(DhApiTerrainDataPoint.create((byte) 0, 0, 15, cursor, rw, block(water), bw));
                    cursor = rw;
                } else if (slope < 3 && (s.mat[0].is(Blocks.GRASS_BLOCK) || s.mat[0].is(Blocks.PODZOL) || s.mat[0].is(Blocks.MYCELIUM)
                        || s.mat[0].is(Blocks.DIRT) || s.mat[0].is(Blocks.COARSE_DIRT) || s.mat[0].is(Blocks.MUD) || s.mat[0].is(Blocks.SNOW_BLOCK))) {
                    LodTrees.query(trees.cover(biome), seed, gx, gz, step, tc);
                    if (tc.leafTop > 0 || tc.trunkTop > 0) {
                        int c0 = cursor;
                        int trunkH = Math.max(0, tc.trunkTop);
                        int leafB = tc.leafTop > 0 ? tc.leafBottom - 1 : -1;   // offsets from c0
                        int leafT = tc.leafTop > 0 ? tc.leafTop : -1;
                        if (leafB >= 0) trunkH = Math.min(trunkH, leafB);
                        int at = c0;
                        if (trunkH > 0) { col.add(DhApiTerrainDataPoint.create((byte) 0, 0, 15, at, c0 + trunkH, block(tc.species.log()), bw)); at = c0 + trunkH; }
                        if (leafB >= 0 && leafT > leafB) {
                            if (c0 + leafB > at) col.add(DhApiTerrainDataPoint.create((byte) 0, 0, 15, at, c0 + leafB, air, bw));
                            col.add(DhApiTerrainDataPoint.create((byte) 0, 0, 15, c0 + leafB, c0 + leafT, block(tc.species.leaves()), bw));
                            at = c0 + leafT;
                        }
                        cursor = at;
                    }
                }
                col.add(DhApiTerrainDataPoint.create((byte) 0, 0, 15, cursor, top, air, bw));
                out.setApiDataPointColumn(ox, oz, col);
            }
        }
        Perf.record(Perf.DH, System.nanoTime() - t0);
    }

    private static boolean temperatureBelowFreezing(WorldModel m, int gx, int gz, int y) {
        return m.l0.temperature(m.toMapX(gx), m.toMapZ(gz), y - GeoChunkGenerator.SEA) < -2;
    }

    private IDhApiBlockStateWrapper block(BlockState st) {
        return blockCache.computeIfAbsent(st, b -> DhApi.Delayed.wrapperFactory.getBlockStateWrapper(new Object[]{b}, level));
    }

    private IDhApiBiomeWrapper biome(Holder<Biome> b) {
        return biomeCache.computeIfAbsent(b, h -> DhApi.Delayed.wrapperFactory.getBiomeWrapper(new Object[]{h}, level));
    }
}
