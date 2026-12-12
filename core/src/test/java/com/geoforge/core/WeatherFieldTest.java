package com.geoforge.core;

import com.geoforge.core.math.Hash;
import com.geoforge.core.model.WeatherField;
import com.geoforge.core.model.WorldModel;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The weather float's bands cover believable shares of the planet: deserts are almost always clear, humid places rain
 * often, storms only form in hot, humid air; the weather moves over time and the derived values stay consistent.
 */
class WeatherFieldTest {
    static WorldModel model;
    static WeatherField field;

    @BeforeAll
    static void build() {
        model = WorldModel.build(GeoSettings.defaults(424242L).withMapSize(1_600_000, 800_000), null);
        field = new WeatherField(model);
    }

    /** Shares of each band per humidity class, over random land columns and times. */
    @Test
    void bandSharesByClimate() {
        int[][] counts = new int[3][4];
        int[] stormHot = new int[2];
        Hash.Rng r = new Hash.Rng(7);
        WeatherField.Sample s = new WeatherField.Sample();
        double mapW = model.l0.w * (double) model.l0.cellSize, mapH = model.l0.h * (double) model.l0.cellSize;
        int land = 0;
        for (int k = 0; k < 400_000 && land < 120_000; k++) {
            double mx = r.nextDouble() * mapW, mz = (0.05 + 0.9 * r.nextDouble()) * mapH;
            double gx = (mx - model.spawnX) / model.hScale(), gz = (mz - model.spawnZ) / model.hScale();
            double elev = model.l0.elevation(mx, mz);
            if (elev <= 2) continue;
            land++;
            double h = model.l0.humidity(mx, mz);
            double t = model.l0.temperature(mx, mz, elev);
            field.sample(gx, gz, r.nextDouble() * 1e7, s);
            int cls = h < 0.2 ? 0 : h < 0.6 ? 1 : 2;
            counts[cls][WeatherField.band(s.weather)]++;
            if (s.weather >= WeatherField.STORM) stormHot[t > 16 && h > 0.45 ? 1 : 0]++;
            // consistency of derived values
            assertTrue(s.weather >= 0 && s.weather <= 1);
            assertEquals(s.weather >= WeatherField.LIGHT_RAIN, s.precipitation > 0);
            if (s.precipitation > 0) assertEquals(1.0, s.cloudiness, 1e-9);
            assertTrue(s.waterFraction >= 0 && s.waterFraction <= 1 && s.vegetation >= 0 && s.vegetation <= 1);
        }
        String[] names = {"arid", "temperate", "humid"};
        for (int c = 0; c < 3; c++) {
            int tot = counts[c][0] + counts[c][1] + counts[c][2] + counts[c][3];
            System.out.printf("%-9s n=%6d  clear %5.1f%%  light %5.1f%%  rain %5.1f%%  storm %5.2f%%%n", names[c], tot,
                    100.0 * counts[c][0] / tot, 100.0 * counts[c][1] / tot, 100.0 * counts[c][2] / tot, 100.0 * counts[c][3] / tot);
        }
        System.out.printf("storm samples: hot+humid %d, elsewhere %d%n", stormHot[1], stormHot[0]);
        double aridWet = 1.0 * (counts[0][1] + counts[0][2] + counts[0][3]) / sum(counts[0]);
        double humidWet = 1.0 * (counts[2][1] + counts[2][2] + counts[2][3]) / sum(counts[2]);
        assertTrue(aridWet < 0.10, "deserts rain too often: " + aridWet);
        assertTrue(humidWet > 0.20, "humid places rain too rarely: " + humidWet);
        assertTrue(counts[2][3] > 0, "no storms in humid places");
        assertEquals(0, stormHot[0], "storms outside hot, humid air");
    }

    /** The pattern moves: the same place changes band over a few in-game hours, and a minute changes little. */
    @Test
    void weatherMovesSmoothly() {
        WeatherField.Sample a = new WeatherField.Sample(), b = new WeatherField.Sample();
        Hash.Rng r = new Hash.Rng(11);
        int changed = 0;
        double maxStep = 0, maxFine = 0;
        for (int k = 0; k < 2000; k++) {
            double gx = (r.nextDouble() - 0.5) * 2e5, gz = (r.nextDouble() - 0.5) * 1e5, t = r.nextDouble() * 1e6;
            field.sample(gx, gz, t, a);
            field.sample(gx, gz, t + 3 * 3600, b);
            if (WeatherField.band(a.weather) != WeatherField.band(b.weather)) changed++;
            field.sample(gx, gz, t + 1, b);
            maxStep = Math.max(maxStep, Math.abs(b.weather - a.weather));
            field.sample(gx, gz, t + 0.01, b);
            maxFine = Math.max(maxFine, Math.abs(b.weather - a.weather));
        }
        System.out.printf("band changed after 3 h: %.1f%%, max change per 1 s %.4f, per 0.01 s %.5f%n", 100.0 * changed / 2000, maxStep, maxFine);
        assertTrue(changed > 100, "weather barely moves");
        // continuous in time: a 100x shorter step gives a roughly 100x smaller change (no jumps)
        assertTrue(maxFine < maxStep / 20, "weather jumps: " + maxFine + " in 0.01 s");
    }

    @Test
    void deterministic() {
        WeatherField other = new WeatherField(model);
        WeatherField.Sample a = new WeatherField.Sample(), b = new WeatherField.Sample();
        for (int k = 0; k < 100; k++) {
            field.sample(k * 977.0, -k * 431.0, k * 1234.5, a);
            other.sample(k * 977.0, -k * 431.0, k * 1234.5, b);
            assertEquals(a.weather, b.weather);
            assertEquals(a.frontal, b.frontal);
            assertEquals(a.cloudiness, b.cloudiness);
        }
    }

    private static int sum(int[] v) { int s = 0; for (int x : v) s += x; return s; }
}
