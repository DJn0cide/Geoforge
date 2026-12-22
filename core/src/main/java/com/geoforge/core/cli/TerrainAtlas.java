package com.geoforge.core.cli;

import com.geoforge.core.GeoSettings;
import com.geoforge.core.io.MapRender;
import com.geoforge.core.model.ColumnSampler;
import com.geoforge.core.model.HydroL1;
import com.geoforge.core.model.MacroL0;
import com.geoforge.core.model.WorldModel;

import java.nio.file.Path;
import java.util.*;

/**
 * Dev tool: finds contrasting geological sites near spawn and renders hillshaded terrain for each
 * (1 block/px close-up and 4 blocks/px overview), plus roughness stats.
 * Usage: TerrainAtlas seed outDir [closeSize]
 */
public final class TerrainAtlas {
    record Site(String name, double mx, double mz) {}

    public static void main(String[] a) throws Exception {
        long seed = Long.parseLong(a[0]);
        Path out = Path.of(a[1]);
        int close = a.length > 2 ? Integer.parseInt(a[2]) : 1024;
        WorldModel m = WorldModel.build(GeoSettings.defaults(seed), null);
        MacroL0 l = m.l0;
        Map<String, Site> found = new LinkedHashMap<>();
        String[] kinds = {"old_plain_river", "rift_floor", "rift_flank", "arc_hills", "plateau", "coast", "mountain", "arid", "humid_lowland", "spawn", "cliff_coast", "karst_gorge", "hot_desert"};
        found.put("spawn", new Site("spawn", m.spawnX, m.spawnZ));
        for (int r = 0; r < 160 && found.size() < kinds.length; r++) {
            for (int dj = -r; dj <= r; dj++) for (int di = -r; di <= r; di++) {
                if (Math.max(Math.abs(di), Math.abs(dj)) != r) continue;
                double x = m.spawnX + di * 7919.0, z = m.spawnZ + dj * 7919.0;
                if (x < 0 || z < 0 || x > m.settings.mapWidth() || z > m.settings.mapHeight()) continue;
                double e = l.elevation(x, z), cr = l.craton(x, z), rf = l.rift(x, z), arc = l.arc(x, z), hu = l.humidity(x, z);
                double t = l.temperature(x, z, Math.max(0, e));
                put(found, "mountain", x, z, e > 650);
                put(found, "hot_desert", x, z, hu < 0.15 && l.seaTemperature(x, z) > 23 && e > 15 && e < 250);
                if (t < -5) continue;
                put(found, "old_plain_river", x, z, cr > 0.55 && e > 10 && e < 140 && bigRiverNear(m, x, z));
                put(found, "rift_floor", x, z, rf > 0.7 && e > 5);
                put(found, "rift_flank", x, z, rf > 0.25 && rf < 0.45 && e > 40);
                put(found, "arc_hills", x, z, arc > 0.5 && e > 60 && e < 400);
                put(found, "plateau", x, z, e > 250 && e < 500 && relief(l, x, z) < 0.02);
                put(found, "coast", x, z, e > 5 && e < 40 && l.elevation(x + 2500, z) < -10);
                put(found, "mountain", x, z, e > 650);
                put(found, "hot_desert", x, z, hu < 0.15 && l.seaTemperature(x, z) > 23 && e > 15 && e < 250);
                put(found, "arid", x, z, hu < 0.18 && e > 20);
                long sCliff = com.geoforge.core.math.Hash.hash(seed, 0x2DBL), sLith = com.geoforge.core.math.Hash.hash(seed, 0x2DEL);
                double cliffN = com.geoforge.core.math.Noise.fbm(sCliff, x / 25000.0, z / 25000.0, 3);
                double lith = 0.5 + 0.5 * com.geoforge.core.math.Noise.fbm(sLith, x / 42000.0, z / 42000.0, 3);
                put(found, "cliff_coast", x, z, cliffN > 0.3 && arc < 0.3 && e > 3 && e < 40 && (l.elevation(x + 2500, z) < -5 || l.elevation(x - 2500, z) < -5 || l.elevation(x, z + 2500) < -5 || l.elevation(x, z - 2500) < -5));
                put(found, "karst_gorge", x, z, lith > 0.72 && arc < 0.3 && e > 60 && bigRiverNear(m, x, z));
                put(found, "humid_lowland", x, z, hu > 0.7 && e > 5 && e < 60);
            }
        }
        ColumnSampler cs = new ColumnSampler(m, ColumnSampler.WORLD_MIN, ColumnSampler.WORLD_MAX);
        List<Path> files = new ArrayList<>();
        for (Site s : found.values()) {
            files.add(out.resolve(s.name + "_wide.png")); files.add(out.resolve(s.name + "_close.png"));
            int gx = m.toGameX(s.mx), gz = m.toGameZ(s.mz);
            double[] st1 = render(m, cs, gx, gz, close, 1, out.resolve(s.name + "_close.png"));
            double[] st4 = render(m, cs, gx, gz, close * 4, 4, out.resolve(s.name + "_wide.png"));
            System.out.printf("%-16s game %8d %8d | close: relief64 %.1f slope %.3f range %.0f | wide: relief64 %.1f range %.0f | cr %.2f rift %.2f arc %.2f hum %.2f%n",
                    s.name, gx, gz, st1[0], st1[1], st1[2], st4[0], st4[2], l.craton(s.mx, s.mz), l.rift(s.mx, s.mz), l.arc(s.mx, s.mz), l.humidity(s.mx, s.mz));
        }
        for (int i = 0, k = 1; i < files.size(); i += 8, k++)
            sheet(files.subList(i, Math.min(files.size(), i + 8)), out.resolve("sheet" + k + ".png"));
        if (a.length > 3) { // optional focus sheet: comma-separated site names
            List<Path> f = new ArrayList<>();
            for (String nme : a[3].split(",")) { f.add(out.resolve(nme + "_wide.png")); f.add(out.resolve(nme + "_close.png")); }
            sheet(f, out.resolve("focus.png"));
        }
    }

