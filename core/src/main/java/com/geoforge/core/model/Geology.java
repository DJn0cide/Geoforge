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
            F_HARD = 7, F_CLIFF = 8, F_MESA = 9, F_GORGE = 10, F_HORN = 11, NF = 12;
    /** Landform classes for the preview. */
    public static final int PLAIN = 0, HILLS = 1, KARST = 2, RIFT_FLOOR = 3, RIFT_FLANK = 4, VOLCANIC = 5, MOUNTAINS = 6,
            CLIFF_COAST = 7, MESA = 8, OCEAN = 9, OLD_UPLAND = 10, HORNS = 11;
    public static final String[] LANDFORM_NAMES = {"plain / basin", "hill country", "karst plateau", "rift floor", "rift flank",
            "volcanic hills", "mountains", "cliff coast", "mesas", "ocean", "old eroded upland", "horn country"};

    private final MacroL0 l0;
    final long sHill, sLith, sHard, sCliff, sMesa, sGorge, sHorn;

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
        return Noise.smoothstep(0.45, 0.8, arid) * Noise.smoothstep(0.2, 0.45, fMesa);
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
            0xFFB0A8A0, 0xFFF0F0E0, 0xFFD08850, 0xFF1F3F7A, 0xFF7A8F55, 0xFF7E6FC0};
}
