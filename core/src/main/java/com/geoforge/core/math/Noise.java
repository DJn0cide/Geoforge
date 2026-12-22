package com.geoforge.core.math;

/**
 * Deterministic 2D gradient noise + helpers. Uses only +,-,*,/ and floor so results are
 * bit-identical on every JVM (Java 17+ floating point is strict). Gradient table built with StrictMath.
 */
public final class Noise {
    private Noise() {}

    private static final int GRADS = 64;
    private static final double[] GX = new double[GRADS];
    private static final double[] GZ = new double[GRADS];

    static {
        for (int i = 0; i < GRADS; i++) {
            double a = (i + 0.5) * (2.0 * StrictMath.PI / GRADS);
            GX[i] = StrictMath.cos(a);
            GZ[i] = StrictMath.sin(a);
        }
    }

    /** Length of (x, z). Plain operations: exact on every JVM and several times faster than Math.hypot, whose overflow guards coordinates never need. */
    public static double hypot(double x, double z) { return Math.sqrt(x * x + z * z); }

    public static int fastFloor(double v) {
        int i = (int) v;
        return v < i ? i - 1 : i;
    }

    private static double fade(double t) {
        return t * t * t * (t * (t * 6.0 - 15.0) + 10.0);
    }

    private static double grad(long seed, int ix, int iz, double dx, double dz) {
        int g = (int) (Hash.hash(seed, ix, iz) >>> 58); // 0..63
        return GX[g] * dx + GZ[g] * dz;
    }

    /** Gradient noise, roughly in [-1, 1]. */
    public static double gradient(long seed, double x, double z) {
        int x0 = fastFloor(x), z0 = fastFloor(z);
        double fx = x - x0, fz = z - z0;
        double n00 = grad(seed, x0, z0, fx, fz);
        double n10 = grad(seed, x0 + 1, z0, fx - 1, fz);
        double n01 = grad(seed, x0, z0 + 1, fx, fz - 1);
        double n11 = grad(seed, x0 + 1, z0 + 1, fx - 1, fz - 1);
        double u = fade(fx), v = fade(fz);
        double a = n00 + u * (n10 - n00);
        double b = n01 + u * (n11 - n01);
        return (a + v * (b - a)) * 1.414;
    }

    /** Gradient noise with analytic derivatives: out = {value, d/dx, d/dz} (same scaling as {@link #gradient}). */
    public static void gradientD(long seed, double x, double z, double[] out) {
        int x0 = fastFloor(x), z0 = fastFloor(z);
        double fx = x - x0, fz = z - z0;
        int g00 = (int) (Hash.hash(seed, x0, z0) >>> 58), g10 = (int) (Hash.hash(seed, x0 + 1, z0) >>> 58);
        int g01 = (int) (Hash.hash(seed, x0, z0 + 1) >>> 58), g11 = (int) (Hash.hash(seed, x0 + 1, z0 + 1) >>> 58);
        double n00 = GX[g00] * fx + GZ[g00] * fz;
        double n10 = GX[g10] * (fx - 1) + GZ[g10] * fz;
        double n01 = GX[g01] * fx + GZ[g01] * (fz - 1);
        double n11 = GX[g11] * (fx - 1) + GZ[g11] * (fz - 1);
        double u = fade(fx), v = fade(fz);
        double du = 30 * fx * fx * (fx - 1) * (fx - 1), dv = 30 * fz * fz * (fz - 1) * (fz - 1);
        double a = n00 + u * (n10 - n00), b = n01 + u * (n11 - n01);
        double dax = GX[g00] + u * (GX[g10] - GX[g00]) + du * (n10 - n00);
        double dbx = GX[g01] + u * (GX[g11] - GX[g01]) + du * (n11 - n01);
        double daz = GZ[g00] + u * (GZ[g10] - GZ[g00]);
        double dbz = GZ[g01] + u * (GZ[g11] - GZ[g01]);
        out[0] = (a + v * (b - a)) * 1.414;
        out[1] = (dax + v * (dbx - dax)) * 1.414;
        out[2] = (daz + v * (dbz - daz) + dv * (b - a)) * 1.414;
    }

    /**
     * "Eroded" fBm: each octave is damped by the accumulated slope of the coarser octaves, so steep flanks stay
     * smooth and detail collects on ridges and in valleys (looks water-carved). k = damping strength. ~[-1,1].
     */
    public static double erodedFbm(long seed, double x, double z, int octaves, double k, double[] tmp) {
        double sum = 0, amp = 1, norm = 0, sx = 0, sz = 0, f = 1;
        for (int o = 0; o < octaves; o++) {
            gradientD(seed + o * 0x632BE59BD9B4E019L, x, z, tmp);
            sx += tmp[1] * amp * f; sz += tmp[2] * amp * f;
            double damp = 1.0 / (1.0 + k * (sx * sx + sz * sz));
            sum += amp * tmp[0] * (o == 0 ? 1 : damp);
            norm += amp;
            amp *= 0.5;
            f *= 2;
            // rotate ~37deg each octave to avoid grid alignment
            double nx = 1.6 * x - 1.2 * z + 17.31, nz = 1.2 * x + 1.6 * z - 9.73;
            x = nx; z = nz;
        }
        return sum / norm * 1.25;
    }

