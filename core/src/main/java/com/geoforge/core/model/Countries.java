package com.geoforge.core.model;

import com.geoforge.core.math.Hash;
import com.geoforge.core.math.Noise;
import com.geoforge.core.math.Trig;

import com.geoforge.core.sim.PriorityFlood;

import java.util.HashMap;

/**
 * Shapes of the countries modelled on real places (worldgen 22): the Yorkshire Dales and the coast of Wales, the Scottish Highlands, the
 * Alpstein over the meadows of Appenzell, Monument Valley. {@link Geology} says where each lies; {@link ColumnSampler} blends them in and puts
 * the water on. Valleys follow the real rivers ({@link #room}). Coordinates are game blocks. One instance per sampler, not thread-safe.
 * docs/files/Countries.md
 */
final class Countries {
    /** How far {@link #room} looks, in blocks. */
    static final double FAR = 1000;
    private static final double SITE = 760;              // blocks: one butte at most per SITE x SITE

    private final HydroL1 hy;
    private final int cell;
    private final double hs;
    private final long sMeander, sDale, sGlen, sAlp, sRed;
    private final Noise.Cells nz = new Noise.Cells(96);     // slots: see ColumnSampler

    // ---- what the last shape left for the surface pass
    /** Bare rock here. */
    boolean rock;
    /** Woods 0..1 (share of the trees the biome would have). */
    double woods;
    /** How much of the ordinary side valleys and erosion is held back, 0..1. */
    double calm;

    Countries(WorldModel m, HydroL1 hy, int cell, double hs, long sMeander) {
        this.hy = hy; this.cell = cell; this.hs = hs; this.sMeander = sMeander;
        long seed = m.settings.seed();
        sDale = Hash.hash(seed, 0x2EAL); sGlen = Hash.hash(seed, 0x2EBL); sAlp = Hash.hash(seed, 0x2ECL); sRed = Hash.hash(seed, 0x2EDL);
    }

    // ------------------------------------------------------------------ distance to the rivers
    private final HashMap<Long, double[]> near = new HashMap<>();
    private long lastKey = Long.MIN_VALUE;
    private double[] last;

    /** Blocks to the nearest river (as straight lines between its nodes) or L1 lake, at most {@link #FAR}. Map coordinates. */
    double room(double mx, double mz) {
        int ci = Noise.fastFloor(mx / cell), cj = Noise.fastFloor(mz / cell);
        long key = ((long) ci << 32) ^ (cj & 0xFFFFFFFFL);
        if (key != lastKey || last == null) {
            last = near.get(key);
            if (last == null) {
                if (near.size() > 4000) near.clear();
                near.put(key, last = lines(ci, cj));
            }
            lastKey = key;
        }
        double[] s = last;
        double best = FAR * hs * FAR * hs;
        for (int q = 0; q < s.length; q += 4) {
            double vx = s[q + 2], vz = s[q + 3], px = mx - s[q], pz = mz - s[q + 1], l2 = vx * vx + vz * vz;
            double t = l2 > 0 ? Math.max(0, Math.min(1, (px * vx + pz * vz) / l2)) : 0;
            px -= vx * t; pz -= vz * t;
            best = Math.min(best, px * px + pz * pz);
        }
        return Math.sqrt(best) / hs;
    }

    private double nodeX(int i, int j) { return (i + 0.5 + 0.34 * Hash.signed(Hash.hash(sMeander ^ 0x4E1L, i, j))) * cell; }
    private double nodeZ(int i, int j) { return (j + 0.5 + 0.34 * Hash.signed(Hash.hash(sMeander ^ 0x4E2L, i, j))) * cell; }

    private double[] lines(int ci, int cj) {
        int r = (int) Math.ceil(FAR * hs / cell) + 2, n = 0;
        double[] s = new double[4 * (2 * r + 1) * (2 * r + 1)];
        for (int j = cj - r; j <= cj + r; j++) for (int i = ci - r; i <= ci + r; i++) {
            int p = hy.river(i, j);
            boolean lake = p == 0 && hy.lake(i, j) >= 0;
            if (p == 0 && !lake) continue;
            double x = nodeX(i, j), z = nodeZ(i, j);
            s[n++] = x; s[n++] = z;
            if (lake) { s[n++] = 0; s[n++] = 0; continue; }
            int d = HydroL1.dir(p), ri = i + PriorityFlood.DX[d], rj = j + PriorityFlood.DZ[d];
            s[n++] = nodeX(ri, rj) - x; s[n++] = nodeZ(ri, rj) - z;
        }
        return java.util.Arrays.copyOf(s, n);
    }

