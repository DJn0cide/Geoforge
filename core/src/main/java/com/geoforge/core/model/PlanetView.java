package com.geoforge.core.model;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/**
 * The planet's ground as an eye high above the world's spawn sees it, looking straight down: for the Earth below the End. Every place of the picture is a direction,
 * evenly by angle from the middle, so detail goes where it is seen: 64 blocks apart in the middle, 256 at the rim. Colours carry the relief as a low sun shades it;
 * the day, the air and the clouds are the viewer's. North is up. Pure function of the model and the view.
 */
public final class PlanetView {
    /** @param size places across; away: from the planet's middle, in its radii; half: angle from the middle to the edge; sun: towards it at the place below the eye (east, up, south). */
    public record View(int size, double away, double half, double sunEast, double sunUp, double sunSouth) {
        /** A number for file names: another view is another picture. */
        public long hash() {
            long h = size;
            for (double d : new double[]{away, half, sunEast, sunUp, sunSouth}) h = h * 0x9E3779B97F4A7C15L + Math.round(d * 1e4);
            return h ^ h >>> 29;
        }
    }

    /** @param rgba four bytes a place: colour (sRGB), then 255 where water mirrors the sun. */
    public record Picture(int size, double latitude, byte[] rgba) {}

    /** Who knows what really grows and lies on the ground; one for each thread. */
    public interface Painter {
        /** cs is prepared with (x0, z0, n, step), game coordinates. rgb: three a place, the light the ground throws back (linear, 0 to 1); NaN leaves a place to the climate. Water is not asked for. */
        void paint(ColumnSampler cs, int x0, int z0, int step, int n, float[] rgb);
    }

    /** The world's spawn nearer to a pole than this moves away from it: the map's rows grow too long there. */
    private static final double MOST = Math.toRadians(50);
    private static final int TILE = 16, BROAD = 8;
    /** How far from the middle each grid reaches (degrees of the globe), and how many blocks its places are apart. */
    private static final double[] REACH = {2.6, 8.2, 25.5}, APART = {64, 128, 256};

    private final WorldModel model;
    private final View view;
    private final int threads;
    private final Supplier<Painter> painters;
    private final double width, height, midX, midZ, latitude, cosMid, sinMid;

    private PlanetView(WorldModel model, View view, int threads, Supplier<Painter> painters) {
        this.model = model;
        this.painters = painters;
        this.view = view;
        this.threads = threads;
        width = model.settings.mapWidth();
        height = model.settings.mapHeight();
        latitude = Math.clamp(Math.PI * (0.5 - model.spawnZ / height), -MOST, MOST);
        midX = model.spawnX;
        midZ = (0.5 - latitude / Math.PI) * height;
        cosMid = Math.cos(latitude);
        sinMid = Math.sin(latitude);
    }

    /** Takes seconds: run it in the background. */
    public static Picture paint(WorldModel model, View view, int threads) { return paint(model, view, threads, null); }

    /** painters: null paints by the climate alone. */
    public static Picture paint(WorldModel model, View view, int threads, Supplier<Painter> painters) { return new PlanetView(model, view, Math.max(1, threads), painters).paint(); }

    /** Angle on the globe under a direction this far from straight down; NaN past the limb. */
    static double under(double angle, double away) {
        double s = away * Math.sin(angle), disc = 1 - s * s;
        if (disc < 0) return Double.NaN;
        double t = away * Math.cos(angle) - Math.sqrt(disc);
        return Math.atan2(Math.sin(angle) * t, away - Math.cos(angle) * t);
    }

    private final class Hand {
        final ColumnSampler cs = new ColumnSampler(model, ColumnSampler.WORLD_MIN, ColumnSampler.WORLD_MAX);
        final Painter painter = painters == null ? null : painters.get();
        final float[] rgb = new float[3 * TILE * TILE];
    }

    /** Colour and height of the ground on a grid of the map around the middle. */
    private final class Grid {
        final double apart, x0, z0, reach;
        final int w, h, step;
        final float[] up, wide;     // wide: the mean of BROAD x BROAD places
        int[] colour;               // three times ten bits, the root of the light
        byte[] water;
        final boolean[] made;       // tiles

