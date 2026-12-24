package com.geoforge.core.sim;

import com.geoforge.core.math.Hash;
import com.geoforge.core.math.Noise;

/**
 * Where the continents are: 5 to 7 landmasses with Earth's spread of sizes, each a bent chain of lobes that tapers to one end (South America,
 * Africa, India), kept apart by oceans except for a land bridge or two (Panama, Suez). Only the big picture: the crust noise of
 * {@link L0Sim} draws the coasts. Deterministic from the seed; read-only after construction. docs/files/L0Sim-and-Hydrology.md
 */
final class Continents {
    /** Shares of the land, largest first: roughly Eurasia, Africa, North America, South America, Australia, Greenland, a small one. */
    private static final double[] SHARE = {0.33, 0.20, 0.17, 0.13, 0.075, 0.05, 0.035};
    /** Value of the field in the open ocean. */
    static final double DEEP = -0.45, SHOAL = -0.07;

    private final int count;
    private final double[] cx, cz, size;
    private final int lobes;
    private final double[] lx, lz, lr, lc, ls, le;      // centre, radius, axis (cos, sin), stretch
    private final int[] owner;
    private final boolean[] bridge;                      // [a * count + b]: these two may touch

    Continents(long seed, double width, double height, double landFraction, int polar) {
        Hash.Rng rng = new Hash.Rng(Hash.hash(seed, 0xC047135L));
        count = 5 + (int) (rng.nextDouble() * 3);
        cx = new double[count]; cz = new double[count]; size = new double[count];
        double[] share = new double[count];
        double sum = 0;
        for (int c = 0; c < count; c++) sum += share[c] = SHARE[c] * rng.range(0.8, 1.25);
        double land = landFraction * width * height * 0.74;              // the land outside the polar caps
        // one hemisphere has more of the land, as on Earth
        double lean = (rng.nextDouble() < 0.5 ? -1 : 1) * rng.range(0.02, 0.09);
        for (int c = 0; c < count; c++) {
            size[c] = Math.sqrt(land * share[c] / sum / StrictMath.PI);
            double best = -1e18;
            double zr = Math.max(0.03, 0.30 - 0.55 * size[c] / height);
            for (int t = 0; t < 60; t++) {
                double x = rng.range(0.09, 0.91) * width, z = (0.5 + lean + rng.range(-zr, zr)) * height;
                // room for the sea around a polar continent; towards an open pole land may reach far up (Siberia, Canada)
                double north = z - 0.95 * size[c] - (polar == 1 || polar == 3 ? 0.19 : 0.09) * height;
                double south = height - z - 0.95 * size[c] - (polar == 0 || polar == 3 ? 0.19 : 0.09) * height;
                double edge = Math.min(x, width - x) - 1.4 * size[c];
                double gap = 1e18;
                for (int q = 0; q < c; q++) gap = Math.min(gap, Noise.hypot(x - cx[q], z - cz[q]) - 1.12 * (size[c] + size[q]));
                // oceans of uneven width: more than enough room is no better
                double score = Math.min(gap, rng.range(0.04, 0.22) * width) + 1.5 * Math.min(0, edge) + 1.5 * Math.min(0, north) + 1.5 * Math.min(0, south);
                if (score > best) { best = score; cx[c] = x; cz[c] = z; }
            }
        }
        bridge = new boolean[count * count];
        int bridges = (int) (rng.nextDouble() * 2.6);
        for (int b = 0; b < bridges; b++) {
            int ba = -1, bb = -1;
            double bd = 1e18;
            for (int p = 0; p < count; p++) for (int q = p + 1; q < count; q++) {
                double d = Noise.hypot(cx[p] - cx[q], cz[p] - cz[q]) - size[p] - size[q];
                if (!bridge[p * count + q] && d < bd) { bd = d; ba = p; bb = q; }
            }
            bridge[ba * count + bb] = bridge[bb * count + ba] = true;
        }
        int max = count * 8;
        lx = new double[max]; lz = new double[max]; lr = new double[max]; lc = new double[max]; ls = new double[max]; le = new double[max];
        owner = new int[max];
        int n = 0;
        for (int c = 0; c < count; c++) {
            // the spine: big continents lie more east to west (there is more room), the others any way; radius shrinks along it
            double a = c == 0 ? rng.range(-0.45, 0.45) : rng.range(-StrictMath.PI, StrictMath.PI);
            if (c == 0 && rng.nextDouble() < 0.5) a += StrictMath.PI;
            int k = c < 4 ? 3 + (int) (rng.nextDouble() * 2) : 2;
            double bend = rng.range(-0.5, 0.5), taper = rng.range(0.62, 0.9);
            double r = size[c] * (k == 2 ? 0.80 : 0.68), x = 0, z = 0, mx = 0, mz = 0, mw = 0;
            int first = n;
            for (int l = 0; l < k; l++) {
                n = lobe(n, c, x, z, r, a, rng.range(1.0, 1.35));
                mx += x * r * r; mz += z * r * r; mw += r * r;
                double nr = r * taper;
                a += bend + rng.range(-0.35, 0.35);
                double step = 0.7 * (r + nr);
                x += step * StrictMath.cos(a); z += step * StrictMath.sin(a);
                r = nr;
            }
            // peninsulas and shoulders: small lobes out of the side (India, Arabia, Iberia, Labrador)
            int side = c < 4 ? 2 + (int) (rng.nextDouble() * 3) : 1;
            for (int l = 0; l < side; l++) {
                int from = first + (int) (rng.nextDouble() * k);
                double pa = rng.range(-StrictMath.PI, StrictMath.PI), pr = size[c] * rng.range(0.24, 0.42);
                double d = lr[from] * 0.9 + pr * 0.5;
                n = lobe(n, c, lx[from] + d * StrictMath.cos(pa), lz[from] + d * StrictMath.sin(pa), pr, pa, rng.range(1.2, 1.9));
            }
            for (int l = first; l < n; l++) { lx[l] += cx[c] - mx / mw; lz[l] += cz[c] - mz / mw; }
        }
        lobes = n;
        // archipelagos off the coasts (Indonesia, the Caribbean, Japan, the Aegean): shoals the crust noise breaks into islands
        groups = 8 + (int) (rng.nextDouble() * 5);
        gx = new double[groups]; gz = new double[groups]; gr = new double[groups]; gc = new double[groups]; gs = new double[groups];
        for (int g = 0; g < groups; g++) {
            int c = (int) (rng.nextDouble() * count);
            double a = rng.range(-StrictMath.PI, StrictMath.PI), b = a + StrictMath.PI / 2 + rng.range(-0.6, 0.6);
            gr[g] = rng.range(0.035, 0.075) * width;
            double d = size[c] * rng.range(1.05, 1.35) + gr[g] * 0.7;
            gx[g] = cx[c] + d * StrictMath.cos(a); gz[g] = cz[c] + d * StrictMath.sin(a);
            gc[g] = StrictMath.cos(b); gs[g] = StrictMath.sin(b);
        }
    }

