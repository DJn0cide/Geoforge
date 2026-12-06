package com.geoforge.core.model;

import com.geoforge.core.math.Hash;
import com.geoforge.core.math.Noise;
import com.geoforge.core.sim.PriorityFlood;
import com.geoforge.core.sim.TerrainFunctions;

/**
 * L2 runtime terrain: per-column surface height, water level and water kind, computed on demand from
 * the macro model (no cross-chunk state). NOT thread-safe: use one instance per thread.
 * All inputs/outputs in GAME coordinates (the spawn offset is applied internally).
 */
public final class ColumnSampler {
    public static final int SEA_Y = 63;
    public static final int NO_WATER = Integer.MIN_VALUE;
    public static final byte LAND = 0, OCEAN = 1, RIVER = 2, LAKE = 3, SALT_FLAT = 4, SALT_LAKE = 5, BEACH = 6;
    public static final int MAX = 16;

    private final WorldModel model;
    private final MacroL0 l0;
    private final HydroL1 hy;
    private final long seed, sDetail, sRidge, sMeander, sLake;
    private final int minY, maxY;

    // outputs (index = z * size + x)
    public final int[] surfaceY = new int[MAX * MAX];
    public final int[] waterY = new int[MAX * MAX];
    public final byte[] kind = new byte[MAX * MAX];
    /** Macro (pre-carving) elevation above sea, blocks. */
    public final float[] macroElev = new float[MAX * MAX];
    public int size, step, minX, minZ;

    // L1 node cache
    private int ni0, nj0, nw, nh;
    private double[] nodes = new double[64];

    // river segments: 9 points each
    private static final int PTS = 17;
    private int segCount;
    private double[] segX = new double[PTS * 64], segZ = new double[PTS * 64];
    private double[] segLevelA = new double[64], segLevelB = new double[64], segWA = new double[64], segWB = new double[64];
    private double[] segMinX = new double[64], segMaxX = new double[64], segMinZ = new double[64], segMaxZ = new double[64];

    public ColumnSampler(WorldModel model, int minY, int maxY) {
        this.model = model;
        this.l0 = model.l0;
        this.hy = model.hydro;
        this.seed = model.settings.seed();
        this.sDetail = Hash.hash(seed, 0x2D1L);
        this.sRidge = Hash.hash(seed, 0x2D2L);
        this.sMeander = Hash.hash(seed, 0x2D3L);
        this.sLake = Hash.hash(seed, 0x2D4L);
        this.minY = minY;
        this.maxY = maxY;
    }

    public WorldModel model() { return model; }

    /** Sample a size x size grid of columns starting at game (gx, gz) with the given block step. */
    public void prepare(int gx, int gz, int size, int step) {
        this.size = size;
        this.step = step;
        this.minX = gx;
        this.minZ = gz;
        double mx0 = model.toMapX(gx), mz0 = model.toMapZ(gz);
        double mx1 = mx0 + (size - 1) * step, mz1 = mz0 + (size - 1) * step;
        cacheNodes(mx0, mz0, mx1, mz1);
        gatherRivers(mx0, mz0, mx1, mz1);
        for (int zz = 0; zz < size; zz++) {
            for (int xx = 0; xx < size; xx++) {
                column(zz * size + xx, mx0 + xx * step, mz0 + zz * step);
            }
        }
    }

    /** Convenience single-column sample; returns surface y (results in index 0). */
    public int sampleColumn(int gx, int gz) {
        prepare(gx, gz, 1, 1);
        return surfaceY[0];
    }

    /** Datum (game y) for a position, quantised to 4 blocks. */
    public int datumY(int gx, int gz) {
        double d = l0.datum(model.toMapX(gx), model.toMapZ(gz));
        return SEA_Y + 4 * (int) Math.round(Math.max(0, d) / 4.0);
    }

