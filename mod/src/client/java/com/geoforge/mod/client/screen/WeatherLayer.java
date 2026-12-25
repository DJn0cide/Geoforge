package com.geoforge.mod.client.screen;

import com.geoforge.core.model.AirPhysics;
import com.geoforge.core.model.Weather;
import com.geoforge.core.model.WorldModel;

import java.util.stream.IntStream;

/** The weather as a picture laid over the world map: half see-through colours, ARGB. */
enum WeatherLayer {
    OFF("off"), RAIN("rain"), DAMP("damp air"), TEMPERATURE("temperature"), WIND("wind");

    final String title;
    WeatherLayer(String title) { this.title = title; }

    private static final int ARROW = 24;

    /** w x h pixels around ccx, ccz (map coordinates), sc map blocks each. */
    int[] render(WorldModel m, Weather weather, int w, int h, double ccx, double ccz, double sc, double seconds) {
        int[] px = new int[w * h];
        double hs = m.hScale();
        IntStream.range(0, h).parallel().forEach(y -> {
            double Z = ccz + (y - h / 2.0) * sc, left = ccx - w / 2.0 * sc;
            if (Z < 0 || Z > m.settings.mapHeight()) return;
            int from = (int) Math.max(0, Math.ceil(-left / sc)), to = (int) Math.min(w, Math.floor((m.settings.mapWidth() - left) / sc) + 1);
            if (from >= to) return;
            float[] row = new float[(to - from) * Weather.VALUES], v = new float[Weather.VALUES];
            weather.row(seconds, (left + from * sc - m.spawnX) / hs, (Z - m.spawnZ) / hs, sc / hs, to - from, row, 0);
            for (int x = from; x < to; x++) {
                System.arraycopy(row, (x - from) * Weather.VALUES, v, 0, Weather.VALUES);
                px[y * w + x] = color(v);
            }
        });
        if (this == WIND) for (int y = ARROW / 2; y < h; y += ARROW) for (int x = ARROW / 2; x < w; x += ARROW) {
            float[] v = new float[Weather.VALUES];
            double X = ccx + (x - w / 2.0) * sc, Z = ccz + (y - h / 2.0) * sc;
            if (X < 0 || Z < 0 || X > m.settings.mapWidth() || Z > m.settings.mapHeight()) continue;
            weather.at((X - m.spawnX) / hs, (Z - m.spawnZ) / hs, seconds, v, 0);
            arrow(px, w, h, x, y, v[Weather.WIND_X], v[Weather.WIND_Z]);
        }
        return px;
    }

    private int color(float[] v) {
        return switch (this) {
            case OFF -> 0;
            // grey cloud, blue rain, violet storm
            case RAIN -> v[Weather.RAIN] > 0 ? mix(mix(0xC05A9BE8, 0xE0123FA8, v[Weather.RAIN]), 0xF0A020C0, v[Weather.STORM])
                    : mix(0, 0xA0C8C8C8, (v[Weather.HUMIDITY_LOW] - 0.4f) / 0.6f);
            case DAMP -> mix(0xB0D8A040, 0xD02060D0, (float) (AirPhysics.relative(v[Weather.TEMPERATURE], v[Weather.DEW_POINT]) - 0.2) / 0.8f);
            case TEMPERATURE -> {
                float t = (v[Weather.TEMPERATURE] + 30) / 70;
                yield t < 0.43f ? mix(0xD0F0F0FF, 0xD03080E0, t / 0.43f) : t < 0.7f ? mix(0xD03080E0, 0xD0F0D040, (t - 0.43f) / 0.27f) : mix(0xD0F0D040, 0xD0D02010, (t - 0.7f) / 0.3f);
            }
            case WIND -> mix(0x90204060, 0xD0F0F0A0, (float) Math.hypot(v[Weather.WIND_X], v[Weather.WIND_Z]) / 16);
        };
    }

    private static void arrow(int[] px, int w, int h, int x, int y, float wx, float wz) {
        double len = Math.hypot(wx, wz), l = Math.min(ARROW * 0.45, 2 + len);
        if (len < 0.3) return;
        double dx = wx / len, dz = wz / len;
        for (double k = -l; k <= l; k += 0.5) dot(px, w, h, x + dx * k, y + dz * k);
        for (double k = 0; k <= 4; k += 0.5) {
            dot(px, w, h, x + dx * (l - k) - dz * k * 0.6, y + dz * (l - k) + dx * k * 0.6);
            dot(px, w, h, x + dx * (l - k) + dz * k * 0.6, y + dz * (l - k) - dx * k * 0.6);
        }
    }
    private static void dot(int[] px, int w, int h, double x, double y) {
        int i = (int) Math.round(x), j = (int) Math.round(y);
        if (i >= 0 && j >= 0 && i < w && j < h) px[j * w + i] = 0xFF101010;
    }

    private static int mix(int a, int b, float t) {
        t = Math.max(0, Math.min(1, t));
        int c = 0;
        for (int s = 0; s < 32; s += 8) c |= Math.round((a >>> s & 255) * (1 - t) + (b >>> s & 255) * t) << s;
        return c;
    }
}
