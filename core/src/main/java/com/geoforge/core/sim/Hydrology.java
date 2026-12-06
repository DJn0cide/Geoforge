package com.geoforge.core.sim;

import com.geoforge.core.GeoSettings;
import com.geoforge.core.math.Noise;
import com.geoforge.core.model.HydroL1;
import com.geoforge.core.model.IntIntMap;
import com.geoforge.core.model.MacroL0;

import java.util.stream.IntStream;

/**
 * L1 hydrology: priority-flood depression filling, lakes at spill level, flow accumulation x runoff,
 * endorheic basins (evaporation > inflow -> salt lake / salt flat), rivers from a discharge threshold
 * below the permanent snow line, width from discharge (hydraulic geometry).
 */
public final class Hydrology {
    public static final double GLACIER_T = -9.0;

    public static HydroL1 run(MacroL0 l0, L0Sim.Progress progress) {
        if (progress == null) progress = L0Sim.SILENT;
        GeoSettings s = l0.settings;
        final int cs = TerrainFunctions.l1Cell(l0.settings);
        final int w = (s.mapWidth() + cs - 1) / cs, h = (s.mapHeight() + cs - 1) / cs, n = w * h;
        final long seed = s.seed();
        progress.update("L1 elevation", 0.0);
        final int[] key = new int[n];
        final short[] e1 = new short[n];
        IntStream.range(0, h).parallel().forEach(j -> {
            for (int i = 0; i < w; i++) {
                double e = TerrainFunctions.l1Elevation(l0, seed, i, j);
                key[j * w + i] = (int) Math.round(e * 16.0);
                e1[j * w + i] = (short) Math.round(e);
            }
        });
        // ocean = connected to border below sea level
        progress.update("L1 ocean mask", 0.15);
        final boolean[] ocean = L0Sim.oceanMask(w, h, k -> key[k] <= 0);
        progress.update("L1 priority flood", 0.2);
        PriorityFlood pf = PriorityFlood.run(w, h, key, (idx, kv) -> ocean[idx], true);
        final int[] fill = pf.fill; // == key
        final byte[] rdir = pf.rcvDir;
        // after the flood: ocean <=> outlet (rcvDir NONE); free the mask
        progress.update("L1 lakes", 0.45);
        double minDepth = 6.0 / Math.max(0.05, s.lakeDensity());
        int minDepthKey = (int) Math.round(minDepth * 16);
        IntIntMap lakeMap = new IntIntMap(Math.max(1024, n / 100));
        IntArr lakeLevels = new IntArr(), lakeAreas = new IntArr(), lakeDepths = new IntArr();
        int[] stack = new int[1024];
        int lakes = 0;
        for (int start = 0; start < n; start++) {
            if (rdir[start] >= PriorityFlood.NONE) continue;
            if (fill[start] - e1[start] * 16 < minDepthKey) continue;
            if (lakeMap.get(start, -1) >= 0) continue;
            if (l0.temperature((start % w + 0.5) * cs, (start / w + 0.5) * cs, fill[start] / 16.0) < GLACIER_T) continue;
            int id = lakes++;
            int sp = 0, area = 0, minFill = Integer.MAX_VALUE, maxDepth = 0;
            stack[sp++] = start;
            lakeMap.put(start, id);
            while (sp > 0) {
                int c = stack[--sp];
                area++;
                minFill = Math.min(minFill, fill[c]);
                maxDepth = Math.max(maxDepth, fill[c] - e1[c] * 16);
                int cx = c % w, cz = c / w;
                for (int d = 0; d < 8; d++) {
                    int x = cx + PriorityFlood.DX[d], z = cz + PriorityFlood.DZ[d];
                    if (x < 0 || z < 0 || x >= w || z >= h) continue;
                    int j2 = z * w + x;
                    if (rdir[j2] >= PriorityFlood.NONE) continue;
                    if (fill[j2] - e1[j2] * 16 < minDepthKey) continue;
                    if (lakeMap.get(j2, -1) >= 0) continue;
                    lakeMap.put(j2, id);
                    if (sp == stack.length) stack = java.util.Arrays.copyOf(stack, sp * 2);
                    stack[sp++] = j2;
                }
            }
            lakeLevels.add(Math.floorDiv(minFill, 16));
            lakeAreas.add(area);
            lakeDepths.add(maxDepth / 16);
        }
        // runoff per cell
        progress.update("L1 runoff", 0.55);
        final float[] acc = new float[n];
        IntStream.range(0, h).parallel().forEach(j -> runoffRow(l0, rdir, acc, w, cs, j));
        // pass 1: accumulate to find lake inflow
        progress.update("L1 flow accumulation", 0.65);
        final int[] order = pf.order;
        double[] lakeIn = new double[lakes];
        for (int o = n - 1; o >= 0; o--) {
            int c = order[o];
            int r = pf.receiver(c);
            if (r < 0) continue;
            int lc = lakeMap.get(c, -1);
            if (lc >= 0 && lakeMap.get(r, -1) != lc) lakeIn[lc] += acc[c];
            acc[r] += acc[c];
        }
        // endorheic decision (lake mean temperature & wetness)
        double[] lakeT = new double[lakes], lakeW = new double[lakes];
        int[] lakeCnt = new int[lakes];
        int[][] le = lakeMap.sortedEntries();
        for (int e = 0; e < le[0].length; e++) {
            int k = le[0][e], l = le[1][e];
            double x = (k % w + 0.5) * cs, z = (k / w + 0.5) * cs;
            lakeT[l] += l0.temperature(x, z, e1[k]);
            lakeW[l] += runoff(l0, x, z);
            lakeCnt[l]++;
        }
        byte[] lakeFlags = new byte[lakes];
        int[] lakeLevel = lakeLevels.toArray();
        int[] lakeDepth = lakeDepths.toArray();
        for (int l = 0; l < lakes; l++) {
            double t = lakeT[l] / lakeCnt[l];
            double wet = lakeW[l] / lakeCnt[l];
            double evapRate = Noise.clamp((t + 5) / 30.0, 0.05, 1.3) * Noise.clamp(1.25 - wet, 0.05, 1.25) * 1.6;
            double evap = lakeAreas.get(l) * evapRate;
            if (lakeIn[l] < evap) {
                if (lakeIn[l] < 0.3 * evap) {
                    lakeFlags[l] = HydroL1.FLAG_SALT_FLAT;
                } else {
                    lakeFlags[l] = HydroL1.FLAG_SALT_LAKE;
                    lakeLevel[l] -= Math.min(lakeDepth[l] / 2, 4);
                }
            }
        }
        // pass 2: accumulation with endorheic lakes swallowing their inflow
        progress.update("L1 discharge", 0.75);
        IntStream.range(0, h).parallel().forEach(j -> runoffRow(l0, rdir, acc, w, cs, j));
        for (int o = n - 1; o >= 0; o--) {
            int c = order[o];
            int r = pf.receiver(c);
            if (r < 0) continue;
            int lc = lakeMap.get(c, -1);
            if (lc >= 0 && lakeMap.get(r, -1) != lc && lakeFlags[lc] != 0) continue;
            acc[r] += acc[c];
        }
        // rivers (sequential, deterministic insertion order)
        progress.update("L1 rivers", 0.85);
        double threshold = 40.0 / Math.max(0.05, s.riverDensity());
        IntIntMap rivers = new IntIntMap(Math.max(1024, n / 40));
        for (int k = 0; k < n; k++) {
            // mountain streams: high, steep terrain shows smaller watercourses (lower discharge threshold)
            double thr = threshold * (1 - 0.7 * Noise.smoothstep(120, 450, e1[k]));
            if (acc[k] < thr) continue;
            byte dir = rdir[k];
            if (dir >= PriorityFlood.NONE) continue;
            if (lakeMap.get(k, -1) >= 0) continue;
            double x = (k % w + 0.5) * cs, z = (k / w + 0.5) * cs;
            if (l0.temperature(x, z, e1[k]) < GLACIER_T) continue;
            int width = (int) Math.max(3, Math.round(0.455 * Math.sqrt(acc[k])));
            int level = Math.floorDiv(fill[k], 16);
            rivers.put(k, HydroL1.pack(level, dir, width));
        }
        progress.update("L1 done", 1.0);
        return new HydroL1(cs, w, h, rivers, lakeMap, lakeLevel, lakeFlags, lakeDepth);
    }

    static double runoff(MacroL0 l0, double x, double z) {
        return Math.max(0.0, (l0.humidity(x, z) - 0.10) / 0.90 * 1.2);
    }

    private static void runoffRow(MacroL0 l0, byte[] rdir, float[] acc, int w, int cs, int j) {
        double z = (j + 0.5) * cs;
        for (int i = 0; i < w; i++) {
            int k = j * w + i;
            acc[k] = rdir[k] >= PriorityFlood.NONE ? 0f : (float) runoff(l0, (i + 0.5) * cs, z);
        }
    }

    static final class IntArr {
        int[] a = new int[256];
        int n;
        void add(int v) { if (n == a.length) a = java.util.Arrays.copyOf(a, n * 2); a[n++] = v; }
        int get(int i) { return a[i]; }
        int[] toArray() { return java.util.Arrays.copyOf(a, n); }
    }
}
