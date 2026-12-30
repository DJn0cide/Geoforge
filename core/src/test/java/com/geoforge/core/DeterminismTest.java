package com.geoforge.core;

import com.geoforge.core.model.ColumnSampler;
import com.geoforge.core.model.WorldModel;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Golden-hash regression: the macro model and sampled terrain must be bit-identical across runs and machines.
 * If an intentional algorithm change alters these hashes, bump GeoSettings.WORLDGEN_VERSION and update GOLDEN_*.
 */
class DeterminismTest {
    static final long GOLDEN_MODEL = 0x0590da067f40dfdaL;   // worldgen v20
    static final long GOLDEN_COLUMNS = 0xe2202db9ee2d43f5L;  // worldgen v20

    static GeoSettings small() {
        return GeoSettings.defaults(424242L).withMapSize(600_000, 300_000);
    }

    private static WorldModel shared;
    /** The small world, built once for all tests that only read it. */
    static synchronized WorldModel model() { return shared == null ? shared = WorldModel.build(small(), null) : shared; }

    static long columnHash(WorldModel m) {
        ColumnSampler cs = new ColumnSampler(m, ColumnSampler.WORLD_MIN, ColumnSampler.WORLD_MAX);
        long h = 17;
        for (int cz = -40; cz < 40; cz += 7) {
            for (int cx = -40; cx < 40; cx += 7) {
                cs.prepare(cx * 16, cz * 16, 16, 1);
                for (int k = 0; k < 256; k++) {
                    h = h * 31 + cs.surfaceY[k];
                    h = h * 31 + cs.waterY[k];
                    h = h * 31 + cs.kind[k];
                }
            }
        }
        return h;
    }

    @Test
    void repeatableAndGolden() {
        WorldModel a = model();
        WorldModel b = WorldModel.build(small(), null);
        assertEquals(a.contentHash(), b.contentHash(), "model differs between runs");
        long ca = columnHash(a), cb = columnHash(b);
        assertEquals(ca, cb, "columns differ between runs");
        System.out.printf("model hash %016x, column hash %016x, spawn %d,%d%n", a.contentHash(), ca, a.spawnX, a.spawnZ);
        if (GOLDEN_MODEL != 0L) assertEquals(GOLDEN_MODEL, a.contentHash(), "golden model hash changed");
        if (GOLDEN_COLUMNS != 0L) assertEquals(GOLDEN_COLUMNS, ca, "golden column hash changed");
    }

    /** A day of 24000 steps lasts exactly as many minutes as set, and its length changes nothing in the world. */
    @Test
    void dayLength() {
        for (int minutes : new int[]{20, GeoSettings.MIN_DAY_MINUTES, 37, GeoSettings.MAX_DAY_MINUTES}) {
            int steps = 0;
            for (long t = 1_000_001; t <= 1_000_000 + minutes * 1200L; t++) if (GeoSettings.dayTicks(t, minutes)) steps++;
            assertEquals(24000, steps, minutes + " minutes");
        }
        assertEquals(small().hash(), small().withDayMinutes(60).hash());
    }

    /** The border heights a chunk uses for its slope, snow and scree rules are the ones its neighbour generates. */
    @Test
    void bordersMatchNeighbours() {
        WorldModel m = model();
        ColumnSampler a = new ColumnSampler(m, ColumnSampler.WORLD_MIN, ColumnSampler.WORLD_MAX), b = new ColumnSampler(m, ColumnSampler.WORLD_MIN, ColumnSampler.WORLD_MAX);
        final int R = ColumnSampler.RIM, W = 16 + 2 * R;
        long n = 0, off = 0, far = 0, farN = 0, farErr = 0, uneven = 0;
        java.util.Random r = new java.util.Random(11);
        for (int i = 0; i < 160; i++) {
            int gx = m.toGameX(r.nextDouble() * 600_000) & ~15, gz = m.toGameZ((0.1 + 0.8 * r.nextDouble()) * 300_000) & ~15;
            a.prepare(gx, gz, 16, 1);
            int[] own = a.surfaceY.clone(), h = a.heights();
            for (int k = 0; k < 256; k++) assertEquals(own[k], h[(k / 16 + R) * W + k % 16 + R], "heights() changed the chunk itself");
            b.prepare(gx + 16, gz, 16, 1);
            boolean steep = false;
            for (int z = 0; z < 16; z++) {
                int y = b.surfaceY[z * 16];
                n++;
                int e = Math.abs(h[(z + R) * W + R + 16] - y);
                if (e != 0) off++;
                if (e > 1) far++;
                steep |= Math.abs(y - own[z * 16 + 15]) >= 2;
            }
            if (steep) uneven++;
            for (int z = 0; z < 16; z++) for (int d = 1; d < R; d++) {
                farN++;
                farErr += Math.abs(h[(z + R) * W + R + 16 + d] - b.surfaceY[z * 16 + d]);
            }
        }
        System.out.printf("border: %d of %d columns differ, outer rings off by %.3f blocks on average, %d steep borders%n", off, n, farErr / (double) farN, uneven);
        // the geology lattice starts at each grid's own corner, so a column can round the other way; more is only possible
        // beside standing water (raised banks)
        org.junit.jupiter.api.Assertions.assertTrue(far <= n / 1000, far + " border columns are more than a block off");
        org.junit.jupiter.api.Assertions.assertTrue(off <= n / 40, off + " of " + n + " border columns differ from the neighbour's");
        org.junit.jupiter.api.Assertions.assertTrue(farErr <= farN / 2, "outer rings too far off");
    }