    // ------------------------------------------------------------------ the Dales
    /** Broad, smooth green hills with wide valleys, a limestone scar along the shoulder; groves in the hollows, fields everywhere else. */
    double dales(double x, double z, double base, double e, double room) {
        double wx = x + 160 * nz.fbm(0, sDale, x / 900, z / 900, 2), wz = z + 160 * nz.fbm(2, sDale ^ 1, x / 900, z / 900, 2);
        double n1 = Math.abs(nz.fbm(4, sDale ^ 2, wx / 1900, wz / 1900, 2));
        double main = Noise.smoothstep(40, 620, room), side = Noise.smoothstep(0.02, 0.4, n1);
        double p = main * (0.35 + 0.65 * side);
        double high = 60 + 55 * (0.5 + 0.5 * nz.fbm(6, sDale ^ 3, x / 7000, z / 7000, 2));
        double h = high * p + 5 * (0.4 + 0.6 * main) * nz.fbm(8, sDale ^ 4, x / 240, z / 240, 2) + 1.1 * nz.fbm(10, sDale ^ 5, x / 60, z / 60, 2);
        // the scar: a low cliff of limestone where a hard bed comes out of the slope
        double on = Noise.smoothstep(0.0, 0.25, nz.fbm(12, sDale ^ 6, x / 420, z / 420, 2));
        rock = false;
        if (on > 0) {
            double q = p - 0.46 - 0.10 * nz.fbm(14, sDale ^ 7, x / 600, z / 600, 1) + 0.012 * nz.fbm(15, sDale ^ 8, x / 25, z / 25, 2);
            h += on * 9 * Noise.smoothstep(-0.007, 0.007, q);
            rock = on > 0.4 && q > -0.006 && q < 0.006 && main > 0.15 && side > 0.04 && side < 0.97;
        }
        double grove = nz.fbm(17, sDale ^ 9, x / 170, z / 170, 2) + 0.15 * (1 - p);
        woods = rock ? 0 : grove > 0.3 ? 0.9 : 0.018;
        calm = 0.55;
        return base + 0.22 * (e - base) + h;
    }

    // ------------------------------------------------------------------ the Highlands
    /** Deep U-shaped glens between craggy, broken mountains; hummocks of moraine on the floors, side glens hanging a little above the main ones. */
    double glens(double x, double z, double base, double e, double room) {
        double p = glen(x, z, room);
        double high = 175 + 140 * (0.5 + 0.5 * nz.fbm(24, sGlen ^ 3, x / 8000, z / 8000, 2));
        double up = Noise.smoothstep(0.25, 0.7, p), h = high * p;
        h += up * (16 * (nz.ridgedSoft(26, sGlen ^ 4, x / 170, z / 170, 3, 0.06) - 0.5) + 5 * nz.fbm(29, sGlen ^ 5, x / 38, z / 38, 2));
        h += 0.22 * high * ColumnSampler.peaks(wx / 430, wz / 430, sGlen ^ 6) * Noise.smoothstep(0.55, 1, p);
        h += (1 - up) * (3.2 * nz.fbm(31, sGlen ^ 7, x / 48, z / 48, 2) + 1.5);
        // beds of hard rock: broken bands of crag across the slopes, grass on the ledges between
        double bed = 17, tilt = (h + 0.12 * x + 0.07 * z) / bed, fr = tilt - Math.floor(tilt);
        double band = up * Noise.smoothstep(-0.15, 0.2, nz.fbm(33, sGlen ^ 8, x / 110, z / 110, 2));
        h += 0.55 * band * bed * (Noise.smoothstep(0.38, 0.62, fr) - fr);
        double spot = nz.fbm(35, sGlen ^ 9, x / 21, z / 21, 2);
        rock = band > 0.35 && fr > 0.36 && fr < 0.64 || up > 0.5 && spot > 0.42 - 0.2 * p;
        double wood = nz.fbm(37, sGlen ^ 10, x / 230, z / 230, 2);
        woods = rock ? 0 : p < 0.45 && wood > 0.22 ? 0.75 : 0.02 * (1 - up);
        calm = 0.45;
        return base + 0.25 * (e - base) + h;
    }

