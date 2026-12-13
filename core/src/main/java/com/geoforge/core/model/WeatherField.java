package com.geoforge.core.model;

import com.geoforge.core.math.Hash;

/**
 * Local weather at any world column and time: where it rains, where storms build, how damp the air is right now.
 * Two small tileable noise maps (weather systems and convective cells), built once from the seed, drift across the
 * world with latitude-band winds; the climate model's heat and humidity decide how much of that noise becomes rain
 * and storm at each place (deserts rarely, rainforests often; storms only in hot, humid air).
 *
 * The primary output is the <b>weather float</b> {@link Sample#weather} 0..1, in four bands: 0-0.5 clear (rising
 * cloud cover towards 0.5), 0.5-0.7 light rain, 0.7-0.9 rain, 0.9-1 storm. Rain intensity, storm strength and sky
 * cover are derived from it; the frontal factor, wind aloft, water share and vegetation feed the renderer's cloud
 * and fog maps.
 *
 * The result is a pure function of seed, position and game time, so every client and the server agree without any
 * syncing. Sampling is a handful of texture lookups (no noise evaluated live). What the sky looks like (cloud
 * shapes, fog) is left to the renderer, which derives it from these values.
 */
public final class WeatherField {
    /** Weather systems (fronts, rainy regions, clear spells): blocks per noise-map repeat; systems are ~1/4 of it. */
    public static final double SYSTEM_BLOCKS = 160_000;
    /** Convective cells (shower groups, storm cells, ~2-8 km), blocks per noise-map repeat. */
    public static final double CELL_BLOCKS = 24_000;
    /** How long a weather pattern lives before it fades into a new one, seconds (two Minecraft days). */
    public static final double LIFETIME_S = 2 * 1200;

    private static final int N = 256, MASK = N - 1;

    /** Lower edges of the weather bands (light rain, rain, storm); below the first it is dry. */
    public static final double LIGHT_RAIN = 0.5, RAIN = 0.7, STORM = 0.9;
    public static final String[] BAND_NAMES = {"clear", "light rain", "rain", "storm"};

    /** Band of a weather float: 0 clear, 1 light rain, 2 rain, 3 storm. */
    public static int band(double w) { return w < LIGHT_RAIN ? 0 : w < RAIN ? 1 : w < STORM ? 2 : 3; }

    /** How far ahead (seconds of drift) the frontal factor looks for incoming weather systems. */
    private static final double FRONT_LEAD_S = 1800;
    /** Half-width of the area (blocks) over which the water share is measured. */
    private static final double WATER_RADIUS = 600;

    /** One sample: what the renderer reads. */
    public static final class Sample {
        /** The weather float 0..1: 0-0.5 clear, 0.5-0.7 light rain, 0.7-0.9 rain, 0.9-1 storm. */
        public double weather;
        /** Sky cover 0 (blue sky) .. 1 (overcast). Rises through the clear band; varies on its own so overcast does
         *  not always mean rain; 1 wherever it rains. */
        public double cloudiness;
        /** Frontal factor 0..1: high under and ahead of large weather systems (where sheets of high cloud spread). */
        public double frontal;
        /** Air temperature near the ground, deg C (a little cooler under rain). */
        public double temperatureC;
        /** Relative humidity 0..1: the climate's humidity, raised under weather systems and lowered in clear spells. */
        public double humidity;
        /** Rain (or snow, below freezing) intensity 0..1. */
        public double precipitation;
        /** Convective storm strength 0..1. */
        public double storm;
        /** Wind at low cloud level, blocks per second (world X / Z). */
        public double windX, windZ;
        /** Wind high up (jet-stream level, for high cloud), blocks per second. Mostly westerly, strongest at mid latitudes. */
        public double windHighX, windHighZ;
        /** Regional ground level (block Y, smooth macro terrain; the water surface over the sea). */
        public double groundY;
        /** Share of open water (sea, lakes, wide rivers) within about 600 blocks, 0..1. */
        public double waterFraction;
        /** Density of tree cover 0..1 from climate (warmth, wetness, treeline), 0 over water. */
        public double vegetation;
        /** Convective potential 0..1 (warm humid unstable air, strong cells; 1 in storms), without the daily cycle. */
        public double instability;
        /** Capping inversion strength 0..1: cool seas (marine layer), subtropical highs, polar air; weak where it rains. */
        public double inversion;
    }

