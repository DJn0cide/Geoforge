package com.geoforge.core.sim;

import com.geoforge.core.math.Hash;
import com.geoforge.core.math.Noise;
import com.geoforge.core.model.MacroL0;

/** Pure functions shared by the L1 simulation and the runtime sampler (must stay identical). */
public final class TerrainFunctions {
    private TerrainFunctions() {}

    public static final int L1_CELL = 512;

    /** L1 node elevation (blocks above sea) at L1 node (i,j) whose centre is ((i+0.5)*512, (j+0.5)*512). */
    public static double l1Elevation(MacroL0 l0, long seed, int i, int j) {
        double x = (i + 0.5) * L1_CELL, z = (j + 0.5) * L1_CELL;
        double e = l0.elevation(x, z);
        double amp = e > 0 ? 2.5 + 0.035 * e : 6.0;
        return e + amp * Noise.fbm(Hash.hash(seed, 0x11E1L), x / 7000.0, z / 7000.0, 3);
    }
}