        Grid(int level) {
            double scale = model.hScale(), wanted = APART[level] * width / 5.19e6 / scale;
            step = Math.clamp(Integer.highestOneBit(Math.max(1, (int) Math.round(wanted * 1.42 - 0.5))), 1, 128);
            apart = step * scale;
            reach = Math.toRadians(REACH[level]);
            double across = Math.asin(Math.min(1, Math.sin(reach) / cosMid)) * width / (2 * Math.PI), along = reach * height / Math.PI;
            w = ((int) (2 * across / apart) / TILE + 2) * TILE;
            h = ((int) (2 * along / apart) / TILE + 2) * TILE;
            x0 = midX - w / 2.0 * apart;
            z0 = midZ - h / 2.0 * apart;
            up = new float[w * h];
            colour = new int[w * h];
            water = new byte[w * h];
            made = new boolean[w / TILE * (h / TILE)];
            wide = new float[w / BROAD * (h / BROAD)];
        }

        /** Angle on the globe from the middle to a place of the map. */
        double far(double x, double z) {
            double lat = Math.PI * (0.5 - z / height), lon = (x - midX) * 2 * Math.PI / width;
            return Math.acos(Math.clamp(sinMid * Math.sin(lat) + cosMid * Math.cos(lat) * Math.cos(lon), -1, 1));
        }

        void sample(double inner) {
            int across = w / TILE;
            double margin = 24 * apart * Math.PI / height;
            run(made.length, Hand::new, (hand, i) -> {
                ColumnSampler cs = hand.cs;
                int bx = i % across * TILE, bz = i / across * TILE;
                double a = far(x0 + (bx + TILE / 2) * apart, z0 + (bz + TILE / 2) * apart);
                if (a > reach + margin || a < inner - margin) return;
                double x = x0 + bx * apart;
                int gx = model.toGameX(x - Math.floor(x / width) * width), gz = model.toGameZ(z0 + bz * apart);
                cs.prepare(gx, gz, TILE, step);
                if (hand.painter != null) hand.painter.paint(cs, gx, gz, step, TILE, hand.rgb);
                for (int z = 0; z < TILE; z++) for (int c = 0; c < TILE; c++) {
                    int k = z * TILE + c, o = (bz + z) * w + bx + c;
                    up[o] = cs.surfaceY[k] - 63;
                    water[o] = (byte) (cs.kind[k] == ColumnSampler.OCEAN ? 1 : cs.waterY[k] != ColumnSampler.NO_WATER && cs.kind[k] != ColumnSampler.LAVA ? 2 : 0);
                    colour[o] = hand.painter == null || Float.isNaN(hand.rgb[3 * k]) ? -1 : pack(hand.rgb[3 * k]) << 20 | pack(hand.rgb[3 * k + 1]) << 10 | pack(hand.rgb[3 * k + 2]);
                }
                for (int z = 0; z < TILE; z += BROAD) for (int c = 0; c < TILE; c += BROAD) {
                    double all = 0;
                    for (int q = 0; q < BROAD * BROAD; q++) all += Math.max(0, up[(bz + z + q / BROAD) * w + bx + c + q % BROAD]);
                    wide[(bz + z) / BROAD * (w / BROAD) + (bx + c) / BROAD] = (float) (all / (BROAD * BROAD));
                }
                made[i] = true;
            });
        }

        void paint() {
            int across = w / TILE;
            int[] out = new int[w * h];
            byte[] mirrors = new byte[w * h];
            run(made.length, () -> new float[3], (c, i) -> {
                if (!made[i]) return;
                for (int z = i / across * TILE, ze = z + TILE; z < ze; z++) for (int x = i % across * TILE, xe = x + TILE; x < xe; x++) {
                    int k = z * w + x;
                    double mx = x0 + x * apart, mz = z0 + z * apart;
                    boolean wet = false;
                    if (water[k] == 0 && colour[k] >= 0) mean(x, z, c);
                    else wet = ground(mx - Math.floor(mx / width) * width, mz, up[k], water[k], c);
                    if (water[k] == 0) {
                        float lit = (float) relief(x, z, mx, mz);
                        for (int j = 0; j < 3; j++) c[j] *= lit;
                    }
                    mirrors[k] = (byte) (wet ? 1 : 0);
                    out[k] = pack(c[0]) << 20 | pack(c[1]) << 10 | pack(c[2]);
                }
            });
            colour = out;
            water = mirrors;
        }

