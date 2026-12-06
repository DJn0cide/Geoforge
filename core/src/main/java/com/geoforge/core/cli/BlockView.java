package com.geoforge.core.cli;

import com.geoforge.core.GeoSettings;
import com.geoforge.core.io.MapRender;
import com.geoforge.core.model.ColumnSampler;
import com.geoforge.core.model.WorldModel;

import java.nio.file.Path;

/** Usage: BlockView seed gameX gameZ sizeBlocks step out.png [spawnMapX spawnMapZ]  (renders the L2 terrain around a game position). */
public final class BlockView {
    public static void main(String[] a) throws Exception {
        long seed = Long.parseLong(a[0]);
        int gx = Integer.parseInt(a[1]), gz = Integer.parseInt(a[2]);
        int size = Integer.parseInt(a[3]), step = Integer.parseInt(a[4]);
        Path out = Path.of(a[5]);
        long t0 = System.nanoTime();
        GeoSettings gs = GeoSettings.defaults(seed);
        if (a.length >= 8) gs = gs.withSpawn(Integer.parseInt(a[6]), Integer.parseInt(a[7]));
        WorldModel m = WorldModel.build(gs, null);
        System.out.printf("model built in %.1f s, spawn map (%d,%d)%n", (System.nanoTime() - t0) / 1e9, m.spawnX, m.spawnZ);
        int px = size / step;
        int[] img = new int[px * px];
        int[] hgt = new int[px * px];
        ColumnSampler cs = new ColumnSampler(m, -944, 1568);
        long t1 = System.nanoTime();
        int chunks = 0;
        for (int bz = 0; bz < px; bz += 16) {
            for (int bx = 0; bx < px; bx += 16) {
                cs.prepare(gx - size / 2 + bx * step, gz - size / 2 + bz * step, 16, step);
                chunks++;
                for (int z = 0; z < 16 && bz + z < px; z++) for (int x = 0; x < 16 && bx + x < px; x++) {
                    int k = z * 16 + x, o = (bz + z) * px + bx + x;
                    hgt[o] = cs.surfaceY[k];
                    int c;
                    if (cs.waterY[k] != ColumnSampler.NO_WATER) {
                        int depth = cs.waterY[k] - cs.surfaceY[k];
                        c = cs.kind[k] == ColumnSampler.OCEAN ? (depth > 30 ? 0xFF14305E : 0xFF2F6FB0)
                                : cs.kind[k] == ColumnSampler.SALT_LAKE ? 0xFF7FD0C8 : 0xFF2A66D8;
                    } else if (cs.kind[k] == ColumnSampler.SALT_FLAT) c = 0xFFF0F0F0;
                    else if (cs.kind[k] == ColumnSampler.BEACH) c = 0xFFE8D9A0;
                    else {
                        int e = cs.surfaceY[k] - 63;
                        c = e < 40 ? 0xFF6FA556 : e < 150 ? 0xFF9BB060 : e < 350 ? 0xFFAA8A5A : e < 700 ? 0xFF8C7C70 : 0xFFF0F0F0;
                    }
                    img[o] = c;
                }
            }
        }
        double ms = (System.nanoTime() - t1) / 1e6;
        System.out.printf("%d sampler chunks in %.1f ms (%.3f ms/chunk)%n", chunks, ms, ms / chunks);
        for (int z = 1; z < px; z++) for (int x = 1; x < px; x++) {
            int o = z * px + x;
            double sh = 1.0 + ((hgt[o - 1] - hgt[o]) + (hgt[o - px] - hgt[o])) * 0.06 / step;
            sh = Math.max(0.6, Math.min(1.4, sh));
            int c = img[o];
            int r = Math.min(255, (int) (((c >> 16) & 255) * sh)), g = Math.min(255, (int) (((c >> 8) & 255) * sh)), b = Math.min(255, (int) ((c & 255) * sh));
            img[o] = 0xFF000000 | (r << 16) | (g << 8) | b;
        }
        MapRender.writePng(out, px, px, img);
    }
}
