package com.geoforge.core.cli;

import com.geoforge.core.GeoSettings;
import com.geoforge.core.model.ColumnSampler;
import com.geoforge.core.model.HydroL1;
import com.geoforge.core.model.WorldModel;
import com.geoforge.core.sim.PriorityFlood;

/** Dev: where a river meets a lake, counts river water standing above the lake water beside it. Usage: PerchedRivers seed [cells] */
public final class PerchedRivers {
    static final boolean ALL = Boolean.getBoolean("all");
    public static void main(String[] a) {
        WorldModel m = WorldModel.build(GeoSettings.defaults(Long.parseLong(a[0])), null);
        int want = a.length > 1 ? Integer.parseInt(a[1]) : 150;
        HydroL1 hy = m.hydro;
        ColumnSampler cs = new ColumnSampler(m, ColumnSampler.WORLD_MIN, ColumnSampler.WORLD_MAX);
        int[][] r0 = hy.rivers.sortedEntries();
        // nearest to spawn first
        Integer[] ord = new Integer[r0[0].length];
        for (int q = 0; q < ord.length; q++) ord[q] = q;
        int si = m.spawnX / hy.cellSize, sj = m.spawnZ / hy.cellSize;
        java.util.Arrays.sort(ord, (u, v) -> Integer.compare(dist(r0[0][u], hy.w, si, sj), dist(r0[0][v], hy.w, si, sj)));
        int[][] r = new int[2][ord.length];
        for (int q = 0; q < ord.length; q++) { r[0][q] = r0[0][ord[q]]; r[1][q] = r0[1][ord[q]]; }
        int withRiver = 0, tested = 0, badSites = 0, badCols = 0, n = 64, step = 2, R = 5;
        for (int q = 0; q < r[0].length && tested < want; q++) {
            int k = r[0][q], p = r[1][q];
            int i = k % hy.w, j = k / hy.w, d = HydroL1.dir(p);
            int ri = i + PriorityFlood.DX[d], rj = j + PriorityFlood.DZ[d];
            boolean nearLake = false;
            for (int dj = -1; dj <= 1 && !nearLake; dj++) for (int di = -1; di <= 1; di++) if (hy.lake(i + di, j + dj) >= 0) { nearLake = true; break; }
            if (!nearLake && !ALL) continue;
            tested++;
            double cx = (i + 0.5 + 0.5 * PriorityFlood.DX[d]) * hy.cellSize, cz = (j + 0.5 + 0.5 * PriorityFlood.DZ[d]) * hy.cellSize;
            int gx = m.toGameX(cx) - n * step / 2, gz = m.toGameZ(cz) - n * step / 2;
            cs.prepare(gx, gz, n, step);
            int lk = 0, bad = 0, bx = 0, bz = 0, bw = 0, lw = 0;
            for (int z = 0; z < n; z++) for (int x = 0; x < n; x++) {
                int c = z * n + x;
                if (cs.kind[c] != ColumnSampler.RIVER) continue;
                search:
                for (int dz = -R; dz <= R; dz++) for (int dx = -R; dx <= R; dx++) {
                    int x2 = x + dx, z2 = z + dz;
                    if (x2 < 0 || z2 < 0 || x2 >= n || z2 >= n) continue;
                    int c2 = z2 * n + x2; byte k2 = cs.kind[c2];
                    if (k2 != ColumnSampler.RIVER && cs.waterY[c2] != ColumnSampler.NO_WATER && cs.waterY[c2] < cs.waterY[c]) {
                        if (bad++ == 0) { bx = gx + x * step; bz = gz + z * step; bw = cs.waterY[c]; lw = cs.waterY[c2]; lk = k2; }
                        break search;
                    }
                }
            }
            if (hasRiver(cs, n)) withRiver++;
            if (bad > 0) { badSites++; badCols += bad; if (badSites <= 12) System.out.printf("perched at game %d %d: river y %d beside water y %d kind %d (%d columns)%n", bx, bz, bw, lw, lk, bad); }
        }
        System.out.printf("river cells beside lakes tested %d (%d windows with a channel), with river above the lake %d, columns %d%n", tested, withRiver, badSites, badCols);
    }

    private static int dist(int k, int w, int si, int sj) { return Math.max(Math.abs(k % w - si), Math.abs(k / w - sj)); }
    private static boolean hasRiver(ColumnSampler cs, int n) { for (int c = 0; c < n * n; c++) if (cs.kind[c] == ColumnSampler.RIVER) return true; return false; }
}
