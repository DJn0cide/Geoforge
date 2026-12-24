package com.geoforge.core.cli;

import com.geoforge.core.GeoSettings;
import com.geoforge.core.math.Hash;
import com.geoforge.core.model.ColumnSampler;
import com.geoforge.core.model.WorldModel;

/**
 * Dev: time of ColumnSampler per column at the steps distant land uses (1 to 128) and for chunks (16 x 16 at step 1), over the same places every
 * time, and a hash of every output per step: a change that must not alter terrain leaves all hashes as they were.
 * Args: [places] [rounds] [first level] [last level] (8 = chunks). One thread, the best of the rounds.
 */
public final class SamplerBench {
    public static void main(String[] a) {
        int places = a.length > 0 ? Integer.parseInt(a[0]) : 48, rounds = a.length > 1 ? Integer.parseInt(a[1]) : 5;
        WorldModel m = WorldModel.build(GeoSettings.defaults(424242L).withMapSize(600_000, 300_000), null);
        ColumnSampler cs = new ColumnSampler(m, ColumnSampler.WORLD_MIN, ColumnSampler.WORLD_MAX);
        double halfW = m.settings.mapWidth() / m.hScale() / 2, halfH = m.settings.mapHeight() / m.hScale() / 2;
        Hash.Rng rng = new Hash.Rng(7);
        int[][] at = new int[places][];
        for (int i = 0; i < places; ) {              // three of four on land, as far as the land goes round a player
            int x = (int) ((rng.nextDouble() * 2 - 1) * halfW * 0.9), z = (int) ((rng.nextDouble() * 2 - 1) * halfH * 0.85);
            if (cs.sampleColumn(x, z) < 63 && i % 4 != 0) continue;
            at[i++] = new int[]{x, z};
        }
        StringBuilder all = new StringBuilder();
        for (int l = a.length > 2 ? Integer.parseInt(a[2]) : 0, end = a.length > 3 ? Integer.parseInt(a[3]) : 8; l <= end; l++) {
            int step = l == 8 ? 1 : l == 0 ? 2 : 1 << l, n = l == 8 ? 16 : l == 0 ? 32 : 64, reps = l == 8 ? 8 : 1;
            double[] us = new double[rounds];
            long h = 0;
            for (int r = 0; r < rounds; r++) {
                h = 17;
                long ns = 0;
                for (int[] p : at) for (int k = 0; k < reps; k++) {
                    int size = n * step, x = Math.floorDiv(p[0], size) * size + k * size, z = Math.floorDiv(p[1], size) * size;
                    long t = System.nanoTime();
                    cs.prepare(x + step / 2, z + step / 2, n, step);
                    ns += System.nanoTime() - t;
                    h = h * 31 + cs.save().hash();
                }
                us[r] = ns / 1e3 / places / reps / (n * n);
            }
            java.util.Arrays.sort(us);
            all.append(String.format("%-7s step %3d  %.3f us a column  hash %016x%n", l == 8 ? "chunk" : "level " + l, step, us[0], h));
        }
        System.out.print(all);
    }
}
