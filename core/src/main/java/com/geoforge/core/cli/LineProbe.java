package com.geoforge.core.cli;

import com.geoforge.core.GeoSettings;
import com.geoforge.core.model.ColumnSampler;
import com.geoforge.core.model.WorldModel;

/** Dev: prints surface/kind/cliff debug along an x line. Usage: LineProbe seed gx0 gz length step */
public final class LineProbe {
    public static void main(String[] a) {
        WorldModel m = WorldModel.build(GeoSettings.defaults(Long.parseLong(a[0])), null);
        ColumnSampler cs = new ColumnSampler(m, -944, 1568);
        int gx = Integer.parseInt(a[1]), gz = Integer.parseInt(a[2]), len = Integer.parseInt(a[3]), st = Integer.parseInt(a[4]);
        for (int x = 0; x < len; x += st) {
            cs.prepare(gx + x, gz, 1, 1);
            System.out.printf("x=%d y=%d kind=%d cliffF=%.2f base=%.1f dist=%.0f%n", gx + x, cs.surfaceY[0], cs.kind[0], cs.dbg[9], cs.dbg[10], cs.dbg[11]);
        }
    }
}
