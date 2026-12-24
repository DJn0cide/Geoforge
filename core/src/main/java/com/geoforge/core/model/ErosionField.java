package com.geoforge.core.model;

import com.geoforge.core.math.Hash;
import com.geoforge.core.math.Noise;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Fine-grid hydraulic erosion. The land is cut into 512-block tiles; each tile (plus a 64-block margin) samples the
 * dry terrain on a 4-block grid and runs a deterministic water-droplet erosion simulation (Beyer 2015): drops follow
 * the slope, pick up sediment where they speed up and drop it where they slow down. The result is a height delta -
 * gullies and sharp spurs on slopes, debris fans where streams leave the hills, smoothed valley floors - blended
 * between overlapping tiles so no seam shows. Tiles are cached (bounded); everything is a pure function of the seed.
 */
public final class ErosionField {
    public static final int CELL = 4;                 // blocks per grid cell
    public static final int TILE = 128;               // cells per tile core (512 blocks)
    public static final int MARGIN = 16;              // cells of margin (64 blocks); a multiple of BLOCK, see sample()
    private static final int N = TILE + 2 * MARGIN;   // computed grid size
    private static final int MAX_TILES = 768;

    private final WorldModel model;
    private final long seed;
    private final ConcurrentHashMap<Long, Tile> tiles = new ConcurrentHashMap<>();
    private volatile int clock;              // advances with every tile built; stamps tiles for eviction
    private final ConcurrentHashMap<Long, float[]> blocks = new ConcurrentHashMap<>();
    private static final int MAX_BLOCKS = 8192;      // 2 KB each
    private final ThreadLocal<ColumnSampler> builders;

    ErosionField(WorldModel model) {
        this.model = model;
        this.seed = Hash.hash(model.settings.seed(), 0xE205L);
        this.builders = ThreadLocal.withInitial(() -> {
            ColumnSampler cs = new ColumnSampler(model, ColumnSampler.WORLD_MIN, ColumnSampler.WORLD_MAX);
            cs.noErosion = true;
            cs.dryOnly = true;
            return cs;
        });
    }

    /** Height delta (blocks) at a game position; 0 where no erosion applies. */
    public double delta(double gx, double gz) { return delta(gx, gz, new Cursor()); }

    /** Per-sampler memory of the last tiles used (columns come in runs). */
    static final class Cursor {
        private final int[] x = new int[4], z = new int[4];
        private final float[][] d = new float[4][];
    }

