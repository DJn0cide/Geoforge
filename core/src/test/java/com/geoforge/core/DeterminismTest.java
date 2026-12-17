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
    static final long GOLDEN_MODEL = 0x9b0514d1354f66bdL;   // worldgen v16
    static final long GOLDEN_COLUMNS = 0xaf6bf317ad9b5395L;  // worldgen v16

    static GeoSettings small() {
        return GeoSettings.defaults(424242L).withMapSize(600_000, 300_000);
    }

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
        WorldModel a = WorldModel.build(small(), null);
        WorldModel b = WorldModel.build(small(), null);
        assertEquals(a.contentHash(), b.contentHash(), "model differs between runs");
        long ca = columnHash(a), cb = columnHash(b);
        assertEquals(ca, cb, "columns differ between runs");
        System.out.printf("model hash %016x, column hash %016x, spawn %d,%d%n", a.contentHash(), ca, a.spawnX, a.spawnZ);
        if (GOLDEN_MODEL != 0L) assertEquals(GOLDEN_MODEL, a.contentHash(), "golden model hash changed");
        if (GOLDEN_COLUMNS != 0L) assertEquals(GOLDEN_COLUMNS, ca, "golden column hash changed");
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
}
