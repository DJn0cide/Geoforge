package com.geoforge.core.cli;

import com.geoforge.core.GeoSettings;
import com.geoforge.core.math.Hash;
import com.geoforge.core.model.ColumnSampler;
import com.geoforge.core.model.WorldModel;

/**
 * Dev: how common each surface landform (ColumnSampler.SP_*) is over random land/sea tiles, with one example game
 * position per landform. Args: seed [tiles].
 */
public final class LandformCensus {
    static final String[] NAMES = {"none", "spring pool", "sinter", "avalanche track", "landslide scar", "burn", "windthrow",
            "bog", "salt marsh", "mangrove", "reef", "kelp", "seagrass", "desert pavement", "wadi", "oasis", "yardang",
            "polygon ground", "pingo", "lava flow", "obsidian", "fumaroles", "tor", "inselberg", "horn", "crag"};

    public static void main(String[] a) {
        long seed = a.length > 0 ? Long.parseLong(a[0]) : 12345L;
        int tiles = a.length > 1 ? Integer.parseInt(a[1]) : 6000;
        WorldModel m = WorldModel.build(GeoSettings.defaults(seed), null);
        ColumnSampler cs = new ColumnSampler(m, ColumnSampler.WORLD_MIN, ColumnSampler.WORLD_MAX);
        cs.noErosion = true;
        long[] count = new long[NAMES.length];
        int[][] ex = new int[NAMES.length][];
        long cols = 0, pools = 0, treeLow = 0;
        double halfW = m.settings.mapWidth() / m.hScale() / 2, halfH = m.settings.mapHeight() / m.hScale() / 2;
        Hash.Rng rng = new Hash.Rng(seed ^ 0xCE5L);
        for (int t = 0; t < tiles; t++) {
            int gx = (int) ((rng.nextDouble() * 2 - 1) * halfW * 0.95), gz = (int) ((rng.nextDouble() * 2 - 1) * halfH * 0.9);
            cs.prepare(gx, gz, 16, 2);
            for (int k = 0; k < 256; k++) {
                int sp = cs.special[k];
                count[sp]++;
                cols++;
                if (cs.kind[k] == ColumnSampler.POOL) pools++;
                if (cs.treeF[k] < 0.5f) treeLow++;
                if (ex[sp] == null) ex[sp] = new int[]{gx + (k & 15) * 2, gz + (k >> 4) * 2, cs.surfaceY[k]};
            }
        }
        // volcanoes are rare: look around the ones met while sampling
        java.util.Set<Long> seen = new java.util.HashSet<>();
        long[] vc = new long[NAMES.length];
        long vcols = 0;
        for (int t = 0; t < tiles / 4; t++) {
            int gx = (int) ((rng.nextDouble() * 2 - 1) * halfW * 0.95), gz = (int) ((rng.nextDouble() * 2 - 1) * halfH * 0.9);
            cs.prepare(gx, gz, 1, 64);
            for (int v = 0; v < cs.volcanoCount() && seen.size() < 25; v++) {
                if (!seen.add(cs.volcanoSeed(v))) continue;
                int vx = (int) cs.volcanoGameX(v), vz = (int) cs.volcanoGameZ(v), r = (int) cs.volcanoRadius(v);
                int st = Math.max(2, 2 * r / 64);
                cs.prepare(vx - 32 * st, vz - 32 * st, 64, st);
                for (int k = 0; k < 64 * 64; k++) {
                    vc[cs.special[k]]++; vcols++;
                    int sp = cs.special[k];
                    if (ex[sp] == null) ex[sp] = new int[]{vx - 32 * st + (k & 63) * st, vz - 32 * st + (k >> 6) * st, cs.surfaceY[k]};
                }
            }
        }
        System.out.printf("volcano surroundings: %d volcanoes, lava flow %.2f%%, obsidian %.2f%%, fumaroles %.2f%%%n", seen.size(),
                100.0 * vc[ColumnSampler.SP_LAVAFLOW] / Math.max(1, vcols), 100.0 * vc[ColumnSampler.SP_OBSIDIAN] / Math.max(1, vcols),
                100.0 * vc[ColumnSampler.SP_VENT] / Math.max(1, vcols));
        System.out.printf("%d columns, %d tiles (16x16 at 2-block spacing), seed %d%n", cols, tiles, seed);
        for (int i = 0; i < NAMES.length; i++)
            System.out.printf("  %-16s %7.3f%%   e.g. %s%n", NAMES[i], 100.0 * count[i] / cols,
                    ex[i] == null ? "-" : "/tp " + ex[i][0] + " " + (ex[i][2] + 2) + " " + ex[i][1]);
        System.out.printf("  pools %.3f%%, thin tree cover (<0.5) %.2f%%%n", 100.0 * pools / cols, 100.0 * treeLow / cols);
    }
}
