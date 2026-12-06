package com.geoforge.core.sim;

import com.geoforge.core.math.Hash;
import com.geoforge.core.math.Noise;
import com.geoforge.core.model.MacroL0;

/** Pure functions shared by the L1 simulation and the runtime sampler (must stay identical). */
public final class TerrainFunctions {
    private TerrainFunctions() {}

    public static final int L1_CELL = 512;

    /** L1 (hydrology) cell size in map units: constant in game blocks, so it grows with the world scale. */
    public static int l1Cell(com.geoforge.core.GeoSettings s) { return (int) Math.round(L1_CELL * s.worldScale()); }

    /** L1 node elevation (blocks above sea) at L1 node (i,j) whose centre is ((i+0.5)*cell, (j+0.5)*cell). */
    public static double l1Elevation(MacroL0 l0, long seed, int i, int j) {
        int cell = l1Cell(l0.settings);
        double x = (i + 0.5) * cell, z = (j + 0.5) * cell;
        double e = l0.elevation(x, z);
        double amp = e > 0 ? 2.5 + 0.035 * e : 6.0;
        double ws = l0.settings.worldScale();
        return e + amp * Noise.fbm(Hash.hash(seed, 0x11E1L), x / (7000.0 * ws), z / (7000.0 * ws), 3);
    }
}
