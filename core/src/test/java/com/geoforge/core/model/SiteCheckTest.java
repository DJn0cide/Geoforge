package com.geoforge.core.model;

import com.geoforge.core.GeoSettings;
import com.geoforge.core.math.Hash;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Roads judge hundreds of village sites, kilometres apart, before the first chunk of a new area: each must stay cheap. */
class SiteCheckTest {
    @Test
    void judgingASiteTracesNoStreams() {
        WorldModel m = WorldModel.build(GeoSettings.defaults(424242L).withMapSize(600_000, 300_000), null);
        ColumnSampler cs = new ColumnSampler(m, ColumnSampler.WORLD_MIN, ColumnSampler.WORLD_MAX);
        Hash.Rng rng = new Hash.Rng(7);
        int x = 0, z = 0;
        for (int i = 0; i < 400; i++) {
            x = (int) ((rng.nextDouble() * 2 - 1) * 100_000);
            z = (int) ((rng.nextDouble() * 2 - 1) * 50_000);
            cs.prepareSite(x, z);
            if (cs.surfaceY[0] > ColumnSampler.SEA_Y + 30) break;
        }
        assertTrue(cs.surfaceY[0] > ColumnSampler.SEA_Y + 30, "no hill found to judge");
        assertEquals(0, m.streams().traced(), "streams were traced to judge a site");
        cs.prepare(x, z, 1, 1);
        assertTrue(m.streams().traced() > 0, "the same column sampled in full does look for streams");
    }
}
