package com.geoforge.core.cli;

import com.geoforge.core.GeoSettings;
import com.geoforge.core.model.MacroL0;
import com.geoforge.core.sim.L0Sim;

import java.util.Arrays;

/**
 * Dev: how Earth-like the continents of a planet are. Usage: PlanetStats seed... or PlanetStats mask.png (black = sea).
 * Works on a 610 x 305 land mask without the polar caps (above 66 degrees). "Masses" are what is left after narrow necks are cut
 * (land further than 4 cells from water, grown back), so Africa and Asia count as two. Earth's numbers: docs/files/L0Sim-and-Hydrology.md.
 */
public final class PlanetStats {
    static final int W = 610, H = 305, CUT = 4;

    public static void main(String[] a) throws Exception {
        double[] sum = new double[7];
        int seeds = 0;
        java.util.Map<String, boolean[]> masks = new java.util.concurrent.ConcurrentHashMap<>();
        Arrays.stream(a).parallel().forEach(arg -> masks.put(arg, mask(arg)));
        for (String arg : a) {
            boolean[] land = masks.get(arg);
            double[] r = measure(land);
            System.out.printf("%-22s land %4.1f%%  masses %2.0f  largest %4.1f%%  second %4.1f%%  islands %3.0f (%4.1f%%)  coast %4.1f  hemispheres N/S %4.1f%n",
                    arg.length() > 22 ? arg.substring(arg.length() - 22) : arg, r[0], r[1], r[2], r[3], r[4], r[5], r[6], r[7]);
            if (!arg.endsWith(".png")) { for (int q = 0; q < sum.length; q++) sum[q] += r[q]; seeds++; }
        }
        if (seeds > 1) System.out.printf("mean of %d: land %.1f%%  masses %.1f  largest %.1f%%  second %.1f%%  islands %.0f (%.1f%%)  coast %.1f%n",
                seeds, sum[0] / seeds, sum[1] / seeds, sum[2] / seeds, sum[3] / seeds, sum[4] / seeds, sum[5] / seeds, sum[6] / seeds);
    }

    private static boolean[] mask(String arg) {
        try {
            boolean[] land = new boolean[W * H];
            if (arg.endsWith(".png")) {
                var im = javax.imageio.ImageIO.read(new java.io.File(arg));
                for (int j = 0; j < H; j++) for (int i = 0; i < W; i++)
                    land[j * W + i] = (im.getRGB((int) ((i + 0.5) * im.getWidth() / W), (int) ((j + 0.5) * im.getHeight() / H)) & 0xFF) > 127;
            } else {
                MacroL0 m = new L0Sim(GeoSettings.defaults(Long.parseLong(arg)), 4096, null).run();
                for (int j = 0; j < H; j++) for (int i = 0; i < W; i++) land[j * W + i] = m.elev[(j * m.h / H) * m.w + i * m.w / W] > 0;
            }
            return land;
        } catch (java.io.IOException e) { throw new java.io.UncheckedIOException(e); }
    }

    /** land share, masses of 3 %+ of the land, share of the largest and second, islands (4 to 400 cells) and their share, coast length over that of one disc, N/S ratio. */
    static double[] measure(boolean[] land) {
        int cap = H * 24 / 180;
        for (int j = 0; j < H; j++) if (j < cap || j >= H - cap) Arrays.fill(land, j * W, (j + 1) * W, false);
        int total = 0, north = 0, coast = 0;
        for (int j = cap; j < H - cap; j++) for (int i = 0; i < W; i++) if (land[j * W + i]) {
            total++; if (j < H / 2) north++;
            if (i + 1 < W && !land[j * W + i + 1]) coast++; if (i > 0 && !land[j * W + i - 1]) coast++;
            if (j + 1 < H - cap && !land[(j + 1) * W + i]) coast++; if (j > cap && !land[(j - 1) * W + i]) coast++;
        }
        // cores: cells at least CUT from water; each core then grows back over the land
        int[] dist = new int[W * H];
        for (int k = 0; k < dist.length; k++) dist[k] = land[k] ? 1 << 20 : 0;
        for (int j = 0; j < H; j++) for (int i = 0; i < W; i++) { int k = j * W + i; if (i > 0) dist[k] = Math.min(dist[k], dist[k - 1] + 1); if (j > 0) dist[k] = Math.min(dist[k], dist[k - W] + 1); }
        for (int j = H - 1; j >= 0; j--) for (int i = W - 1; i >= 0; i--) { int k = j * W + i; if (i < W - 1) dist[k] = Math.min(dist[k], dist[k + 1] + 1); if (j < H - 1) dist[k] = Math.min(dist[k], dist[k + W] + 1); }
        int[] id = new int[W * H];
        int[] queue = new int[W * H];
        int ids = 0, qh = 0, qt = 0;
        int[] all = new int[W * H];
        int an = 0;
        for (int s = 0; s < id.length; s++) {
            if (id[s] != 0 || dist[s] <= CUT) continue;
            id[s] = ++ids; int h0 = an; all[an++] = s;
            while (h0 < an) { int k = all[h0++]; for (int o = 0; o < 4; o++) { int m = nb(k, o); if (m >= 0 && id[m] == 0 && dist[m] > CUT) { id[m] = ids; all[an++] = m; } } }
        }
        for (int q = 0; q < an; q++) queue[qt++] = all[q];
        while (qh < qt) { int k = queue[qh++]; for (int o = 0; o < 4; o++) { int m = nb(k, o); if (m >= 0 && id[m] == 0 && land[m]) { id[m] = id[k]; queue[qt++] = m; } } }
        int[] area = new int[ids + 1];
        for (int v : id) area[v]++;
        area[0] = 0;
        Arrays.sort(area);
        int masses = 0;
        for (int v : area) if (v >= 0.03 * total) masses++;
        // islands: separate pieces of land
        boolean[] seen = new boolean[W * H];
        int islands = 0, islandCells = 0;
        for (int s = 0; s < seen.length; s++) if (land[s] && !seen[s]) {
            int h0 = 0, t = 0; queue[t++] = s; seen[s] = true;
            while (h0 < t) { int k = queue[h0++]; for (int o = 0; o < 4; o++) { int m = nb(k, o); if (m >= 0 && land[m] && !seen[m]) { seen[m] = true; queue[t++] = m; } } }
            if (t >= 4 && t < 400) { islands++; islandCells += t; }
        }
        int n = area.length;
        return new double[]{100.0 * total / (W * (H - 2 * cap)), masses, 100.0 * area[n - 1] / total, n > 1 ? 100.0 * area[n - 2] / total : 0, islands, 100.0 * islandCells / total,
                coast / (4 / Math.PI * 2 * Math.sqrt(Math.PI * total)), north / (double) Math.max(1, total - north)};
    }

    private static int nb(int k, int o) {
        int i = k % W, j = k / W;
        return switch (o) { case 0 -> i + 1 < W ? k + 1 : -1; case 1 -> i > 0 ? k - 1 : -1; case 2 -> j + 1 < H ? k + W : -1; default -> j > 0 ? k - W : -1; };
    }
}
