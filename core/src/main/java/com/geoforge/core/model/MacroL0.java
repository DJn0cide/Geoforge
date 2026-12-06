package com.geoforge.core.model;

import com.geoforge.core.GeoSettings;
import com.geoforge.core.math.Noise;

/**
 * Compact L0 macro layers (one value per cellSize x cellSize blocks), in MAP coordinates.
 * Immutable after construction; all samplers are thread-safe and allocation-free.
 */
public final class MacroL0 {
    public final GeoSettings settings;
    public final int cellSize, w, h;
    /** Elevation in blocks relative to sea level (0 = sea, game y = 63 + elev). */
    public final short[] elev;
    /** Sea-level-equivalent annual mean temperature, 0.01 degC (lapse rate applied at runtime). */
    public final short[] tSea;
    /** Humidity index 0..255 (precipitation vs. evaporation demand). */
    public final byte[] hum;
    /** Local datum, blocks above sea level (>= 0). */
    public final short[] datum;
    /** Geothermal factor 0..255. */
    public final byte[] geo;
    /** Province factors 0..255: volcanic arc / convergent, old craton, rift, continental crust. */
    public final byte[] arc, craton, rift, crust;
    /** Tectonic plate id (preview only). */
    public final short[] plate;

    public MacroL0(GeoSettings settings, int cellSize, int w, int h, short[] elev, short[] tSea, byte[] hum,
                   short[] datum, byte[] geo, byte[] arc, byte[] craton, byte[] rift, byte[] crust, short[] plate) {
        this.settings = settings; this.cellSize = cellSize; this.w = w; this.h = h;
        this.elev = elev; this.tSea = tSea; this.hum = hum; this.datum = datum; this.geo = geo;
        this.arc = arc; this.craton = craton; this.rift = rift; this.crust = crust; this.plate = plate;
    }

    private int clampX(int x) { return x < 0 ? 0 : (x >= w ? w - 1 : x); }
    private int clampZ(int z) { return z < 0 ? 0 : (z >= h ? h - 1 : z); }

    /** Elevation at cell (i,j), extrapolated outside the map as abyssal ocean. */
    public float elevAt(int i, int j) {
        if (i < 0 || j < 0 || i >= w || j >= h) return -560f;
        return elev[j * w + i];
    }

    /** Bicubic (Catmull-Rom) elevation at map block coordinates. */
    public double elevation(double x, double z) {
        double gx = x / cellSize - 0.5, gz = z / cellSize - 0.5;
        int i = Noise.fastFloor(gx), j = Noise.fastFloor(gz);
        double tx = gx - i, tz = gz - j;
        double r0 = Noise.cubic(elevAt(i - 1, j - 1), elevAt(i, j - 1), elevAt(i + 1, j - 1), elevAt(i + 2, j - 1), tx);
        double r1 = Noise.cubic(elevAt(i - 1, j), elevAt(i, j), elevAt(i + 1, j), elevAt(i + 2, j), tx);
        double r2 = Noise.cubic(elevAt(i - 1, j + 1), elevAt(i, j + 1), elevAt(i + 1, j + 1), elevAt(i + 2, j + 1), tx);
        double r3 = Noise.cubic(elevAt(i - 1, j + 2), elevAt(i, j + 2), elevAt(i + 1, j + 2), elevAt(i + 2, j + 2), tx);
        return Noise.cubic(r0, r1, r2, r3, tz);
    }

    /** Generic bilinear sampler over a per-cell accessor. */
    public interface CellValue { double get(int index); }

    public double bilinear(CellValue f, double x, double z) {
        double gx = x / cellSize - 0.5, gz = z / cellSize - 0.5;
        int i = Noise.fastFloor(gx), j = Noise.fastFloor(gz);
        double tx = gx - i, tz = gz - j;
        int i0 = clampX(i), i1 = clampX(i + 1), j0 = clampZ(j), j1 = clampZ(j + 1);
        double a = f.get(j0 * w + i0), b = f.get(j0 * w + i1), c = f.get(j1 * w + i0), d = f.get(j1 * w + i1);
        double top = a + (b - a) * tx, bot = c + (d - c) * tx;
        return top + (bot - top) * tz;
    }

    /** Latitude in degrees (+90 = north = map z 0). */
    public double latitude(double z) {
        return 90.0 - 180.0 * z / settings.mapHeight();
    }

    /** Sea-level temperature (degC), with polar extrapolation outside the map. */
    public double seaTemperature(double x, double z) {
        return bilinear(k -> tSea[k] * 0.01, x, z);
    }

    /** Temperature (degC) at a given height above sea level (blocks): lapse 6.5 K/km at 8 m/block. */
    public double temperature(double x, double z, double heightAboveSea) {
        return seaTemperature(x, z) - Math.max(0.0, heightAboveSea) * LAPSE_PER_BLOCK;
    }

    public static final double LAPSE_PER_BLOCK = 0.0065 * 8.0;

    public double humidity(double x, double z) { return bilinear(k -> (hum[k] & 0xFF) / 255.0, x, z); }
    public double geothermal(double x, double z) { return bilinear(k -> (geo[k] & 0xFF) / 255.0, x, z); }
    public double arc(double x, double z) { return bilinear(k -> (arc[k] & 0xFF) / 255.0, x, z); }
    public double craton(double x, double z) { return bilinear(k -> (craton[k] & 0xFF) / 255.0, x, z); }
    public double rift(double x, double z) { return bilinear(k -> (rift[k] & 0xFF) / 255.0, x, z); }
    public double crust(double x, double z) { return bilinear(k -> (crust[k] & 0xFF) / 255.0, x, z); }

    /** Datum (blocks above sea level, unquantised). */
    public double datum(double x, double z) { return bilinear(k -> datum[k], x, z); }

    public long contentHash() {
        long hsh = 0x12345L;
        hsh = mixArr(hsh, elev); hsh = mixArr(hsh, tSea); hsh = mixArr(hsh, hum); hsh = mixArr(hsh, datum);
        hsh = mixArr(hsh, geo); hsh = mixArr(hsh, arc); hsh = mixArr(hsh, craton); hsh = mixArr(hsh, rift);
        hsh = mixArr(hsh, crust); hsh = mixArr(hsh, plate);
        return hsh;
    }

    static long mixArr(long hsh, short[] a) {
        for (short v : a) hsh = hsh * 0x100000001B3L ^ v;
        return com.geoforge.core.math.Hash.mix(hsh);
    }

    static long mixArr(long hsh, byte[] a) {
        for (byte v : a) hsh = hsh * 0x100000001B3L ^ v;
        return com.geoforge.core.math.Hash.mix(hsh);
    }
}