    private double wx, wz;

    /** 0 on the floor of a glen, 1 on the tops. */
    private double glen(double x, double z, double room) {
        double s2 = Noise.smoothstep(0.035, 0.33, Math.abs(side(x, z)));
        return Math.min(Noise.smoothstep(55, 430, room), 0.10 * Noise.smoothstep(55, 260, room) + 0.90 * s2);
    }

    /** The side glens run along the zero lines of this. */
    double side(double x, double z) {
        wx = x + 210 * nz.fbm(18, sGlen, x / 1100, z / 1100, 2); wz = z + 210 * nz.fbm(20, sGlen ^ 1, x / 1100, z / 1100, 2);
        return nz.fbm(22, sGlen ^ 2, wx / 2300, wz / 2300, 2);
    }

    // ------------------------------------------------------------------ the Alpstein
    /** Rolling meadows, then a wooded slope under a long wall of pale limestone, with fins of rock standing on top. */
    double alp(double x, double z, double base, double e, double room) {
        double ax = x + 260 * nz.fbm(40, sAlp, x / 1300, z / 1300, 2), az = z + 260 * nz.fbm(42, sAlp ^ 1, x / 1300, z / 1300, 2);
        double keep = Noise.smoothstep(80, 430, room), t0 = 0.10;
        double t = nz.fbm(44, sAlp ^ 2, ax / 5200, az / 5200, 3) + 0.018 * nz.fbm(47, sAlp ^ 3, x / 70, z / 70, 2) - 0.45 * (1 - keep);
        double ramp = Noise.smoothstep(t0 - 0.21, t0 - 0.008, t), rib = nz.fbm(79, sAlp ^ 10, x / 21, z / 21, 2), wall, top = Noise.smoothstep(t0, t0 + 0.05, t);
        // the wall: buttresses and gullies, broken by a ledge at a height that changes along it
        double tw = t + 0.0045 * rib, ledge = 0.35 + 0.3 * (0.5 + 0.5 * nz.fbm(77, sAlp ^ 11, x / 150, z / 150, 2)), back = 0.004 + 0.012 * Noise.smoothstep(-0.2, 0.4, rib + 0.3);
        wall = ledge * Noise.smoothstep(t0 - 0.004, t0 + 0.002, tw) + (1 - ledge) * Noise.smoothstep(t0 + back, t0 + back + 0.007, tw);
        double high = 160 + 100 * (0.5 + 0.5 * nz.fbm(49, sAlp ^ 4, x / 9000, z / 9000, 2));
        double h = high * (0.5 * ramp * ramp + 0.34 * wall);
        double fin = 0;
        if (top > 0) {      // fins along the range: steep on both sides, longer than wide
            fin = ColumnSampler.peaks((0.8 * ax + 0.6 * az) / 330, (-0.6 * ax + 0.8 * az) / 120, sAlp ^ 5);
            h += top * (75 * fin + 10 * nz.fbm(51, sAlp ^ 6, x / 45, z / 45, 2));
        }
        double plain = 9 * nz.fbm(53, sAlp ^ 7, x / 420, z / 420, 2) + 2.2 * nz.fbm(55, sAlp ^ 8, x / 120, z / 120, 2);
        h += (1 - ramp) * plain;
        rock = tw > t0 - 0.005 && tw < t0 + back + 0.009 || top > 0.3 && fin > 0.34;
        double glade = nz.fbm(57, sAlp ^ 9, x / 260, z / 260, 2);
        woods = rock ? 0 : ramp < 0.12 ? (glade > 0.42 ? 0.9 : 0.012) : t < t0 ? (glade > 0.12 ? 0.03 : 1) : 0.05;
        calm = 0.65 + 0.2 * ramp;
        return base + 0.2 * (e - base) + h;
    }

