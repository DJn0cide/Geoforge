package com.geoforge.core.model;

import com.geoforge.core.math.Hash;
import com.geoforge.core.math.Noise;

import java.util.concurrent.ConcurrentHashMap;

/**
 * Fine-grid hydraulic erosion. The land is cut into 512-block tiles; each tile (plus a 96-block margin) samples the
 * dry terrain on a 4-block grid and runs a deterministic water-droplet erosion simulation (Beyer 2015): drops follow
 * the slope, pick up sediment where they speed up and drop it where they slow down. The result is a height delta -
 * gullies and sharp spurs on slopes, debris fans where streams leave the hills, smoothed valley floors - blended
 * between overlapping tiles so no seam shows. Tiles are cached (bounded); everything is a pure function of the seed.
 */
public final class ErosionField {
    public static final int CELL = 4;                 // blocks per grid cell
    public static final int TILE = 128;               // cells per tile core (512 blocks)
    public static final int MARGIN = 24;              // cells of margin (96 blocks)
    private static final int N = TILE + 2 * MARGIN;   // computed grid size
    private static final int MAX_TILES = 768;

    private final WorldModel model;
    private final long seed;
    private final ConcurrentHashMap<Long, float[]> tiles = new ConcurrentHashMap<>();
    private final ThreadLocal<ColumnSampler> builders;

    ErosionField(WorldModel model) {
        this.model = model;
        this.seed = Hash.hash(model.settings.seed(), 0xE205L);
        this.builders = ThreadLocal.withInitial(() -> {
            ColumnSampler cs = new ColumnSampler(model, -944, 1568);
            cs.noErosion = true;
            return cs;
        });
    }

    /** Height delta (blocks) at a game position; 0 where no erosion applies. */
    public double delta(double gx, double gz) {
        // tiles overlap by 2*MARGIN cells; weight each covering tile by a ramp across its margin
        double cx = gx / CELL, cz = gz / CELL;
        int t0x = (int) Math.floor((cx - MARGIN) / TILE), t1x = (int) Math.floor((cx + MARGIN) / TILE);
        int t0z = (int) Math.floor((cz - MARGIN) / TILE), t1z = (int) Math.floor((cz + MARGIN) / TILE);
        double sum = 0, wsum = 0;
        for (int tz = t0z; tz <= t1z; tz++) for (int tx = t0x; tx <= t1x; tx++) {
            double lx = cx - (tx * TILE - MARGIN), lz = cz - (tz * TILE - MARGIN);   // local cell coords in grid
            if (lx < 0 || lz < 0 || lx > N - 1 || lz > N - 1) continue;
            double wx = Math.min(1, Math.min(lx, N - 1 - lx) / (2.0 * MARGIN)), wz = Math.min(1, Math.min(lz, N - 1 - lz) / (2.0 * MARGIN));
            double w = wx * wz;
            if (w <= 0) continue;
            float[] t = tile(tx, tz);
            if (t == null) continue;
            sum += w * bilinear(t, lx, lz);
            wsum += w;
        }
        return wsum > 0 ? sum / wsum : 0;
    }

    private static double bilinear(float[] a, double x, double z) {
        int i = Math.min(N - 2, (int) x), j = Math.min(N - 2, (int) z);
        double fx = x - i, fz = z - j;
        int k = j * N + i;
        return (a[k] * (1 - fx) + a[k + 1] * fx) * (1 - fz) + (a[k + N] * (1 - fx) + a[k + N + 1] * fx) * fz;
    }

    private float[] tile(int tx, int tz) {
        long key = ((long) tx << 32) ^ (tz & 0xFFFFFFFFL);
        float[] t = tiles.get(key);
        if (t != null) return t;
        if (tiles.size() > MAX_TILES) tiles.clear();
        return tiles.computeIfAbsent(key, k -> build(tx, tz));
    }

    // ------------------------------------------------------------------ simulation
    private float[] build(int tx, int tz) {
        ColumnSampler cs = builders.get();
        int gx0 = (tx * TILE - MARGIN) * CELL, gz0 = (tz * TILE - MARGIN) * CELL;
        float[] h = new float[N * N];
        float[] strength = new float[N * N];
        boolean anyLand = false;
        for (int bz = 0; bz < N; bz += 16) for (int bx = 0; bx < N; bx += 16) {
            cs.prepare(gx0 + bx * CELL, gz0 + bz * CELL, 16, CELL);
            for (int z = 0; z < 16 && bz + z < N; z++) for (int x = 0; x < 16 && bx + x < N; x++) {
                int k = z * 16 + x, o = (bz + z) * N + bx + x;
                h[o] = cs.dryE[k];
                strength[o] = cs.erodibility[k];
                if (cs.dryE[k] > 2) anyLand = true;
            }
        }
        float[] delta = new float[N * N];
        if (!anyLand) return delta;
        float[] h0 = h.clone();
        simulate(h, strength, Hash.hash(seed, tx, tz));
        for (int k = 0; k < delta.length; k++) delta[k] = h[k] - h0[k];
        // light blur: droplet erosion leaves pits a few cells wide
        float[] b = new float[N * N];
        for (int z = 1; z < N - 1; z++) for (int x = 1; x < N - 1; x++) {
            int k = z * N + x;
            b[k] = (4 * delta[k] + delta[k - 1] + delta[k + 1] + delta[k - N] + delta[k + N]) / 8f;
        }
        for (int k = 0; k < b.length; k++) b[k] = Math.max(-45f, Math.min(25f, b[k]));
        return b;
    }

