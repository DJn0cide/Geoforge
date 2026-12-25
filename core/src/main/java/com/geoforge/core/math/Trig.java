package com.geoforge.core.math;

/**
 * Sine and cosine, bit for bit those of {@link StrictMath} (the published fdlibm algorithm), so worlds stay the same on every machine.
 * The JDK's own version makes two arrays for each angle beyond a quarter of pi; these make none.
 */
public final class Trig {
    private Trig() {}

    private static final double INV = 0x1.45f306dc9c883p-1;                               // 2 / pi
    private static final double P1 = 0x1.921fb544p0, P1T = 0x1.0b4611a626331p-34;         // pi / 2 in pieces: 33 bits, and the rest
    private static final double P2 = 0x1.0b4611a6p-34, P2T = 0x1.3198a2e037073p-69;
    private static final double P3 = 0x1.3198a2ep-69, P3T = 0x1.b839a252049c1p-104;
    private static final double S1 = -0x1.5555555555549p-3, S2 = 0x1.111111110f8a6p-7, S3 = -0x1.a01a019c161d5p-13, S4 = 0x1.71de357b1fe7dp-19,
            S5 = -0x1.ae5e68a2b9cebp-26, S6 = 0x1.5d93a5acfd57cp-33;
    private static final double C1 = 0x1.555555555554cp-5, C2 = -0x1.6c16c16c15177p-10, C3 = 0x1.a01a019cb159p-16, C4 = -0x1.27e4f809c52adp-22,
            C5 = 0x1.1ee9ebdb4b1c4p-29, C6 = -0x1.8fae9be8838d4p-37;

    public static double sin(double x) { return turn(x, 0); }
    public static double cos(double x) { return turn(x, 1); }

    private static int high(double x) { return (int) (Double.doubleToRawLongBits(x) >>> 32); }

    private static double turn(double x, int quarter) {
        int hx = high(x), ix = hx & 0x7fffffff;
        if (ix <= 0x3fe921fb) return quarter == 0 ? kernelSin(x, 0, false) : kernelCos(x, 0);
        if (ix >= 0x413921fb)       // from here on the JDK does it
                return quarter == 0 ? StrictMath.sin(x) : StrictMath.cos(x);
        double y0, y1;
        int n;
        if (ix < 0x4002d97c) {                       // up to three quarters of pi: one piece
            double s = hx > 0 ? 1 : -1, z = x - s * P1;
            if (ix != 0x3ff921fb) {
                y0 = z - s * P1T;
                y1 = z - y0 - s * P1T;
            } else {                                 // close to pi / 2 more digits are needed
                z -= s * P2;
                y0 = z - s * P2T;
                y1 = z - y0 - s * P2T;
            }
            n = hx > 0 ? 1 : -1;
        } else {
            double t = Math.abs(x);
            n = (int) (t * INV + 0.5);
            double fn = n, r = t - fn * P1, w = fn * P1T;
            y0 = r - w;
            int e = ix >> 20;
            if (e - (high(y0) >> 20 & 0x7ff) > 16) {
                double u = r;
                w = fn * P2;
                r = u - w;
                w = fn * P2T - (u - r - w);
                y0 = r - w;
                if (e - (high(y0) >> 20 & 0x7ff) > 49) {
                    u = r;
                    w = fn * P3;
                    r = u - w;
                    w = fn * P3T - (u - r - w);
                    y0 = r - w;
                }
            }
            y1 = r - y0 - w;
            if (hx < 0) { y0 = -y0; y1 = -y1; n = -n; }
        }
        return switch (n + quarter & 3) {
            case 0 -> kernelSin(y0, y1, true);
            case 1 -> kernelCos(y0, y1);
            case 2 -> -kernelSin(y0, y1, true);
            default -> -kernelCos(y0, y1);
        };
    }

    private static double kernelSin(double x, double y, boolean tail) {
        if ((high(x) & 0x7fffffff) < 0x3e400000) return x;
        double z = x * x, v = z * x, r = S2 + z * (S3 + z * (S4 + z * (S5 + z * S6)));
        return tail ? x - (z * (0.5 * y - v * r) - y - v * S1) : x + v * (S1 + z * r);
    }

    private static double kernelCos(double x, double y) {
        int ix = high(x) & 0x7fffffff;
        if (ix < 0x3e400000) return 1;
        double z = x * x, r = z * (C1 + z * (C2 + z * (C3 + z * (C4 + z * (C5 + z * C6)))));
        if (ix < 0x3fd33333) return 1 - (0.5 * z - (z * r - x * y));
        double qx = ix > 0x3fe90000 ? 0.28125 : Double.longBitsToDouble((long) (ix - 0x00200000) << 32);
        double hz = 0.5 * z - qx, a = 1 - qx;
        return a - (hz - (z * r - x * y));
    }
}
