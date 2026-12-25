package com.geoforge.core;

import com.geoforge.core.model.AirPhysics;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AirPhysicsTest {
    @Test
    void dew() {
        assertEquals(9.26, AirPhysics.dewPoint(20, 0.5), 0.05);
        assertEquals(1, AirPhysics.relative(12, 12), 1e-9);
        assertEquals(0.5, AirPhysics.relative(20, AirPhysics.dewPoint(20, 0.5)), 1e-9);
    }

    /** The same curve as Equilibrium's: 4 degC, up to 9 more in dry air. */
    @Test
    void day() {
        assertEquals(4, AirPhysics.daySwing(15, 1), 1e-9);
        assertEquals(13, AirPhysics.daySwing(15, 0), 1e-9);
        assertEquals(-13, AirPhysics.daySwing(3, 0), 1e-9);
    }
}
