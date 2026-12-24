package com.geoforge.core;

import com.geoforge.core.model.PlantSeason;
import com.geoforge.core.model.PlantSeason.Kind;
import org.junit.jupiter.api.Test;

import static com.geoforge.core.model.PlantSeason.NONE;
import static org.junit.jupiter.api.Assertions.*;

class PlantSeasonTest {
    private static PlantSeason at(double mean, double swing, double day) { return PlantSeason.of(mean, swing, Math.round(day * 24000)); }
    private static void near(PlantSeason a, PlantSeason b, double by) {
        assertEquals(a.yellow(), b.yellow(), by, "yellow"); assertEquals(a.orange(), b.orange(), by, "orange"); assertEquals(a.grey(), b.grey(), by, "grey");
    }
    private static void check(double mean, double swing, int day, double yellow, double orange, double grey) {
        near(new PlantSeason((float) yellow, (float) orange, (float) grey), at(mean, swing, day), 0.02);
    }

    @Test
    void climates() {
        check(13, 16, 20, 1, 0, 0); check(13, 16, 38, 0, 1, 0); check(13, 16, 50, 0, 0, 1); check(13, 16, 7, 0, 0, 0);
        check(11, 9, 35, 0, .84, 0); check(-2, 16, 30, 0, 1, 0);
        for (int d = 0; d < 60; d++) {
            assertEquals(0, at(28, 8, d).orange(), "hot desert, day " + d);
            assertEquals(NONE, at(26, .5, d), "jungle, day " + d);
            near(at(13, 16, d), at(13, -16, (d + 30) % 60), 1e-5);      // the south
        }
    }

    @Test
    void noJumps() {
        for (double[] c : new double[][]{{13, 16}, {-2, 16}, {11, 9}, {28, 8}, {6, -20}})
            for (int h = 0; h < 2 * 60 * 24; h++) near(at(c[0], c[1], h / 24.0), at(c[0], c[1], (h + 1) / 24.0), 0.05);
    }

    @Test
    void mixing() {
        int oak = 0x59AE30, birch = 0x80A755, russet = 0xB5561E, gold = 0xD9A520;
        for (Kind k : Kind.values()) assertEquals(oak, PlantSeason.mix(oak, k, russet, NONE, 1));
        PlantSeason summer = new PlantSeason(1, 0, 0), autumn = new PlantSeason(0, 1, 0), winter = new PlantSeason(0, 0, 1);
        assertEquals(oak, PlantSeason.mix(oak, Kind.EVERGREEN, russet, new PlantSeason(1, 1, 0), 1));
        for (double v = -1; v <= 1; v += 0.25) for (PlantSeason s : new PlantSeason[]{summer, autumn, winter, new PlantSeason(1, 1, 1)}) {
            int grass = PlantSeason.mix(0x91BD59, Kind.GRASS, russet, s, v);
            assertTrue((grass >> 16 & 255) <= 1.35 * (grass >> 8 & 255), Integer.toHexString(grass));
            if (s.grey() == 0) for (Kind k : Kind.values()) assertEquals(1, light(PlantSeason.mix(oak, k, russet, s, v)) / light(oak), 0.15, k + " " + v);
        }
        int o = PlantSeason.mix(oak, Kind.AUTUMN, russet, autumn, 0), b = PlantSeason.mix(birch, Kind.AUTUMN, gold, autumn, 0), b2 = PlantSeason.mix(birch, Kind.AUTUMN, russet, autumn, 0);
        System.out.printf("oak %06x -> %06x, birch %06x -> %06x, oak in winter %06x, grass in summer %06x%n", oak, o, birch, b, PlantSeason.mix(oak, Kind.AUTUMN, russet, winter, 0), PlantSeason.mix(0x91BD59, Kind.GRASS, 0, summer, 0));
        assertTrue((o >> 16 & 255) > 1.5 * (o >> 8 & 255), "an oak is russet");
        assertNotEquals(o, b2, "even with the same autumn colour");
        assertTrue(Math.abs((o >> 8 & 255) - (b >> 8 & 255)) > 25, "oak and birch are far apart");
    }

    private static double light(int c) { return 0.30 * (c >> 16 & 255) + 0.59 * (c >> 8 & 255) + 0.11 * (c & 255); }

    @Test
    void aGridIsTheSameAsItsPoints() {
        long time = Math.round(38 * 24000L);
        java.util.function.DoubleBinaryOperator mean = (x, z) -> 13 + x / 1000, swing = (x, z) -> 16 - z / 2000;
        byte[] out = new byte[5 * 5 * 3 * 4];
        PlantSeason.grid(mean, swing, time, -4000, 1000, 2000, 5, 63, 200, 3, out);
        boolean any = false;
        for (int k = 0; k < 3; k++) for (int j = 0; j < 5; j++) for (int i = 0; i < 5; i++) {
            double x = -4000 + 2000 * i, z = 1000 + 2000 * j;
            PlantSeason want = PlantSeason.of(13 + x / 1000 - 200 * k * 0.0065 * 8, 16 - z / 2000, time);
            int at = ((k * 5 + j) * 5 + i) * 4;
            assertEquals(want.yellow() * 255, out[at] & 255, 0.51); assertEquals(want.orange() * 255, out[at + 1] & 255, 0.51);
            assertEquals(want.grey() * 255, out[at + 2] & 255, 0.51); assertEquals(0, out[at + 3]);
            any |= out[at + 1] != 0;
        }
        assertTrue(any);
    }
}
