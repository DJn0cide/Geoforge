package com.geoforge.mod.world;

import com.geoforge.core.math.Hash;
import com.geoforge.core.math.Noise;
import com.geoforge.core.math.Trig;
import com.geoforge.core.model.ColumnSampler;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;

/**
 * Lava tubes on the flanks of shield and strato volcanoes: drained lava channels a few blocks under the surface,
 * running from near the summit down the slope (Hawaii, Iceland, Lanzarote). Basalt-lined, with collapsed skylights.
 */
public final class LavaTubes {
    private LavaTubes() {}

    private static final BlockState AIR = Blocks.AIR.defaultBlockState(), BASALT = Blocks.BASALT.defaultBlockState(),
            SMOOTH = Blocks.SMOOTH_BASALT.defaultBlockState(), TUFF = Blocks.TUFF.defaultBlockState();

    public static void apply(GeoChunkGenerator gen, ChunkAccess chunk, ColumnSampler cs) {
        int bx = chunk.getPos().getMinBlockX(), bz = chunk.getPos().getMinBlockZ();
        cs.prepare(bx + 8, bz + 8, 1, 1);
        int nv = cs.volcanoCount();
        if (nv == 0) return;
        double[] vx = new double[nv], vz = new double[nv], vr = new double[nv];
        long[] vs = new long[nv];
        int used = 0;
        for (int v = 0; v < nv; v++) {
            if (cs.volcanoType(v) == 2) continue;                    // cinder cones: no tubes
            double x = cs.volcanoGameX(v), z = cs.volcanoGameZ(v), r = cs.volcanoRadius(v);
            if (Noise.hypot(bx + 8 - x, bz + 8 - z) > r + 24) continue;
            vx[used] = x; vz[used] = z; vr[used] = r; vs[used] = cs.volcanoSeed(v); used++;
        }
        if (used == 0) return;
        cs.prepare(bx, bz, 16, 1);
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        for (int v = 0; v < used; v++) {
            int tubes = 3 + (int) (Hash.unit(vs[v]) * 3);
            for (int t = 0; t < tubes; t++) {
                long th = Hash.hash(vs[v] ^ 0x70BEL, t, 0);
                double a0 = 2 * Math.PI * Hash.unit(th);
                for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
                    int k = z * 16 + x;
                    if (cs.kind[k] != ColumnSampler.LAND) continue;
                    double dx = bx + x - vx[v], dz = bz + z - vz[v];
                    double r = Noise.hypot(dx, dz);
                    double rr = r / vr[v];
                    if (rr < 0.12 || rr > 0.92) continue;
                    // the tube winds as it runs downslope
                    double a = a0 + 0.35 * Noise.fbm(th, rr * 3.0, 0.5, 2);
                    double lat = (-dx * Trig.sin(a) + dz * Trig.cos(a));        // signed distance from the tube line
                    double along = dx * Trig.cos(a) + dz * Trig.sin(a);
                    if (along <= 0) continue;
                    double rad = 3 + 1.5 * (0.5 + 0.5 * Noise.fbm(th ^ 1, rr * 8, 1.5, 1));
                    if (Math.abs(lat) > rad + 1) continue;
                    int surf = cs.surfaceY[k];
                    double depth = 7 + 5 * (0.5 + 0.5 * Noise.fbm(th ^ 2, rr * 5, 2.5, 1));
                    boolean skylight = Noise.fbm(th ^ 3, rr * 14, 3.5, 1) > 0.55 && Math.abs(lat) < rad * 0.8;
                    double cy = surf - depth;
                    double q = Math.abs(lat) / rad;
                    double half = q < 1 ? rad * 0.75 * Math.sqrt(1 - q * q) : 0;
                    int yLo = (int) Math.floor(cy - half * 0.7), yHi = (int) Math.ceil(cy + half);
                    if (skylight && q < 0.8) yHi = surf;
                    // lining: the shell around the void
                    for (int y = yLo - 1; y <= yHi + 1 && y <= surf; y++) {
                        p.set(bx + x, y, bz + z);
                        BlockState cur = chunk.getBlockState(p);
                        if (cur.isAir() || cur.getFluidState().isSource()) continue;
                        boolean inside = q < 1 && y >= yLo && y <= yHi;
                        if (inside) chunk.setBlockState(p, AIR, false);
                        else if (!skylight || y < surf - 1)
                            chunk.setBlockState(p, ((Hash.hash(th, bx + x, y, bz + z) >>> 61) & 3) == 0 ? SMOOTH : (q > 0.9 ? TUFF : BASALT), false);
                    }
                }
            }
        }
    }
}
