package com.geoforge.core.model;

import com.geoforge.core.math.Hash;
import com.geoforge.core.math.Noise;

/**
 * Slowly varying geological / climatic fields shared by the terrain sampler and the map preview:
 * tectonic setting (arc, craton age, rift), climate, hill regions, lithology (karst limestone), rock hardness,
 * sea-cliff and mesa tendencies. Thread-safe (stateless apart from seeds).
 */
public final class Geology {
    public static final int F_ARC = 0, F_AGE = 1, F_RIFT = 2, F_HUM = 3, F_TEMP = 4, F_REGION = 5, F_LITH = 6,
            F_HARD = 7, F_CLIFF = 8, F_MESA = 9, F_GORGE = 10, F_HORN = 11, F_HAJAR = 12, F_DALE = 13, F_GLEN = 14, F_ALP = 15, F_CANYON = 16, F_RED = 17, NF = 18;
    /** Landform classes for the preview. */
    public static final int PLAIN = 0, HILLS = 1, KARST = 2, RIFT_FLOOR = 3, RIFT_FLANK = 4, VOLCANIC = 5, MOUNTAINS = 6,
            CLIFF_COAST = 7, MESA = 8, OCEAN = 9, OLD_UPLAND = 10, HORNS = 11, HAJAR = 12, DALES = 13, GLENS = 14, ALPSTEIN = 15, CANYONS = 16;
    public static final String[] LANDFORM_NAMES = {"plain / basin", "hill country", "karst plateau", "rift floor", "rift flank",
            "volcanic hills", "mountains", "cliff coast", "mesas", "ocean", "old eroded upland", "horn country", "desert ranges",
            "dales", "highland glens", "meadows and rock walls", "canyon plateau"};

    private final MacroL0 l0;
    final long sHill, sLith, sHard, sCliff, sMesa, sGorge, sHorn, sHajar, sIsles;

    public Geology(MacroL0 l0) {
        this.l0 = l0;
        long seed = l0.settings.seed();
        sHill = Hash.hash(seed, 0x2D5L);
        sLith = Hash.hash(seed, 0x2DEL);
        sHard = Hash.hash(seed, 0x2DFL);
        sCliff = Hash.hash(seed, 0x2DBL);
        sMesa = Hash.hash(seed, 0x2DAL);
        sGorge = Hash.hash(seed, 0x2DCL);
        sHorn = Hash.hash(seed, 0x2E8L);
        sHajar = Hash.hash(seed, 0x2E9L);
        sIsles = Hash.hash(seed, 0x2EEL);
    }

    public void sample(double mx, double mz, double[] out, int o) {
        out[o + F_ARC] = l0.arc(mx, mz);
        out[o + F_AGE] = l0.craton(mx, mz);
        out[o + F_RIFT] = l0.rift(mx, mz);
        out[o + F_HUM] = l0.humidity(mx, mz);
        out[o + F_TEMP] = l0.seaTemperature(mx, mz);
        out[o + F_REGION] = 0.5 + 0.5 * Noise.fbm(sHill, mx / 30000.0, mz / 30000.0, 3);
        out[o + F_LITH] = 0.5 + 0.5 * Noise.fbm(sLith, mx / 42000.0, mz / 42000.0, 3);
        out[o + F_HARD] = 0.5 + 0.5 * Noise.fbm(sHard, mx / 18000.0, mz / 18000.0, 3);
        out[o + F_CLIFF] = Noise.fbm(sCliff, mx / 25000.0, mz / 25000.0, 3);
        out[o + F_MESA] = Noise.fbm(sMesa, mx / 20000.0, mz / 20000.0, 2);
        out[o + F_GORGE] = Noise.fbm(sGorge, mx / 30000.0, mz / 30000.0, 3);
        out[o + F_HORN] = hornOf(mx, mz, out[o + F_TEMP], out[o + F_HUM], out[o + F_ARC], out[o + F_RIFT]);
        out[o + F_HAJAR] = hajarOf(mx, mz, out[o + F_TEMP], out[o + F_HUM]);
        isles(mx, mz, out, o);
        // red desert (Monument Valley, Glen Canyon): warm, dry to half-dry land outside the desert ranges
        double red = Noise.smoothstep(6, 10, out[o + F_TEMP]) * Noise.smoothstep(0.42, 0.35, out[o + F_HUM]) * (1 - out[o + F_HAJAR]);
        if (red > 0) red *= Noise.smoothstep(-0.08, 0.02, Noise.fbm(sMesa ^ 0x1L, mx / 60000.0, mz / 60000.0, 3));
        out[o + F_RED] = red;
        out[o + F_CANYON] = red <= 0 ? 0 : red * Noise.smoothstep(-0.05, 0.12, out[o + F_GORGE]);
    }

