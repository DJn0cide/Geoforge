package com.geoforge.core.model;

import com.geoforge.core.math.Hash;

/**
 * Where weather systems and shower cells stand at a time: two tileable noise maps from the seed, carried by the wind, each used twice (the second time turned and larger, so no
 * repeat shows). A pure function; any thread. What becomes of them is {@link Weather}'s business.
 */
public final class WeatherPattern {
    /** Blocks per repeat of the map: systems are about a quarter of it, cells (showers, storms) 2 to 8 km wide. */
    public static final double SYSTEM_BLOCKS = 160_000, CELL_BLOCKS = 24_000;
    /** How long a pattern lives before it has faded into a new one, seconds. */
    public static final double LIFETIME_S = 2400;

    private static final int N = 256, MASK = N - 1, CDF_N = 256;

    private final long seed;
    private final float[] systems, cells, cdf = new float[CDF_N + 1];

    public WeatherPattern(long worldSeed) {
        seed = worldSeed ^ 0x5EA7_4E2L;
        systems = noiseMap(seed, 4);
        cells = noiseMap(seed ^ 0xCE11L, 8);
        // the blend of the maps is not evenly spread over 0..1: measured once, so rank() can make it so and "rains 20 % of the time" is 20 %
        float[] v = new float[16384];
        Hash.Rng r = new Hash.Rng(seed ^ 0xCDFL);
        for (int i = 0; i < v.length; i++) {
            double x = (r.nextDouble() - 0.5) * 4e6, z = (r.nextDouble() - 0.5) * 4e6, t = r.nextDouble() * 1e7, wx = (r.nextDouble() - 0.5) * 16, wz = (r.nextDouble() - 0.5) * 3;
            v[i] = (float) blend(systems(x, z, wx, wz, t), cells(x, z, wx, wz, t));
        }
        java.util.Arrays.sort(v);
        for (int k = 0; k <= CDF_N; k++) cdf[k] = v[Math.min(v.length - 1, (int) ((long) k * (v.length - 1) / CDF_N))];
    }

    private static double blend(double systems, double cells) { return 0.7 * systems + 0.3 * cells; }

    /** Weather systems, 0 (settled) to 1 (the middle of a low). The wind is the steady one of the place, in blocks a second. */
    public double systems(double x, double z, double windX, double windZ, double seconds) { return systems(windX, windZ, seconds).at(x, z); }

    /** Cells within them, 0 to 1; a little faster than the systems. */
    public double cells(double x, double z, double windX, double windZ, double seconds) { return cells(windX, windZ, seconds).at(x, z); }

    /** The same for many places with one wind at one time. */
    Drift systems(double windX, double windZ, double seconds) { return new Drift(systems, windX, windZ, phase(seconds), SYSTEM_BLOCKS, 0); }
    Drift cells(double windX, double windZ, double seconds) { return new Drift(cells, windX * 1.3, windZ * 1.3, phase(seconds), CELL_BLOCKS, 1); }

    /** Both together, evenly spread: a share p of all places and times lies below p. */
    public double rank(double systems, double cells) {
        double x = blend(systems, cells);
        if (x <= cdf[0]) return 0;
        if (x >= cdf[CDF_N]) return 1;
        int lo = 0, hi = CDF_N;
        while (hi - lo > 1) { int mid = (lo + hi) >>> 1; if (cdf[mid] <= x) lo = mid; else hi = mid; }
        double span = cdf[hi] - cdf[lo];
        return (lo + (span > 0 ? (x - cdf[lo]) / span : 0)) / CDF_N;
    }

    /** The mean of two maps is flatter than one: contrast restored. */
    private static double stretch(double sumOfTwo) { return clamp01(0.5 + (sumOfTwo * 0.5 - 0.5) * 1.414); }

    /** Per-time constants of the drifting layers (age, weight, offsets of both generations of the 4 layers). */
    private static final class Phase {
        final double seconds;
        final double[] age = new double[2 * LAYERS], w = new double[2 * LAYERS], ox = new double[2 * LAYERS], oz = new double[2 * LAYERS], norm = new double[LAYERS];
        Phase(double seconds) { this.seconds = seconds; }
    }

    /** Systems twice, cells twice. */
    private static final int LAYERS = 4;
    private volatile Phase phase;

    private Phase phase(double seconds) {
        Phase p = phase;
        if (p != null && p.seconds == seconds) return p;
        p = new Phase(seconds);
        for (int layer = 0; layer < LAYERS; layer++) {
            double w2 = 0;
            for (int j = 0; j < 2; j++) {
                int k = layer * 2 + j;
                double tj = seconds / LIFETIME_S + 0.5 * j;
                long gen = (long) Math.floor(tj);
                p.age[k] = (tj - gen) * LIFETIME_S;
                p.w[k] = Math.sin(Math.PI * (tj - gen));
                long hh = Hash.hash(seed + layer * 7919L + j * 104729L, gen);
                p.ox[k] = Hash.unit(hh) * N;
                p.oz[k] = Hash.unit(Hash.mix(hh)) * N;
                w2 += p.w[k] * p.w[k];
            }
            p.norm[layer] = 1 / Math.max(1e-6, Math.sqrt(w2));    // keep the contrast of one map while two cross-fade
        }
        phase = p;
        return p;
    }

