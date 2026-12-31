package com.geoforge.core.model;

import com.geoforge.core.math.Hash;

/**
 * The sea's waves: a fixed set of trains from the seed, each with its length, direction and start. Wind and depth only say how strong each is at a place, so nothing jumps and nothing
 * has to be sent: server and clients work out the same sea. A pure function; any thread. Design: docs/superpowers/specs/2026-12-30-water-design.md, section 4.
 */
public final class Waves {
    public static final int TRAINS = 64;
    /** Blocks from crest to crest; shorter ones are only drawn. */
    public static final double SHORTEST = 12, LONGEST = 300;
    /** Trough to crest, blocks: the most there is, the share of the depth, and the depth from which that counts. */
    public static final double MOST = 15, OF_DEPTH = 0.15, FROM_DEPTH = 12;
    private static final double G = 9.81, OVER_WATER = 1.35;

    /** Sine of 2 pi i / N, and the first quarter again: a point asks for hundreds of them, and a ten-thousandth is nothing here. */
    private static final int N = 1 << 14;
    private static final float[] SINE = new float[N + N / 4];
    static { for (int i = 0; i < SINE.length; i++) SINE[i] = (float) Math.sin(2 * Math.PI * i / N); }
    private static final double TURN = N / (2 * Math.PI);

    /** Radians a block (x, z) and a second, and where each train starts. */
    public final double[] kx = new double[TRAINS], kz = new double[TRAINS], omega = new double[TRAINS], phase = new double[TRAINS];
    private final double[] dirX = new double[TRAINS], dirZ = new double[TRAINS], edge = new double[TRAINS + 1];

    public Waves(long seed) {
        Hash.Rng r = new Hash.Rng(seed ^ 0x5EA_3A7EL);
        double lowest = Math.sqrt(2 * Math.PI * G / LONGEST), highest = Math.sqrt(2 * Math.PI * G / SHORTEST), turn = r.nextDouble();
        for (int i = 0; i <= TRAINS; i++) edge[i] = lowest * Math.pow(highest / lowest, i / (double) TRAINS);
        for (int i = 0; i < TRAINS; i++) {
            omega[i] = edge[i] + (edge[i + 1] - edge[i]) * r.range(0.15, 0.85);
            double k = omega[i] * omega[i] / G, a = 2 * Math.PI * (turn + i * 0.6180339887498949 + r.range(-0.03, 0.03));       // neighbours in length run in very different directions
            dirX[i] = Math.cos(a);
            dirZ[i] = Math.sin(a);
            kx[i] = k * dirX[i];
            kz[i] = k * dirZ[i];
            phase[i] = 2 * Math.PI * r.nextDouble();
        }
    }

    /** How high waves may get, trough to crest, over that many blocks of water. */
    public static double limit(double depth) { return Math.max(0, Math.min(MOST, OF_DEPTH * (depth - FROM_DEPTH))); }

    /**
     * Writes how high each train is, blocks above the middle: the sea that a wind of that speed (blocks a second, as Weather gives it) has raised after a while (Pierson and Moskowitz 1964).
     * rough: 0 steady to 1 gusts from everywhere, which spread the waves over more directions.
     */
    public void strengths(double windX, double windZ, double rough, float[] out, int from) {
        double wind = Math.hypot(windX, windZ), u = OVER_WATER * wind, sum = 0;
        if (u < 0.5) { java.util.Arrays.fill(out, from, from + TRAINS, 0); return; }
        double all = Math.pow(0.21 * u * u / G, 2) / 16, spread = 12 - 10 * Math.max(0, Math.min(1, rough)), before = 0;
        for (int i = 0; i < TRAINS; i++) {
            double upTo = Math.exp(-0.74 * Math.pow(G / (u * edge[i + 1]), 4)), along = (dirX[i] * windX + dirZ[i] * windZ) / wind;
            double e = (upTo - before) * Math.pow(0.5 + 0.5 * along, spread);
            before = upTo;
            out[from + i] = (float) e;
            sum += e;
        }
        double k = sum <= 0 ? 0 : 2 * all * before / sum;
        for (int i = 0; i < TRAINS; i++) out[from + i] = (float) Math.sqrt(k * out[from + i]);
    }

    /** Height of the sea at x, z over its flat level at a time, blocks. strong: from {@link #strengths}; limit: from {@link #limit}. */
    public double height(double x, double z, double seconds, float[] strong, int from, double limit) {
        double[] out = new double[3];
        surface(x, z, seconds, strong, from, limit, out);
        return out[0];
    }

    /** The same with how steep the surface is: out gets the height and how much it rises a block along x and z. */
    public void surface(double x, double z, double seconds, float[] strong, int from, double limit, double[] out) {
        out[0] = out[1] = out[2] = 0;
        if (limit <= 0) return;
        double atX = x, atZ = z;
        int n = 0;
        int[] used = new int[TRAINS];
        double[] start = new double[TRAINS];
        for (int i = 0; i < TRAINS; i++) if (strong[from + i] >= 1e-3) {
            double p = kx[i] * x + kz[i] * z - omega[i] * seconds + phase[i];
            start[n] = (p - 2 * Math.PI * Math.floor(p / (2 * Math.PI))) * TURN;
            used[n++] = i;
        }
        if (n == 0) return;
        for (int round = 0; round < 3; round++) {       // points of the surface also move forward and back (crests get sharp, troughs wide): the one that is here now is looked for
            double dx = 0, dz = 0, offX = (atX - x) * TURN, offZ = (atZ - z) * TURN;
            for (int j = 0; j < n; j++) {
                int i = used[j], p = (int) (start[j] + kx[i] * offX + kz[i] * offZ + 8 * N) & N - 1;
                double s = strong[from + i] * SINE[p];
                dx -= dirX[i] * s;
                dz -= dirZ[i] * s;
            }
            atX = x - dx;
            atZ = z - dz;
        }
        double h = 0, hx = 0, hz = 0, xx = 1, zz = 1, xz = 0, offX = (atX - x) * TURN, offZ = (atZ - z) * TURN;
        for (int j = 0; j < n; j++) {
            int i = used[j], p = (int) (start[j] + kx[i] * offX + kz[i] * offZ + 8 * N) & N - 1;
            double a = strong[from + i], s = a * SINE[p], c = a * SINE[p + N / 4];
            h += c;
            hx -= kx[i] * s;
            hz -= kz[i] * s;
            xx -= dirX[i] * kx[i] * c;       // how far apart points that were a block apart are now
            zz -= dirZ[i] * kz[i] * c;
            xz -= dirX[i] * kz[i] * c;
        }
        double held = Math.tanh(2 * h / limit), left = (1 - held * held) / Math.max(xx * zz - xz * xz, 0.2);        // where it would fold over itself it is just steep
        out[0] = limit / 2 * held;
        out[1] = (hx * zz - hz * xz) * left;
        out[2] = (hz * xx - hx * xz) * left;
    }
}
