package com.geoforge.core.sim;

import com.geoforge.core.GeoSettings;
import com.geoforge.core.math.Hash;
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
    static final boolean DBG = Boolean.getBoolean("geoforge.debugLakes");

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
        // ---- drainage incision: route water over the raw surface, then cut each cell down in proportion to the area
        // draining through it and to its height above the regional base level. Interfluves keep their height, valleys
        // branch and deepen downstream, plateaus and forelands are dissected, and valleys that reach the coast below sea
        // level are drowned (rias) - the coastline follows the drainage instead of an unrelated outline.
        progress.update("L1 drainage incision", 0.08);
        final short[] incision = new short[n];
        {
            final boolean[] ocean0 = sea(key, w, h, cs);
            PriorityFlood pf0 = PriorityFlood.run(w, h, key.clone(), (idx, kv) -> ocean0[idx], true);
            float[] area = new float[n];
            for (int k = 0; k < n; k++) area[k] = ocean0[k] ? 0f : 1f;
            for (int o = n - 1; o >= 0; o--) {
                int c = pf0.order[o];
                int r = pf0.receiver(c);
                if (r >= 0) area[r] += area[c];
            }
            final float[] base = localMin(e1, w, h, 6);              // regional base level (~50 km window)
            final double strength = 0.72 * Math.min(1.5, s.erosion());
            IntStream.range(0, h).parallel().forEach(j -> {
                for (int i = 0; i < w; i++) {
                    int k = j * w + i;
                    if (ocean0[k] || area[k] < 2) continue;
                    double relief = Math.max(0, e1[k] - Math.max(base[k], -40));
                    double f = Noise.smoothstep(0.3, 2.6, StrictMath.log10(area[k]));
                    int d = (int) Math.round(strength * relief * f);
                    if (d <= 0) continue;
                    incision[k] = (short) d;
                    e1[k] = (short) (e1[k] - d);
                    key[k] -= d * 16;
                }
            });
        }
        // ocean = below sea level and connected to the border, or a large enclosed sea
        progress.update("L1 ocean mask", 0.15);
        final boolean[] ocean = sea(key, w, h, cs);
        final int[] key0 = key.clone();                       // unfilled keys (the flood overwrites key)
        progress.update("L1 priority flood", 0.2);
        PriorityFlood pf = PriorityFlood.run(w, h, key, (idx, kv) -> ocean[idx], true);
        double minDepth = 6.0 / Math.max(0.05, s.lakeDensity());
        int minDepthKey = (int) Math.round(minDepth * 16);
        progress.update("L1 lakes", 0.35);
        Lakes lk = findLakes(l0, pf, e1, w, h, cs, minDepthKey);
        progress.update("L1 runoff", 0.4);
        final float[] acc = new float[n];
        double[] lakeIn = inflow(l0, pf, lk, acc, w, h, cs);

        // ---- lake budget. Real depressions are rarely brim-full: a lake only grows until evaporation from its surface
        // balances its inflow, and large basins in humid regions are usually drained by an outlet gorge that cut the
        // spill point down. So: dry climates get few, small (often salt) lakes; wet climates many lakes and the big
        // ones; nowhere country-sized seas. Lakes larger than a climate-dependent cap are breached: the outlet path is
        // carved down to the level where the lake has the capped area, and the flood is run again.
        progress.update("L1 lake budget", 0.45);
        e1Ref = e1;
        int[][] cellsOf = lk.cellsByLake(n);
        for (int round = 0; round < 4; round++) {
        boolean breached = false;
        final double cellBlocks0 = cs / (s.horizontalScale() * s.worldScale());
        for (int l = 0; l < lk.count; l++) {
            int[] cells = cellsOf[l];
            double hum = 0, evap = 0, rain = 0;
            for (int c : cells) {
                double x = (c % w + 0.5) * cs, z = (c / w + 0.5) * cs;
                hum += l0.humidity(x, z);
                evap += evapRate(l0, x, z, e1[c]);
                rain += runoff(l0, x, z);
            }
            hum /= cells.length;
            double eMean = evap / cells.length;
            double aEvap = (lakeIn[l] + rain) / Math.max(1e-3, eMean);       // area the water budget can sustain
            double cap = lakeCap(seed, cells, hum, s.lakeDensity());
            if (DBG && cells.length > 900) System.out.printf("lake1 %d area=%d aEvap=%.0f cap=%.0f hum=%.2f%n", l, cells.length, aEvap, cap, hum);
            if (aEvap < cells.length) continue;                              // endorheic: shrunk by evaporation below
            if (cells.length <= cap) continue;
            // breach: target level = height of the cap-th lowest cell
            int[] sorted = cells.clone();
            final int[] kk = key0;
            Integer[] boxed = new Integer[sorted.length];
            for (int q = 0; q < sorted.length; q++) boxed[q] = sorted[q];
            java.util.Arrays.sort(boxed, (a, b) -> Integer.compare(kk[a], kk[b]));
            int keep = (int) Math.floor(cap);
            int target = keep < 1 ? kk[boxed[0]] - 16 : Math.min(pf.fill[boxed[0]] - 16, kk[boxed[keep - 1]] + minDepthKey + 8);
            // carve along the drainage path from the lowest cell out through the spill until the terrain is lower
            int c = boxed[0], cur = target, guard = 0, spillKey = pf.fill[boxed[0]];
            while (c >= 0 && guard++ < 100000) {
                if (key0[c] <= cur && pf.fill[c] < spillKey) break;      // past the spill, terrain already lower
                key0[c] = Math.min(key0[c], cur);
                cur = key0[c];
                c = pf.receiver(c);
            }
            if (DBG && cells.length > 900) System.out.printf("  breach target=%d spill=%d steps=%d end=%d%n", target, spillKey, guard, c);
            breached = true;
        }
        if (!breached) break;
        {
            progress.update("L1 priority flood (breached)", 0.5 + 0.05 * round);
            System.arraycopy(key0, 0, key, 0, n);
            for (int k = 0; k < n; k++) {
                int ne = Math.min(e1[k], Math.floorDiv(key0[k], 16));
                if (ne < e1[k]) { incision[k] = (short) Math.min(Short.MAX_VALUE, incision[k] + (e1[k] - ne)); e1[k] = (short) ne; }
            }
            pf = PriorityFlood.run(w, h, key, (idx, kv) -> ocean[idx], true);
            lk = findLakes(l0, pf, e1, w, h, cs, minDepthKey);
            java.util.Arrays.fill(acc, 0f);
            lakeIn = inflow(l0, pf, lk, acc, w, h, cs);
            cellsOf = lk.cellsByLake(n);
        }
        }
        final int[] fill = pf.fill; // == key
        final byte[] rdir = pf.rcvDir;
        final int[] order = pf.order;
        int lakes = lk.count;
        IntIntMap lakeMap = lk.lakeMap;
        int[] lakeLevel = lk.levels.toArray();
        int[] lakeDepth = lk.depths.toArray();
        byte[] lakeFlags = new byte[lakes];
        java.util.BitSet dry = new java.util.BitSet(n);
        final IntIntMap basinMap = lakeMap;                  // whole closed basins (lake + dry floor)
        // endorheic lakes: the water budget sets the lake's extent - the lowest part of the basin holds a (salt) lake
        // or a salt pan, the rest is dry basin floor
        for (int l = 0; l < lakes; l++) {
            int[] cells = cellsOf[l];
            double evap = 0, rain = 0;
            for (int c : cells) {
                double x = (c % w + 0.5) * cs, z = (c / w + 0.5) * cs;
                evap += evapRate(l0, x, z, e1[c]);
                rain += runoff(l0, x, z);
            }
            double eMean = evap / cells.length;
            double aEvap = (lakeIn[l] + rain) / Math.max(1e-3, eMean);
            if (aEvap >= cells.length) continue;
            double hum = 0;
            for (int c : cells) hum += l0.humidity((c % w + 0.5) * cs, (c / w + 0.5) * cs);
            double cap = lakeCap(seed, cells, hum / cells.length, s.lakeDensity());
            Integer[] boxed = new Integer[cells.length];
            for (int q = 0; q < cells.length; q++) boxed[q] = cells[q];
            final short[] ee = e1;
            java.util.Arrays.sort(boxed, (a, b) -> Integer.compare(ee[a], ee[b]));
            int wet;
            if (aEvap < 0.35 * cells.length) {
                lakeFlags[l] = HydroL1.FLAG_SALT_FLAT;                      // playa: ephemeral water, salt crust
                wet = (int) Math.max(1, Math.min(Math.min(cells.length, 3 * cap), Math.round(aEvap * 2.5)));
            } else {
                lakeFlags[l] = HydroL1.FLAG_SALT_LAKE;
                wet = (int) Math.max(1, Math.min(2 * cap, Math.round(aEvap)));
            }
            for (int q = wet; q < boxed.length; q++) dry.set(boxed[q]);
            int lvl = ee[boxed[wet - 1]] + 1;
            lakeLevel[l] = Math.min(lakeLevel[l], lvl);
            lakeDepth[l] = Math.max(1, lakeLevel[l] - ee[boxed[0]]);
        }
        if (!dry.isEmpty()) {
            IntIntMap kept = new IntIntMap(Math.max(1024, n / 100));
            int[][] le = lakeMap.sortedEntries();
            for (int q = 0; q < le[0].length; q++) if (!dry.get(le[0][q])) kept.put(le[0][q], le[1][q]);
            lakeMap = kept;
        }
        // pass 2: accumulation with endorheic lakes swallowing their inflow
        progress.update("L1 discharge", 0.75);
        IntStream.range(0, h).parallel().forEach(j -> runoffRow(l0, rdir, acc, w, cs, j));
        for (int o = n - 1; o >= 0; o--) {
            int c = order[o];
            int r = pf.receiver(c);
            if (r < 0) continue;
            int lc = basinMap.get(c, -1);
            if (lc >= 0 && basinMap.get(r, -1) != lc && lakeFlags[lc] != 0) continue;   // endorheic: no outflow
            acc[r] += acc[c];
        }
        // rivers (sequential, deterministic insertion order)
        progress.update("L1 rivers", 0.85);
        double threshold = 40.0 / Math.max(0.05, s.riverDensity());
        final boolean[] isRiver = new boolean[n];
        for (int k = 0; k < n; k++) {
            // mountain streams: high, steep terrain shows smaller watercourses (lower discharge threshold)
            double thr = threshold * (1 - 0.9 * Noise.smoothstep(110, 400, e1[k]));
            if (acc[k] < thr) continue;
            if (rdir[k] >= PriorityFlood.NONE) continue;
            if (lakeMap.get(k, -1) >= 0) continue;
            if (fill[k] - e1[k] * 16 >= minDepthKey) continue;   // dry floor of a closed basin: streams sink, no perched river
            isRiver[k] = true;
        }
        // graded long profiles: from each outlet upstream a river may rise only as steeply as its discharge allows
        // (slope ~ 1/sqrt(area), like real concave river profiles), so trunk rivers cut deep valleys into ranges
        // instead of riding on the macro surface. The cut is bounded by the regional relief, so high flat plateaus
        // keep moderate canyons while mountain belts get valleys almost down to their foreland.
        progress.update("L1 graded profiles", 0.9);
        final float[] lowE = localMin(e1, w, h, 20);
        final float[] grade = new float[n];
        final byte[] fjord = new byte[n];     // cells of a drowned glacial trough (counted from the sea)
        final double cellBlocks = cs / (s.horizontalScale() * s.worldScale());
        for (int o = 0; o < n; o++) {
            int c = order[o];
            double fl = fill[c] / 16.0;
            int lc = lakeMap.get(c, -1);
            if (lc >= 0) { grade[c] = lakeLevel[lc]; continue; }
            int r = pf.receiver(c);
            if (!isRiver[c] || r < 0) { grade[c] = (float) fl; continue; }
            // fjords: a cold mountain river that reaches the sea runs in a trough scoured below sea level - the sea
            // reaches up the valley (its level stays 0) for up to ~12 cells
            int rf = fjord[r];
            boolean seaBelow = ocean[r] || (rf > 0 && rf < 12);
            if (seaBelow && grade[r] <= 0.5 && e1[c] > 25) {
                double x = (c % w + 0.5) * cs, z = (c / w + 0.5) * cs;
                if (l0.seaTemperature(x, z) < 9 && l0.humidity(x, z) > 0.3) {
                    fjord[c] = (byte) (rf + 1);
                    grade[c] = 0;
                    continue;
                }
            }
            double dist = ((rdir[c] & 1) == 1 ? 1.41421356 : 1.0) * cellBlocks;
            double slope = Noise.clamp(0.9 / Math.sqrt(Math.max(1e-3, acc[c])), 0.0025, 0.35);
            double g = Math.min(fl, grade[r] + slope * dist);
            double maxCut = 0.85 * Math.max(0, e1[c] - lowE[c]) + 0.1 * Math.max(0, fl - 40);
            maxCut = Math.min(maxCut, 6 + 3.2 * Math.sqrt(Math.max(0, acc[c])));   // small streams cannot cut canyons
            grade[c] = (float) Math.max(g, fl - maxCut);
        }
        if (DBG) {
            int fc = 0, ex = -1;
            for (int k = 0; k < n; k++) if (fjord[k] > 0) { fc++; if (fjord[k] >= 6 && ex < 0) ex = k; }
            System.out.printf("fjord cells %d, example map %d %d%n", fc, ex < 0 ? -1 : (ex % w) * cs, ex < 0 ? -1 : (ex / w) * cs);
        }
        IntIntMap rivers = new IntIntMap(Math.max(1024, n / 40));
        for (int k = 0; k < n; k++) {
            if (!isRiver[k]) continue;
            double x = (k % w + 0.5) * cs, z = (k / w + 0.5) * cs;
            int level = (int) Math.floor(grade[k]);
            if (l0.temperature(x, z, level) < GLACIER_T) continue;   // above the permanent snow line: ice, no river
            int width = (int) Math.max(3, Math.round(0.455 * Math.sqrt(acc[k])));
            rivers.put(k, HydroL1.pack(level, rdir[k], width));
        }
        progress.update("L1 done", 1.0);
        return new HydroL1(cs, w, h, rivers, lakeMap, lakeLevel, lakeFlags, lakeDepth, incision);
    }

    /**
     * Largest lake (L1 cells, ~8 km wide) a basin may hold: log-normal around a median that grows from ~1 cell in
     * dry climates to ~30 in wet ones, so big lakes are rare and belong to humid regions.
     */
    static short[] e1Ref;
    static double lakeCap(long seed, int[] cells, double hum, double density) {
        int deep = cells[0];                                             // the deepest cell: stable across breach rounds
        for (int c : cells) if (e1Ref[c] < e1Ref[deep] || (e1Ref[c] == e1Ref[deep] && c < deep)) deep = c;
        long hh = Hash.hash(seed ^ 0x1A4EL, deep, 0);
        double gauss = 0;                                                // ~N(0,1) from 4 uniforms
        for (int q = 0; q < 4; q++) gauss += Hash.unit(Hash.mix(hh + q)) - 0.5;
        gauss *= Math.sqrt(3);
        double med = 2.0 * StrictMath.pow(40, Noise.smoothstep(0.15, 0.8, hum)) * density;
        return Math.min(500, med * StrictMath.exp(1.1 * gauss));
    }

    /** Evaporation from an open water surface per L1 cell, in the same units as {@link #runoff}. */
    static double evapRate(MacroL0 l0, double x, double z, double elev) {
        double t = l0.temperature(x, z, elev);
        double wet = runoff(l0, x, z);
        return Noise.clamp((t + 5) / 30.0, 0.05, 1.3) * Noise.clamp(1.25 - wet, 0.05, 1.25) * 2.2;
    }

    static final class Lakes {
        final IntIntMap lakeMap;
        final IntArr levels = new IntArr(), areas = new IntArr(), depths = new IntArr();
        int count;
        Lakes(int n) { lakeMap = new IntIntMap(Math.max(1024, n / 100)); }

        int[][] cellsByLake(int n) {
            int[] cnt = new int[count];
            int[][] e = lakeMap.sortedEntries();
            for (int v : e[1]) cnt[v]++;
            int[][] out = new int[count][];
            for (int l = 0; l < count; l++) out[l] = new int[cnt[l]];
            int[] fillp = new int[count];
            for (int q = 0; q < e[0].length; q++) { int l = e[1][q]; out[l][fillp[l]++] = e[0][q]; }
            return out;
        }
    }

    /** Connected depression cells deeper than the threshold, grouped into lakes at their spill level. */
    static Lakes findLakes(MacroL0 l0, PriorityFlood pf, short[] e1, int w, int h, int cs, int minDepthKey) {
        final int n = w * h;
        final int[] fill = pf.fill;
        final byte[] rdir = pf.rcvDir;
        Lakes lk = new Lakes(n);
        IntIntMap lakeMap = lk.lakeMap;
        int[] stack = new int[1024];
        for (int start = 0; start < n; start++) {
            if (rdir[start] >= PriorityFlood.NONE) continue;
            if (fill[start] - e1[start] * 16 < minDepthKey) continue;
            if (lakeMap.get(start, -1) >= 0) continue;
            if (l0.temperature((start % w + 0.5) * cs, (start / w + 0.5) * cs, fill[start] / 16.0) < GLACIER_T) continue;
            int id = lk.count++;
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
                    // a lake needs a deep enough hollow to exist, but it covers everything below its level
                    if (fill[j2] != fill[c] || fill[j2] - e1[j2] * 16 <= 8) continue;
                    if (lakeMap.get(j2, -1) >= 0) continue;
                    lakeMap.put(j2, id);
                    if (sp == stack.length) stack = java.util.Arrays.copyOf(stack, sp * 2);
                    stack[sp++] = j2;
                }
            }
            lk.levels.add(Math.floorDiv(minFill, 16));
            lk.areas.add(area);
            lk.depths.add(maxDepth / 16);
        }
        return lk;
    }

    /** Flow accumulation (runoff) and the inflow into each lake from outside it. */
    static double[] inflow(MacroL0 l0, PriorityFlood pf, Lakes lk, float[] acc, int w, int h, int cs) {
        final byte[] rdir = pf.rcvDir;
        IntStream.range(0, h).parallel().forEach(j -> runoffRow(l0, rdir, acc, w, cs, j));
        double[] lakeIn = new double[lk.count];
        int n = w * h;
        for (int o = n - 1; o >= 0; o--) {
            int c = pf.order[o];
            int r = pf.receiver(c);
            if (r < 0) continue;
            int lc = lk.lakeMap.get(c, -1);
            if (lc >= 0 && lk.lakeMap.get(r, -1) != lc) lakeIn[lc] += acc[c];
            acc[r] += acc[c];
        }
        return lakeIn;
    }

    /** Minimum over a (2r+1)^2 window (separable, van Herk / Gil-Werman: O(n) per pass). */
    static float[] localMin(short[] e, int w, int h, int r) {
        float[] a = new float[w * h];
        for (int k = 0; k < a.length; k++) a[k] = e[k];
        float[] b = new float[w * h];
        int win = 2 * r + 1;
        IntStream.range(0, h).parallel().forEach(j -> minLine(a, b, j * w, 1, w, r, win));
        IntStream.range(0, w).parallel().forEach(i -> minLine(b, a, i, w, h, r, win));
        return a;
    }

    private static void minLine(float[] src, float[] dst, int off, int stride, int len, int r, int win) {
        float[] pre = new float[len], suf = new float[len];
        for (int i = 0; i < len; i++) {
            float v = src[off + i * stride];
            pre[i] = (i % win == 0) ? v : Math.min(pre[i - 1], v);
        }
        for (int i = len - 1; i >= 0; i--) {
            float v = src[off + i * stride];
            suf[i] = (i % win == win - 1 || i == len - 1) ? v : Math.min(suf[i + 1], v);
        }
        for (int i = 0; i < len; i++) {
            int lo = Math.max(0, i - r), hi = Math.min(len - 1, i + r);
            // [lo, hi] spans at most two blocks: suffix-min of lo's block part + prefix-min of hi's block part
            float m = (lo / win == hi / win) ? rangeMin(src, off, stride, lo, hi) : Math.min(suf[lo], pre[hi]);
            dst[off + i * stride] = m;
        }
    }

    private static float rangeMin(float[] src, int off, int stride, int lo, int hi) {
        float m = Float.MAX_VALUE;
        for (int i = lo; i <= hi; i++) m = Math.min(m, src[off + i * stride]);
        return m;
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

    /** The sea on the L1 grid. Enclosed seas count as in L0Sim (half its size limit, as their outline differs a little here): without them rivers ran on along their beds. */
    private static boolean[] sea(int[] key, int w, int h, int cs) {
        boolean[] sea = L0Sim.oceanMask(w, h, k -> key[k] <= 0);
        L0Sim.enclosedSeas(sea, w, h, k -> key[k] <= 0, k -> key[k] < -80 * 16, Math.max(100, (int) (750.0 * (1024.0 * 1024.0) / ((double) cs * cs))));
        return sea;
    }
}