    /**
     * A noise map drifting with the wind, used twice. Two overlapping generations, each living LIFETIME_S and fading in and out,
     * so patterns are born, drift and die instead of being sheared forever by winds that differ between latitudes.
     */
    static final class Drift {
        private final float[] map;
        private final double sc, turned, norm, turnedNorm, w0, w1, tw0, tw1, x0, z0, x1, z1, tx0, tz0, tx1, tz1, ox0, oz0, ox1, oz1, tox0, toz0, tox1, toz1;

        private Drift(float[] map, double u, double v, Phase p, double period, int layer) {
            this.map = map;
            sc = N / period;
            turned = N / (period * 1.618);
            int k = layer * 2, t = (layer + 2) * 2;
            norm = p.norm[layer]; turnedNorm = p.norm[layer + 2];
            w0 = p.w[k]; w1 = p.w[k + 1]; tw0 = p.w[t]; tw1 = p.w[t + 1];
            x0 = u * p.age[k]; z0 = v * p.age[k]; x1 = u * p.age[k + 1]; z1 = v * p.age[k + 1];
            tx0 = u * p.age[t]; tz0 = v * p.age[t]; tx1 = u * p.age[t + 1]; tz1 = v * p.age[t + 1];
            ox0 = p.ox[k]; oz0 = p.oz[k]; ox1 = p.ox[k + 1]; oz1 = p.oz[k + 1];
            tox0 = p.ox[t]; toz0 = p.oz[t]; tox1 = p.ox[t + 1]; toz1 = p.oz[t + 1];
        }

        double at(double x, double z) {
            double plain = w0 * (lookup(map, (x - x0) * sc + ox0, (z - z0) * sc + oz0) - 0.5) + w1 * (lookup(map, (x - x1) * sc + ox1, (z - z1) * sc + oz1) - 0.5);
            double ax = x - tx0, az = z - tz0, bx = x - tx1, bz = z - tz1;
            double turn = tw0 * (lookup(map, (COS_ROT * ax - SIN_ROT * az) * turned + tox0, (SIN_ROT * ax + COS_ROT * az) * turned + toz0) - 0.5)
                    + tw1 * (lookup(map, (COS_ROT * bx - SIN_ROT * bz) * turned + tox1, (SIN_ROT * bx + COS_ROT * bz) * turned + toz1) - 0.5);
            return stretch(clamp01(0.5 + plain * norm) + clamp01(0.5 + turn * turnedNorm));
        }
    }

    private static final double COS_ROT = Math.cos(0.65), SIN_ROT = Math.sin(0.65);

    private static double lookup(float[] m, double x, double z) {
        int i = (int) Math.floor(x), j = (int) Math.floor(z);
        double fx = x - i, fz = z - j;
        fx = fx * fx * (3 - 2 * fx);
        fz = fz * fz * (3 - 2 * fz);
        int i0 = i & MASK, j0 = j & MASK, i1 = (i + 1) & MASK, j1 = (j + 1) & MASK;
        double a = m[j0 * N + i0] + (m[j0 * N + i1] - m[j0 * N + i0]) * fx;
        double b = m[j1 * N + i0] + (m[j1 * N + i1] - m[j1 * N + i0]) * fx;
        return a + (b - a) * fz;
    }

    /**
     * Tileable fractal value noise, N x N, with values spread evenly over 0..1 (rank-equalised), so a threshold of
     * 1 - p is crossed by a share p of the map: rain frequencies can be set directly.
     */
    static float[] noiseMap(long seed, int baseCells) {
        float[] out = new float[N * N];
        double amp = 1;
        for (int oct = 0, cellsPer = baseCells; oct < 5 && cellsPer <= N; oct++, cellsPer *= 2, amp *= 0.5) {
            int size = N / cellsPer;
            for (int z = 0; z < N; z++) for (int x = 0; x < N; x++) {
                int ci = x / size, cj = z / size;
                double fx = (x % size + 0.5) / size, fz = (z % size + 0.5) / size;
                fx = fx * fx * (3 - 2 * fx);
                fz = fz * fz * (3 - 2 * fz);
                double v00 = lattice(seed, oct, ci % cellsPer, cj % cellsPer), v10 = lattice(seed, oct, (ci + 1) % cellsPer, cj % cellsPer);
                double v01 = lattice(seed, oct, ci % cellsPer, (cj + 1) % cellsPer), v11 = lattice(seed, oct, (ci + 1) % cellsPer, (cj + 1) % cellsPer);
                double a = v00 + (v10 - v00) * fx, b = v01 + (v11 - v01) * fx;
                out[z * N + x] += (float) (amp * (a + (b - a) * fz));
            }
        }
        // rank-equalise to a uniform 0..1 distribution
        Integer[] idx = new Integer[N * N];
        for (int i = 0; i < idx.length; i++) idx[i] = i;
        final float[] src = out;
        java.util.Arrays.sort(idx, (p, q) -> Float.compare(src[p], src[q]));
        float[] eq = new float[N * N];
        for (int r = 0; r < idx.length; r++) eq[idx[r]] = (r + 0.5f) / idx.length;
        return eq;
    }

    private static double lattice(long seed, int oct, int i, int j) {
        return Hash.unit(Hash.hash(seed + oct * 31L, i, j));
    }

    private static double clamp01(double x) { return x < 0 ? 0 : x > 1 ? 1 : x; }
}