    private final WorldModel model;
    private final float[] systems, cells;
    private final long seed;

    public WeatherField(WorldModel model) {
        this.model = model;
        this.seed = model.settings.seed() ^ 0x5EA7_4E2L;
        this.systems = noiseMap(seed, 4);
        this.cells = noiseMap(seed ^ 0xCE11L, 8);
        // the blend of drifting maps is not evenly spread over 0..1 any more: measure its distribution once and
        // flatten it again (so "rains 20% of the time" means 20%)
        float[] v = new float[16384];
        Hash.Rng r = new Hash.Rng(seed ^ 0xCDFL);
        for (int i = 0; i < v.length; i++) {
            double gx = (r.nextDouble() - 0.5) * 4e6, gz = (r.nextDouble() - 0.5) * 4e6, t = r.nextDouble() * 1e7;
            double u = (r.nextDouble() - 0.5) * 16, w = (r.nextDouble() - 0.5) * 3;
            v[i] = (float) mixRaw(gx, gz, u, w, t);
        }
        java.util.Arrays.sort(v);
        for (int k = 0; k <= CDF_N; k++) cdf[k] = v[Math.min(v.length - 1, (int) ((long) k * (v.length - 1) / CDF_N))];
    }

    private static final int CDF_N = 256;
    private final float[] cdf = new float[CDF_N + 1];

    private double mixRaw(double gx, double gz, double u, double v, double seconds) {
        return 0.7 * systems(gx, gz, u, v, seconds) + 0.3 * cells(gx, gz, u, v, seconds);
    }

    // each layer = the same map sampled twice, the second time rotated ~37 degrees and 1.618x larger: the two repeats
    // never line up, so no grid pattern shows from afar. Contrast restored (the mean of two maps is flatter).
    private double systems(double gx, double gz, double u, double v, double seconds) {
        return stretch(drifting(systems, gx, gz, u, v, seconds, SYSTEM_BLOCKS, 0, 0)
                + drifting(systems, gx, gz, u, v, seconds, SYSTEM_BLOCKS * 1.618, 2, 0.65));
    }

    private double cells(double gx, double gz, double u, double v, double seconds) {
        return stretch(drifting(cells, gx, gz, u * 1.3, v * 1.3, seconds, CELL_BLOCKS, 1, 0)
                + drifting(cells, gx, gz, u * 1.3, v * 1.3, seconds, CELL_BLOCKS * 1.618, 3, 0.65));
    }

    private static double stretch(double sumOfTwo) { return clamp01(0.5 + (sumOfTwo * 0.5 - 0.5) * 1.414);
    }

    /** Raw blend value to its rank 0..1 (binary search in the measured quantiles). */
    private double flatten(double x) {
        if (x <= cdf[0]) return 0;
        if (x >= cdf[CDF_N]) return 1;
        int lo = 0, hi = CDF_N;
        while (hi - lo > 1) { int mid = (lo + hi) >>> 1; if (cdf[mid] <= x) lo = mid; else hi = mid; }
        double span = cdf[hi] - cdf[lo];
        return (lo + (span > 0 ? (x - cdf[lo]) / span : 0)) / CDF_N;
    }

    public WorldModel model() { return model; }