    // ------------------------------------------------------------------ L1 nodes
    private void cacheNodes(double mx0, double mz0, double mx1, double mz1) {
        int cs = TerrainFunctions.L1_CELL;
        ni0 = Noise.fastFloor(mx0 / cs - 0.5) - 1;
        nj0 = Noise.fastFloor(mz0 / cs - 0.5) - 1;
        int ni1 = Noise.fastFloor(mx1 / cs - 0.5) + 2;
        int nj1 = Noise.fastFloor(mz1 / cs - 0.5) + 2;
        nw = ni1 - ni0 + 1;
        nh = nj1 - nj0 + 1;
        if (nodes.length < nw * nh) nodes = new double[nw * nh * 2];
        for (int j = 0; j < nh; j++)
            for (int i = 0; i < nw; i++)
                nodes[j * nw + i] = TerrainFunctions.l1Elevation(l0, seed, ni0 + i, nj0 + j);
    }

    private double node(int i, int j) {
        return nodes[(j - nj0) * nw + (i - ni0)];
    }

    private double l1Bicubic(double mx, double mz) {
        int cs = TerrainFunctions.L1_CELL;
        double gx = mx / cs - 0.5, gz = mz / cs - 0.5;
        int i = Noise.fastFloor(gx), j = Noise.fastFloor(gz);
        double tx = gx - i, tz = gz - j;
        double r0 = Noise.cubic(node(i - 1, j - 1), node(i, j - 1), node(i + 1, j - 1), node(i + 2, j - 1), tx);
        double r1 = Noise.cubic(node(i - 1, j), node(i, j), node(i + 1, j), node(i + 2, j), tx);
        double r2 = Noise.cubic(node(i - 1, j + 1), node(i, j + 1), node(i + 1, j + 1), node(i + 2, j + 1), tx);
        double r3 = Noise.cubic(node(i - 1, j + 2), node(i, j + 2), node(i + 1, j + 2), node(i + 2, j + 2), tx);
        return Noise.cubic(r0, r1, r2, r3, tz);
    }

    // ------------------------------------------------------------------ rivers
    private static final double REACH = 700;

    private void gatherRivers(double mx0, double mz0, double mx1, double mz1) {
        segCount = 0;
        int cs = TerrainFunctions.L1_CELL;
        int r = 3;
        int i0 = Noise.fastFloor(mx0 / cs) - r, i1 = Noise.fastFloor(mx1 / cs) + r;
        int j0 = Noise.fastFloor(mz0 / cs) - r, j1 = Noise.fastFloor(mz1 / cs) + r;
        for (int j = j0; j <= j1; j++) {
            for (int i = i0; i <= i1; i++) {
                int p = hy.river(i, j);
                if (p == 0) continue;
                int d = HydroL1.dir(p);
                int ri = i + PriorityFlood.DX[d], rj = j + PriorityFlood.DZ[d];
                double la = HydroL1.level(p), wa = HydroL1.width(p);
                double lb, wb;
                int rp = hy.river(ri, rj);
                if (rp != 0) { lb = HydroL1.level(rp); wb = HydroL1.width(rp); }
                else {
                    int lk = hy.lake(ri, rj);
                    if (lk >= 0) lb = Math.min(la, hy.lakeLevel[lk]);
                    else lb = Math.min(la, Math.max(0, TerrainFunctions.l1Elevation(l0, seed, ri, rj)));
                    wb = wa;
                }
                addSegment(i, j, ri, rj, la, Math.min(la, lb), wa, wb, mx0, mz0, mx1, mz1);
            }
        }
    }

    private void addSegment(int i, int j, int ri, int rj, double la, double lb, double wa, double wb,
                            double mx0, double mz0, double mx1, double mz1) {
        int cs = TerrainFunctions.L1_CELL;
        double ax = (i + 0.5) * cs, az = (j + 0.5) * cs, bx = (ri + 0.5) * cs, bz = (rj + 0.5) * cs;
        double reach = Math.max(wa, wb) * 0.5 + REACH;
        double len = Math.sqrt((bx - ax) * (bx - ax) + (bz - az) * (bz - az));
        // cull (meander amplitude bounded by ~0.35 len)
        double pad = reach + 0.35 * len;
        if (Math.max(ax, bx) + pad < mx0 || Math.min(ax, bx) - pad > mx1 || Math.max(az, bz) + pad < mz0 || Math.min(az, bz) - pad > mz1)
            return;
        if (segCount == segLevelA.length) growSegs();
        int base = segCount * PTS;
        segX[base] = ax; segZ[base] = az;
        segX[base + PTS - 1] = bx; segZ[base + PTS - 1] = bz;
        double slope = Math.max(0, la - lb) / len;
        double sin = 0.42 / (1.0 + slope * 60.0);
        long hsh = Hash.hash(sMeander, i, j);
        subdivide(base, 0, PTS - 1, sin, hsh, 1);
        double minx = 1e18, maxx = -1e18, minz = 1e18, maxz = -1e18;
        for (int p = 0; p < PTS; p++) {
            minx = Math.min(minx, segX[base + p]); maxx = Math.max(maxx, segX[base + p]);
            minz = Math.min(minz, segZ[base + p]); maxz = Math.max(maxz, segZ[base + p]);
        }
        segMinX[segCount] = minx - reach; segMaxX[segCount] = maxx + reach;
        segMinZ[segCount] = minz - reach; segMaxZ[segCount] = maxz + reach;
        segLevelA[segCount] = la; segLevelB[segCount] = lb;
        segWA[segCount] = wa; segWB[segCount] = wb;
        segCount++;
    }