    /**
     * Desert range country 0..1 (the Hajar mountains of Oman and the Emirates): about two thirds of the hot deserts, where bare, sharply cut
     * ranges stand out of gravel fans and orange dunes.
     */
    double hajarOf(double mx, double mz, double seaT, double hum) {
        double c = Noise.smoothstep(16, 20, seaT) * Noise.smoothstep(0.27, 0.19, hum);
        return c <= 0 ? 0 : c * Noise.smoothstep(-0.2, -0.06, Noise.fbm(sHajar, mx / 85000.0, mz / 85000.0, 3));
    }

    /**
     * Three countries of cool, wet land, side by side in regions of their own: the Dales where it is mild, the Highlands where it is colder
     * (both in the same regions, as on the island of Britain), the meadows and rock walls of the Alpstein in others. Not on volcanic arcs, in
     * rifts or among the horns.
     */
    private void isles(double mx, double mz, double[] out, int o) {
        out[o + F_DALE] = out[o + F_GLEN] = out[o + F_ALP] = 0;
        double t = out[o + F_TEMP], c = Noise.smoothstep(2, 5, t) * Noise.smoothstep(19, 17, t) * Noise.smoothstep(0.42, 0.5, out[o + F_HUM])
                * (1 - Noise.smoothstep(0.4, 0.7, out[o + F_ARC])) * (1 - Noise.smoothstep(0.5, 0.75, out[o + F_RIFT])) * (1 - Noise.smoothstep(0, 0.4, out[o + F_HORN]));
        if (c <= 0) return;
        double n = Noise.fbm(sIsles, mx / 70000.0, mz / 70000.0, 3);
        double brit = c * Noise.smoothstep(0.07, 0.15, n), cold = Noise.smoothstep(10.5, 8.5, t + 6 * Noise.fbm(sIsles ^ 0x1L, mx / 30000.0, mz / 30000.0, 2));
        out[o + F_DALE] = brit * (1 - cold) * Noise.smoothstep(17, 15, t);
        out[o + F_GLEN] = brit * cold;
        out[o + F_ALP] = c * Noise.smoothstep(8.5, 11, t) * Noise.smoothstep(-0.09, -0.17, n);      // warm enough that the meadows stay green
    }

    /** The ranges inside that country: 1 on the line of a range, falling to 0 a few thousand blocks beside it. */
    public double hajarRange(double mx, double mz) {
        double v = Math.abs(Noise.fbm(sHajar ^ 0x1L, mx / 42000.0, mz / 42000.0, 3) + 0.03 * Noise.fbm(sHajar ^ 0x2L, mx / 3500.0, mz / 3500.0, 3));
        return Math.max(0, 1 - v / 0.13);
    }

    /**
     * Horn country 0..1: cool, wet, once glaciated land where stocks of hard rock were left standing as lone peaks above
     * softer, green hills (Dolomites, Torres del Paine, Lofoten, the Cuillin).
     */
    private double hornOf(double mx, double mz, double seaT, double hum, double arc, double rift) {
        double c = Noise.smoothstep(-3, 2, seaT) * Noise.smoothstep(20, 16, seaT) * Noise.smoothstep(0.38, 0.52, hum)
                * (1 - Noise.smoothstep(0.5, 0.8, arc)) * (1 - Noise.smoothstep(0.5, 0.75, rift));
        return c <= 0 ? 0 : c * Noise.smoothstep(0.1, 0.24, Noise.fbm(sHorn, mx / 56000.0, mz / 56000.0, 3));
    }

