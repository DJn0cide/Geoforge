package com.geoforge.core.cli;

import com.geoforge.core.GeoSettings;
import com.geoforge.core.model.ColumnSampler;
import com.geoforge.core.model.WorldModel;

/** Dev: min/mean/max of detail components over an area. Usage: DetailProbe seed gx gz size */
public final class DetailProbe {
    public static void main(String[] a) {
        WorldModel m = WorldModel.build(GeoSettings.defaults(Long.parseLong(a[0])), null);
        ColumnSampler cs = new ColumnSampler(m, ColumnSampler.WORLD_MIN, ColumnSampler.WORLD_MAX);
        String[] names = {"amp", "hills", "valleys", "micro", "broad", "hillReg", "relPot", "basin", "karst"};
        for (int q = 1; q + 2 < a.length; q += 3) {
            int gx = Integer.parseInt(a[q]), gz = Integer.parseInt(a[q + 1]), size = Integer.parseInt(a[q + 2]);
            double[] mn = new double[9], mx = new double[9], sum = new double[9];
            java.util.Arrays.fill(mn, 1e9); java.util.Arrays.fill(mx, -1e9);
            int n = 0;
            for (int z = 0; z < size; z += 16) for (int x = 0; x < size; x += 16) {
                cs.prepare(gx - size / 2 + x, gz - size / 2 + z, 1, 1);
                for (int i = 0; i < 9; i++) { mn[i] = Math.min(mn[i], cs.dbg[i]); mx[i] = Math.max(mx[i], cs.dbg[i]); sum[i] += cs.dbg[i]; }
                n++;
            }
            System.out.printf("@ %d,%d base~%d%n", gx, gz, cs.surfaceY[0]);
            for (int i = 0; i < 9; i++) System.out.printf("   %-8s %8.2f %8.2f %8.2f%n", names[i], mn[i], sum[i] / n, mx[i]);
        }
    }
}
