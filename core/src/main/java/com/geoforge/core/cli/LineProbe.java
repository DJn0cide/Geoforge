package com.geoforge.core.cli;

import com.geoforge.core.GeoSettings;
import com.geoforge.core.model.ColumnSampler;
import com.geoforge.core.model.WorldModel;

/** Dev: prints surface/kind/cliff debug along an x line. Usage: LineProbe seed gx0 gz length step */
public final class LineProbe {
    public static void main(String[] a) {
        WorldModel m = WorldModel.build(GeoSettings.defaults(Long.parseLong(a[0])), null);
        ColumnSampler cs = new ColumnSampler(m, ColumnSampler.WORLD_MIN, ColumnSampler.WORLD_MAX);
        int gx = Integer.parseInt(a[1]), gz = Integer.parseInt(a[2]), len = Integer.parseInt(a[3]), st = Integer.parseInt(a[4]);
        boolean zAxis = a.length > 5 && a[5].equals("z");
        for (int x = 0; x < len; x += st) {
            int px = zAxis ? gx : gx + x, pz = zAxis ? gz + x : gz;
            cs.prepare(px, pz, 1, 1);
            System.out.printf("%d,%d y=%d water=%s kind=%d base=%.1f rdist=%.0f%n", px, pz, cs.surfaceY[0],
                    cs.waterY[0] == ColumnSampler.NO_WATER ? "-" : String.valueOf(cs.waterY[0]), cs.kind[0], cs.dbg[10], cs.riverDist[0]);
        }
    }
}
