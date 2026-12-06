package com.geoforge.core.io;

import com.geoforge.core.model.MacroL0;

/** Renders macro layers to ARGB pixel arrays (used by the CLI and the in-game preview). */
public final class MapRender {
    private MapRender() {}

    public enum Layer { HEIGHT, TEMPERATURE, HUMIDITY, PLATES, GEOTHERMAL, PROVINCES, DATUM, CLIMATE, RELIEF, LANDFORM, HEIGHTMAP }

    public static int[] render(MacroL0 m, Layer layer) {
        int[] px = new int[m.w * m.h];
        if (layer == Layer.LANDFORM) {
            com.geoforge.core.model.Geology g = new com.geoforge.core.model.Geology(m);
            double[] tmp = new double[com.geoforge.core.model.Geology.NF];
            for (int j = 0; j < m.h; j++) for (int i = 0; i < m.w; i++) {
                double x = (i + 0.5) * m.cellSize, z = (j + 0.5) * m.cellSize;
                px[j * m.w + i] = com.geoforge.core.model.Geology.LANDFORM_COLORS[g.landform(x, z, m.elev[j * m.w + i], tmp)];
            }
            return px;
        }
        if (layer == Layer.RELIEF) {
            for (int j = 0; j < m.h; j++) for (int i = 0; i < m.w; i++) {
                int k = j * m.w + i;
                int c = heightColor(m, i, j);
                double e = m.elev[k];
                double ex = m.elev[j * m.w + Math.min(m.w - 1, i + 1)] - m.elev[j * m.w + Math.max(0, i - 1)];
                double ez = m.elev[Math.min(m.h - 1, j + 1) * m.w + i] - m.elev[Math.max(0, j - 1) * m.w + i];
                double sh = e <= 0 ? 1 : Math.max(0.45, Math.min(1.5, 1.0 + (-ex - ez) * 0.004));
                int r = Math.min(255, (int) (((c >> 16) & 255) * sh)), g = Math.min(255, (int) (((c >> 8) & 255) * sh)), b = Math.min(255, (int) ((c & 255) * sh));
                px[k] = 0xFF000000 | (r << 16) | (g << 8) | b;
            }
            return px;
        }
        for (int j = 0; j < m.h; j++) {
            for (int i = 0; i < m.w; i++) {
                int k = j * m.w + i;
                px[k] = switch (layer) {
                    case HEIGHT -> heightColor(m, i, j);
                    case TEMPERATURE -> ramp(m.tSea[k] * 0.01 - Math.max(0, m.elev[k]) * MacroL0.LAPSE_PER_BLOCK, -35, 35, TEMP);
                    case HUMIDITY -> m.elev[k] <= 0 ? 0xFF203040 : ramp((m.hum[k] & 0xFF) / 255.0, 0, 1, HUM);
                    case PLATES -> plateColor(m.plate[k], m.elev[k] > 0);
                    case GEOTHERMAL -> ramp((m.geo[k] & 0xFF) / 255.0, 0, 1, HEAT);
                    case PROVINCES -> provinces(m, k);
                    case DATUM -> m.elev[k] <= 0 ? 0xFF102030 : ramp(m.datum[k], 0, 600, HEAT);
                    case CLIMATE -> climateClass(m, k);
                    case HEIGHTMAP -> heightmapColor(m.elev[k]);
                    default -> 0;
                };
            }
        }
        return px;
    }

    static final int[][] HYPSO = {
            {-1000, 0x0A1A3A}, {-500, 0x14305E}, {-120, 0x23528F}, {-20, 0x3C7FC0}, {0, 0x6FAEDB},
            {1, 0x5E9C4E}, {40, 0x7FB25A}, {120, 0xC8C27A}, {250, 0xB58A52}, {450, 0x8C6A4A},
            {700, 0xA8A0A0}, {1000, 0xF4F4F8}, {1500, 0xFFFFFF}};
    static final int[][] TEMP = {{-35, 0xF0F0FF}, {-15, 0x7FA6FF}, {0, 0x3A6FD8}, {10, 0x4CB26E},
            {20, 0xE6D35A}, {28, 0xE6863A}, {35, 0xB0221E}};
    static final int[][] HUM = {{0, 0xC9A66B}, {300, 0xE2D48A}, {500, 0x8CC35E}, {700, 0x2E8B57}, {1000, 0x0B4F6C}};
    static final int[][] HEAT = {{0, 0x101018}, {300, 0x4A1E6B}, {600, 0xC0392B}, {850, 0xF39C12}, {1000, 0xFFF3A0}};

    /** Highest surface elevation (blocks above sea) the dimension can hold: top y 1567 minus the sampler's 48-block headroom. */
    public static final double MAX_ELEV = 1567 - 48 - 63;

    /**
     * Grayscale heightmap: black = sea level, white = world height limit, purple = above the limit (would be
     * clipped); oceans in dark blue shades by depth.
     */
    public static int heightmapColor(double e) {
        if (e <= 0) {
            int b = (int) Math.max(18, 70 - Math.min(1, -e / 600.0) * 52);
            return 0xFF000000 | (b / 3 << 8) | b;
        }
        if (e > MAX_ELEV) return 0xFFB000FF;
        int v = (int) Math.round(255 * e / MAX_ELEV);
        return 0xFF000000 | (v << 16) | (v << 8) | v;
    }

