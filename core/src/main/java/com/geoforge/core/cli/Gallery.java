package com.geoforge.core.cli;

import com.geoforge.core.GeoSettings;
import com.geoforge.core.io.MapRender;
import com.geoforge.core.model.ColumnSampler;
import com.geoforge.core.model.HydroL1;
import com.geoforge.core.model.MacroL0;
import com.geoforge.core.model.WorldModel;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Usage: Gallery seed outDir [sizeBlocks step]. Builds the model once, finds characteristic places near spawn
 * (old-craton river, dry plateau river, rift, coasts, uplands) and renders shaded L2 views of each.
 */
public final class Gallery {
    public static void main(String[] a) throws Exception {
        long seed = Long.parseLong(a[0]);
        Path out = Path.of(a[1]);
        int size = a.length > 2 ? Integer.parseInt(a[2]) : 4096, step = a.length > 3 ? Integer.parseInt(a[3]) : 4;
        Files.createDirectories(out);
        WorldModel m = WorldModel.build(GeoSettings.defaults(seed), null);
        MacroL0 l0 = m.l0;
        HydroL1 hy = m.hydro;
        ColumnSampler cs = new ColumnSampler(m, ColumnSampler.WORLD_MIN, ColumnSampler.WORLD_MAX);
        render(m, cs, 0, 0, size, step, out.resolve("spawn.png"));
        int si = m.spawnX / hy.cellSize, sj = m.spawnZ / hy.cellSize;
        String[] names = {"old_river", "dry_plateau_river", "gorge_candidate", "rift", "coast_a", "coast_b", "upland"};
        boolean[] done = new boolean[names.length];
        int coastSeen = 0;
        for (int r = 4; r < 1200; r += 3) {
            for (int dj = -r; dj <= r; dj += 3) for (int di = -r; di <= r; di += 3) {
                if (Math.max(Math.abs(di), Math.abs(dj)) != r && Math.max(Math.abs(di), Math.abs(dj)) != r - 1 && Math.max(Math.abs(di), Math.abs(dj)) != r - 2) continue;
                int i = si + di, j = sj + dj;
                double x = (i + 0.5) * hy.cellSize, z = (j + 0.5) * hy.cellSize;
                if (x < 0 || z < 0 || x > m.settings.mapWidth() || z > m.settings.mapHeight()) continue;
                int p = hy.river(i, j);
                double e = l0.elevation(x, z), hum = l0.humidity(x, z), cr = l0.craton(x, z), rift = l0.rift(x, z);
                double t = l0.seaTemperature(x, z);
                int k = -1;
                if (!done[0] && p != 0 && HydroL1.width(p) >= 30 && cr > 0.5 && hum > 0.45) k = 0;
                else if (!done[1] && p != 0 && HydroL1.width(p) >= 12 && hum < 0.3 && HydroL1.level(p) > 80) k = 1;
                else if (!done[2] && p != 0 && HydroL1.width(p) >= 10 && HydroL1.level(p) > 120 && hum > 0.45 && t > 5) k = 2;
                else if (!done[3] && rift > 0.6 && e > 20 && e < 300) k = 3;
                else if (e < 0 && e > -30 && l0.elevation(x + 2500, z) > 25 && t > 3 && coastSeen < 2 && !done[4 + coastSeen]) k = 4 + coastSeen;
                else if (!done[6] && e > 140 && e < 400 && t > 3 && hum > 0.4) k = 6;
                if (k < 0) continue;
                done[k] = true;
                if (k == 4 || k == 5) coastSeen++;
                int gx = m.toGameX(x), gz = m.toGameZ(z);
                System.out.printf("%s: game %d %d (elev %.0f, hum %.2f, craton %.2f, rift %.2f, T %.1f)%n", names[k], gx, gz, e, hum, cr, rift, t);
                render(m, cs, gx, gz, size, step, out.resolve(names[k] + ".png"));
            }
            boolean all = true;
            for (boolean b : done) all &= b;
            if (all) break;
        }
    }

    static void render(WorldModel m, ColumnSampler cs, int gx, int gz, int size, int step, Path file) throws Exception {
        int px = size / step;
        int[] img = new int[px * px], hgt = new int[px * px];
        long t0 = System.nanoTime();
        int minS = Integer.MAX_VALUE, maxS = Integer.MIN_VALUE;
        for (int bz = 0; bz < px; bz += 16) for (int bx = 0; bx < px; bx += 16) {
            cs.prepare(gx - size / 2 + bx * step, gz - size / 2 + bz * step, 16, step);
            for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
                int k = z * 16 + x, o = (bz + z) * px + bx + x;
                int y = cs.surfaceY[k];
                hgt[o] = y;
                minS = Math.min(minS, y); maxS = Math.max(maxS, y);
                int c;
                if (cs.waterY[k] != ColumnSampler.NO_WATER) c = cs.kind[k] == ColumnSampler.OCEAN ? 0xFF1F4F9A : 0xFF2A66D8;
                else if (cs.kind[k] == ColumnSampler.BEACH) c = 0xFFE6D8A0;
                else if (cs.kind[k] == ColumnSampler.SALT_FLAT) c = 0xFFF0F0F0;
                else c = MapRender.hypso(Math.max(1, y - 63));
                img[o] = c;
            }
        }
        double ms = (System.nanoTime() - t0) / 1e6;
        for (int z = 1; z < px; z++) for (int x = 1; x < px; x++) {
            int o = z * px + x;
            double sh = 1.0 + ((hgt[o - 1] - hgt[o]) + (hgt[o - px] - hgt[o])) * 0.22 / step;
            sh = Math.max(0.45, Math.min(1.5, sh));
            int c = img[o];
            int r = Math.min(255, (int) (((c >> 16) & 255) * sh)), g = Math.min(255, (int) (((c >> 8) & 255) * sh)), b = Math.min(255, (int) ((c & 255) * sh));
            img[o] = 0xFF000000 | (r << 16) | (g << 8) | b;
        }
        MapRender.writePng(file, px, px, img);
        System.out.printf("  -> %s  surface y %d..%d, %.0f ms (%.3f ms per 16x16)%n", file.getFileName(), minS, maxS, ms, ms / (px * px / 256.0));
    }
}
