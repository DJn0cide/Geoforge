package com.geoforge.core.cli;

import com.geoforge.core.GeoSettings;
import com.geoforge.core.model.HydroL1;
import com.geoforge.core.model.WorldModel;

/** Prints game coordinates of the nearest notable features to spawn (dev helper). */
public final class FindFeatures {
    public static void main(String[] a) {
        WorldModel m = WorldModel.build(GeoSettings.defaults(Long.parseLong(a[0])), null);
        HydroL1 hy = m.hydro;
        int si = m.spawnX / hy.cellSize, sj = m.spawnZ / hy.cellSize;
        int[] minW = {10, 40, 150};
        for (int mw : minW) {
            outer:
            for (int r = 1; r < 400; r++) for (int dj = -r; dj <= r; dj++) for (int di = -r; di <= r; di++) {
                if (Math.max(Math.abs(di), Math.abs(dj)) != r) continue;
                int p = hy.river(si + di, sj + dj);
                if (p != 0 && HydroL1.width(p) >= mw) {
                    System.out.printf("river width>=%d: game %d %d (width %d, level y %d)%n", mw,
                            m.toGameX((si + di + 0.5) * hy.cellSize), m.toGameZ((sj + dj + 0.5) * hy.cellSize), HydroL1.width(p), 63 + HydroL1.level(p));
                    break outer;
                }
            }
        }
        outer2:
        for (int r = 1; r < 1000; r++) for (int dj = -r; dj <= r; dj++) for (int di = -r; di <= r; di++) {
            if (Math.max(Math.abs(di), Math.abs(dj)) != r) continue;
            double x = (si + di + 0.5) * hy.cellSize, z = (sj + dj + 0.5) * hy.cellSize;
            if (m.l0.elevation(x, z) > 700) { System.out.printf("mountain >700: game %d %d%n", m.toGameX(x), m.toGameZ(z)); break outer2; }
        }
        outer3:
        for (int r = 1; r < 1000; r++) for (int dj = -r; dj <= r; dj++) for (int di = -r; di <= r; di++) {
            if (Math.max(Math.abs(di), Math.abs(dj)) != r) continue;
            double x = (si + di + 0.5) * hy.cellSize, z = (sj + dj + 0.5) * hy.cellSize;
            double e = m.l0.elevation(x, z);
            if (e < 0 && m.l0.elevation(x + 3000, z) > 30) { System.out.printf("coast: game %d %d%n", m.toGameX(x), m.toGameZ(z)); break outer3; }
        }
    }
}
