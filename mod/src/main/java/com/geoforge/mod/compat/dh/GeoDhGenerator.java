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
    private final Map<Holder<Biome>, BlockState> canopyCache = new ConcurrentHashMap<>();
    private static final BlockState NONE = Blocks.AIR.defaultBlockState();
    private final IDhApiBlockStateWrapper air;

    private static final class Scratch {
        ColumnSampler cs; WorldModel model;
        final int[] surf = new int[W * W], water = new int[W * W];
        final byte[] kind = new byte[W * W];
        final BlockState[] mat = new BlockState[2];
        final List<DhApiTerrainDataPoint> col = new ArrayList<>(8);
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
    @Override public boolean runApiValidation() { return false; }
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

    private void fill(int x0, int z0, int detail, IDhApiFullDataSource out) {
        long t0 = System.nanoTime();
        int w = out.getWidthInDataColumns();
        int step = 1 << detail;
        WorldModel m = gen.model();
        Scratch s = scratch.get();
        if (s.model != m) { s.model = m; s.cs = new ColumnSampler(m, GeoChunkGenerator.MIN_Y, GeoChunkGenerator.MIN_Y + GeoChunkGenerator.HEIGHT); }
        ColumnSampler cs = s.cs;
        int half = step >> 1;
        // sample at column centres, 16x16 blocks of columns at a time
        for (int bz = 0; bz < w; bz += 16) for (int bx = 0; bx < w; bx += 16) {
            cs.prepare(x0 + bx * step + half, z0 + bz * step + half, 16, step);
            for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
                int k = z * 16 + x, o = (bz + z) * w + bx + x;
                s.surf[o] = cs.surfaceY[k]; s.water[o] = cs.waterY[k]; s.kind[o] = cs.kind[k];
            }
        }
        BiomePicker picker = gen.geoBiomes().picker();
        long seed = m.settings.seed();
        int minY = GeoChunkGenerator.MIN_Y, top = GeoChunkGenerator.HEIGHT;
        List<DhApiTerrainDataPoint> col = s.col;
        for (int z = 0; z < w; z++) for (int x = 0; x < w; x++) {
            int o = z * w + x;
            int gx = x0 + x * step + half, gz = z0 + z * step + half;
            int y = s.surf[o];
            int slope = 0;
            if (x > 0) slope = Math.max(slope, Math.abs(y - s.surf[o - 1]));
            if (x < w - 1) slope = Math.max(slope, Math.abs(y - s.surf[o + 1]));
            if (z > 0) slope = Math.max(slope, Math.abs(y - s.surf[o - w]));
            if (z < w - 1) slope = Math.max(slope, Math.abs(y - s.surf[o + w]));
            slope = slope / step;
            // biome via a one-column prepare (cheap) so the classifier sees the exact column
            cs.prepare(gx, gz, 1, 1);
            Holder<Biome> biome = gen.geoBiomes().surface(m, cs, 0, gx, gz);
            SurfaceBuilder.Spec spec = SurfaceBuilder.spec(biome, picker);
            int depth = Math.abs(SurfaceBuilder.column(m, spec, cs, 0, gx, gz, slope, s.mat, seed));
            IDhApiBiomeWrapper bw = biome(biome);
            int ry = y - minY + 1;               // first air/water layer (relative)
            int fillerBottom = Math.max(1, ry - 1 - depth);
            col.clear();
            col.add(DhApiTerrainDataPoint.create((byte) 0, 0, 0, 0, fillerBottom, block(Blocks.STONE.defaultBlockState()), bw));
            if (ry - 1 > fillerBottom) col.add(DhApiTerrainDataPoint.create((byte) 0, 0, 0, fillerBottom, ry - 1, block(s.mat[1]), bw));
            col.add(DhApiTerrainDataPoint.create((byte) 0, 0, 0, ry - 1, ry, block(s.mat[0]), bw));
            int cursor = ry;
            int wy = s.water[o];
            if (wy != ColumnSampler.NO_WATER && wy > y) {
                int rw = wy - minY + 1;
                BlockState water = wy - y <= 1 && temperatureBelowFreezing(m, gx, gz, wy) ? Blocks.ICE.defaultBlockState() : Blocks.WATER.defaultBlockState();
                col.add(DhApiTerrainDataPoint.create((byte) 0, 0, 15, cursor, rw, block(water), bw));
                cursor = rw;
            } else {
                BlockState leaves = canopy(biome);
                if (leaves != NONE && ((slope < 3 && s.mat[0].is(Blocks.GRASS_BLOCK)) || s.mat[0].is(Blocks.PODZOL))) {
                    long h = Hash.hash(seed ^ 0xC4F0L, gx, gz);
                    double density = density(biome, leaves);
                    if (Hash.unit(h) < density) {
                        int th = 4 + (int) (h >>> 61) + (leaves.is(Blocks.JUNGLE_LEAVES) ? 8 : 0) + (leaves.is(Blocks.SPRUCE_LEAVES) ? 3 : 0);
                        col.add(DhApiTerrainDataPoint.create((byte) 0, 0, 0, cursor, cursor + th - 3, block(trunk(leaves)), bw));
                        col.add(DhApiTerrainDataPoint.create((byte) 0, 0, 15, cursor + th - 3, cursor + th, block(leaves), bw));
                        cursor += th;
                    }
                }
            }
            col.add(DhApiTerrainDataPoint.create((byte) 0, 0, 15, cursor, top, air, bw));
            out.setApiDataPointColumn(x, z, col);
        }
        Perf.record(Perf.DH, System.nanoTime() - t0);
    }

    private static boolean temperatureBelowFreezing(WorldModel m, int gx, int gz, int y) {
        return m.l0.temperature(m.toMapX(gx), m.toMapZ(gz), y - GeoChunkGenerator.SEA) < -2;
    }

    private BlockState canopy(Holder<Biome> b) {
        return canopyCache.computeIfAbsent(b, h -> {
            String id = h.unwrapKey().map(k -> k.location().getPath()).orElse("");
            if (h.is(BiomeTags.IS_JUNGLE)) return Blocks.JUNGLE_LEAVES.defaultBlockState();
            if (id.contains("cherry")) return Blocks.CHERRY_LEAVES.defaultBlockState();
            if (id.contains("birch")) return Blocks.BIRCH_LEAVES.defaultBlockState();
            if (id.contains("dark_forest")) return Blocks.DARK_OAK_LEAVES.defaultBlockState();
            if (id.contains("mangrove")) return Blocks.MANGROVE_LEAVES.defaultBlockState();
            if (h.is(BiomeTags.IS_TAIGA) || id.contains("grove") || id.contains("snowy_taiga")) return Blocks.SPRUCE_LEAVES.defaultBlockState();
            if (h.is(BiomeTags.IS_FOREST) || id.contains("forest") || id.contains("swamp") || id.contains("woodland")) return Blocks.OAK_LEAVES.defaultBlockState();
            if (h.is(BiomeTags.IS_SAVANNA)) return Blocks.ACACIA_LEAVES.defaultBlockState();
            return NONE;
        });
    }

    /** Fraction of columns under canopy: matches the look of each biome's real tree cover. */
    private static double density(Holder<Biome> b, BlockState leaves) {
        String id = b.unwrapKey().map(k -> k.location().getPath()).orElse("");
        if (leaves.is(Blocks.JUNGLE_LEAVES) || id.contains("dark_forest")) return 0.8;
        if (leaves.is(Blocks.ACACIA_LEAVES)) return 0.08;
        if (id.contains("cherry")) return 0.3;
        if (id.contains("sparse") || id.contains("swamp") || id.contains("grove") || id.contains("meadow")) return 0.2;
        if (leaves.is(Blocks.SPRUCE_LEAVES)) return 0.5;
        return 0.45;
    }

    private static BlockState trunk(BlockState leaves) {
        if (leaves.is(Blocks.SPRUCE_LEAVES)) return Blocks.SPRUCE_LOG.defaultBlockState();
        if (leaves.is(Blocks.BIRCH_LEAVES)) return Blocks.BIRCH_LOG.defaultBlockState();
        if (leaves.is(Blocks.JUNGLE_LEAVES)) return Blocks.JUNGLE_LOG.defaultBlockState();
        if (leaves.is(Blocks.DARK_OAK_LEAVES)) return Blocks.DARK_OAK_LOG.defaultBlockState();
        if (leaves.is(Blocks.ACACIA_LEAVES)) return Blocks.ACACIA_LOG.defaultBlockState();
        if (leaves.is(Blocks.CHERRY_LEAVES)) return Blocks.CHERRY_LOG.defaultBlockState();
        if (leaves.is(Blocks.MANGROVE_LEAVES)) return Blocks.MANGROVE_LOG.defaultBlockState();
        return Blocks.OAK_LOG.defaultBlockState();
    }

    private IDhApiBlockStateWrapper block(BlockState st) {
        return blockCache.computeIfAbsent(st, b -> DhApi.Delayed.wrapperFactory.getBlockStateWrapper(new Object[]{b}, level));
    }

    private IDhApiBiomeWrapper biome(Holder<Biome> b) {
        return biomeCache.computeIfAbsent(b, h -> DhApi.Delayed.wrapperFactory.getBiomeWrapper(new Object[]{h}, level));
    }
}
