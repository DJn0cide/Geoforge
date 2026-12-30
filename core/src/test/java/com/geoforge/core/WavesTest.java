package com.geoforge.core;

import com.geoforge.core.math.Hash;
import com.geoforge.core.model.Waves;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** The heights the user asked for, never more than the water allows, the same for everybody. */
class WavesTest {
    private static float[] strong(Waves w, double wind) {
        float[] a = new float[Waves.TRAINS];
        w.strengths(wind * 0.8, wind * 0.6, 0.3, a, 0);
        return a;
    }

    /** Highest wave at one place in eight hours, trough to the next crest; middle of several seeds. */
    private static double highest(double wind, double limit) {
        double[] of = new double[5];
        for (int s = 0; s < of.length; s++) {
            Waves w = new Waves(77L + s);
            float[] a = strong(w, wind);
            double low = 0, high = 0, before = 0;
            for (double t = 0; t < 8 * 3600; t += 0.5) {
                double h = w.height(1000 * s, -400, 1e6 + t, a, 0, limit);
                if (h < 0 && before >= 0) low = 0;
                if (h < 0) low = Math.min(low, h); else high = Math.max(high, h - low);
                before = h;
            }
            of[s] = high;
        }
        java.util.Arrays.sort(of);
        return of[2];
    }

    @Test void asHighAsTheWindSays() {
        double calm = highest(2.5, 15), fresh = highest(10, 15), gale = highest(14, 15), worst = highest(18, 15);
        System.out.printf("highest waves: %.2f %.2f %.2f %.2f%n", calm, fresh, gale, worst);
        assertTrue(calm < 0.5, "calm " + calm);
        assertTrue(fresh > 4 && fresh < 8, "wind 10: " + fresh);
        assertTrue(gale > 8 && gale < 13, "wind 14: " + gale);
        assertTrue(worst > 12 && worst <= 15, "wind 18: " + worst);
    }

    @Test void neverMoreThanTheWaterAllows() {
        assertEquals(0, Waves.limit(12));
        assertEquals(15, Waves.limit(112), 1e-9);
        assertEquals(15, Waves.limit(490));
        Waves w = new Waves(5);
        float[] a = strong(w, 18);
        Hash.Rng r = new Hash.Rng(9);
        for (int i = 0; i < 20000; i++) {
            double limit = r.range(0, 15), h = w.height(r.range(-1e6, 1e6), r.range(-1e6, 1e6), r.range(0, 1e7), a, 0, limit);
            assertTrue(Math.abs(h) <= limit / 2 + 1e-9, h + " of " + limit);
        }
    }

    @Test void theSameTwiceAndNeverJumps() {
        Waves w = new Waves(5), again = new Waves(5);
        float[] a = strong(w, 18), b = strong(again, 18);
        assertArrayEquals(a, b);
        Hash.Rng r = new Hash.Rng(3);
        for (int i = 0; i < 5000; i++) {
            double x = r.range(-1e6, 1e6), z = r.range(-1e6, 1e6), t = r.range(0, 1e6), h = w.height(x, z, t, a, 0, 15);
            assertEquals(h, again.height(x, z, t, b, 0, 15));
            assertEquals(h, w.height(x, z, t + 0.05, a, 0, 15), 0.6, "over a tick");
            assertEquals(h, w.height(x + 0.1, z, t, a, 0, 15), 0.4, "beside");
        }
    }

    @Test void cheapEnoughForAServer() {
        Waves w = new Waves(5);
        float[] a = strong(w, 18);
        double sum = 0;
        long best = Long.MAX_VALUE;
        for (int round = 0; round < 20; round++) {
            long t = System.nanoTime();
            for (int i = 0; i < 10000; i++) sum += w.height(i, round, i * 0.05, a, 0, 15);
            best = Math.min(best, System.nanoTime() - t);
        }
        System.out.printf("a point: %.2f us (%.1f)%n", best / 1e7, sum);
    }
}
