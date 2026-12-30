package com.geoforge.core.cli;

import com.geoforge.core.GeoSettings;
import com.geoforge.core.io.MapRender;
import com.geoforge.core.model.MacroL0;
import com.geoforge.core.sim.L0Sim;

import java.nio.file.Path;

/**
 * Usage: GeoCli [seed] [cellSize] [outDir] [downscale]
 * Runs the L0 simulation and exports one PNG per layer.
 */
public final class GeoCli {
    public static void main(String[] args) throws Exception {
        long seed = args.length > 0 ? Long.parseLong(args[0]) : 12345L;
        int cell = args.length > 1 ? Integer.parseInt(args[1]) : 1024;
        Path out = Path.of(args.length > 2 ? args[2] : "out-png");
        int down = args.length > 3 ? Integer.parseInt(args[3]) : 1;
        GeoSettings s = GeoSettings.defaults(seed);
        if (Integer.getInteger("plates") != null) { GeoSettings d = s; s = new GeoSettings(d.seed(), d.mapWidth(), d.mapHeight(), Double.parseDouble(System.getProperty("land", "" + d.landFraction())), Integer.getInteger("plates"),
                d.mountainHeight(), d.erosion(), d.riverDensity(), d.lakeDensity(), d.temperatureOffset(), d.humidityOffset(), d.polarExtent(), d.polarLayout(),
                d.biomeSize(), d.structureSpacing(), d.oreStrength(), d.geothermalStrength(), d.spawnX(), d.spawnZ(), d.horizontalScale(), d.worldScale(), d.dayMinutes(), d.seasons(), d.localWeather(), d.highestWaves()); }
        Runtime rt = Runtime.getRuntime();
        long t0 = System.nanoTime();
        MacroL0 m = new L0Sim(s, cell, (stage, f) -> System.out.printf("  [%5.1f%%] %s%n", f * 100, stage)).run();
        long t1 = System.nanoTime();
        System.gc();
        System.out.printf("L0 %dx%d (cell %d) in %.2f s, heap used %d MB, hash %016x%n", m.w, m.h, cell,
                (t1 - t0) / 1e9, (rt.totalMemory() - rt.freeMemory()) >> 20, m.contentHash());
        stats(m);
        for (MapRender.Layer layer : MapRender.Layer.values()) {
            int[] px = MapRender.render(m, layer);
            int[] wh = {m.w, m.h};
            if (down > 1) px = MapRender.downscale(px, m.w, m.h, down, wh);
            MapRender.writePng(out.resolve("l0_" + layer.name().toLowerCase() + ".png"), wh[0], wh[1], px);
        }
        if (cell == 1024 && !"nohydro".equals(args.length > 4 ? args[4] : "")) {
            long h0 = System.nanoTime();
            com.geoforge.core.model.HydroL1 hy = com.geoforge.core.sim.Hydrology.run(m, (st, f) -> System.out.printf("  [%5.1f%%] %s%n", f * 100, st));
            long h1 = System.nanoTime();
            System.gc();
            System.out.printf("L1 hydrology %dx%d in %.2f s, rivers %d cells, lakes %d (%d cells), heap %d MB, hash %016x%n",
                    hy.w, hy.h, (h1 - h0) / 1e9, hy.rivers.size(), hy.lakeLevel.length, hy.lakeCells.size(),
                    (rt.totalMemory() - rt.freeMemory()) >> 20, hy.contentHash());
            int salt = 0, flat = 0;
            for (byte f : hy.lakeFlags) { if (f == 1) salt++; if (f == 2) flat++; }
            System.out.printf("endorheic: %d salt lakes, %d salt flats%n", salt, flat);
            int[] full = MapRender.renderHydro(m, hy, 0, 0, hy.w, hy.h, 8);
            MapRender.writePng(out.resolve("l1_hydro_overview.png"), hy.w / 8, hy.h / 8, full);
            int cw = 1200, ch = 800;
            int ci = hy.w / 2 - cw / 2, cj = hy.h / 2 - ch / 2 - 600;
            if (args.length > 6) { ci = Integer.parseInt(args[5]); cj = Integer.parseInt(args[6]); }
            MapRender.writePng(out.resolve("l1_hydro_crop.png"), cw, ch, MapRender.renderHydro(m, hy, ci, cj, cw, ch, 1));
        }
        System.out.println("PNGs written to " + out.toAbsolutePath());
    }

    static void stats(MacroL0 m) {
        int land = 0, max = Integer.MIN_VALUE, min = Integer.MAX_VALUE;
        long[] bins = new long[8];
        int[] edges = {0, 50, 100, 200, 400, 700, 1000, 99999};
        for (short e : m.elev) {
            if (e > 0) {
                land++;
                for (int b = 0; b < edges.length; b++) if (e < edges[b]) { bins[b]++; break; }
            }
            max = Math.max(max, e); min = Math.min(min, e);
        }
        System.out.printf("land %.1f%%, elev min %d max %d%n", 100.0 * land / m.elev.length, min, max);
        System.out.printf("land hypsometry (blocks): <50 %.1f%%, <100 %.1f%%, <200 %.1f%%, <400 %.1f%%, <700 %.1f%%, <1000 %.1f%%, >=1000 %.2f%%%n",
                pct(bins[1], land), pct(bins[2], land), pct(bins[3], land), pct(bins[4], land), pct(bins[5], land), pct(bins[6], land), pct(bins[7], land));
    }

    static double pct(long a, long b) { return 100.0 * a / Math.max(1, b); }
}