    private void subdivide(int base, int a, int b, double sin, long hsh, int depth) {
        if (b - a < 2) return;
        int m = (a + b) >>> 1;
        double ax = segX[base + a], az = segZ[base + a], bx = segX[base + b], bz = segZ[base + b];
        double dx = bx - ax, dz = bz - az;
        double off = Hash.signed(Hash.hash(hsh, depth * 31 + m)) * sin * (depth == 1 ? 1.0 : 0.8);
        segX[base + m] = (ax + bx) * 0.5 - dz * off;
        segZ[base + m] = (az + bz) * 0.5 + dx * off;
        subdivide(base, a, m, sin, hsh, depth + 1);
        subdivide(base, m, b, sin, hsh, depth + 1);
    }

    private void growSegs() {
        int c = segLevelA.length * 2;
        segX = java.util.Arrays.copyOf(segX, c * PTS); segZ = java.util.Arrays.copyOf(segZ, c * PTS);
        segLevelA = java.util.Arrays.copyOf(segLevelA, c); segLevelB = java.util.Arrays.copyOf(segLevelB, c);
        segWA = java.util.Arrays.copyOf(segWA, c); segWB = java.util.Arrays.copyOf(segWB, c);
        segMinX = java.util.Arrays.copyOf(segMinX, c); segMaxX = java.util.Arrays.copyOf(segMaxX, c);
        segMinZ = java.util.Arrays.copyOf(segMinZ, c); segMaxZ = java.util.Arrays.copyOf(segMaxZ, c);
    }

