package com.geoforge.mod.compat.dh;

import com.geoforge.core.model.ColumnSampler;
import com.geoforge.core.model.WorldModel;
import com.geoforge.mod.biome.BiomePicker;
import com.geoforge.mod.world.Caverns;
import com.geoforge.mod.world.GeoChunkGenerator;
import com.geoforge.mod.world.Geothermal;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The deep caves as columns of rock and air, for far land seen from below ground (Farfield): the shapes {@link Caverns} carves, without a chunk. Lava lakes and
 * what covers the rock ({@link CaveLooks}) are there, the thin tunnels of vanilla's carvers are not. One instance per thread.
 */
public final class LodCaverns {
    private static final BlockState STONE = Blocks.STONE.defaultBlockState(), DEEPSLATE = Blocks.DEEPSLATE.defaultBlockState(), LAVA = Blocks.LAVA.defaultBlockState(),
            MAGMA = Blocks.MAGMA_BLOCK.defaultBlockState();
    private static final int CY = Caverns.CY, LOW = GeoChunkGenerator.MIN_Y + Caverns.FLOOR, Y0 = Math.floorDiv(LOW, CY) * CY;

    /** One chunk's caves on a lattice. */
    private static final class Part {
        int bx, bz, datum, top, ny, lava, magma;
        boolean any;
        float[] v = new float[0];
        BiomePicker.CaveSearch biomes;
    }

    private WorldModel model;
    private ColumnSampler cs;
    private Caverns.Field field;
    private CaveLooks looks;
    private Part[] parts = new Part[0];
    private final long[] keys = new long[1024];
    private final CaveLooks.Look[] known = new CaveLooks.Look[1024];
    private final int[] gaps = new int[2 * 256];

    /** n x n columns of step blocks from (x0, z0), row-major, bottom to top. n * step: a multiple of 16; step: 1, 2, 4 or 8. */
    public void fill(GeoChunkGenerator gen, int x0, int z0, int step, int n, LodColumns.Sink out) {
        WorldModel m = gen.model();
        long seed = m.settings.seed();
        if (model != m) {
            model = m;
            cs = new ColumnSampler(m, GeoChunkGenerator.MIN_Y, GeoChunkGenerator.MIN_Y + GeoChunkGenerator.HEIGHT);
            field = new Caverns.Field(seed);
            looks = new CaveLooks(seed);
            java.util.Arrays.fill(known, null);
        }
        int chunks = n * step / 16, apart = step == 1 ? 4 : step < 8 ? 8 : 16, nx = 16 / apart + 1, lat = nx * nx;
        cs.prepare(x0 + 4, z0 + 4, 2 * chunks, 8);                 // the ground, only to stay below it
        if (parts.length < chunks) { parts = new Part[chunks]; for (int i = 0; i < chunks; i++) parts[i] = new Part(); }
        int c = 0;
        for (int cz = 0; cz < chunks; cz++) {
            for (int cx = 0; cx < chunks; cx++) lattice(gen, m, seed, parts[cx], x0 + cx * 16, z0 + cz * 16, cz * 2 * 2 * chunks + cx * 2, 2 * chunks, apart, nx);
            for (int oz = 0; oz < 16 / step; oz++) for (int ox = 0; ox < n; ox++, c++) {
                Part p = parts[ox * step >> 4];
                int x = x0 + ox * step + (step >> 1), z = p.bz + oz * step + (step >> 1);
                column(p, x, z, step, apart, nx, lat, c, out);
            }
        }
    }

    private void lattice(GeoChunkGenerator gen, WorldModel m, long seed, Part p, int bx, int bz, int at, int row, int apart, int nx) {
        p.bx = bx; p.bz = bz;
        p.datum = cs.datumY(bx + 8, bz + 8);
        int low = Math.min(Math.min(cs.surfaceY[at], cs.surfaceY[at + 1]), Math.min(cs.surfaceY[at + row], cs.surfaceY[at + row + 1]));
        p.top = Math.min(Caverns.highest(low, p.datum), low - Caverns.ROOF);
        p.any = false;
        if (p.top <= LOW) return;
        p.ny = (Math.floorDiv(p.top, CY) * CY + CY - Y0) / CY + 1;
        if (p.v.length < nx * nx * p.ny) p.v = new float[nx * nx * p.ny];
        field.levels(p.datum, Y0, p.ny, apart == 4);
        for (int k = 0; k < nx; k++) for (int i = 0; i < nx; i++) p.any |= field.column(bx + i * apart, bz + k * apart, p.v, k * nx + i, nx * nx);
        if (!p.any) return;
        p.lava = Geothermal.lavaY(m, bx + 8, bz + 8);
        p.magma = p.lava == Integer.MIN_VALUE ? p.lava : Geothermal.magmaY(m, bx + 8, bz + 8);
        p.biomes = gen.geoBiomes().picker().new CaveSearch(seed, m.l0.seaTemperature(m.toMapX(bx + 8), m.toMapZ(bz + 8)), m.l0.humidity(m.toMapX(bx + 8), m.toMapZ(bz + 8)));
    }