    public double horn(double mx, double mz) {
        return hornOf(mx, mz, l0.seaTemperature(mx, mz), l0.humidity(mx, mz), l0.arc(mx, mz), l0.rift(mx, mz));
    }

    /** Karst (limestone tables cut by gorges), 0..1. */
    public static double karstOf(double lith, double arc) {
        return Noise.smoothstep(0.6, 0.75, lith) * (1 - Noise.smoothstep(0.3, 0.6, arc));
    }

    /** Mesa (cap-rock table) province, 0..1: distinct arid regions only. */
    public static double mesaOf(double arid, double fMesa) {
        return Noise.smoothstep(0.35, 0.65, arid) * Noise.smoothstep(0.14, 0.36, fMesa);
    }

    public double karst(double mx, double mz) {
        return karstOf(0.5 + 0.5 * Noise.fbm(sLith, mx / 42000.0, mz / 42000.0, 3), l0.arc(mx, mz));
    }

    /** Dominant landform at a map point (macro elevation e above sea, blocks). */
    public int landform(double mx, double mz, double e, double[] tmp) {
        if (e <= 0) return OCEAN;
        sample(mx, mz, tmp, 0);
        double arc = tmp[F_ARC], age = tmp[F_AGE], rift = tmp[F_RIFT], hum = tmp[F_HUM];
        double arid = Noise.clamp(1 - hum / 0.45, 0, 1);
        if (e > 450) return MOUNTAINS;
        double graben = Noise.smoothstep(0.55, 0.85, rift);
        if (graben > 0.5) return RIFT_FLOOR;
        double flank = Noise.clamp(4 * rift * (1 - rift), 0, 1) * (1 - graben);
        if (flank > 0.55) return RIFT_FLANK;
        if (arc > 0.5) return VOLCANIC;
        if (tmp[F_HORN] > 0.5 && e > 12) return HORNS;
        if (tmp[F_DALE] > 0.5 && e > 6) return DALES;
        if (tmp[F_GLEN] > 0.5 && e > 6) return GLENS;
        if (tmp[F_ALP] > 0.5 && e > 6) return ALPSTEIN;
        if (tmp[F_CANYON] > 0.5 && e > 30) return CANYONS;
        if (tmp[F_HAJAR] > 0.5 && e > 6 && hajarRange(mx, mz) > 0.35) return HAJAR;
        if (karstOf(tmp[F_LITH], arc) > 0.5 && e > 30) return KARST;
        if (mesaOf(arid, tmp[F_MESA]) > 0.5 && e > 20) return MESA;
        if (e < 40 && Noise.smoothstep(-0.05, 0.25, tmp[F_CLIFF]) > 0.6 && arc < 0.3) {
            // near a coast?
            if (l0.elevation(mx + 3000, mz) <= 0 || l0.elevation(mx - 3000, mz) <= 0 || l0.elevation(mx, mz + 3000) <= 0 || l0.elevation(mx, mz - 3000) <= 0)
                return CLIFF_COAST;
        }
        double region = tmp[F_REGION];
        if (age > 0.5 && e > 60) return OLD_UPLAND;
        if (Noise.smoothstep(0.35, 0.75, region) > 0.5) return HILLS;
        return PLAIN;
    }

    public static final int[] LANDFORM_COLORS = {0xFFC8D88A, 0xFF5F9A4A, 0xFFD9CFA8, 0xFFA6D86A, 0xFF2F6B3A, 0xFF8A4A3A,
            0xFFB0A8A0, 0xFFF0F0E0, 0xFFD08850, 0xFF1F3F7A, 0xFF7A8F55, 0xFF7E6FC0, 0xFF8C5A3C,
            0xFF86C24E, 0xFF6B7F52, 0xFF59B07A, 0xFFB8502E};
}