    private final int groups;
    private final double[] gx, gz, gr, gc, gs;

    private int lobe(int n, int c, double x, double z, double r, double angle, double stretch) {
        owner[n] = c; lx[n] = x; lz[n] = z; lr[n] = r; lc[n] = StrictMath.cos(angle); ls[n] = StrictMath.sin(angle); le[n] = Math.sqrt(stretch);
        return n + 1;
    }

    /** About 1 in the heart of a continent, 0 at its coast, {@link #DEEP} in the open ocean. {@code tmp}: count() values of scratch space. */
    double at(double x, double z, double scale, double[] tmp) {
        java.util.Arrays.fill(tmp, 0, count, -1e9);
        for (int l = 0; l < lobes; l++) {
            double dx = x - lx[l], dz = z - lz[l];
            double u = (dx * lc[l] + dz * ls[l]) / le[l], v = (dz * lc[l] - dx * ls[l]) * le[l];
            double f = (lr[l] - Math.sqrt(u * u + v * v)) / scale;       // distance inside the lobe, so all coasts are equally steep
            int c = owner[l];
            tmp[c] = join(tmp[c], f, 0.12);
        }
        int b1 = 0;
        for (int c = 1; c < count; c++) if (tmp[c] > tmp[b1]) b1 = c;
        double f = tmp[b1];
        // a sea between two continents that come close, unless a land bridge joins them
        for (int c = 0; c < count; c++) {
            if (c == b1) continue;
            if (bridge[b1 * count + c]) { f = Math.max(f, join(tmp[b1], tmp[c], 0.2)); continue; }
            double near = 1 - Noise.smoothstep(0.0, 0.3, tmp[b1] - tmp[c]);
            f -= 0.45 * near * Noise.smoothstep(-0.35, -0.05, tmp[c]);
        }
        for (int g = 0; g < groups; g++) {
            double dx = x - gx[g], dz = z - gz[g];
            double u = (dx * gc[g] + dz * gs[g]) / 1.4, v = (dz * gc[g] - dx * gs[g]) * 1.4;
            double q = 1 - Math.sqrt(u * u + v * v) / gr[g];
            if (q > 0) f = Math.max(f, Noise.lerp(DEEP, SHOAL, Noise.smoothstep(0, 0.55, q)));
        }
        return Math.max(DEEP, Math.min(1, f));
    }

    int count() { return count; }

    /** The larger of the two, rounded over k where they are close. */
    private static double join(double a, double b, double k) {
        double h = Math.max(0, k - Math.abs(a - b)) / k;
        return Math.max(a, b) + h * h * k * 0.25;
    }
}
