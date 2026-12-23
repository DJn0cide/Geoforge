package com.geoforge.mod.world;

import com.geoforge.core.math.Hash;
import com.geoforge.core.math.Noise;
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

    // Absolute levels (y): magma appears from magmaTop and grows more common down to the lava line, below which deep
    // caves hold lava lakes. Hot crust (rifts, arcs, hotspots) lifts the whole zone by up to LIFT blocks.
    public static volatile int magmaTop = -400, lavaLine = -495;
    public static volatile double magmaMax = 0.45;
    static final int LIFT = 60;

    /** Local geothermal factor 0.5..1.5 (times the strength setting), at a block position. */
    public static double factor(WorldModel m, int bx, int bz) {
        return m.settings.geothermalStrength() * (0.5 + m.l0.geothermal(m.toMapX(bx), m.toMapZ(bz)));
    }

    /** Blocks the zone is lifted in hot crust (0 in normal and cold crust). */
    public static int lift(double factor) { return (int) Math.round(Noise.clamp(factor - 1, 0, 0.5) * 2 * LIFT); }

    /** Level where magma starts to appear in the rock at a block position. */
    public static int magmaY(WorldModel m, int bx, int bz) { return magmaTop + lift(factor(m, bx, bz)); }

    /** Top of the lava zone at a block position (Integer.MIN_VALUE when geothermal is off). */
    public static int lavaY(WorldModel m, int bx, int bz) {
        double f = factor(m, bx, bz);
        return f > 0 ? lavaLine + lift(f) : Integer.MIN_VALUE;
    }

    static final BlockState MAGMA = Blocks.MAGMA_BLOCK.defaultBlockState(), LAVA = Blocks.LAVA.defaultBlockState(),
            BASALT = Blocks.SMOOTH_BASALT.defaultBlockState();

    private static final int OPEN = 1, ROCK = 2, LAVA_ = 4, AIR_ = 8, KNOWN = 16;

    /** One section's blocks as classes, looked up once per palette entry (tags and block sets are slow to ask for every block). */
    private static final class View {
        private LevelChunkSection sec;
        private net.minecraft.world.level.chunk.PalettedContainer.Data<BlockState> data;
        private final byte[] cls = new byte[256];

        void open(LevelChunkSection s) { sec = s; data = s.getStates().data; java.util.Arrays.fill(cls, (byte) 0); }

        int at(int x, int y, int z) {
            var st = data.storage();
            if (st.getBits() > 8) return classOf(sec.getBlockState(x, y, z));
            int id = st.get(y << 8 | z << 4 | x), c = cls[id];
            return c != 0 ? c : (cls[id] = (byte) classOf(data.palette().valueFor(id)));
        }

        void set(int x, int y, int z, BlockState s) {
            sec.setBlockState(x, y, z, s, false);
            if (sec.getStates().data != data) open(sec);          // the palette grew: other ids
        }

        private static int classOf(BlockState s) {
            boolean air = s.isAir(), lava = s.is(Blocks.LAVA);
            return KNOWN | (air || lava ? OPEN : 0) | (air ? AIR_ : 0) | (lava ? LAVA_ : 0) | (s.is(net.minecraft.tags.BlockTags.BASE_STONE_OVERWORLD) ? ROCK : 0);
        }

        boolean exposed(int x, int y, int z) {
            return (x > 0 && (at(x - 1, y, z) & OPEN) != 0) || (x < 15 && (at(x + 1, y, z) & OPEN) != 0)
                    || (z > 0 && (at(x, y, z - 1) & OPEN) != 0) || (z < 15 && (at(x, y, z + 1) & OPEN) != 0)
                    || (y > 0 && (at(x, y - 1, z) & OPEN) != 0) || (y < 15 && (at(x, y + 1, z) & OPEN) != 0);
        }
    }

    public static void apply(GeoChunkGenerator gen, ChunkAccess chunk, int datum) {
        long t0 = System.nanoTime();
        WorldModel m = gen.model();
        double strength = m.settings.geothermalStrength();
        if (strength <= 0) return;
        ChunkPos cp = chunk.getPos();
        double factor = factor(m, cp.getMinBlockX() + 8, cp.getMinBlockZ() + 8);
        int lift = lift(factor);
        int yStart = magmaTop + lift, yLava = lavaLine + lift;
        int minY = GeoChunkGenerator.MIN_Y + 5;
        if (yStart <= minY) return;
        long seed = m.settings.seed();
        LevelChunkSection[] secs = chunk.getSections();
        int cx = cp.x, cz = cp.z;
        // never near the real surface (datum is regional; steep fronts and deep valleys can sit below it)
        int[] surf = new int[256];
        for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++)
            surf[z * 16 + x] = chunk.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.OCEAN_FLOOR_WG, x, z);
        View view = new View();
        // 1. lava pools on cave floors in the lava zone (deep caverns get lava lakes, not lava to the ceiling)
        if (yLava > minY) {
            int[] run = new int[256];          // air blocks above the current floor (-1 = no floor yet)
            java.util.Arrays.fill(run, -1);
            for (int si = 0; si < secs.length; si++) {
                int y0 = GeoChunkGenerator.MIN_Y + si * 16;
                if (y0 > yLava) break;
                LevelChunkSection sec = secs[si];
                if (!sec.maybeHas(BlockState::isAir)) { java.util.Arrays.fill(run, 0); continue; }
                view.open(sec);
                for (int ly = 0; ly < 16; ly++) {
                    int y = y0 + ly;
                    if (y < minY || y > yLava) continue;
                    // pool depth grows with depth: 2 blocks at the lava line, ~8 near bedrock
                    int pool = 2 + (int) (6 * Math.min(1.0, (yLava - y) / 40.0));
                    for (int i = 0; i < 256; i++) {
                        int x = i & 15, z = i >> 4;
                        if (y > surf[i] - 40) { run[i] = -1; continue; }
                        int c = view.at(x, ly, z);
                        if ((c & AIR_) != 0) {
                            if (run[i] >= 0 && run[i] < pool) { view.set(x, ly, z, LAVA); run[i]++; }
                            else if (run[i] >= 0) run[i] = Integer.MAX_VALUE / 2;
                        } else if ((c & LAVA_) == 0) run[i] = 0;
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
            view.open(sec);
            for (int ly = 0; ly < 16; ly++) {
                int y = y0 + ly;
                if (y < minY || y > yStart) continue;
                // rare at the top, more and more common towards the lava line
                double t = Math.min(1.0, (yStart - y) / (double) Math.max(1, yStart - yLava));
                double f = magmaMax * (0.04 + 0.96 * t * t);
                if (f <= 0) continue;
                Hash.Rng rng = new Hash.Rng(Hash.hash(seed ^ 0x6E0L, cx, y, cz));
                double expected = -StrictMath.log(1 - f) * 256; // sampling with replacement: unique coverage = f
                int n = (int) expected + (rng.nextDouble() < expected - (int) expected ? 1 : 0);
                for (int i = 0; i < n; i++) {
                    int r = rng.nextInt(256);
                    int x = r & 15, z = r >> 4;
                    if (y > surf[r] - 30) continue;
                    if ((view.at(x, ly, z) & ROCK) == 0) continue;
                    // magma glows (light 3): every block is a light source the light engine must enqueue. Buried hot rock
                    // is therefore partly basalt; always magma where it borders cave air/lava (where light matters).
                    view.set(x, ly, z, ((r * 0x9E37 + y) & 3) == 0 || view.exposed(x, ly, z) ? MAGMA : BASALT);
                }
            }
        }
        Perf.record(Perf.GEOTHERMAL, System.nanoTime() - t0);
    }
}
