package com.geoforge.mod.world;

import com.geoforge.core.math.Hash;
import com.geoforge.core.math.Noise;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.Arrays;

/**
 * Deep cave system (runs after the vanilla carvers). Caves grow with depth below the local datum: small chambers
 * from ~60 blocks down, large halls a few hundred blocks down, and enormous caverns (hundreds of blocks across and
 * 100+ tall) around the middle of the crust, shrinking again towards bedrock. Never closer than ~40 blocks to the
 * surface. Three fixed-scale 3D noises blended by depth, evaluated on a 4x8x4 lattice and interpolated.
 */
public final class Caverns {
    private Caverns() {}

    private static final int CX = 4, CY = 4;           // lattice spacing (blocks)
    private static final int NX = 16 / CX + 1;          // 5 corners per axis horizontally

    public static void apply(GeoChunkGenerator gen, ChunkAccess chunk, int datum) {
        long t0 = System.nanoTime();
        long seed = gen.model().settings.seed();
        long sS = Hash.hash(seed, 0xCA1L), sB = Hash.hash(seed, 0xCA2L), sH = Hash.hash(seed, 0xCA3L), sW = Hash.hash(seed, 0xCA4L);
        long sT1 = Hash.hash(seed, 0xCA5L), sT2 = Hash.hash(seed, 0xCA6L), sT3 = Hash.hash(seed, 0xCA7L), sT4 = Hash.hash(seed, 0xCA8L);
        ChunkPos cp = chunk.getPos();
        int bx = cp.getMinBlockX(), bz = cp.getMinBlockZ();
        int minSurf = Integer.MAX_VALUE;
        int[] surf = new int[256];
        for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
            int s = chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, x, z);
            surf[z * 16 + x] = s;
            minSurf = Math.min(minSurf, s);
        }
        int minY = GeoChunkGenerator.MIN_Y;
        int span = Math.max(200, datum - minY);                 // datum -> bedrock
        int yTop = Math.min(minSurf - 30, datum - 50);
        int yBot = minY + 14;
        if (yTop <= yBot) return;
        int yTop8 = Math.floorDiv(yTop, CY) * CY + CY, yBot8 = Math.floorDiv(yBot, CY) * CY;
        int ny = (yTop8 - yBot8) / CY + 1;
        float[] v = new float[NX * NX * ny];
        boolean any = false;
        Noise.Cell3 nW1 = new Noise.Cell3(sW), nW2 = new Noise.Cell3(sW ^ 0x5L), nT1 = new Noise.Cell3(sT1), nT2 = new Noise.Cell3(sT2),
                nT3 = new Noise.Cell3(sT3), nT4 = new Noise.Cell3(sT4);
        Noise.Cell3[] nS = octaves(sS, 2), nB = octaves(sB, 2), nH = octaves(sH, 2);
        double[] wSj = new double[ny], wBj = new double[ny], wHj = new double[ny];
        for (int j = 0; j < ny; j++) {
            int y = yBot8 + j * CY;
            double d = datum - y;                                 // depth below datum
            double t = d / span;                                  // 0 at datum, 1 at bedrock
            // weights: small caves shallow, halls deeper, enormous caverns around mid-depth
            double wS = Noise.smoothstep(60, 140, d) * (1 - Noise.smoothstep(0.35, 0.6, t));
            double wB = Noise.smoothstep(0.12, 0.3, t) * (1 - Noise.smoothstep(0.75, 0.92, t));
            double wH = Noise.smoothstep(0.28, 0.5, t) * (1 - Noise.smoothstep(0.7, 0.88, t));
            wSj[j] = wS; wBj[j] = wB; wHj[j] = wH;
        }
        // column by column: neighbouring samples then share their noise cells (see Cell3)
        for (int k = 0; k < NX; k++) for (int i = 0; i < NX; i++) {
            double x = bx + i * CX, z = bz + k * CX;
            for (int j = 0; j < ny; j++) {
                int y = yBot8 + j * CY;
                if (j > 0 && j < ny - 1 && (j & 1) == 1 && wSj[j] < 0.35) continue;     // below the small caves: every 8 blocks (see below)
                double d = datum - y, t = d / span, wS = wSj[j], wB = wBj[j], wH = wHj[j];
                double val = -1;
                // domain warp so chambers aren't blobby spheres
                double wx = 0, wz = 0;
                if (wB > 0 || wH > 0) {
                    wx = 60 * nW1.at(x / 260.0, y / 200.0, z / 260.0);
                    wz = 60 * nW2.at(x / 260.0, y / 200.0, z / 260.0);
                }
                if (wS > 0) val = Math.max(val, fbm3(nS, x / 42.0, y / 22.0, z / 42.0) - (0.62 - 0.22 * wS));
                if (wB > 0) val = Math.max(val, fbm3(nB, (x + wx) / 120.0, y / 55.0, (z + wz) / 120.0) - (0.6 - 0.32 * wB));
                if (wH > 0) val = Math.max(val, fbm3(nH, (x + wx) / 330.0, y / 120.0, (z + wz) / 330.0) - (0.55 - 0.4 * wH));
                // winding tunnels ("noodles"): where two independent noise fields are both near zero their zero
                // surfaces intersect along curves. Two networks: mostly-horizontal galleries and steeper connectors;
                // tunnels widen with depth so they link the halls and caverns.
                double wT = Noise.smoothstep(50, 120, d);
                if (wT > 0) {
                    double tw = (0.045 + 0.05 * Noise.smoothstep(0.1, 0.5, t)) * wT;
                    double a1 = nT1.at(x / 95.0, y / 140.0, z / 95.0), b1 = nT2.at(x / 95.0, y / 60.0, z / 95.0);
                    val = Math.max(val, (tw - Math.max(Math.abs(a1), Math.abs(b1))) * 6);
                    double a2 = nT3.at(x / 140.0, y / 90.0, z / 140.0), b2 = nT4.at(x / 140.0, y / 90.0, z / 140.0);
                    val = Math.max(val, (tw * 0.8 - Math.max(Math.abs(a2), Math.abs(b2))) * 6);
                }
                v[(j * NX + k) * NX + i] = (float) val;
                if (val > -0.1) any = true;
            }
        }
        // the big shapes of the deep (halls, caverns, tunnels) are smooth over 8 blocks: the levels in between are averages
        for (int j = 1; j < ny - 1; j += 2) if (wSj[j] < 0.35)
            for (int q = 0; q < NX * NX; q++) v[j * NX * NX + q] = 0.5f * (v[(j - 1) * NX * NX + q] + v[(j + 1) * NX * NX + q]);
        if (!any) return;
        LevelChunkSection[] secs = chunk.getSections();
        // Only plain rock is carved, which neither ticks nor holds fluid: write the section's storage directly and keep its
        // block count, instead of looking the same few palette entries up for tens of thousands of blocks.
        Carver carver = new Carver();
        int open = -1;
        for (int j = 0; j < ny - 1; j++) for (int k = 0; k < NX - 1; k++) for (int i = 0; i < NX - 1; i++) {
            float c000 = v[(j * NX + k) * NX + i], c100 = v[(j * NX + k) * NX + i + 1];
            float c010 = v[(j * NX + k + 1) * NX + i], c110 = v[(j * NX + k + 1) * NX + i + 1];
            float c001 = v[((j + 1) * NX + k) * NX + i], c101 = v[((j + 1) * NX + k) * NX + i + 1];
            float c011 = v[((j + 1) * NX + k + 1) * NX + i], c111 = v[((j + 1) * NX + k + 1) * NX + i + 1];
            float mx = Math.max(Math.max(Math.max(c000, c100), Math.max(c010, c110)), Math.max(Math.max(c001, c101), Math.max(c011, c111)));
            if (mx <= 0) continue; // solid cell
            for (int yy = 0; yy < CY; yy++) {
                int y = yBot8 + j * CY + yy;
                if (y < yBot || y > yTop) continue;
                int si = (y - minY) >> 4;
                if (si < 0 || si >= secs.length) continue;
                if (si != open) { carver.open(secs[si]); open = si; }
                float ty = yy / (float) CY;
                for (int zz = 0; zz < CX; zz++) {
                    float tz = zz / (float) CX;
                    for (int xx = 0; xx < CX; xx++) {
                        float tx = xx / (float) CX;
                        float a = c000 + (c100 - c000) * tx, b = c010 + (c110 - c010) * tx;
                        float c = c001 + (c101 - c001) * tx, e = c011 + (c111 - c011) * tx;
                        float lo = a + (b - a) * tz, hi = c + (e - c) * tz;
                        if (lo + (hi - lo) * ty <= 0) continue;
                        int lx = i * CX + xx, lz = k * CX + zz;
                        if (y > surf[lz * 16 + lx] - 40) continue;
                        carver.carve(lx, y & 15, lz);
                    }
                }
            }
        }
        Perf.record(Perf.CAVERNS, System.nanoTime() - t0);
    }

    /** Plain air like vanilla noise caves: environment_scan features (lush caves, YUNG's) only start in minecraft:air. */
    private static final BlockState AIR = Blocks.AIR.defaultBlockState();

    private static boolean rock(BlockState st) {
        return st.is(Blocks.STONE) || st.is(Blocks.DEEPSLATE) || st.is(Blocks.TUFF) || st.is(Blocks.GRANITE)
                || st.is(Blocks.DIORITE) || st.is(Blocks.ANDESITE) || st.is(Blocks.GRAVEL) || st.is(Blocks.DIRT);
    }

    /** Turns rock blocks of one section at a time into air. */
    private static final class Carver {
        private LevelChunkSection sec;
        private PalettedContainer.Data<BlockState> data;
        private int airId;                                      // -1: air not in the palette yet
        private final byte[] rock = new byte[256];              // by palette id: 0 unknown, 1 rock, 2 other

        void open(LevelChunkSection s) {
            sec = s;
            data = s.getStates().data;
            airId = -1;
            Arrays.fill(rock, (byte) 0);
        }

        void carve(int x, int y, int z) {
            if (data.storage().getBits() > 8) {                 // global palette: ids are too large for the table
                if (rock(sec.getBlockState(x, y, z))) sec.setBlockState(x, y, z, AIR, false);
                return;
            }
            int i = y << 8 | z << 4 | x, id = data.storage().get(i);
            byte r = rock[id];
            if (r == 0) rock[id] = r = (byte) (rock(data.palette().valueFor(id)) ? 1 : 2);
            if (r != 1) return;
            if (airId < 0) {
                airId = data.palette().idFor(AIR);              // may grow the palette: new storage, new ids
                var now = sec.getStates().data;
                if (now != data) {
                    data = now;
                    Arrays.fill(rock, (byte) 0);
                }
            }
            data.storage().set(i, airId);
            sec.nonEmptyBlockCount--;
        }
    }

    private static Noise.Cell3[] octaves(long seed, int n) {
        Noise.Cell3[] c = new Noise.Cell3[n];
        for (int o = 0; o < n; o++) c[o] = new Noise.Cell3(seed + o * 0x632BE59BD9B4E019L);
        return c;
    }

    private static double fbm3(Noise.Cell3[] oct, double x, double y, double z) {
        double s = 0, a = 1, n = 0;
        for (Noise.Cell3 c : oct) {
            s += a * c.at(x, y, z);
            n += a; a *= 0.5; x *= 2.03; y *= 2.03; z *= 2.03;
        }
        return s / n;
    }
}
