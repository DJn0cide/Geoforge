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
        double v = e + amp * Noise.fbm(Hash.hash(seed, 0x11E1L), x / (7000.0 * ws), z / (7000.0 * ws), 3);
        // mountain belts: winding crease lines (zero-crossings of warped noise) sink into the macro surface, so the
        // drainage gathers into a few deep trunk valleys between massifs instead of parallel gullies down each flank
        double mt = Noise.smoothstep(110, 380, e);
        if (mt > 0) {
            long sv = Hash.hash(seed, 0x11E2L);
            double wx = 0.35 * Noise.fbm(sv ^ 0x1L, x / (16000.0 * ws), z / (16000.0 * ws), 2);
            double wz = 0.35 * Noise.fbm(sv ^ 0x2L, x / (16000.0 * ws), z / (16000.0 * ws), 2);
            double n1 = Math.abs(Noise.fbm(sv, x / (9000.0 * ws) + wx, z / (9000.0 * ws) + wz, 3));
            double n2 = Math.abs(Noise.fbm(sv ^ 0x3L, x / (4200.0 * ws) + wz, z / (4200.0 * ws) - wx, 2));
            double c1 = creaseL1(n1, 0.13), c2 = creaseL1(n2, 0.1);
            v -= mt * (e - 110) * (0.42 * c1 + 0.2 * c2 * (1 - c1));
        }
        return v;
    }

    private static double creaseL1(double n, double w) {
        double t = Math.max(0, 1 - n / w);
        return t * t * (3 - 2 * t);
    }
}