        /** Painted land around a place, itself for a quarter: single places of sand or leaves would be specks. */
        private void mean(int x, int z, float[] c) {
            float all = 0;
            c[0] = c[1] = c[2] = 0;
            for (int j = Math.max(z - 1, 0); j <= Math.min(z + 1, h - 1); j++) for (int i = Math.max(x - 1, 0); i <= Math.min(x + 1, w - 1); i++) {
                int k = j * w + i, v = colour[k];
                if (water[k] != 0 || v <= 0) continue;
                float part = (i == x ? 2 : 1) * (j == z ? 2 : 1);
                for (int q = 0; q < 3; q++) c[q] += part * root(v >> 20 - 10 * q);
                all += part;
            }
            for (int q = 0; q < 3; q++) c[q] /= Math.max(all, 1);
        }

        /** Mean of a small square, so that valleys as fine as the grid are no ripples. */
        private double height(int x, int z) {
            double sum = 0;
            for (int j = -1; j <= 1; j++) for (int i = -1; i <= 1; i++) sum += Math.max(0, up[(z + j) * w + x + i]) * (2 - Math.abs(i)) * (2 - Math.abs(j));
            return sum / 16;
        }

        private double broad(int x, int z) {
            double a = (x + 0.5) / BROAD - 0.5, b = (z + 0.5) / BROAD - 0.5;
            int i = (int) a, j = (int) b, k = j * (w / BROAD) + i;
            a -= i; b -= j;
            return (wide[k] * (1 - a) + wide[k + 1] * a) * (1 - b) + (wide[k + w / BROAD] * (1 - a) + wide[k + w / BROAD + 1] * a) * b;
        }

        /** Light on the slope against light on level ground. Slopes are steeper than they are, or none would show from so high. */
        private double relief(int x, int z, double mx, double mz) {
            if (x < 2 * BROAD || z < 2 * BROAD || x >= w - 2 * BROAD || z >= h - 2 * BROAD) return 1;
            // mountain ranges carry the shape; single valleys, as fine as the picture, would cover it with ripples
            double fine = 0.55 * Math.sqrt(apart / 256) / (2 * apart), large = 7 * Math.sqrt(apart / 256) / (2 * BROAD * apart);
            double east = (height(x + 1, z) - height(x - 1, z)) * fine + (broad(x + BROAD, z) - broad(x - BROAD, z)) * large;
            double south = (height(x, z + 1) - height(x, z - 1)) * fine + (broad(x, z + BROAD) - broad(x, z - BROAD)) * large;
            // the sun as it stands over that place: turned with the globe
            double lat = Math.PI * (0.5 - mz / height), lon = (mx - midX) * 2 * Math.PI / width, sl = Math.sin(lat), cl = Math.cos(lat), so = Math.sin(lon), co = Math.cos(lon);
            double axis = view.sunUp * sinMid - view.sunSouth * cosMid, out = view.sunUp * cosMid + view.sunSouth * sinMid;     // the sun by the globe: north, away from its axis at the middle, east
            double e = view.sunEast * co - out * so, o = out * co + view.sunEast * so, u = axis * sl + o * cl, s = o * sl - axis * cl;
            double level = Math.max(u, 0.14), n = 1 / Math.sqrt(1 + east * east + south * south);
            double lit = Math.clamp((level - east * e - south * s) * n / level, 0.2, 2.0);
            return 1 + (lit - 1) * smooth(-0.1, 0.1, u);
        }
    }

