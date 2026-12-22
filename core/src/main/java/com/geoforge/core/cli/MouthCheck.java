package com.geoforge.core.cli;

import com.geoforge.core.GeoSettings;
import com.geoforge.core.model.ColumnSampler;
import com.geoforge.core.model.HydroL1;
import com.geoforge.core.model.WorldModel;
import com.geoforge.core.sim.PriorityFlood;
import com.geoforge.core.sim.TerrainFunctions;

/** Dev: walks from river-mouth cells to the sea and counts dry gaps along the way. Usage: MouthCheck seed [n] */
public final class MouthCheck {
    public static void main(String[] a) {
        WorldModel m = WorldModel.build(GeoSettings.defaults(Long.parseLong(a[0])), null);
        int want = a.length > 1 ? Integer.parseInt(a[1]) : 200;
        HydroL1 hy = m.hydro;
        ColumnSampler cs = new ColumnSampler(m, ColumnSampler.WORLD_MIN, ColumnSampler.WORLD_MAX);
        int[][] r = hy.rivers.sortedEntries();
        int tested = 0, bad = 0;
        for (int q = 0; q < r[0].length && tested < want; q += 37) {
            int k = r[0][q], p = r[1][q];
            int i = k % hy.w, j = k / hy.w, d = HydroL1.dir(p);
            int ri = i + PriorityFlood.DX[d], rj = j + PriorityFlood.DZ[d];
            if (hy.river(ri, rj) != 0 || hy.lake(ri, rj) >= 0) continue;
            if (TerrainFunctions.l1Elevation(m.l0, m.settings.seed(), ri, rj) > 2) continue;
            tested++;
            double ax = (i + 0.5) * hy.cellSize, az = (j + 0.5) * hy.cellSize, bx = (ri + 0.5) * hy.cellSize, bz = (rj + 0.5) * hy.cellSize;
            // walk the straight line node->sea node (rivers meander, so test a band: any wet column across)
            int dry = 0;
            for (double t = 0.3; t <= 1.6; t += 0.05) {
                double x = ax + (bx - ax) * t, z = az + (bz - az) * t;
                boolean wet = false;
                for (int o = -240; o <= 240 && !wet; o += 3) {
                    double nx = -(bz - az), nz = bx - ax, nl = com.geoforge.core.math.Noise.hypot(nx, nz);
                    cs.prepare(m.toGameX(x + nx / nl * o), m.toGameZ(z + nz / nl * o), 1, 1);
                    wet = cs.waterY[0] != ColumnSampler.NO_WATER;
                }
                if (!wet) dry++;
            }
            if (dry > 0) { bad++; if (bad <= 5) System.out.printf("dry gap at mouth near game %d %d (%d samples)%n", m.toGameX(ax), m.toGameZ(az), dry); }
        }
        System.out.printf("mouths tested %d, with dry gaps %d%n", tested, bad);
    }
}
