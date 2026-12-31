package com.geoforge.core.model;

import com.geoforge.core.GeoSettings;
import com.geoforge.core.io.PlanetViewIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

/** The planet as the End sees it. */
class PlanetViewTest {
    private static final double AWAY = 1 / Math.sin(Math.toRadians(65));
    private static PlanetView.View view(int size, double sunEast) {
        double up = 0.2, south = Math.sqrt(1 - up * up - sunEast * sunEast);
        return new PlanetView.View(size, AWAY, Math.toRadians(65), sunEast, up, south);
    }

    @Test
    void theEyeSeesAQuarterOfTheWayToThePole() {
        assertEquals(0, PlanetView.under(0, AWAY), 1e-9);
        assertEquals(25, Math.toDegrees(PlanetView.under(Math.toRadians(64.9999), AWAY)), 0.2);
        assertTrue(Double.isNaN(PlanetView.under(Math.toRadians(65.1), AWAY)));
        double before = 0;
        for (int i = 1; i < 65; i++) { double a = PlanetView.under(Math.toRadians(i), AWAY); assertTrue(a > before); before = a; }
    }

    @Test
    void sameWorldSamePictureAndFile(@TempDir Path dir) throws Exception {
        WorldModel m = WorldModel.build(GeoSettings.defaults(424242L).withMapSize(600_000, 300_000), null);
        PlanetView.Picture a = PlanetView.paint(m, view(160, -0.8), 4), b = PlanetView.paint(m, view(160, -0.8), 1);
        assertArrayEquals(a.rgba(), b.rgba(), "threads must not matter");
        // round, and full to the limb
        assertEquals(0, a.rgba()[2] | a.rgba()[0]);
        for (int p : new int[]{80 * 160 + 80, 80 * 160 + 2, 80 * 160 + 157, 2 * 160 + 80, 157 * 160 + 80})
            assertTrue((a.rgba()[p * 4] & 255) + (a.rgba()[p * 4 + 1] & 255) + (a.rgba()[p * 4 + 2] & 255) > 10, "nothing at " + p);

        PlanetViewIO.write(a, dir.resolve("p"));
        PlanetViewIO.check(dir.resolve("p"));
        PlanetView.Picture c = PlanetViewIO.read(dir.resolve("p"));
        assertEquals(a.latitude(), c.latitude());
        long off = 0;
        for (int i = 0; i < a.rgba().length; i++) {
            if ((i & 3) == 3) assertEquals(a.rgba()[i], c.rgba()[i]);
            else off += Math.abs((a.rgba()[i] & 255) - (c.rgba()[i] & 255));
        }
        assertTrue(off / (double) a.rgba().length < 6, "colours lost: " + off / (double) a.rgba().length);
        assertNotEquals(PlanetViewIO.fileName(m.settings, view(160, -0.8), true), PlanetViewIO.fileName(m.settings, view(160, -0.7), true));
        assertFalse(Arrays.equals(a.rgba(), PlanetView.paint(m, view(160, 0.8), 4).rgba()), "the sun shades the hills");

        // a painter's colours reach dry land, and only that
        byte[] red = PlanetView.paint(m, view(160, -0.8), 4, () -> (cs, x0, z0, step, n, rgb) -> { for (int i = 0; i < 3 * n * n; i++) rgb[i] = i % 3 == 0 ? 0.5f : 0; }).rgba();
        int land = 0;
        for (int i = 0; i < red.length; i += 4) {
            if (a.rgba()[i + 3] == 0 && red[i] != 0 && red[i + 2] == 0) land++;
            if (a.rgba()[i + 3] == -1) assertEquals(a.rgba()[i + 2], red[i + 2], "water");
        }
        assertTrue(land > 1000, "painted places: " + land);
    }
}