    private void column(Part p, int x, int z, int step, int apart, int nx, int lat, int c, LodColumns.Sink out) {
        int n = 0;
        if (p.any) {
            int lx = x - p.bx, lz = z - p.bz, q = lz / apart * nx + lx / apart;
            float tx = lx % apart / (float) apart, tz = lz % apart / (float) apart;
            float[] v = p.v;
            boolean open = false;
            float lo = across(v, q, nx, tx, tz);
            for (int j = 0; j < p.ny - 1; j++) {
                float hi = across(v, q + (j + 1) * lat, nx, tx, tz);
                int y = Y0 + j * CY;
                if (lo > 0 || hi > 0) {
                    for (int yy = 0; yy < CY; yy++) {
                        boolean now = lo + (hi - lo) * (yy / (float) CY) > 0 && y + yy >= LOW && y + yy <= p.top;
                        if (now != open) { gaps[n++] = y + yy; open = now; }
                    }
                } else if (open) { gaps[n++] = y; open = false; }
                lo = hi;
            }
            if (open) gaps[n++] = Y0 + (p.ny - 1) * CY;
        }
        int least = step == 1 ? 3 : 4 * step;
        int from = GeoChunkGenerator.MIN_Y, slate = p.datum - 63;
        BlockState under = null;                                 // what hangs under the rock that starts at from
        for (int i = 0; i < n; i += 2) {
            int floor = gaps[i], roof = gaps[i + 1];
            if (roof - floor < least) continue;                  // too low to be seen from where columns are this wide
            CaveLooks.Look look = look(p, x, Math.max(floor, p.lava), z), above = look(p, x, Math.max(roof, p.lava), z);      // a hall is high enough for two
            int pool = floor;
            while (pool <= p.lava && pool < roof && pool - floor < 2 + (int) (6 * Math.min(1.0, (p.lava - pool) / 40.0))) pool++;       // as in Geothermal
            rock(out, c, from, floor, slate, under, pool > floor || step > 2 ? null : hot(p, x, floor, z) ? MAGMA : looks.floor(look, x, floor, z));
            if (pool > floor) out.segment(c, floor, pool, LAVA);
            int hang = pool < roof ? looks.hanging(above, x, roof, z, roof - pool) : 0;
            if (hang > 0) out.segment(c, roof - hang, roof, looks.lit(above, x, roof, z) ? above.lit() : above.hangs());
            under = step > 2 ? null : hot(p, x, roof, z) ? MAGMA : looks.roof(above, x, roof, z);
            from = roof;
        }
        rock(out, c, from, GeoChunkGenerator.MIN_Y + GeoChunkGenerator.HEIGHT, slate, under, null);
    }

    /** By the biome in the middle of a cube of 8 blocks: neighbours ask for the same ones, and a look is a hundred steps of arithmetic. */
    private CaveLooks.Look look(Part p, int x, int y, int z) {
        long key = (long) (x >> 3) << 36 ^ (long) (z >> 3 & 0xFFFFFFF) << 8 ^ (y >> 3 & 0xFF);
        int i = (x >> 3 & 7) | (z >> 3 & 7) << 3 | (y >> 3 & 15) << 6;
        if (known[i] != null && keys[i] == key) return known[i];
        keys[i] = key;
        return known[i] = looks.of(p.biomes.at(x & ~7 | 4, y & ~7 | 4, z & ~7 | 4, p.datum - y));
    }

    /** Hot rock, as common as Geothermal makes it. */
    private boolean hot(Part p, int x, int y, int z) {
        if (y > p.magma) return false;
        double t = Math.min(1.0, (p.magma - y) / (double) Math.max(1, p.magma - p.lava));
        return looks.chance(x, y, z) < Geothermal.magmaMax * (0.04 + 0.96 * t * t);
    }

    private static float across(float[] v, int q, int nx, float tx, float tz) {
        float a = v[q] + (v[q + 1] - v[q]) * tx, b = v[q + nx] + (v[q + nx + 1] - v[q + nx]) * tx;
        return a + (b - a) * tz;
    }

    /** Rock from one height to another; its lowest and its highest block may be of something else (null: rock, too). */
    private static void rock(LodColumns.Sink out, int c, int from, int to, int slate, BlockState low, BlockState high) {
        if (high != null && to - from > 1) to--; else high = null;
        if (low != null && to > from) out.segment(c, from, ++from, low);
        if (from < slate && from < to) out.segment(c, from, Math.min(to, slate), DEEPSLATE);
        if (Math.max(from, slate) < to) out.segment(c, Math.max(from, slate), to, STONE);
        if (high != null) out.segment(c, to, to + 1, high);
    }
}