    static void sheet(List<Path> files, Path file) throws Exception {
        int t = 360, cols = 4, n = files.size(), rows = (n + cols - 1) / cols;
        java.awt.image.BufferedImage sh = new java.awt.image.BufferedImage(cols * t, rows * (t + 14), java.awt.image.BufferedImage.TYPE_INT_RGB);
        java.awt.Graphics2D g = sh.createGraphics();
        g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        for (int i = 0; i < n; i++) {
            java.awt.image.BufferedImage im = javax.imageio.ImageIO.read(files.get(i).toFile());
            int x = (i % cols) * t, y = (i / cols) * (t + 14);
            g.drawImage(im, x, y + 14, t, t, null);
            g.setColor(java.awt.Color.WHITE);
            g.drawString(files.get(i).getFileName().toString(), x + 4, y + 11);
        }
        javax.imageio.ImageIO.write(sh, "png", file.toFile());
    }

    static void put(Map<String, Site> f, String k, double x, double z, boolean ok) {
        if (ok && !f.containsKey(k)) f.put(k, new Site(k, x, z));
    }

    static double relief(MacroL0 l, double x, double z) {
        double d = 768, ex = l.elevation(x + d, z) - l.elevation(x - d, z), ez = l.elevation(x, z + d) - l.elevation(x, z - d);
        return Math.sqrt(ex * ex + ez * ez) / (2 * d);
    }

    static boolean bigRiverNear(WorldModel m, double x, double z) {
        HydroL1 hy = m.hydro;
        int i = (int) (x / hy.cellSize), j = (int) (z / hy.cellSize);
        for (int dj = -2; dj <= 2; dj++) for (int di = -2; di <= 2; di++) {
            int p = hy.river(i + di, j + dj);
            if (p != 0 && HydroL1.width(p) >= 15) return true;
        }
        return false;
    }

    /** Returns {mean 64-block local range, mean |slope|, total range}. */
    static double[] render(WorldModel m, ColumnSampler cs, int gx, int gz, int size, int step, Path file) throws Exception {
        int px = size / step;
        int[] h = new int[px * px], col = new int[px * px];
        for (int bz = 0; bz < px; bz += 16) for (int bx = 0; bx < px; bx += 16) {
            cs.prepare(gx - size / 2 + bx * step, gz - size / 2 + bz * step, 16, step);
            for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
                int k = z * 16 + x, o = (bz + z) * px + bx + x;
                h[o] = cs.surfaceY[k];
                int e = cs.surfaceY[k] - 63;
                col[o] = cs.waterY[k] != ColumnSampler.NO_WATER ? (cs.kind[k] == ColumnSampler.OCEAN ? 0xFF1F4F9A : 0xFF2A66D8)
                        : cs.kind[k] == ColumnSampler.BEACH ? 0xFFE6D8A0 : MapRender.hypso(Math.max(1, e));
            }
        }
        double slopeSum = 0; int n = 0;
        int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
        for (int z = 1; z < px - 1; z++) for (int x = 1; x < px - 1; x++) {
            int o = z * px + x;
            double dx = (h[o + 1] - h[o - 1]) / (2.0 * step), dz = (h[o + px] - h[o - px]) / (2.0 * step);
            slopeSum += com.geoforge.core.math.Noise.hypot(dx, dz); n++;
            // hillshade: sun from NW, 35 deg
            double nx = -dx, nz = -dz, ny = 1, len = Math.sqrt(nx * nx + ny * ny + nz * nz);
            double lx = -0.57, ly = 0.57, lz = -0.57;
            double sh = Math.max(0.25, (nx * lx + ny * ly + nz * lz) / len / 0.57 * 0.9);
            if (col[o] == 0xFF1F4F9A || col[o] == 0xFF2A66D8) sh = 1;
            int c = col[o];
            int r = Math.min(255, (int) (((c >> 16) & 255) * sh)), g = Math.min(255, (int) (((c >> 8) & 255) * sh)), b = Math.min(255, (int) ((c & 255) * sh));
            col[o] = 0xFF000000 | (r << 16) | (g << 8) | b;
            lo = Math.min(lo, h[o]); hi = Math.max(hi, h[o]);
        }
        double rel = 0; int rn = 0;
        int w = Math.max(2, 64 / step);
        for (int z = 0; z + w <= px; z += w) for (int x = 0; x + w <= px; x += w) {
            int a = Integer.MAX_VALUE, b = Integer.MIN_VALUE;
            for (int zz = 0; zz < w; zz++) for (int xx = 0; xx < w; xx++) { int v = h[(z + zz) * px + x + xx]; a = Math.min(a, v); b = Math.max(b, v); }
            rel += b - a; rn++;
        }
        MapRender.writePng(file, px, px, col);
        return new double[]{rel / rn, slopeSum / n, hi - lo};
    }
}