    // ------------------------------------------------------------------ Monument Valley
    /** What a butte adds to the plain at a point (blocks): sheer fluted walls on a cone of rubble. Mesas, buttes and groups of spires. */
    double buttes(double x, double z, double open) {
        int ci = Noise.fastFloor(x / SITE), cj = Noise.fastFloor(z / SITE);
        double best = 0;
        rock = false;
        double flute = Double.NaN;
        for (int dj = -1; dj <= 1; dj++) for (int di = -1; di <= 1; di++) {
            long h = Hash.hash(sRed, ci + di, cj + dj);
            double px = (ci + di + 0.2 + 0.6 * Hash.unit(Hash.mix(h))) * SITE, pz = (cj + dj + 0.2 + 0.6 * Hash.unit(Hash.mix(h ^ 1))) * SITE;
            double u = Hash.unit(Hash.mix(h ^ 2)), v = Hash.unit(Hash.mix(h ^ 3)), a = Math.PI * Hash.unit(Hash.mix(h ^ 4));
            double dx = x - px, dz = z - pz;
            if (dx * dx + dz * dz > 520.0 * 520.0) continue;
            if (Hash.unit(h) > 0.9 * open * Noise.smoothstep(-0.45, -0.1, Noise.fbm(sRed ^ 0x5L, px / 5000, pz / 5000, 2))) continue;
            double ca = Trig.cos(a), sa = Trig.sin(a), along = dx * ca + dz * sa, across = -dx * sa + dz * ca;
            if (Double.isNaN(flute)) flute = 7 * nz.fbm(60, sRed ^ 6, x / 45, z / 45, 2) + 2.6 * nz.fbm(62, sRed ^ 7, x / 11, z / 11, 2);
            double d, high;
            if (u < 0.78) {
                double r = u < 0.32 ? 95 + 95 * v : 32 + 40 * v, el = 1 + 0.7 * Hash.unit(Hash.mix(h ^ 5));
                d = Math.sqrt(along * along / (el * el) + across * across) - r + Math.min(1, r / 60) * flute;
                high = 95 + 60 * Hash.unit(Hash.mix(h ^ 6));
            } else {        // a row of spires, what is left of a wall
                d = 1e9; high = 80 + 55 * v;
                double all = high;
                for (int q = -1; q <= 1; q++) {
                    long hq = Hash.mix(h ^ (0x20L + q));
                    double qd = Math.sqrt((along - 44 * q) * (along - 44 * q) + across * across) - 6 - 7 * Hash.unit(hq) + 0.3 * flute;
                    if (qd < d) { d = qd; all = high * (0.62 + 0.38 * Hash.unit(Hash.mix(hq))); }
                }
                double foot = 0.36 * high;
                best = Math.max(best, cone(d, foot, 1.9 * foot));
                if (d < 1.5) { best = Math.max(best, foot + (all - foot) * Noise.smoothstep(1.5, -1.5, d)); rock = true; }
                continue;
            }
            double foot = 0.42 * high;
            best = Math.max(best, cone(d, foot, 2.3 * foot));
            if (d < 1.5) {
                double shoulder = Noise.smoothstep(-3, -7, d);          // the rim has broken away a step below the top
                best = Math.max(best, foot + (high - foot) * (0.86 + 0.14 * shoulder) * Noise.smoothstep(1.5, -1.5, d));
                rock |= d > -9;
            }
        }
        woods = 0;
        return best;
    }

    /** Rubble at the foot of a wall: concave, a third as steep at its edge as at the top, with thin beds showing through. */
    private static double cone(double d, double high, double wide) {
        if (d >= wide) return 0;
        double t = 1 - Math.max(0, d) / wide, h = high * t * Math.sqrt(t) , bed = 9, s = h / bed, fr = s - Math.floor(s);
        return h + 0.4 * bed * (Noise.smoothstep(0.3, 0.7, fr) - fr) * Math.min(1, h / 6);
    }

    // ------------------------------------------------------------------ tidal flats
    /** Height of the sand in a sheltered bay (0 = sea level): banks that fall dry, winding channels between them. */
    double flats(double x, double z) {
        double ch = Math.abs(nz.fbm(70, sDale ^ 0x11L, x / 340, z / 340, 2));
        return 1.1 * nz.fbm(73, sDale ^ 0x12L, x / 260, z / 260, 2) - 3.2 * Noise.smoothstep(0.07, 0.02, ch);
    }

    /** Where bays are sheltered enough for {@link #flats}, 0..1. */
    double sheltered(double x, double z) { return Noise.smoothstep(-0.05, 0.2, nz.fbm(75, sDale ^ 0x13L, x / 6000, z / 6000, 2)); }
}