    private static final int RADIUS = 2;
    private static final int[] BR_DX, BR_DZ;
    private static final float[] BR_W;
    static {
        int n = 0;
        for (int z = -RADIUS; z <= RADIUS; z++) for (int x = -RADIUS; x <= RADIUS; x++) if (x * x + z * z <= RADIUS * RADIUS) n++;
        BR_DX = new int[n]; BR_DZ = new int[n]; BR_W = new float[n];
        int i = 0; float tot = 0;
        for (int z = -RADIUS; z <= RADIUS; z++) for (int x = -RADIUS; x <= RADIUS; x++) {
            double d = Math.sqrt(x * x + z * z);
            if (d > RADIUS) continue;
            BR_DX[i] = x; BR_DZ[i] = z; BR_W[i] = (float) (1 - d / (RADIUS + 0.5)); tot += BR_W[i]; i++;
        }
        for (int k = 0; k < n; k++) BR_W[k] /= tot;
    }

    /** Droplet hydraulic erosion on a height grid (blocks), cells CELL blocks apart. */
    private static void simulate(float[] h, float[] strength, long seed) {
        final double inertia = 0.06, capFactor = 5.5, minCap = 0.02, erodeRate = 0.35, depositRate = 0.25,
                evaporate = 0.025, gravity = 4, maxSteps = 56;
        int drops = (int) (N * N * 0.9);
        long s = seed;
        for (int d = 0; d < drops; d++) {
            s = Hash.mix(s + 0x9E3779B97F4A7C15L);
            double x = 1 + (N - 3) * ((s >>> 11) * 0x1.0p-53);
            s = Hash.mix(s);
            double z = 1 + (N - 3) * ((s >>> 11) * 0x1.0p-53);
            int ki = (int) z * N + (int) x;
            if (h[ki] <= 0.5) continue;                       // sea: no drops start there
            double dx = 0, dz = 0, speed = 1, water = 1, sed = 0;
            for (int step = 0; step < maxSteps; step++) {
                int i = (int) x, j = (int) z;
                double fx = x - i, fz = z - j;
                int k = j * N + i;
                // height and gradient (bilinear)
                double h00 = h[k], h10 = h[k + 1], h01 = h[k + N], h11 = h[k + N + 1];
                double gx = (h10 - h00) * (1 - fz) + (h11 - h01) * fz;
                double gz = (h01 - h00) * (1 - fx) + (h11 - h10) * fx;
                double hOld = h00 * (1 - fx) * (1 - fz) + h10 * fx * (1 - fz) + h01 * (1 - fx) * fz + h11 * fx * fz;
                dx = dx * inertia - gx * (1 - inertia);
                dz = dz * inertia - gz * (1 - inertia);
                double len = Math.sqrt(dx * dx + dz * dz);
                if (len < 1e-9) break;
                dx /= len; dz /= len;
                x += dx; z += dz;
                if (x < 1 || z < 1 || x >= N - 2 || z >= N - 2) break;
                int i2 = (int) x, j2 = (int) z;
                double fx2 = x - i2, fz2 = z - j2;
                int k2 = j2 * N + i2;
                double hNew = h[k2] * (1 - fx2) * (1 - fz2) + h[k2 + 1] * fx2 * (1 - fz2) + h[k2 + N] * (1 - fx2) * fz2 + h[k2 + N + 1] * fx2 * fz2;
                double dh = hNew - hOld;
                double str = strength[k];
                if (hNew <= 0) { // reached the sea: drop the load
                    deposit(h, k, fx, fz, sed);
                    break;
                }
                double cap = Math.max(-dh * speed * water * capFactor, minCap);
                if (sed > cap || dh > 0) {
                    double amt = dh > 0 ? Math.min(dh, sed) : (sed - cap) * depositRate;
                    sed -= amt;
                    deposit(h, k, fx, fz, amt);
                } else {
                    double amt = Math.min((cap - sed) * erodeRate * str, -dh);
                    for (int b = 0; b < BR_W.length; b++) {
                        int xx = i + BR_DX[b], zz = j + BR_DZ[b];
                        if (xx < 0 || zz < 0 || xx >= N || zz >= N) continue;
                        int kb = zz * N + xx;
                        double w = amt * BR_W[b];
                        double take = h[kb] < w ? Math.max(0, h[kb]) : w;
                        h[kb] -= take;
                        sed += take;
                    }
                }
                speed = Math.sqrt(Math.max(0, speed * speed - dh * gravity));
                water *= 1 - evaporate;
            }
        }
    }

    private static void deposit(float[] h, int k, double fx, double fz, double amt) {
        h[k] += amt * (1 - fx) * (1 - fz);
        h[k + 1] += amt * fx * (1 - fz);
        h[k + N] += amt * (1 - fx) * fz;
        h[k + N + 1] += amt * fx * fz;
    }

    /** Drop all cached tiles (settings change). */
    public void clear() { tiles.clear(); }

    @SuppressWarnings("unused")
    private static double smooth(double v) { return Noise.smoothstep(0, 1, v); }
}