    double delta(double gx, double gz, Cursor cur) {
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
            int c = (tx & 1) | (tz & 1) << 1;
            float[] t = cur.d[c];
            if (t == null || cur.x[c] != tx || cur.z[c] != tz) { t = tile(tx, tz); cur.x[c] = tx; cur.z[c] = tz; cur.d[c] = t; }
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

    private static final int BLOCK = 16, BLOCKS = (N + BLOCK - 1) / BLOCK, PARTS = BLOCKS * BLOCKS;

    /** A tile and, while it is being built, the shared state of its build. */
    private static final class Tile {
        volatile float[] delta;
        volatile int used;
        float[] h = new float[N * N], strength = new float[N * N];
        final AtomicInteger next = new AtomicInteger(), left = new AtomicInteger(PARTS);
        final CompletableFuture<float[]> ready = new CompletableFuture<>();
    }

    /**
     * The tile, built on first use. Every thread that needs a tile under construction helps sampling its terrain (most
     * of the work) instead of waiting for it; whoever finishes the last part runs the simulation.
     */
    private float[] tile(int tx, int tz) {
        long key = ((long) tx << 32) ^ (tz & 0xFFFFFFFFL);
        Tile t = tiles.get(key);
        if (t == null) {
            if (tiles.size() >= MAX_TILES) evict();
            Tile fresh = new Tile();
            fresh.used = clock;
            t = tiles.putIfAbsent(key, fresh);
            if (t == null) t = fresh;
        }
        float[] d = t.delta;
        if (d != null) { int c = clock; if (t.used != c) t.used = c; return d; }
        int part;
        while ((part = t.next.getAndIncrement()) < PARTS) {
            try {
                sample(t, tx, tz, part);
            } catch (Throwable e) {
                tiles.remove(key, t);
                t.ready.completeExceptionally(e);
                throw e;
            }
            if (t.left.decrementAndGet() == 0) {
                try {
                    t.delta = erode(t.h, t.strength, tx, tz);
                } catch (Throwable e) {
                    tiles.remove(key, t);
                    t.ready.completeExceptionally(e);
                    throw e;
                }
                t.h = null; t.strength = null;
                t.used = ++clock;
                t.ready.complete(t.delta);
            }
        }
        return t.ready.join();
    }

    /** Make room: drop the quarter of the tiles that has not been used for longest. */
    private synchronized void evict() {
        if (tiles.size() < MAX_TILES) return;
        int[] ages = tiles.values().stream().filter(t -> t.delta != null).mapToInt(t -> t.used).sorted().toArray();
        if (ages.length == 0) return;
        int cut = ages[ages.length / 4];
        tiles.values().removeIf(t -> t.delta != null && t.used <= cut);
    }

    // ------------------------------------------------------------------ simulation
    private void sample(Tile t, int tx, int tz, int part) {
        int bx = part % BLOCKS * BLOCK, bz = part / BLOCKS * BLOCK;
        // blocks lie on one world-wide grid, so overlapping tiles share them
        int wx = (tx * TILE - MARGIN + bx) / BLOCK, wz = (tz * TILE - MARGIN + bz) / BLOCK;
        long key = ((long) wx << 32) ^ (wz & 0xFFFFFFFFL);
        float[] b = blocks.get(key);
        if (b == null) {
            ColumnSampler cs = builders.get();
            cs.prepare(wx * BLOCK * CELL, wz * BLOCK * CELL, BLOCK, CELL);
            b = new float[2 * BLOCK * BLOCK];
            System.arraycopy(cs.dryE, 0, b, 0, BLOCK * BLOCK);
            System.arraycopy(cs.erodibility, 0, b, BLOCK * BLOCK, BLOCK * BLOCK);
            // only the rim of a tile is used by its neighbours
            int ix = Math.floorMod(wx, TILE / BLOCK), iz = Math.floorMod(wz, TILE / BLOCK), last = TILE / BLOCK - 1;
            if (ix == 0 || iz == 0 || ix == last || iz == last) {
                if (blocks.size() > MAX_BLOCKS) blocks.clear();
                blocks.put(key, b);
            }
        }
        for (int z = 0; z < BLOCK; z++) {
            System.arraycopy(b, z * BLOCK, t.h, (bz + z) * N + bx, BLOCK);
            System.arraycopy(b, (BLOCK + z) * BLOCK, t.strength, (bz + z) * N + bx, BLOCK);
        }
    }

    private float[] erode(float[] h, float[] strength, int tx, int tz) {
        boolean anyLand = false;
        for (float v : h) if (v > 2) { anyLand = true; break; }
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
    private static final float W0, W1, W2, W4;                // the weights by squared distance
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
        W4 = BR_W[0]; W2 = BR_W[1]; W1 = BR_W[2]; W0 = BR_W[6];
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
                    if (i >= RADIUS && j >= RADIUS && i < N - RADIUS && j < N - RADIUS) sed = brush(h, k, amt, sed);
                    else for (int b = 0; b < BR_W.length; b++) {          // at the rim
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

    /** Takes amt off the cells within RADIUS of k, weighted by distance (row by row, the order counts: these are floating point sums). */
    private static double brush(float[] h, int k, double amt, double sed) {
        double w0 = amt * W0, w1 = amt * W1, w2 = amt * W2, w4 = amt * W4;
        sed = take(h, k - 2 * N, w4, sed);
        sed = take(h, k - N - 1, w2, sed); sed = take(h, k - N, w1, sed); sed = take(h, k - N + 1, w2, sed);
        sed = take(h, k - 2, w4, sed); sed = take(h, k - 1, w1, sed); sed = take(h, k, w0, sed); sed = take(h, k + 1, w1, sed); sed = take(h, k + 2, w4, sed);
        sed = take(h, k + N - 1, w2, sed); sed = take(h, k + N, w1, sed); sed = take(h, k + N + 1, w2, sed);
        return take(h, k + 2 * N, w4, sed);
    }

    private static double take(float[] h, int k, double w, double sed) {
        double v = h[k], t = v < w ? Math.max(0, v) : w;
        h[k] = (float) (v - t);
        return sed + t;
    }

    private static void deposit(float[] h, int k, double fx, double fz, double amt) {
        h[k] += amt * (1 - fx) * (1 - fz);
        h[k + 1] += amt * fx * (1 - fz);
        h[k + N] += amt * (1 - fx) * fz;
        h[k + N + 1] += amt * fx * fz;
    }

    /** Drop all cached tiles (settings change). */
    public void clear() { tiles.clear(); blocks.clear(); }

    @SuppressWarnings("unused")
    private static double smooth(double v) { return Noise.smoothstep(0, 1, v); }
}
