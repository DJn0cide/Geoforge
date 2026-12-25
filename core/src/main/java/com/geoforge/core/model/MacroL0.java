package com.geoforge.core.model;

import com.geoforge.core.GeoSettings;
import com.geoforge.core.math.Noise;
import com.geoforge.core.math.Trig;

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
        if (i >= 1 && j >= 1 && i < w - 2 && j < h - 2) {       // inside the map: no per-cell bounds
            short[] e = elev;
            int o = (j - 1) * w + i - 1;
            double q0 = Noise.cubic(e[o], e[o + 1], e[o + 2], e[o + 3], tx); o += w;
            double q1 = Noise.cubic(e[o], e[o + 1], e[o + 2], e[o + 3], tx); o += w;
            double q2 = Noise.cubic(e[o], e[o + 1], e[o + 2], e[o + 3], tx); o += w;
            double q3 = Noise.cubic(e[o], e[o + 1], e[o + 2], e[o + 3], tx);
            return Noise.cubic(q0, q1, q2, q3, tz);
        }
        double r0 = Noise.cubic(elevAt(i - 1, j - 1), elevAt(i, j - 1), elevAt(i + 1, j - 1), elevAt(i + 2, j - 1), tx);
        double r1 = Noise.cubic(elevAt(i - 1, j), elevAt(i, j), elevAt(i + 1, j), elevAt(i + 2, j), tx);
        double r2 = Noise.cubic(elevAt(i - 1, j + 1), elevAt(i, j + 1), elevAt(i + 1, j + 1), elevAt(i + 2, j + 1), tx);
        double r3 = Noise.cubic(elevAt(i - 1, j + 2), elevAt(i, j + 2), elevAt(i + 1, j + 2), elevAt(i + 2, j + 2), tx);
        return Noise.cubic(r0, r1, r2, r3, tz);
    }

    /** {@link #elevation} at (x, za) and (x, zb), sharing the interpolation along x where both lie in one cell. */
    public void elevations(double x, double za, double zb, double[] out) {
        double gx = x / cellSize - 0.5, ga = za / cellSize - 0.5, gb = zb / cellSize - 0.5;
        int i = Noise.fastFloor(gx), j = Noise.fastFloor(ga);
        if (j != Noise.fastFloor(gb) || i < 1 || j < 1 || i >= w - 2 || j >= h - 2) { out[0] = elevation(x, za); out[1] = elevation(x, zb); return; }
        double tx = gx - i;
        short[] e = elev;
        int o = (j - 1) * w + i - 1;
        double q0 = Noise.cubic(e[o], e[o + 1], e[o + 2], e[o + 3], tx); o += w;
        double q1 = Noise.cubic(e[o], e[o + 1], e[o + 2], e[o + 3], tx); o += w;
        double q2 = Noise.cubic(e[o], e[o + 1], e[o + 2], e[o + 3], tx); o += w;
        double q3 = Noise.cubic(e[o], e[o + 1], e[o + 2], e[o + 3], tx);
        out[0] = Noise.cubic(q0, q1, q2, q3, ga - j);
        out[1] = Noise.cubic(q0, q1, q2, q3, gb - j);
    }

    private double bytes(byte[] f, double x, double z) {
        double gx = x / cellSize - 0.5, gz = z / cellSize - 0.5;
        int i = Noise.fastFloor(gx), j = Noise.fastFloor(gz);
        double tx = gx - i, tz = gz - j;
        int i0 = clampX(i), i1 = clampX(i + 1), j0 = clampZ(j) * w, j1 = clampZ(j + 1) * w;
        double a = (f[j0 + i0] & 0xFF) / 255.0, b = (f[j0 + i1] & 0xFF) / 255.0, c = (f[j1 + i0] & 0xFF) / 255.0, d = (f[j1 + i1] & 0xFF) / 255.0;
        double top = a + (b - a) * tx, bot = c + (d - c) * tx;
        return top + (bot - top) * tz;
    }

    private double shorts(short[] f, double scale, double x, double z) {
        double gx = x / cellSize - 0.5, gz = z / cellSize - 0.5;
        int i = Noise.fastFloor(gx), j = Noise.fastFloor(gz);
        double tx = gx - i, tz = gz - j;
        int i0 = clampX(i), i1 = clampX(i + 1), j0 = clampZ(j) * w, j1 = clampZ(j + 1) * w;
        double a = f[j0 + i0] * scale, b = f[j0 + i1] * scale, c = f[j1 + i0] * scale, d = f[j1 + i1] * scale;
        double top = a + (b - a) * tx, bot = c + (d - c) * tx;
        return top + (bot - top) * tz;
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
        return shorts(tSea, 0.01, x, z);
    }

    /** Temperature (degC) at a given height above sea level (blocks): lapse 6.5 K/km at 8 m/block. */
    public double temperature(double x, double z, double heightAboveSea) {
        return seaTemperature(x, z) - Math.max(0.0, heightAboveSea) * LAPSE_PER_BLOCK;
    }

    public static final double LAPSE_PER_BLOCK = 0.0065 * 8.0;

    public double humidity(double x, double z) { return bytes(hum, x, z); }
    public double geothermal(double x, double z) { return bytes(geo, x, z); }
    public double arc(double x, double z) { return bytes(arc, x, z); }
    public double craton(double x, double z) { return bytes(craton, x, z); }
    public double rift(double x, double z) { return bytes(rift, x, z); }
    public double crust(double x, double z) { return bytes(crust, x, z); }

    // continentality on a grid of CONT_STEP x CONT_STEP cells, built on first use (derived, not stored)
    private static final int CONT_STEP = 8;
    private volatile float[] cont;
    private int cw, ch;

    // lowland on a grid of LOW_STEP x LOW_STEP cells, built on first use
    private static final int LOW_STEP = 4;
    private static final double LOW_AROUND = 8000;
    private volatile float[] low;
    private int lw, lh;

    /** How high the low land around lies (mean of the lower third within 8,000 game blocks), blocks above the sea, never below 0: what clouds hang over, so mountains reach through them. */
    public double lowland(double x, double z) {
        float[] c = low;
        if (c == null) c = buildLow();
        double gx = x / (cellSize * (double) LOW_STEP) - 0.5, gz = z / (cellSize * (double) LOW_STEP) - 0.5;
        int i = Noise.fastFloor(gx), j = Noise.fastFloor(gz);
        double tx = gx - i, tz = gz - j;
        int i0 = Math.max(0, Math.min(lw - 1, i)), i1 = Math.max(0, Math.min(lw - 1, i + 1));
        int j0 = Math.max(0, Math.min(lh - 1, j)), j1 = Math.max(0, Math.min(lh - 1, j + 1));
        double top = c[j0 * lw + i0] * (1 - tx) + c[j0 * lw + i1] * tx, bot = c[j1 * lw + i0] * (1 - tx) + c[j1 * lw + i1] * tx;
        return top + (bot - top) * tz;
    }

    private synchronized float[] buildLow() {
        if (low != null) return low;
        int nw = (w + LOW_STEP - 1) / LOW_STEP, nh = (h + LOW_STEP - 1) / LOW_STEP;
        float[] c = new float[nw * nh];
        double part = LOW_AROUND * settings.horizontalScale() * settings.worldScale() / cellSize / 4;
        float[] v = new float[81];
        for (int j = 0; j < nh; j++) for (int i = 0; i < nw; i++) {
            for (int a = 0; a < 81; a++)
                v[a] = Math.max(0, elevAt((int) ((i + 0.5) * LOW_STEP + (a % 9 - 4) * part), (int) ((j + 0.5) * LOW_STEP + (a / 9 - 4) * part)));
            java.util.Arrays.sort(v);
            float sum = 0;
            for (int a = 0; a < 27; a++) sum += v[a];
            c[j * nw + i] = sum / 27;
        }
        // twice over its neighbours: no edge where a valley comes into reach
        for (int pass = 0; pass < 2; pass++) {
            float[] s = new float[c.length];
            for (int j = 0; j < nh; j++) for (int i = 0; i < nw; i++) {
                float sum = 0;
                for (int a = 0; a < 9; a++) sum += c[Math.max(0, Math.min(nh - 1, j + a / 3 - 1)) * nw + Math.max(0, Math.min(nw - 1, i + a % 3 - 1))];
                s[j * nw + i] = sum / 9;
            }
            c = s;
        }
        lw = nw; lh = nh;
        low = c;
        return c;
    }

    /**
     * Continentality 0 (open ocean, small islands, windward coasts) .. 1 (deep inside a large continent): land share
     * in rings of 100, 300 and 700 km. Drives the size of the seasonal temperature swing (see {@link #warmestMonth}).
     */
    public double continentality(double x, double z) {
        float[] c = cont;
        if (c == null) c = buildCont();
        double gx = x / (cellSize * (double) CONT_STEP) - 0.5, gz = z / (cellSize * (double) CONT_STEP) - 0.5;
        int i = Noise.fastFloor(gx), j = Noise.fastFloor(gz);
        double tx = gx - i, tz = gz - j;
        int i0 = Math.max(0, Math.min(cw - 1, i)), i1 = Math.max(0, Math.min(cw - 1, i + 1));
        int j0 = Math.max(0, Math.min(ch - 1, j)), j1 = Math.max(0, Math.min(ch - 1, j + 1));
        double a = c[j0 * cw + i0], b = c[j0 * cw + i1], cc = c[j1 * cw + i0], d = c[j1 * cw + i1];
        double top = a + (b - a) * tx, bot = cc + (d - cc) * tx;
        return top + (bot - top) * tz;
    }

    private synchronized float[] buildCont() {
        if (cont != null) return cont;
        int nw = (w + CONT_STEP - 1) / CONT_STEP, nh = (h + CONT_STEP - 1) / CONT_STEP;
        float[] c = new float[nw * nh];
        double[] radii = {100_000, 300_000, 700_000}, wts = {0.25, 0.35, 0.4};
        int dirs = 16;
        for (int j = 0; j < nh; j++) for (int i = 0; i < nw; i++) {
            double x = (i + 0.5) * CONT_STEP * cellSize, z = (j + 0.5) * CONT_STEP * cellSize;
            double v = 0;
            for (int r = 0; r < radii.length; r++) {
                int land = 0;
                for (int d = 0; d < dirs; d++) {
                    double a = 2 * Math.PI * (d + 0.5 * r) / dirs;
                    int ci = (int) Math.floor((x + radii[r] * Trig.cos(a)) / cellSize), cj = (int) Math.floor((z + radii[r] * Trig.sin(a)) / cellSize);
                    if (elevAt(ci, cj) > 0) land++;
                }
                v += wts[r] * land / dirs;
            }
            c[j * nw + i] = (float) v;
        }
        cw = nw; ch = nh;
        cont = c;
        return c;
    }

    /**
     * Mean temperature of the warmest month (degC) for an annual mean t: half the annual swing grows with latitude
     * and continentality (Reykjavik ~6 K, London ~7, Moscow ~13, Yakutsk ~28).
     */
    public double warmestMonth(double x, double z, double t) {
        double lat = Math.abs(latitude(z));
        return t + 1 + 0.25 * lat * (0.4 + 1.2 * continentality(x, z));
    }

    /**
     * How far (degC) the seasons move the temperature from its yearly mean: up by this on the north's warmest day, down by it on the
     * coldest. Negative in the south, whose seasons are opposite; 0 at the equator. As in {@link #warmestMonth}, without its constant.
     */
    public double seasonalSwing(double x, double z) {
        return 0.25 * Math.max(-90.0, Math.min(90.0, latitude(z))) * (0.4 + 1.2 * continentality(x, z));
    }

    /** Temperature (degC) at a height on a date, without day and night. Worldgen uses the yearly mean, not this. */
    public double temperature(double x, double z, double heightAboveSea, long dayTime) {
        return temperature(x, z, heightAboveSea) + seasonalSwing(x, z) * Calendar.wave(dayTime);
    }

    /**
     * Climatic tree cover factor 0..1 at annual mean temperature t: trees need a warmest month of about 10 degC (the
     * polar and alpine treeline); they thin over the last degrees.
     */
    public double treeline(double x, double z, double t) {
        return Noise.smoothstep(8.0, 11.0, warmestMonth(x, z, t));
    }

    /** Datum (blocks above sea level, unquantised). */
    public double datum(double x, double z) { return shorts(datum, 1.0, x, z); }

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
