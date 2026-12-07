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

    static final BlockState MAGMA = Blocks.MAGMA_BLOCK.defaultBlockState(), LAVA = Blocks.LAVA.defaultBlockState(),
            BASALT = Blocks.SMOOTH_BASALT.defaultBlockState();

    private static boolean exposed(LevelChunkSection sec, int x, int y, int z) {
        return (x > 0 && open(sec.getBlockState(x - 1, y, z))) || (x < 15 && open(sec.getBlockState(x + 1, y, z)))
                || (z > 0 && open(sec.getBlockState(x, y, z - 1))) || (z < 15 && open(sec.getBlockState(x, y, z + 1)))
                || (y > 0 && open(sec.getBlockState(x, y - 1, z))) || (y < 15 && open(sec.getBlockState(x, y + 1, z)));
    }

    private static boolean open(BlockState s) { return s.isAir() || s.is(Blocks.LAVA); }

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
        // never near the real surface (datum is regional; steep fronts and deep valleys can sit below it)
        int[] surf = new int[256];
        for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++)
            surf[z * 16 + x] = chunk.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.OCEAN_FLOOR_WG, x, z);
        // 1. lava pools on cave floors in the lava zone (deep caverns get lava lakes, not lava to the ceiling)
        int yLava = datum - lava;
        if (yLava > minY) {
            int[] run = new int[256];          // air blocks above the current floor (-1 = no floor yet)
            java.util.Arrays.fill(run, -1);
            for (int si = 0; si < secs.length; si++) {
                int y0 = GeoChunkGenerator.MIN_Y + si * 16;
                if (y0 > yLava) break;
                LevelChunkSection sec = secs[si];
                if (!sec.maybeHas(BlockState::isAir)) { java.util.Arrays.fill(run, 0); continue; }
                for (int ly = 0; ly < 16; ly++) {
                    int y = y0 + ly;
                    if (y < minY || y > yLava) continue;
                    int depth = datum - y;
                    // pool depth grows with depth: 2 blocks at the top of the zone, ~14 near bedrock
                    int pool = 2 + (int) (12 * Math.min(1.0, (depth - lava) / 400.0));
                    for (int i = 0; i < 256; i++) {
                        int x = i & 15, z = i >> 4;
                        BlockState st = sec.getBlockState(x, ly, z);
                        if (y > surf[i] - 40) { run[i] = -1; continue; }
                        if (st.isAir()) {
                            if (run[i] >= 0 && run[i] < pool) { sec.setBlockState(x, ly, z, LAVA, false); run[i]++; }
                            else if (run[i] >= 0) run[i] = Integer.MAX_VALUE / 2;
                        } else if (!st.is(Blocks.LAVA)) run[i] = 0;
                    }
                }
            }
        }
        // 2. magma: sample the expected number of positions per layer instead of testing every block
        for (int si = 0; si < secs.length; si++) {
            int y0 = GeoChunkGenerator.MIN_Y + si * 16;
            if (y0 > yStart) break;
            LevelChunkSection sec = secs[si];
            if (sec.hasOnlyAir()) continue;
            for (int ly = 0; ly < 16; ly++) {
                int y = y0 + ly;
                if (y < minY || y > yStart) continue;
                int depth = datum - y;
                double f = magmaMax * Math.min(1.0, (depth - start) / (double) Math.max(1, full - start));
                if (f <= 0) continue;
                Hash.Rng rng = new Hash.Rng(Hash.hash(seed ^ 0x6E0L, cx, y, cz));
                double expected = -Math.log(1 - f) * 256; // sampling with replacement: unique coverage = f
                int n = (int) expected + (rng.nextDouble() < expected - (int) expected ? 1 : 0);
                for (int i = 0; i < n; i++) {
                    int r = rng.nextInt(256);
                    int x = r & 15, z = r >> 4;
                    if (y > surf[r] - 30) continue;
                    BlockState st = sec.getBlockState(x, ly, z);
                    if (!(st.is(Blocks.DEEPSLATE) || st.is(Blocks.STONE))) continue;
                    // magma glows (light 3): every block is a light source the light engine must enqueue. Buried hot rock
                    // is therefore mostly basalt; full magma only where it borders cave air/lava (where light matters).
                    boolean exposed = exposed(sec, x, ly, z);
                    sec.setBlockState(x, ly, z, exposed || ((r * 0x9E37) & 7) == 0 ? MAGMA : BASALT, false);
                }
            }
        }
        Perf.record(Perf.GEOTHERMAL, System.nanoTime() - t0);
    }
}