    /**
     * Colour of a layer at an arbitrary map point (bilinear macro data), for zoomable maps. {@code px} = map blocks
     * per output pixel (used for relief shading). {@code e} = elevation to use (macro or real surface).
     */
    public static int colorAt(MacroL0 m, com.geoforge.core.model.Geology g, Layer layer, double x, double z, double e, double px, double[] tmp) {
        int cs = m.cellSize;
        int ci = Math.max(0, Math.min(m.w - 1, (int) (x / cs))), cj = Math.max(0, Math.min(m.h - 1, (int) (z / cs)));
        int k = cj * m.w + ci;
        return switch (layer) {
            case HEIGHT, RELIEF -> hypso(e);
            case HEIGHTMAP -> heightmapColor(e);
            case TEMPERATURE -> tempColor(m.temperature(x, z, Math.max(0, e)));
            case HUMIDITY -> e <= 0 ? 0xFF203040 : humColor(m.humidity(x, z));
            case CLIMATE -> e <= 0 ? (e < -150 ? 0xFF14305E : 0xFF3C7FC0) : climateColor(m.temperature(x, z, Math.max(0, e)), m.humidity(x, z));
            case LANDFORM -> com.geoforge.core.model.Geology.LANDFORM_COLORS[g.landform(x, z, e, tmp)];
            case PLATES -> plateColor(m.plate[k], e > 0);
            case PROVINCES -> provinces(m, k);
            case GEOTHERMAL -> ramp(m.geothermal(x, z), 0, 1, HEAT);
            case DATUM -> e <= 0 ? 0xFF102030 : ramp(m.datum(x, z), 0, 600, HEAT);
        };
    }