    /** Fractal Brownian motion of gradient noise. Output roughly [-1,1]. */
    public static double fbm(long seed, double x, double z, int octaves, double lacunarity, double gain) {
        double sum = 0, amp = 1, norm = 0;
        for (int o = 0; o < octaves; o++) {
            sum += amp * gradient(seed + o * 0x632BE59BD9B4E019L, x, z);
            norm += amp;
            amp *= gain;
            x = x * lacunarity + 17.31;
            z = z * lacunarity - 9.73;
        }
        return sum / norm;
    }

    public static double fbm(long seed, double x, double z, int octaves) {
        return fbm(seed, x, z, octaves, 2.0, 0.5);
    }

    /** Ridged multifractal with rounded crests (soft |n|): ridgelines without knife-edge cusps. ~[0,1]. */
    public static double ridgedSoft(long seed, double x, double z, int octaves, double soft) {
        double sum = 0, amp = 1, norm = 0, weight = 1, e2 = soft * soft;
        for (int o = 0; o < octaves; o++) {
            double g = gradient(seed + o * 0x632BE59BD9B4E019L, x, z);
            double n = 1.0 - (Math.sqrt(g * g + e2) - soft);
            n *= n;
            n *= weight;
            weight = clamp(n * 1.6, 0, 1);
            sum += n * amp;
            norm += amp;
            amp *= 0.5;
            x = x * 2.0 + 17.31;
            z = z * 2.0 - 9.73;
        }
        return sum / norm;
    }

    /** Ridged multifractal in [0,1]: sharp crests (1) along noise zero-crossings. */
    public static double ridged(long seed, double x, double z, int octaves) {
        double sum = 0, amp = 1, norm = 0, weight = 1;
        for (int o = 0; o < octaves; o++) {
            double n = 1.0 - Math.abs(gradient(seed + o * 0x632BE59BD9B4E019L, x, z));
            n *= n;
            n *= weight;
            weight = clamp(n * 1.6, 0, 1);
            sum += n * amp;
            norm += amp;
            amp *= 0.5;
            x = x * 2.0 + 17.31;
            z = z * 2.0 - 9.73;
        }
        return sum / norm;
    }

    /** Deterministic 3D value-gradient noise (for caves); roughly [-1,1]. */
    public static double gradient3(long seed, double x, double y, double z) {
        int x0 = fastFloor(x), y0 = fastFloor(y), z0 = fastFloor(z);
        double fx = x - x0, fy = y - y0, fz = z - z0;
        double u = fade(fx), v = fade(fy), w = fade(fz);
        double c000 = g3(seed, x0, y0, z0, fx, fy, fz);
        double c100 = g3(seed, x0 + 1, y0, z0, fx - 1, fy, fz);
        double c010 = g3(seed, x0, y0 + 1, z0, fx, fy - 1, fz);
        double c110 = g3(seed, x0 + 1, y0 + 1, z0, fx - 1, fy - 1, fz);
        double c001 = g3(seed, x0, y0, z0 + 1, fx, fy, fz - 1);
        double c101 = g3(seed, x0 + 1, y0, z0 + 1, fx - 1, fy, fz - 1);
        double c011 = g3(seed, x0, y0 + 1, z0 + 1, fx, fy - 1, fz - 1);
        double c111 = g3(seed, x0 + 1, y0 + 1, z0 + 1, fx - 1, fy - 1, fz - 1);
        double x00 = c000 + u * (c100 - c000), x10 = c010 + u * (c110 - c010);
        double x01 = c001 + u * (c101 - c001), x11 = c011 + u * (c111 - c011);
        double y0v = x00 + v * (x10 - x00), y1v = x01 + v * (x11 - x01);
        return y0v + w * (y1v - y0v);
    }

    private static double g3(long seed, int ix, int iy, int iz, double dx, double dy, double dz) {
        return dot3((int) (Hash.hash(seed, ix, iy, iz) >>> 60), dx, dy, dz); // 0..15
    }

    private static double dot3(int h, double dx, double dy, double dz) {
        // 12 cube-edge gradients (+4 repeats)
        switch (h) {
            case 0: case 12: return dx + dy;
            case 1: case 13: return -dx + dy;
            case 2: return dx - dy;
            case 3: return -dx - dy;
            case 4: return dx + dz;
            case 5: return -dx + dz;
            case 6: return dx - dz;
            case 7: return -dx - dz;
            case 8: return dy + dz;
            case 9: case 14: return -dy + dz;
            case 10: return dy - dz;
            default: return -dy - dz;
        }
    }

    /**
     * {@link #gradient3} for runs of nearby points: keeps the eight corner gradients of the last noise cell (hashing them
     * is most of the work). Same results, bit for bit. Not thread-safe.
     */
    public static final class Cell3 {
        private final long seed;
        private int cx, cy, cz;
        private boolean set;
        private final int[] h = new int[8];