    /** Weather at game coordinates (blocks) and time (seconds of game time, = game ticks / 20). */
    public void sample(double gx, double gz, double seconds, Sample out) {
        MacroL0 l0 = model.l0;
        double mx = model.toMapX(gx), mz = model.toMapZ(gz);
        double elev = l0.elevation(mx, mz);
        double t = l0.temperature(mx, mz, Math.max(0, elev));
        double h = clamp01(l0.humidity(mx, mz));

        // wind by latitude band
        double lat = l0.latitude(mz);
        double a = Math.abs(lat), u, v;
        if (a < 30) { u = -6 * (1 - sq(a / 30)); v = 1.2 * Math.sin(Math.PI * a / 30); }       // trade winds (from the east, towards the equator)
        else if (a < 60) { u = 9 * Math.sin(Math.PI * (a - 30) / 30); v = -0.8 * Math.sin(Math.PI * (a - 30) / 30); }   // westerlies
        else { u = -4 * Math.sin(Math.PI * Math.min(1, (a - 60) / 30)); v = 0.6 * Math.sin(Math.PI * Math.min(1, (a - 60) / 30)); }   // polar easterlies
        u += 2.0;                                                    // a little mean drift so the trade/westerly boundary keeps moving
        if (lat < 0) v = -v;                                         // map z grows southwards: "towards the equator" flips
        // (v > 0 = southwards in the north)

        double big = systems(gx, gz, u, v, seconds);
        double cell = cells(gx, gz, u, v, seconds);
        double n = flatten(0.7 * big + 0.3 * cell);

        // weather float. How often it rains here (share of time above 0.5): deserts ~3%, temperate ~15-20%,
        // rainforest ~40%. The rank n is uniform, so its threshold 1 - pRain maps to 0.5; below it the clear band
        // (0..0.5), above it light rain and rain (0.5..0.89, heavy rain only in the wettest part of a system).
        double pRain = 0.02 + 0.45 * Math.pow(h, 1.5);
        double th = 1 - pRain;
        double w = n < th ? 0.5 * n / th : 0.5 + 0.39 * Math.pow((n - th) / (1 - th), 1.4);
        // storms: hot, humid air, at a strong cell inside an active system. s ramps 0..1 and lifts w towards
        // 0.5 + 0.5 s (storm band from s = 0.8): a ring of showers and rain around each storm core, no jumps.
        double conv = smoothstep(16, 28, t) * smoothstep(0.45, 0.8, h);
        double s = conv * smoothstep(0.70, 0.92, cell) * smoothstep(0.3, 0.6, big);
        if (s > 0) w = Math.max(w, w + (0.5 + 0.5 * s - w) * smoothstep(0, 0.25, s));
        w = clamp01(w);

        double rain = precipitationOf(w);
        out.weather = w;
        out.precipitation = rain;
        out.storm = clamp01((w - STORM) / (1 - STORM));
        // sky cover: rises through the clear band, with its own drifting variety (some grey days stay dry, some
        // nearly-raining spots still show blue gaps); overcast wherever it rains
        double variety = drifting(cells, gx, gz, u * 0.8, v * 0.8, seconds, CELL_BLOCKS * 3.1, 4, 0.3);
        out.cloudiness = w >= LIGHT_RAIN ? 1 : clamp01(smoothstep(0.1, 0.5, w) * (0.45 + 1.1 * variety));
        // frontal factor: large systems here now or arriving within ~1 h (the weather here in L seconds is the
        // pattern upwind by wind * L now): sheets of high cloud spread ahead of fronts
        double ahead = Math.max(systems(gx - u * FRONT_LEAD_S, gz - v * FRONT_LEAD_S, u, v, seconds),
                systems(gx - u * 2 * FRONT_LEAD_S, gz - v * 2 * FRONT_LEAD_S, u, v, seconds));
        out.frontal = smoothstep(0.5, 0.8, Math.max(big, 0.9 * ahead)) * (0.4 + 0.6 * smoothstep(0.1, 0.5, h));
        out.humidity = clamp01(h + 0.4 * (n - 0.5) + 0.2 * rain);
        out.temperatureC = t - 3.0 * rain;
        out.windX = u;
        out.windZ = v;
        // aloft: westerlies strengthen into the jet stream (~40 deg), weak easterlies over the tropics
        double jet = 14 * Math.exp(-sq((a - 40) / 16)) + 3 - 5 * Math.max(0, 1 - a / 20);
        out.windHighX = jet;
        out.windHighZ = 0.3 * v;
        // valley floor: the macro terrain is already smooth over several km (the sea surface over water)
        out.groundY = 63 + Math.max(0, elev);
        double water = waterFraction(mx, mz);
        out.waterFraction = water;
        out.vegetation = (1 - water) * l0.treeline(mx, mz, t) * smoothstep(0.15, 0.65, h);
        // convection: warm moist air, stronger under active cells, damped over open water (cooler surface)
        double cape = smoothstep(8, 28, t) * smoothstep(0.35, 0.85, h);
        out.instability = clamp01(cape * (0.4 + 0.6 * smoothstep(0.4, 0.9, cell)) * (1 - 0.5 * water) + out.storm);
        // inversions: sinking air of the subtropical highs, cool seas under warmer air, polar air; mixed out by
        // convection and by rain
        double subtropical = smoothstep(12, 20, a) * (1 - smoothstep(32, 40, a)) * (1 - 0.6 * big);
        double marine = water * smoothstep(24, 12, t);
        double polar = 0.6 * smoothstep(55, 70, a);
        out.inversion = clamp01(Math.max(subtropical, Math.max(marine, polar)) * (1 - out.instability)
                * (1 - smoothstep(0.5, 0.8, w)));
    }

