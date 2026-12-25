package com.geoforge.core;

import com.geoforge.core.math.Hash;
import com.geoforge.core.model.WeatherPattern;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WeatherPatternTest {
    static final WeatherPattern P = new WeatherPattern(424242L);

    /** A share p of all places and times lies below p. */
    @Test
    void ranksAreEven() {
        Hash.Rng r = new Hash.Rng(7);
        int[] below = new int[10];
        int n = 100_000;
        for (int k = 0; k < n; k++) {
            double x = r.range(-2e6, 2e6), z = r.range(-1e6, 1e6), t = r.range(0, 1e7), u = r.range(-6, 11), v = r.range(-1.2, 1.2);
            double rank = P.rank(P.systems(x, z, u, v, t), P.cells(x, z, u, v, t));
            assertTrue(rank >= 0 && rank <= 1);
            for (int i = 1; i < 10; i++) if (rank < i / 10.0) below[i]++;
        }
        for (int i = 1; i < 10; i++) assertEquals(i / 10.0, below[i] / (double) n, 0.02, "share below " + i / 10.0);
    }

    @Test
    void smooth() {
        Hash.Rng r = new Hash.Rng(11);
        double second = 0, hundredth = 0;
        for (int k = 0; k < 2000; k++) {
            double x = r.range(-2e5, 2e5), z = r.range(-1e5, 1e5), t = r.range(0, 1e6);
            for (int which = 0; which < 2; which++) {
                double a = at(which, x, z, t);
                second = Math.max(second, Math.abs(at(which, x, z, t + 1) - a));
                hundredth = Math.max(hundredth, Math.abs(at(which, x, z, t + 0.01) - a));
            }
        }
        assertTrue(second < 0.02, "in 1 s: " + second);
        assertTrue(hundredth < second / 20, "jumps: " + hundredth + " in 0.01 s, " + second + " in 1 s");
    }

    private static double at(int which, double x, double z, double t) { return which == 0 ? P.systems(x, z, 9, -0.8, t) : P.cells(x, z, 9, -0.8, t); }

    @Test
    void sameEverywhere() {
        WeatherPattern same = new WeatherPattern(424242L), other = new WeatherPattern(1L);
        int differs = 0;
        for (int k = 0; k < 100; k++) {
            double x = k * 977.0, z = -k * 431.0, t = k * 1234.5;
            assertEquals(P.systems(x, z, 5, 1, t), same.systems(x, z, 5, 1, t));
            assertEquals(P.cells(x, z, 5, 1, t), same.cells(x, z, 5, 1, t));
            if (P.systems(x, z, 5, 1, t) != other.systems(x, z, 5, 1, t)) differs++;
        }
        assertNotEquals(0, differs);
    }
}