    private static int pack(float c) { return Math.clamp((int) (Math.sqrt(Math.max(c, 0)) * 1023 + 0.5), 0, 1023); }
    private static float root(int ten) { float r = (ten & 1023) / 1023f; return r * r; }
    private static double smooth(double a, double b, double x) { double t = Math.clamp((x - a) / (b - a), 0, 1); return t * t * (3 - 2 * t); }
    private static void mix(float[] c, double r, double g, double b, double t) {
        c[0] += (float) ((r - c[0]) * t); c[1] += (float) ((g - c[1]) * t); c[2] += (float) ((b - c[2]) * t);
    }

    /** What a place is made of, from warmth, damp, height and depth; true for open water. */
    private boolean ground(double x, double z, float up, byte water, float[] c) {
        boolean wet = guess(x, z, up, water, c);
        // stronger than life: the air between takes much of its colour
        float grey = 0.2126f * c[0] + 0.7152f * c[1] + 0.0722f * c[2];
        for (int i = 0; i < 3; i++) c[i] = Math.clamp((grey + (c[i] - grey) * 1.3f) * 1.35f, 0, 1);
        return wet;
    }

    private boolean guess(double x, double z, float up, byte water, float[] c) {
        double t = model.l0.temperature(x, z, Math.max(0, up));
        c[0] = c[1] = c[2] = 0;
        if (water == 1) {
            mix(c, 0.010, 0.055, 0.075, 1);
            mix(c, 0.003, 0.013, 0.038, smooth(0, 220, -up));
            double ice = smooth(-9, -14, t);
            mix(c, 0.62, 0.68, 0.74, ice);
            return ice < 0.5;
        }
        if (water == 2) { mix(c, 0.008, 0.030, 0.045, 1); return true; }
        // the climate's map is coarse: its borders get the ragged edges of real ones, and valleys are greener than ridges
        double rag = rough(x, z), damp = smooth(0.29, 0.47, model.l0.humidity(x, z) + 0.5 * rag - 0.00012 * Math.max(0, up - 60));
        t += 5 * rag;
        double warm = smooth(8, 24, t), green = smooth(4, 24, t);
        mix(c, 0.23, 0.20, 0.12, 1);
        mix(c, 0.46 + 0.10 * rag, 0.335 + 0.04 * rag, 0.19, warm);
        mix(c, 0.085 - 0.040 * green, 0.105 - 0.015 * green, 0.050 - 0.028 * green, damp);
        mix(c, 0.17, 0.14, 0.11, 0.7 * smooth(350, 800, up));
        mix(c, 0.75, 0.79, 0.84, smooth(-3, -10, t));
        return false;
    }

    /** About -0.5 to 0.5, from 50,000 blocks down to 1,500. */
    private static double rough(double x, double z) {
        double sum = 0, part = 0.5, at = 1 / 50_000.0;
        for (int o = 0; o < 6; o++, part *= 0.6, at *= 2.03) sum += part * (value(x * at + 17.3 * o, z * at - 9.1 * o, o) - 0.5);
        return sum * 1.1;
    }

    private static double value(double x, double z, int seed) {
        int i = (int) Math.floor(x), j = (int) Math.floor(z);
        double a = x - i, b = z - j;
        a = a * a * (3 - 2 * a);
        b = b * b * (3 - 2 * b);
        return (corner(i, j, seed) * (1 - a) + corner(i + 1, j, seed) * a) * (1 - b) + (corner(i, j + 1, seed) * (1 - a) + corner(i + 1, j + 1, seed) * a) * b;
    }

    private static double corner(int i, int j, int seed) {
        int h = i * 0x8da6b343 ^ j * 0xd8163841 ^ seed * 0xcb1ab31f;
        h = (h ^ h >>> 13) * 0x85ebca6b;
        return ((h ^ h >>> 16) >>> 8 & 0xffff) / 65535.0;
    }