    /** Rain intensity 0..1 of a weather float: 0 when clear, 0.1-0.35 light rain, 0.35-0.75 rain, 0.75-1 storm. */
    public static double precipitationOf(double w) {
        if (w < LIGHT_RAIN) return 0;
        if (w < RAIN) return 0.1 + 0.25 * (w - LIGHT_RAIN) / (RAIN - LIGHT_RAIN);
        if (w < STORM) return 0.35 + 0.4 * (w - RAIN) / (STORM - RAIN);
        return 0.75 + 0.25 * clamp01((w - STORM) / (1 - STORM));
    }

    /**
     * Share of open water around a map point: 3 x 3 probes WATER_RADIUS apart (sea from the macro elevation, lakes
     * and wide rivers from the L1 hydrology).
     */
    private double waterFraction(double mx, double mz) {
        MacroL0 l0 = model.l0;
        HydroL1 hy = model.hydro;
        double step = WATER_RADIUS * model.hScale();
        double sum = 0;
        for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) {
            double px = mx + dx * step, pz = mz + dz * step;
            double wet = smoothstep(2, -2, l0.elevation(px, pz));
            if (wet < 1 && hy != null) {
                int i = (int) Math.floor(px / hy.cellSize), j = (int) Math.floor(pz / hy.cellSize);
                if (hy.lake(i, j) >= 0) wet = 1;
                else {
                    int r = hy.river(i, j);
                    if (r != 0) wet = Math.max(wet, Math.min(1, HydroL1.width(r) / (double) hy.cellSize));
                }
            }
            sum += wet;
        }
        return sum / 9;
    }

    /** Per-time constants of the drifting layers (age, weight, offsets of both generations of the 4 layers). */
    private static final class Phase {
        final double seconds;
        final double[] age = new double[2 * LAYERS], w = new double[2 * LAYERS], ox = new double[2 * LAYERS], oz = new double[2 * LAYERS], norm = new double[LAYERS];
        Phase(double seconds) { this.seconds = seconds; }
    }

    /** Drifting layers: systems x2, cells x2, sky-cover variety (4); 5 is spare. */
    private static final int LAYERS = 6;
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
     * A noise map drifting with the wind. Two overlapping generations, each living LIFETIME_S and fading in and out,
     * so patterns are born, drift and die instead of being sheared forever by winds that differ between latitudes.
     */
    private double drifting(float[] map, double gx, double gz, double u, double v, double seconds, double period, int layer, double rot) {
        Phase p = phase(seconds);
        double cr = rot == 0 ? 1 : COS_ROT, sr = rot == 0 ? 0 : SIN_ROT, sc = N / period;
        double acc = 0;
        for (int j = 0; j < 2; j++) {
            int k = layer * 2 + j;
            double qx = gx - u * p.age[k], qz = gz - v * p.age[k];
            acc += p.w[k] * (lookup(map, (cr * qx - sr * qz) * sc + p.ox[k], (sr * qx + cr * qz) * sc + p.oz[k]) - 0.5);
        }
        return clamp01(0.5 + acc * p.norm[layer]);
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

    private static double sq(double x) { return x * x; }
    private static double clamp01(double x) { return x < 0 ? 0 : x > 1 ? 1 : x; }
    private static double smoothstep(double e0, double e1, double x) {
        double t = clamp01((x - e0) / (e1 - e0));
        return t * t * (3 - 2 * t);
    }
}