    /** Multiply an ARGB colour by a brightness factor. */
    public static int shade(int c, double sh) {
        int r = Math.min(255, (int) (((c >> 16) & 255) * sh)), g = Math.min(255, (int) (((c >> 8) & 255) * sh)), b = Math.min(255, (int) ((c & 255) * sh));
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    /** Temperature colour (deg C). */
    public static int tempColor(double t) { return ramp(t, -35, 35, TEMP); }

    /** Humidity colour (0..1). */
    public static int humColor(double h) { return ramp(h, 0, 1, HUM); }

    /** Climate-class colour for a land column with temperature t and humidity hu. */
    public static int climateColor(double t, double hu) {
        if (t < -14) return 0xFFF4F6FA;
        if (t < -4) return 0xFFB8C8C0;
        if (t < 5) return hu > 0.35 ? 0xFF2F5D45 : 0xFF9AA58A;
        if (t < 16) return hu < 0.25 ? 0xFFC9B27A : hu < 0.45 ? 0xFF9DBE6A : 0xFF3F8A3A;
        return hu < 0.22 ? 0xFFE8D28C : hu < 0.45 ? 0xFFC6C25A : hu < 0.65 ? 0xFF6FA83A : 0xFF1F6B2A;
    }

    /** Hypsometric colour for an elevation in blocks relative to sea level. */
    public static int hypso(double e) {
        return ramp(e, 0, 1, HYPSO);
    }

    static int ramp(double v, double lo, double hi, int[][] stops) {
        double t = (v - lo) / (hi - lo);
        if (stops == HUM || stops == HEAT) t = t * 1000;
        else t = v;
        if (t <= stops[0][0]) return 0xFF000000 | stops[0][1];
        for (int s = 1; s < stops.length; s++) {
            if (t <= stops[s][0]) {
                double f = (t - stops[s - 1][0]) / (double) (stops[s][0] - stops[s - 1][0]);
                return 0xFF000000 | lerpRgb(stops[s - 1][1], stops[s][1], f);
            }
        }
        return 0xFF000000 | stops[stops.length - 1][1];
    }

    static int lerpRgb(int a, int b, double f) {
        int r = (int) (((a >> 16) & 255) + (((b >> 16) & 255) - ((a >> 16) & 255)) * f);
        int g = (int) (((a >> 8) & 255) + (((b >> 8) & 255) - ((a >> 8) & 255)) * f);
        int bl = (int) ((a & 255) + ((b & 255) - (a & 255)) * f);
        return (r << 16) | (g << 8) | bl;
    }

    static int heightColor(MacroL0 m, int i, int j) {
        int k = j * m.w + i;
        double e = m.elev[k];
        int c = ramp(e, 0, 0, HYPSO);
        if (e > 0) {
            // snow where cold
            double t = m.tSea[k] * 0.01 - e * MacroL0.LAPSE_PER_BLOCK;
            if (t < -14) c = 0xFFF2F4F8;
            double ex = m.elevAt(i + 1, j) - m.elevAt(i - 1, j);
            double ez = m.elevAt(i, j + 1) - m.elevAt(i, j - 1);
            double shade = 1.0 + (-ex - ez) * 0.004;
            shade = Math.max(0.55, Math.min(1.35, shade));
            c = shadeRgb(c, shade);
        }
        return c;
    }

    static int shadeRgb(int c, double f) {
        int r = Math.min(255, (int) (((c >> 16) & 255) * f));
        int g = Math.min(255, (int) (((c >> 8) & 255) * f));
        int b = Math.min(255, (int) ((c & 255) * f));
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    static int plateColor(int id, boolean land) {
        long hsh = com.geoforge.core.math.Hash.mix(id * 7919L + 13);
        int c = (int) (hsh & 0xFFFFFF) | 0x404040;
        return shadeRgb(c, land ? 1.0 : 0.55);
    }

    static int provinces(MacroL0 m, int k) {
        if (m.elev[k] <= 0) return 0xFF102030;
        int r = m.arc[k] & 0xFF, g = m.craton[k] & 0xFF, b = m.rift[k] & 0xFF;
        return 0xFF000000 | (Math.max(r, 30) << 16) | (Math.max(g, 30) << 8) | Math.max(b, 30);
    }

    /** Rough Whittaker climate class colour (for the CLI / preview "climate" layer). */
    static int climateClass(MacroL0 m, int k) {
        double e = m.elev[k];
        if (e <= 0) return e < -150 ? 0xFF14305E : 0xFF3C7FC0;
        double t = m.tSea[k] * 0.01 - e * MacroL0.LAPSE_PER_BLOCK;
        double hu = (m.hum[k] & 0xFF) / 255.0;
        if (t < -14) return 0xFFF4F6FA;             // ice
        if (t < -4) return 0xFFB8C8C0;              // tundra
        if (t < 5) return hu > 0.35 ? 0xFF2F5D45 : 0xFF9AA58A;  // taiga / cold steppe
        if (t < 16) {
            if (hu < 0.25) return 0xFFC9B27A;       // cold desert / steppe
            if (hu < 0.45) return 0xFF9DBE6A;       // grassland
            return 0xFF3F8A3A;                      // temperate forest
        }
        if (hu < 0.22) return 0xFFE8D28C;           // hot desert
        if (hu < 0.45) return 0xFFC6C25A;           // savanna
        if (hu < 0.65) return 0xFF6FA83A;           // seasonal forest
        return 0xFF1F6B2A;                          // rainforest
    }

    public static void writePng(java.nio.file.Path file, int w, int h, int[] argb) throws java.io.IOException {
        java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_RGB);
        img.setRGB(0, 0, w, h, argb, 0, w);
        java.nio.file.Files.createDirectories(file.toAbsolutePath().getParent());
        javax.imageio.ImageIO.write(img, "png", file.toFile());
    }

    /** Nearest-neighbour downscale for quick-look images. */
    public static int[] downscale(int[] px, int w, int h, int f, int[] outWH) {
        int ow = w / f, oh = h / f;
        int[] o = new int[ow * oh];
        for (int j = 0; j < oh; j++) for (int i = 0; i < ow; i++) o[j * ow + i] = px[(j * f) * w + i * f];
        outWH[0] = ow; outWH[1] = oh;
        return o;
    }

    /** L0 height map at L1 resolution with rivers and lakes drawn, for a window of L1 cells. */
    public static int[] renderHydro(MacroL0 m, com.geoforge.core.model.HydroL1 hy, int i0, int j0, int ww, int hh, int step) {
        int ow = ww / step, oh = hh / step;
        int[] px = new int[ow * oh];
        for (int y = 0; y < oh; y++) {
            for (int x = 0; x < ow; x++) {
                int i = i0 + x * step, j = j0 + y * step;
                double bx = (i + 0.5) * hy.cellSize, bz = (j + 0.5) * hy.cellSize;
                double e = m.elevation(bx, bz);
                int c = ramp(e, 0, 0, HYPSO);
                double t = m.temperature(bx, bz, e);
                if (e > 0 && t < -9) c = 0xFFF2F4F8;
                int best = 0, lake = -1;
                for (int a = 0; a < step && lake < 0; a++) for (int b = 0; b < step; b++) {
                    int l = hy.lake(i + a, j + b);
                    if (l >= 0) { lake = l; break; }
                    int r = hy.river(i + a, j + b);
                    if (r != 0 && com.geoforge.core.model.HydroL1.width(r) > com.geoforge.core.model.HydroL1.width(best)) best = r;
                }
                if (lake >= 0) {
                    byte f = hy.lakeFlags[lake];
                    c = f == com.geoforge.core.model.HydroL1.FLAG_SALT_FLAT ? 0xFFFFFFFF : f != 0 ? 0xFF8FD8D0 : 0xFF2060E0;
                } else if (best != 0) {
                    int wdt = com.geoforge.core.model.HydroL1.width(best);
                    c = wdt >= 60 ? 0xFF0030C0 : wdt >= 15 ? 0xFF2050E0 : 0xFF5080F0;
                }
                px[y * ow + x] = c;
            }
        }
        return px;
    }
}
