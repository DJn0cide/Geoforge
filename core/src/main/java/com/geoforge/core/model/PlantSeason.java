package com.geoforge.core.model;

import com.geoforge.core.math.Noise;

import java.util.function.DoubleBinaryOperator;

/**
 * What the season does to the colour of plants at one place, each 0 to 1: yellow of a hot summer, orange of autumn, grey of winter. Goes by the temperature
 * there and not by the date, so what is hot all year never turns orange. Spring and autumn are equally warm: only whether it gets colder tells them apart.
 */
public record PlantSeason(float yellow, float orange, float grey) {
    public static final PlantSeason NONE = new PlantSeason(0, 0, 0);

    /** AUTUMN: trees that turn. EVERGREEN: only a little greyer in winter. GRASS: straw instead of orange. */
    public enum Kind { AUTUMN, EVERGREEN, GRASS }

    /** How far each may take the colour. Halcyon2's farlight.glsl has the same numbers. */
    public static final double TREE_STRAW = 0.25, GRASS_STRAW = 0.55, AUTUMN_MOST = 0.85, GREY_MOST = 0.45, EVERGREEN_GREY = 0.2, VARY = 0.2;
    public static final int STRAW = 0xC2B04A;

    /**
     * @param mean        yearly mean temperature there (degC), with its height
     * @param signedSwing {@link MacroL0#seasonalSwing}: negative in the south
     */
    public static PlantSeason of(double mean, double signedSwing, long dayTime) { return of(mean, signedSwing, Calendar.wave(dayTime), Calendar.trend(dayTime)); }

    /** For many places on one date: {@link Calendar#wave} and {@link Calendar#trend} worked out once. */
    public static PlantSeason of(double mean, double signedSwing, double wave, double trend) {
        double swing = Math.abs(signedSwing);
        if (swing < 1) return NONE;                          // hardly any seasons: below every threshold
        double off = signedSwing * wave, t = mean + off;
        double falling = Noise.smoothstep(0, 0.6, signedSwing > 0 ? -trend : trend);
        double yellow = Noise.smoothstep(3, 9, off) * Noise.smoothstep(16, 24, t);
        double orange = falling * Noise.smoothstep(3, 8, swing) * (1 - Noise.smoothstep(9, 17, t)) * Noise.smoothstep(-6, 2, t) * Noise.smoothstep(8, 14, mean + swing);
        double grey = Noise.smoothstep(2, 7, -off) * (1 - Noise.smoothstep(0, 8, t));
        return new PlantSeason((float) yellow, (float) orange, (float) grey);
    }

    /**
     * Many places at once, for far land: yellow, orange, grey, 0 for each point as bytes, x first, then z, then the height.
     *
     * @param mean  yearly mean at sea level by block x and z; {@code swing} the same for {@link MacroL0#seasonalSwing}
     * @param y0    height of the lowest points; below the sea it is as warm as at it
     */
    public static void grid(DoubleBinaryOperator mean, DoubleBinaryOperator swing, long dayTime, double x0, double z0, double step, int across, double y0, double yStep, int high, byte[] out) {
        double wave = Calendar.wave(dayTime), trend = Calendar.trend(dayTime);
        for (int j = 0; j < across; j++) for (int i = 0; i < across; i++) {
            double x = x0 + i * step, z = z0 + j * step, m = mean.applyAsDouble(x, z), s = swing.applyAsDouble(x, z);
            for (int k = 0; k < high; k++) {
                PlantSeason p = of(m - Math.max(0, y0 + k * yStep - ColumnSampler.SEA_Y) * MacroL0.LAPSE_PER_BLOCK, s, wave, trend);
                int at = ((k * across + j) * across + i) * 4;
                out[at] = (byte) code(p.yellow * 255); out[at + 1] = (byte) code(p.orange * 255); out[at + 2] = (byte) code(p.grey * 255); out[at + 3] = 0;
            }
        }
    }

    /**
     * A plant's own tint, moved towards the season: it keeps its brightness and part of its hue, so kinds and biomes stay different.
     *
     * @param autumn this kind's autumn colour, for {@link Kind#AUTUMN}
     * @param vary   -1 to 1: how early or late this one is among its neighbours
     */
    public static int mix(int rgb, Kind kind, int autumn, PlantSeason s, double vary) {
        double much = 1 + VARY * vary;
        double r = rgb >> 16 & 255, g = rgb >> 8 & 255, b = rgb & 255, light = light(r, g, b);
        double straw = switch (kind) { case AUTUMN -> s.yellow * TREE_STRAW; case GRASS -> Math.max(s.yellow, 0.8 * s.orange) * GRASS_STRAW; case EVERGREEN -> 0; };
        double turned = kind == Kind.AUTUMN ? Math.min(1, s.orange * much) * AUTUMN_MOST : 0;
        double grey = Math.min(1, s.grey * much) * (kind == Kind.EVERGREEN ? EVERGREEN_GREY : GREY_MOST);
        if (straw == 0 && turned == 0 && grey == 0) return rgb;
        straw = Math.min(1, straw * much);
        double k = light / light(STRAW);
        r += ((STRAW >> 16 & 255) * k - r) * straw; g += ((STRAW >> 8 & 255) * k - g) * straw; b += ((STRAW & 255) * k - b) * straw;
        k = light / Math.max(1, light(autumn));
        r += ((autumn >> 16 & 255) * k - r) * turned; g += ((autumn >> 8 & 255) * k - g) * turned; b += ((autumn & 255) * k - b) * turned;
        r += (light - r) * grey; g += (light - g) * grey; b += (light - b) * grey;
        return rgb & 0xFF000000 | code(r) << 16 | code(g) << 8 | code(b);
    }

    private static double light(int c) { return light(c >> 16 & 255, c >> 8 & 255, c & 255); }
    private static double light(double r, double g, double b) { return 0.30 * r + 0.59 * g + 0.11 * b; }
    private static int code(double v) { return (int) Math.max(0, Math.min(255, v + 0.5)); }
}
