package com.geoforge.core;

import com.geoforge.core.math.Hash;
import com.geoforge.core.model.CalmGrid;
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

    @Test void asSteepAsItIs() {
        Waves w = new Waves(5);
        float[] a = strong(w, 14);
        Hash.Rng r = new Hash.Rng(3);
        double[] s = new double[3];
        double worst = 0, most = 0, off = 0;
        for (int i = 0; i < 5000; i++) {
            double x = r.range(-1e6, 1e6), z = r.range(-1e6, 1e6), t = r.range(0, 1e6), e = 0.25;
            w.surface(x, z, t, a, 0, 15, s);
            assertEquals(w.height(x, z, t, a, 0, 15), s[0]);
            double sx = (w.height(x + e, z, t, a, 0, 15) - w.height(x - e, z, t, a, 0, 15)) / (2 * e), sz = (w.height(x, z + e, t, a, 0, 15) - w.height(x, z - e, t, a, 0, 15)) / (2 * e), gap = Math.hypot(s[1] - sx, s[2] - sz);
            worst = Math.max(worst, gap);
            off += gap;
            most = Math.max(most, Math.hypot(sx, sz));
        }
        System.out.printf("steepest %.2f, off by %.4f, at most %.3f%n", most, off / 5000, worst);
        assertTrue(off / 5000 < 0.01 && worst < 0.35);
    }

    /** All of the sea is 15 high, but one chunk: a full sea again 24 blocks beside it, no step on the way, and no jump when it is built. */
    @Test void calmAroundWhatIsBuilt() {
        boolean[] built = {false};
        CalmGrid g = new CalmGrid(new CalmGrid.Ground() {
            @Override public boolean look(int x, int z, float[] own) { java.util.Arrays.fill(own, built[0] && x == 0 && z == 0 ? 0 : 15); return true; }
            @Override public void planet(int x, int z, float[] own) { java.util.Arrays.fill(own, 15); }
        });
        double t = 100;
        for (; t < 110; t += 0.05) { g.moment(t); assertEquals(15, g.at(8, 8), 1e-6); }
        built[0] = true;
        double before = 15;
        for (; t < 140; t += 0.05) {
            g.moment(t);
            double v = g.at(8, 8);
            for (int x = -40; x < 60; x++) g.at(x, 8);
            assertTrue(v <= before + 1e-6 && before - v < 0.08, before + " to " + v);
            before = v;
        }
        assertEquals(0, before);
        assertEquals(0, g.at(16, 8), 1e-6, "its edge");
        assertEquals(0, g.at(20, 8), 1e-6, "beside it");
        assertEquals(15, g.at(16 + 8 + 24 - 4 + 0.01, 8), 0.1);
        assertEquals(15, g.at(-48, 8), 1e-6);
        for (double x = 0; x < 60; x += 0.5) assertTrue(Math.abs(g.at(x + 0.5, 8) - g.at(x, 8)) < 0.33, "at " + x);
    }

    /** Asked for a whole area, which looks at little where all is at rest: the same as cell by cell, also after something is built or the eye has moved. */
    @Test void aWholeAreaFollows() {
        boolean[] built = {false};
        CalmGrid.Ground ground = new CalmGrid.Ground() {
            @Override public boolean look(int x, int z, float[] own) { java.util.Arrays.fill(own, built[0] && x == 3 && z == -2 ? 0 : 15); return true; }
            @Override public void planet(int x, int z, float[] own) { java.util.Arrays.fill(own, x > 9 ? 4 : 15); }
        };
        CalmGrid one = new CalmGrid(ground), all = new CalmGrid(ground);
        float[] a = new float[64 * 64];
        for (int f = 0; f < 9000; f++) {
            double t = 100 + f * 0.01;
            if (f == 3000) built[0] = true;
            int x = -31 + f / 6000 * 5, z = -33;
            one.moment(t);
            for (int j = -8; j < 72; j += 2) for (int i = -8; i < 72; i += 2) one.cell(x + i, z + j);
            all.moment(t);
            all.area(x, z, 64, a);
            float off = 0;
            for (int j = 0; j < 64; j++) for (int i = 0; i < 64; i++) off = Math.max(off, Math.abs(a[j * 64 + i] - one.cell(x + i, z + j)));
            if (f % 3000 > 2900) if (off > 0) { StringBuilder d = new StringBuilder(); for (int j = 0; j < 64; j++) for (int i = 0; i < 64; i++) if (a[j * 64 + i] != one.cell(x + i, z + j) && d.length() < 200) d.append(x + i).append(',').append(z + j).append(" area ").append(a[j * 64 + i]).append(" cell ").append(one.cell(x + i, z + j)).append("; "); fail("frame " + f + ": " + d); }
        }
        assertEquals(0, a[33 - 4 << 6 | 31 - 5 + 6]);
        long t = System.nanoTime();
        for (int f = 0; f < 1000; f++) { all.moment(190 + f * 0.01); all.area(-26, -33, 64, a); }
        System.out.println("a calm area at rest: " + (System.nanoTime() - t) / 1000000 + " us a frame");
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
