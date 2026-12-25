package com.geoforge.core;

import com.geoforge.core.model.Calendar;
import com.geoforge.core.model.Calendar.Season;
import com.geoforge.core.model.MacroL0;
import org.junit.jupiter.api.Test;

import java.util.Random;

import static com.geoforge.core.model.Calendar.Season.*;
import static org.junit.jupiter.api.Assertions.assertEquals;

class CalendarTest {
    @Test
    void dates() {
        assertEquals(0, Calendar.dayOfYear(23999)); assertEquals(1, Calendar.year(59 * 24000L + 23999));
        assertEquals(2, Calendar.year(60 * 24000L)); assertEquals(0, Calendar.dayOfYear(60 * 24000L));
        assertEquals(59, Calendar.dayOfYear(-1)); assertEquals(0, Calendar.year(-1));
        assertEquals(50 * 24000L + 9000, Calendar.withDay(7 * 24000L + 9000, 50));
    }

    @Test
    void seasons() {
        Season[] north = {SPRING, SUMMER, AUTUMN, WINTER}, south = {AUTUMN, WINTER, SPRING, SUMMER};
        for (int d = 0; d < 60; d++) {
            assertEquals(north[d / 15], Calendar.season(d * 24000L, 40));
            assertEquals(south[d / 15], Calendar.season(d * 24000L, -40));
            assertEquals(d % 15 + 1, Calendar.dayOfSeason(d * 24000L));
        }
        assertEquals(SPRING, Calendar.season(0, 0));
    }

    @Test
    void theYearsWave() {
        assertEquals(1, Calendar.wave(20 * 24000L), 1e-12);
        assertEquals(-1, Calendar.wave(50 * 24000L), 1e-12);
        double sum = 0;
        for (int d = 0; d < 60; d++) sum += Calendar.wave(d * 24000L);
        assertEquals(0, sum, 1e-9);
    }

    @Test
    void swingOnThePlanet() {
        MacroL0 l0 = DeterminismTest.model().l0;
        double w = DeterminismTest.small().mapWidth(), h = DeterminismTest.small().mapHeight();
        Random r = new Random(5);
        for (int i = 0; i < 200; i++) {
            double x = r.nextDouble() * w, z = r.nextDouble() * h, swing = l0.seasonalSwing(x, z);
            assertEquals(0.25 * l0.latitude(z) * (0.4 + 1.2 * l0.continentality(x, z)), swing, 1e-9);
            assertEquals(swing, l0.temperature(x, z, 100, 20 * 24000L) - l0.temperature(x, z, 100), 1e-9);
            // the equator: no swing, and no step on the way across
            assertEquals(0, l0.seasonalSwing(x, h / 2), 1e-9);
            assertEquals(0, l0.seasonalSwing(x, h / 2 - 1), 0.001);
            assertEquals(0, l0.seasonalSwing(x, h / 2 + 1), 0.001);
        }
    }

    @Test
    void lengthOfADay() {
        assertEquals(24000, GeoSettings.dayLength(20));
        assertEquals(28800, GeoSettings.dayLength(24));
        assertEquals(72000, GeoSettings.dayLength(60));
        // as long as the clock really takes
        int ticks = 0, steps = 0;
        while (steps < 24000) if (GeoSettings.dayTicks(++ticks, 60)) steps++;
        assertEquals(72000, ticks, 3);
    }
}
