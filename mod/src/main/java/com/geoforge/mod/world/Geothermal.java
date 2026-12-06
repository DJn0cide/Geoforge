package com.geoforge.mod.world;

import com.geoforge.core.math.Hash;
import com.geoforge.core.model.WorldModel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;

/**
 * Geothermal post-pass (after carvers and ores): with depth below the datum and the local geothermal factor,
 * replaces stone/deepslate with magma and fills deep cave air with lava. Only touches its own chunk.
 */
public final class Geothermal {
    private Geothermal() {}

    // Tunable curve (blocks below datum). Defaults per design: magma from ~350, ~40% at ~700, lava caves from ~500.
    public static volatile int magmaStart = 350, magmaFull = 700, lavaCaves = 500;
    public static volatile double magmaMax = 0.40;

    static final BlockState MAGMA = Blocks.MAGMA_BLOCK.defaultBlockState(), LAVA = Blocks.LAVA.defaultBlockState();

    public static void apply(GeoChunkGenerator gen, ChunkAccess chunk, int datum) {
        long t0 = System.nanoTime();
        WorldModel m = gen.model();
        double strength = m.settings.geothermalStrength();
        if (strength <= 0) return;
        ChunkPos cp = chunk.getPos();
        double geo = m.l0.geothermal(m.toMapX(cp.getMinBlockX() + 8), m.toMapZ(cp.getMinBlockZ() + 8));
        double factor = strength * (0.5 + geo); // 0.5 .. 1.5
        // shallower onset where geothermal factor is high
        int start = (int) (magmaStart / factor), full = (int) (magmaFull / factor), lava = (int) (lavaCaves / factor);
        int yStart = datum - start;
        int minY = GeoChunkGenerator.MIN_Y + 5;
        if (yStart <= minY) return;
        long seed = m.settings.seed();
        LevelChunkSection[] secs = chunk.getSections();
        int cx = cp.x, cz = cp.z;
        for (int si = 0; si < secs.length; si++) {
            int y0 = GeoChunkGenerator.MIN_Y + si * 16;
            if (y0 > yStart) break;
            LevelChunkSection sec = secs[si];
            if (sec.hasOnlyAir()) continue;
            boolean hasAir = datum - y0 >= lava && sec.maybeHas(BlockState::isAir);
            for (int ly = 0; ly < 16; ly++) {
                int y = y0 + ly;
                if (y < minY || y > yStart) continue;
                int depth = datum - y;
                // lava fills cave air deep down (only scan sections whose palette has air)
                if (hasAir && depth >= lava) {
                    for (int i = 0; i < 256; i++) {
                        if (sec.getBlockState(i & 15, ly, i >> 4).isAir()) sec.setBlockState(i & 15, ly, i >> 4, LAVA, false);
                    }
                }
                // magma: sample the expected number of positions instead of testing every block
                double f = magmaMax * Math.min(1.0, (depth - start) / (double) Math.max(1, full - start));
                if (f <= 0) continue;
                Hash.Rng rng = new Hash.Rng(Hash.hash(seed ^ 0x6E0L, cx, y, cz));
                double expected = -Math.log(1 - f) * 256; // sampling with replacement: unique coverage = f
                int n = (int) expected + (rng.nextDouble() < expected - (int) expected ? 1 : 0);
                for (int i = 0; i < n; i++) {
                    int r = rng.nextInt(256);
                    int x = r & 15, z = r >> 4;
                    BlockState st = sec.getBlockState(x, ly, z);
                    if (st.is(Blocks.DEEPSLATE) || st.is(Blocks.STONE)) sec.setBlockState(x, ly, z, MAGMA, false);
                }
            }
        }
        Perf.record(Perf.GEOTHERMAL, System.nanoTime() - t0);
    }
}