        public Cell3(long seed) { this.seed = seed; }

        public double at(double x, double y, double z) {
            int x0 = fastFloor(x), y0 = fastFloor(y), z0 = fastFloor(z);
            if (!set || x0 != cx || y0 != cy || z0 != cz) {
                cx = x0; cy = y0; cz = z0; set = true;
                for (int q = 0; q < 8; q++) h[q] = (int) (Hash.hash(seed, x0 + (q & 1), y0 + (q >> 1 & 1), z0 + (q >> 2)) >>> 60);
            }
            double fx = x - x0, fy = y - y0, fz = z - z0;
            double u = fade(fx), v = fade(fy), w = fade(fz);
            double c000 = dot3(h[0], fx, fy, fz), c100 = dot3(h[1], fx - 1, fy, fz);
            double c010 = dot3(h[2], fx, fy - 1, fz), c110 = dot3(h[3], fx - 1, fy - 1, fz);
            double c001 = dot3(h[4], fx, fy, fz - 1), c101 = dot3(h[5], fx - 1, fy, fz - 1);
            double c011 = dot3(h[6], fx, fy - 1, fz - 1), c111 = dot3(h[7], fx - 1, fy - 1, fz - 1);
            double x00 = c000 + u * (c100 - c000), x10 = c010 + u * (c110 - c010);
            double x01 = c001 + u * (c101 - c001), x11 = c011 + u * (c111 - c011);
            double y0v = x00 + v * (x10 - x00), y1v = x01 + v * (x11 - x01);
            return y0v + w * (y1v - y0v);
        }
    }

    public static double clamp(double v, double lo, double hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    public static double smoothstep(double e0, double e1, double x) {
        double t = clamp((x - e0) / (e1 - e0), 0, 1);
        return t * t * (3 - 2 * t);
    }

    public static double lerp(double a, double b, double t) {
        return a + (b - a) * t;
    }

    // ------------------------------------------------------------------ fast maths
    // Polynomial approximations from + - * and bit operations only: as deterministic as StrictMath, several times faster.

    /** cos(2 pi t), error below 1e-7. */
    public static double cosTurn(double t) {
        t = Math.abs(t);
        t -= (long) t;                                    // 0..1
        if (t > 0.5) t = 1 - t;                           // even: 0..0.5
        double sign = 1;
        if (t > 0.25) { t = 0.5 - t; sign = -1; }         // 0..0.25
        double x = t * 6.283185307179586, x2 = x * x;
        return sign * (1 + x2 * (-0.5 + x2 * (4.1666666666666664e-2 + x2 * (-1.3888888888888889e-3 + x2 * (2.4801587301587302e-5
                + x2 * (-2.755731922398589e-7 + x2 * 2.08767569878681e-9))))));
    }

    /** sin(2 pi t), error below 1e-7. */
    public static double sinTurn(double t) { return cosTurn(t - 0.25); }

    /** x^e for 0 <= x <= 1 and 0 < e < 4, relative error below 1e-6. */
    public static double powUnit(double x, double e) {
        if (x <= 1e-300) return 0;
        if (x >= 1) return 1;
        // log2: exponent bits + atanh series on the mantissa in [sqrt(1/2), sqrt(2))
        long bits = Double.doubleToRawLongBits(x);
        int ex = (int) (bits >>> 52) - 1023;
        double m = Double.longBitsToDouble((bits & 0x000FFFFFFFFFFFFFL) | 0x3FF0000000000000L);
        if (m > 1.4142135623730951) { m *= 0.5; ex++; }
        double z = (m - 1) / (m + 1), z2 = z * z;
        double lg = ex + 2.8853900817779268 * z * (1 + z2 * (0.3333333333333333 + z2 * (0.2 + z2 * (0.14285714285714285 + z2 * 0.1111111111111111))));
        // 2^y: integer part to the exponent, Taylor series for the rest in [-0.5, 0.5]
        double y = lg * e;
        if (y < -1000) return 0;
        long n = (long) (y - 0.5);
        double f = (y - n) * 0.6931471805599453;
        double r = 1 + f * (1 + f * (0.5 + f * (0.16666666666666666 + f * (4.1666666666666664e-2 + f * (8.333333333333333e-3
                + f * (1.3888888888888889e-3 + f * 1.984126984126984e-4))))));
        return r * Double.longBitsToDouble((n + 1023) << 52);
    }

    /** Gaussian-like bump exp(-(d/w)^2) via StrictMath (deterministic). */
    public static double gauss(double d, double w) {
        double r = d / w;
        return StrictMath.exp(-r * r);
    }

    /** Cubic (Catmull-Rom) interpolation. */
    public static double cubic(double p0, double p1, double p2, double p3, double t) {
        return p1 + 0.5 * t * (p2 - p0 + t * (2.0 * p0 - 5.0 * p1 + 4.0 * p2 - p3 + t * (3.0 * (p1 - p2) + p3 - p0)));
    }
}