    private Picture paint() {
        Grid[] grids = new Grid[REACH.length];
        for (int i = 0; i < grids.length; i++) {
            grids[i] = new Grid(i);
            grids[i].sample(i == 0 ? 0 : grids[i - 1].reach * 0.9);
            grids[i].paint();
        }
        int n = view.size;
        byte[] out = new byte[n * n * 4];
        run(n, () -> new double[5], (sum, y) -> {
            for (int x = 0; x < n; x++) {
                sum[0] = sum[1] = sum[2] = sum[3] = sum[4] = 0;
                for (int s = 0; s < 4; s++) look(grids, x + 0.25 + 0.5 * (s & 1), y + 0.25 + 0.5 * (s >> 1), sum);
                if (sum[4] == 0) continue;
                int o = (y * n + x) * 4;
                for (int i = 0; i < 3; i++) out[o + i] = (byte) (int) (255 * srgb(sum[i] / sum[4]) + 0.5);
                out[o + 3] = (byte) (int) (255 * sum[3] / sum[4] + 0.5);
            }
        });
        return new Picture(n, latitude, out);
    }

    static double srgb(double c) { return c <= 0.0031308 ? 12.92 * c : c >= 1 ? 1 : 1.055 * Math.pow(c, 1 / 2.4) - 0.055; }

    private void look(Grid[] grids, double x, double y, double[] sum) {
        double px = x / view.size * 2 - 1, py = y / view.size * 2 - 1, r = Math.hypot(px, py);
        double a = under(Math.min(r * view.half, Math.PI / 2), view.away);
        if (Double.isNaN(a)) return;
        double east = r < 1e-9 ? 0 : Math.sin(a) * px / r, south = r < 1e-9 ? 0 : Math.sin(a) * py / r, up = Math.cos(a);
        double lat = Math.asin(Math.clamp(up * sinMid - south * cosMid, -1, 1)), lon = Math.atan2(east, up * cosMid + south * sinMid);
        double mx = midX + lon * width / (2 * Math.PI), mz = (0.5 - lat / Math.PI) * height;
        int l = 0;
        while (l < grids.length - 1 && a > grids[l].reach) l++;
        // over the last tenth of a grid into the next, coarser one
        double next = l == grids.length - 1 ? 0 : smooth(0.9, 1, a / grids[l].reach);
        if (next < 1) take(grids[l], mx, mz, 1 - next, sum);
        if (next > 0) take(grids[l + 1], mx, mz, next, sum);
    }

    private static void take(Grid g, double mx, double mz, double part, double[] sum) {
        double x = Math.clamp((mx - g.x0) / g.apart, 0, g.w - 1.001), z = Math.clamp((mz - g.z0) / g.apart, 0, g.h - 1.001);
        int i = (int) x, j = (int) z;
        double fx = x - i, fz = z - j;
        for (int q = 0; q < 4; q++) {
            int k = (j + (q >> 1)) * g.w + i + (q & 1), c = g.colour[k];
            double w = part * ((q & 1) == 0 ? 1 - fx : fx) * (q < 2 ? 1 - fz : fz), r = (c >> 20) / 1023.0, gr = (c >> 10 & 1023) / 1023.0, b = (c & 1023) / 1023.0;
            sum[0] += w * r * r; sum[1] += w * gr * gr; sum[2] += w * b * b; sum[3] += w * g.water[k]; sum[4] += w;
        }
    }

    private interface Work<T> { void at(T own, int i); }

    /** 0 to n - 1 shared out among the threads, each with something of its own. */
    private <T> void run(int n, Supplier<T> own, Work<T> work) {
        AtomicInteger next = new AtomicInteger();
        Throwable[] failed = new Throwable[1];
        Runnable r = () -> {
            try {
                T mine = own.get();
                for (int i; failed[0] == null && (i = next.getAndIncrement()) < n; ) work.at(mine, i);
            } catch (Throwable t) { failed[0] = t; }
        };
        Thread[] all = new Thread[threads];
        for (int i = 0; i < threads; i++) {
            all[i] = new Thread(r, "Geoforge planet picture " + i);
            all[i].setDaemon(true);
            all[i].setPriority(Thread.MIN_PRIORITY);
            all[i].start();
        }
        try {
            for (Thread t : all) t.join();
        } catch (InterruptedException e) {
            failed[0] = e;
        }
        if (failed[0] != null) throw new IllegalStateException("planet picture", failed[0]);
    }
}