    /** Big rivers run on under the sea; a cut-off loop there may not push the sea aside (dry shafts down to the sea bed until v17). */
    @Test
    void theSeaHasNoDryShafts() {
        WorldModel m = WorldModel.build(GeoSettings.defaults(2).withMapSize(600_000, 300_000), null);
        ColumnSampler cs = new ColumnSampler(m, ColumnSampler.WORLD_MIN, ColumnSampler.WORLD_MAX);
        int sea = 0;
        for (int x = 26916 - 256; x < 26916 + 256; x += 64) for (int z = 63545 - 256; z < 63545 + 256; z += 64) {
            cs.prepare(x, z, 64, 1);
            for (int k = 0; k < 4096; k++) {
                if (cs.macroElev[k] > -5 || cs.surfaceY[k] >= ColumnSampler.SEA_Y) continue;
                sea++;
                assertEquals(ColumnSampler.SEA_Y, cs.waterY[k], "sea missing at " + (x + k % 64) + " " + (z + k / 64) + ", ground " + cs.surfaceY[k]);
            }
        }
        org.junit.jupiter.api.Assertions.assertTrue(sea > 100_000, "hardly any sea looked at: " + sea);
    }

    /** Horn country and its peaks (v15): present, the same on every run, and the same whatever grid samples them. */
    @Test
    void hornCountry() {
        // horns are rare (a few groups per continent): look through a mid-size world, seeds in turn, until some are found
        int peaks = 0, compared = 0;
        for (long sd = 1; sd <= 6 && peaks == 0; sd++) {
        WorldModel m = WorldModel.build(GeoSettings.defaults(sd).withMapSize(1_600_000, 800_000), null);
        com.geoforge.core.model.Geology geo = new com.geoforge.core.model.Geology(m.l0);
        ColumnSampler a = new ColumnSampler(m, ColumnSampler.WORLD_MIN, ColumnSampler.WORLD_MAX), b = new ColumnSampler(m, ColumnSampler.WORLD_MIN, ColumnSampler.WORLD_MAX);
        a.noErosion = b.noErosion = true;
        for (double z = 2000; z < 798_000 && compared < 12; z += 3000) for (double x = 2000; x < 1_598_000 && compared < 12; x += 3000) {
            if (geo.horn(x, z) < 0.3 || m.l0.elevation(x, z) < 20) continue;
            int gx = m.toGameX(x), gz = m.toGameZ(z);
            a.prepare(gx, gz, 64, 8);
            int at = -1;
            for (int k = 0; k < 4096; k++) if (a.special[k] == ColumnSampler.SP_HORN) { at = k; peaks++; }
            if (at < 0) continue;
            compared++;
            int px = gx + at % 64 * 8, pz = gz + at / 64 * 8;
            a.prepare(px - 8, pz - 8, 16, 1);
            b.prepare(px, pz, 1, 1);
            org.junit.jupiter.api.Assertions.assertTrue(Math.abs(a.surfaceY[8 * 16 + 8] - b.surfaceY[0]) <= 3, "peak height depends on the grid at " + px + "," + pz);
        }
        }
        org.junit.jupiter.api.Assertions.assertTrue(peaks > 0, "no horns found");
    }

    @Test
    void settingsHashStable() {
        assertEquals(GeoSettings.defaults(1).hash(), GeoSettings.defaults(1).hash());
        org.junit.jupiter.api.Assertions.assertNotEquals(GeoSettings.defaults(1).hash(), GeoSettings.defaults(2).hash());
    }

    /** The sea's waves change nothing in the terrain, and every change of another setting passes them on. */
    @Test
    void highestWavesSetting() {
        GeoSettings s = GeoSettings.defaults(7), o = s.withHighestWaves(5);
        assertEquals(15, s.highestWaves());
        assertEquals(5, o.withSeed(8).withSpawn(1, 2).withHorizontalScale(1.5).withWorldScale(1).withDayMinutes(30).withSeasons(false).withLocalWeather(false).withMapSize(100_000, 50_000).highestWaves());
        assertEquals(0, s.withHighestWaves(-3).highestWaves());
        assertEquals(s.hash(), o.hash());
    }

    /** Seasons are on by default, change nothing in the terrain, and are passed on by every change of another setting. */
    @Test
    void localWeatherSetting() {
        GeoSettings s = GeoSettings.defaults(7);
        GeoSettings o = s.withLocalWeather(false);
        assertEquals(true, s.localWeather());
        assertEquals(false, o.localWeather());
        assertEquals(false, o.withSeed(8).withSeasons(false).withDayMinutes(30).localWeather());
        assertEquals(s.macroHash(), o.macroHash());
    }

    @Test
    void seasonsSetting() {
        GeoSettings s = small(), off = s.withSeasons(false);
        assertEquals(true, s.seasons());
        assertEquals(s.hash(), off.hash());
        for (GeoSettings o : new GeoSettings[]{off.withSeed(1), off.withSpawn(1, 2), off.withHorizontalScale(2), off.withWorldScale(3), off.withDayMinutes(60), off.withMapSize(600_000, 300_000)})
            assertEquals(false, o.seasons());
    }
}
