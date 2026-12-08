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
    static final long GOLDEN_MODEL = 0x344e46293c793d2dL;   // worldgen v9 (unchanged in v10)
    static final long GOLDEN_COLUMNS = 0x4882d879803b414aL;  // worldgen v10

    static GeoSettings small() {
        return GeoSettings.defaults(424242L).withMapSize(600_000, 300_000);
    }

    static long columnHash(WorldModel m) {
        ColumnSampler cs = new ColumnSampler(m, -944, 1568);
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

    @Test
    void settingsHashStable() {
        assertEquals(GeoSettings.defaults(1).hash(), GeoSettings.defaults(1).hash());
        org.junit.jupiter.api.Assertions.assertNotEquals(GeoSettings.defaults(1).hash(), GeoSettings.defaults(2).hash());
    }
}