    // ------------------------------------------------------------------ column
    private void column(int idx, double mx, double mz) {
        double base = l1Bicubic(mx, mz);
        macroElev[idx] = (float) base;
        double e = base + detail(mx, mz, base);
        int water = NO_WATER;
        byte k = LAND;

        // lakes
        int cs = TerrainFunctions.L1_CELL;
        double gx = mx / cs - 0.5, gz = mz / cs - 0.5;
        int i = Noise.fastFloor(gx), j = Noise.fastFloor(gz);
        double tx = gx - i, tz = gz - j;
        int l00 = hy.lake(i, j), l10 = hy.lake(i + 1, j), l01 = hy.lake(i, j + 1), l11 = hy.lake(i + 1, j + 1);
        if (l00 >= 0 || l10 >= 0 || l01 >= 0 || l11 >= 0) {
            int lake = Math.max(Math.max(l00, l10), Math.max(l01, l11));
            double wgt = 0;
            if (l00 == lake) wgt += (1 - tx) * (1 - tz);
            if (l10 == lake) wgt += tx * (1 - tz);
            if (l01 == lake) wgt += (1 - tx) * tz;
            if (l11 == lake) wgt += tx * tz;
            if (lake >= 0) {
                double wob = 0.12 * Noise.fbm(sLake, mx / 180.0, mz / 180.0, 3);
                double lk = wgt + wob;
                double lvl = hy.lakeLevel[lake];
                byte flags = hy.lakeFlags[lake];
                if (lk > 0.5) {
                    if (flags == HydroL1.FLAG_SALT_FLAT) {
                        e = lvl;
                        k = SALT_FLAT;
                    } else {
                        double depth = 1 + (lk - 0.5) * 2 * Math.min(40, Math.max(3, hy.lakeDepth[lake]));
                        e = Math.min(e, lvl - depth);
                        water = (int) lvl;
                        k = flags == HydroL1.FLAG_SALT_LAKE ? SALT_LAKE : LAKE;
                    }
                } else {
                    double target = lvl + 1 + (0.5 - lk) * 4;
                    if (e < target) e = Noise.lerp(e, target, Noise.smoothstep(0.0, 0.3, lk));
                }
            }
        }

        // rivers
        if (segCount > 0) {
            double bestD = 1e18, bestW = 0, bestHw = 0;
            for (int s = 0; s < segCount; s++) {
                if (mx < segMinX[s] || mx > segMaxX[s] || mz < segMinZ[s] || mz > segMaxZ[s]) continue;
                int base0 = s * PTS;
                double dmin = 1e18, tAt = 0;
                for (int p = 0; p < PTS - 1; p++) {
                    double ax = segX[base0 + p], az = segZ[base0 + p];
                    double bx = segX[base0 + p + 1], bz = segZ[base0 + p + 1];
                    double vx = bx - ax, vz = bz - az;
                    double l2 = vx * vx + vz * vz;
                    double t = l2 > 0 ? ((mx - ax) * vx + (mz - az) * vz) / l2 : 0;
                    t = t < 0 ? 0 : (t > 1 ? 1 : t);
                    double px = ax + vx * t - mx, pz = az + vz * t - mz;
                    double d2 = px * px + pz * pz;
                    if (d2 < dmin) { dmin = d2; tAt = (p + t) / (PTS - 1); }
                }
                double d = Math.sqrt(dmin);
                double wl = segLevelA[s] + (segLevelB[s] - segLevelA[s]) * tAt;
                double width = segWA[s] + (segWB[s] - segWA[s]) * tAt;
                double hw = width * 0.5;
                if (d < hw) {
                    double maxDepth = 1.5 + Math.sqrt(width) * 0.6;
                    double r = d / hw;
                    double bed = wl - 1 - maxDepth * (1 - r * r);
                    e = Math.min(e, bed);
                    if (k == LAND || k == RIVER) {
                        int wy = (int) Math.floor(wl);
                        if (water == NO_WATER || wy > water) water = wy;
                        k = RIVER;
                    }
                } else {
                    double slope = 0.08 + 1.2 / Math.sqrt(width);
                    double bank = wl + 1 + (d - hw) * slope;
                    if (e > bank) e = bank;
                }
                double dd = d - hw;
                if (dd < bestD) { bestD = dd; bestW = wl; bestHw = hw; }
            }
            // levee containment next to the nearest channel
            if (k != RIVER && k != LAKE && k != SALT_LAKE && bestD < 3 + bestHw * 0.5 && bestD >= 0) {
                double lev = Math.floor(bestW) + 1;
                if (e < lev) e = lev;
            }
        }

        // ocean
        if (water == NO_WATER && e < 0.0) {
            water = 0;
            k = OCEAN;
        } else if (k == LAND && e >= 0 && e < 3 && base < 2.5) {
            k = BEACH;
        }
        int y = SEA_Y + (int) Math.floor(e);
        if (y < minY + 6) y = minY + 6;
        if (y > maxY - 48) y = maxY - 48;
        surfaceY[idx] = y;
        waterY[idx] = water == NO_WATER ? NO_WATER : SEA_Y + water;
        if (water != NO_WATER && waterY[idx] <= y) { // water fully displaced by terrain
            waterY[idx] = NO_WATER;
            if (k == OCEAN || k == RIVER || k == LAKE || k == SALT_LAKE) k = LAND;
        }
        kind[idx] = k;
    }

    private double detail(double mx, double mz, double base) {
        double land = Noise.smoothstep(-20, 10, base);
        double amp = 2.0 + 0.045 * Math.max(0, base);
        double d = amp * Noise.fbm(sDetail, mx / 650.0, mz / 650.0, 5);
        double mtn = Noise.clamp((base - 180) / 500.0, 0, 1);
        if (mtn > 0) {
            d += mtn * 140.0 * (Noise.ridged(sRidge, mx / 2600.0, mz / 2600.0, 5) - 0.45);
        }
        return d * (0.35 + 0.65 * land);
    }
}
