package com.geoforge.core.model;

import com.geoforge.core.math.Hash;
import com.geoforge.core.math.Noise;

import java.util.Arrays;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Small mountain streams: springs in wet, hilly country whose water runs down the real terrain to the nearest river, lake or sea, at most
 * {@link #REACH} blocks away, or gathers in a tarn at the bottom of a closed hollow. Traced on a lattice of 8 blocks, whose next point depends on the current one only, so
 * streams that meet run on as one. Every result depends on its own cell alone, never on which chunk asked. Lazy and cached; thread-safe.
 * The columns are cut by {@link ColumnSampler}. docs/files/ColumnSampler.md
 */
public final class StreamField {
    static final int STEP = 8, T = 64, SPAN = STEP * T;       // a height tile: T x T points, STEP blocks apart
    static final int CELL = 320, REACH = 768, CORRIDOR = 6;                // blocks: one spring at most per CELL x CELL
    private static final int MAX_RIM = 5, POPS = 1500, MAX_TILES = 600, MAX_CELLS = 6000;

    private final WorldModel model;
    private final long seed;
    private final double density;
    private final ThreadLocal<ColumnSampler> samplers;
    private final ConcurrentHashMap<Long, Tile> tiles = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, Course> courses = new ConcurrentHashMap<>();

    /** Where a stream goes, roughly: traced on the land before erosion, which is cheap. The stream itself keeps within {@link #CORRIDOR} points of it. */
    static final class Course {
        static final Course NONE = new Course(new int[0], new int[0]);
        final int[] i, j;                       // lattice points
        int i0 = Integer.MAX_VALUE, j0 = Integer.MAX_VALUE, i1 = Integer.MIN_VALUE, j1 = Integer.MIN_VALUE;
        private volatile Stream stream;
        Course(int[] i, int[] j) {
            this.i = i; this.j = j;
            for (int q = 0; q < i.length; q++) { i0 = Math.min(i0, i[q]); i1 = Math.max(i1, i[q]); j0 = Math.min(j0, j[q]); j1 = Math.max(j1, j[q]); }
        }
        /** Whether the stream may come near these blocks. */
        boolean near(int x0, int z0, int x1, int z1) {
            int c = (CORRIDOR + 1) * STEP;
            if (i.length == 0 || i1 * STEP < x0 - c || i0 * STEP > x1 + c || j1 * STEP < z0 - c || j0 * STEP > z1 + c) return false;
            for (int q = 0; q < i.length; q++) if (i[q] * STEP >= x0 - c && i[q] * STEP <= x1 + c && j[q] * STEP >= z0 - c && j[q] * STEP <= z1 + c) return true;
            return false;
        }
    }

    /** From spring to mouth: points in game blocks, water level (blocks above the sea) and half-width at each. */
    static final class Stream {
        static final Stream NONE = new Stream(0);
        final int n;
        final double[] x, z, level, half;
        double minX = 1e18, minZ = 1e18, maxX = -1e18, maxZ = -1e18;
        Stream(int n) { this.n = n; x = new double[n]; z = new double[n]; level = new double[n]; half = new double[n]; }
    }

    /** The stream of a course, on the eroded ground. Erosion is dear, so only a chunk that lies near the course should ask. */
    Stream stream(Course c) {
        Stream s = c.stream;
        return s != null ? s : (c.stream = follow(c));
    }

    private Stream follow(Course c) {
        View v = new View();
        v.erosion = model.erosion();
        v.i0 = c.i0 - CORRIDOR; v.j0 = c.j0 - CORRIDOR; v.w = c.i1 - c.i0 + 2 * CORRIDOR + 1; v.h = c.j1 - c.j0 + 2 * CORRIDOR + 1;
        v.open = new java.util.BitSet(v.w * v.h);
        for (int q = 0; q < c.i.length; q++) for (int d = -CORRIDOR; d <= CORRIDOR; d++) {
            int o = (c.j[q] + d - v.j0) * v.w + c.i[q] - v.i0;
            v.open.set(o - CORRIDOR, o + CORRIDOR + 1);
        }
        Path p = run(v, c.i[0], c.j[0]);
        return p == null ? Stream.NONE : shape(v, p);
    }

    private record Path(int[] i, int[] j, int len, boolean tarn) { }

    private static final class Tile {
        boolean ready;
        final short[] y = new short[T * T];          // ground, blocks above the sea
        final short[] end = new short[T * T];        // level of the water to run into, or DRY / BARRED
        final float[] dist = new float[T * T];       // to the bank of the nearest river
    }
    private static final short DRY = Short.MIN_VALUE, BARRED = Short.MIN_VALUE + 1;

    StreamField(WorldModel model) {
        this.model = model;
        seed = Hash.hash(model.settings.seed(), 0x57E3A3L);
        density = model.settings.riverDensity();
        samplers = ThreadLocal.withInitial(() -> new ColumnSampler(model, ColumnSampler.WORLD_MIN, ColumnSampler.WORLD_MAX).forStreams());
    }

    private static long key(int a, int b) { return ((long) a << 32) ^ (b & 0xFFFFFFFFL); }

    /** The course from the spring of a cell, {@link Course#NONE} if it has none. */
    Course course(int ci, int cj) {
        long k = key(ci, cj);
        Course c = courses.get(k);
        if (c != null) return c;
        if (courses.size() > MAX_CELLS) courses.clear();
        c = trace(ci, cj);
        Course old = courses.putIfAbsent(k, c);
        return old != null ? old : c;
    }

    /** Cells whose spring has been looked for (tests). */
    int traced() { return courses.size(); }

    private Tile tile(int ti, int tj) {
        if (tiles.size() > MAX_TILES) tiles.clear();
        Tile t = tiles.computeIfAbsent(key(ti, tj), q -> new Tile());
        synchronized (t) {
            if (t.ready) return t;
            ColumnSampler cs = samplers.get();
            cs.prepare(ti * SPAN, tj * SPAN, T, STEP);
            for (int k = 0; k < T * T; k++) {
                t.y[k] = (short) (cs.surfaceY[k] - ColumnSampler.SEA_Y);
                t.dist[k] = cs.riverDist[k];
                byte kind = cs.kind[k];
                if (kind == ColumnSampler.LAVA || cs.iceDepth[k] >= 1 || cs.volcanic[k] > 0) t.end[k] = BARRED;
                else if (cs.waterY[k] != ColumnSampler.NO_WATER) t.end[k] = (short) (cs.waterY[k] - ColumnSampler.SEA_Y);
                else if (cs.riverDist[k] < 6) t.end[k] = (short) Math.floor(t.y[k] - cs.riverRise[k] + 1);
                else t.end[k] = DRY;
            }
            t.ready = true;
            return t;
        }
    }

    // the last tile looked at, per trace
    private final class View {
        int ti = Integer.MIN_VALUE, tj, at;
        Tile t;
        Tile look(int i, int j) {
            int a = Math.floorDiv(i, T), b = Math.floorDiv(j, T);
            if (t == null || a != ti || b != tj) { t = tile(a, b); ti = a; tj = b; }
            at = Math.floorMod(j, T) * T + Math.floorMod(i, T);
            return t;
        }
        ErosionField erosion;                  // null: the land before erosion, everywhere
        final ErosionField.Cursor cur = new ErosionField.Cursor();
        private Front front;                   // made for the first hollow, then used again
        java.util.BitSet open;                 // the corridor
        int i0, j0, w, h;
        boolean closed(int i, int j) { return open != null && (i < i0 || j < j0 || i >= i0 + w || j >= j0 + h || !open.get((j - j0) * w + i - i0)); }
        double y(int i, int j) { double y = look(i, j).y[at]; return erosion == null ? y : y + erosion.delta(i * STEP, j * STEP, cur); }
        short end(int i, int j) { return look(i, j).end[at]; }
        float dist(int i, int j) { return look(i, j).dist[at]; }
    }

    private static final int[] DX = {1, -1, 0, 0, 1, 1, -1, -1}, DZ = {0, 0, 1, -1, 1, -1, 1, -1};

    private Course trace(int ci, int cj) {
        double mx = model.toMapX((ci + 0.5) * CELL), mz = model.toMapZ((cj + 0.5) * CELL);
        MacroL0 l0 = model.l0;
        double base = l0.elevation(mx, mz);
        if (base < 25) return Course.NONE;
        double hum = l0.humidity(mx, mz), temp = l0.seaTemperature(mx, mz) - base * MacroL0.LAPSE_PER_BLOCK;
        // rain feeds springs, and so does snow melt in high ranges; deep frost and drought don't
        double p = Noise.smoothstep(0.22, 0.45, hum + 0.08 * Noise.smoothstep(200, 450, base)) * Noise.smoothstep(-9, -4, temp)
                * Noise.smoothstep(25, 110, base) * Math.min(1.5, density);
        long h = Hash.hash(seed, ci, cj);
        if (Hash.unit(h) >= p) return Course.NONE;
        View v = new View();
        // the spring: the most hollow of a few places in the cell
        int n = CELL / STEP, si = 0, sj = 0;
        double best = 0.5;
        for (int q = 0; q < 10; q++) {
            h = Hash.mix(h);
            int i = ci * n + (int) (Hash.unit(h) * n), j = cj * n + (int) (Hash.unit(Hash.mix(h ^ 0x5L)) * n);
            if (v.end(i, j) != DRY || v.dist(i, j) < 40) continue;
            double hollow = (v.y(i - 3, j) + v.y(i + 3, j) + v.y(i, j - 3) + v.y(i, j + 3)) * 0.25 - v.y(i, j);
            if (hollow > best) { best = hollow; si = i; sj = j; }
        }
        if (best <= 0.5) return Course.NONE;

        Path w = run(v, si, sj);
        return w == null ? Course.NONE : new Course(Arrays.copyOf(w.i, w.len), Arrays.copyOf(w.j, w.len));
    }

    /** Downhill from a spring to water or into a closed hollow; null if that is no mountain stream. */
    private Path run(View v, int si, int sj) {
        int[] pi = new int[400], pj = new int[400];
        int len = 0, reach = REACH / STEP;
        boolean tarn = false;
        pi[len] = si; pj[len++] = sj;
        while (true) {
            int i = pi[len - 1], j = pj[len - 1];
            short end = v.end(i, j);
            if (end == BARRED) return null;
            if (end != DRY) break;
            if (len > 300 || Math.abs(i - si) > reach || Math.abs(j - sj) > reach) return null;
            double y = v.y(i, j);
            int bi = 0, bj = 0;
            double drop = 0;
            for (int o = 0; o < 8; o++) {
                if (v.closed(i + DX[o], j + DZ[o])) continue;
                double d = (y - v.y(i + DX[o], j + DZ[o])) * (o < 4 ? 1 : 0.7071);
                if (d > drop) { drop = d; bi = i + DX[o]; bj = j + DZ[o]; }
            }
            if (drop > 0) { pi[len] = bi; pj[len++] = bj; continue; }
            int more = spill(v, i, j, y, pi, pj, len);
            if (more <= 0) { tarn = true; break; }
            len += more;
        }
        int ei = pi[len - 1], ej = pj[len - 1];
        if (tarn && v.dist(ei, ej) < 40 || len < 8 || v.y(si, sj) - v.y(ei, ej) < 10) return null;       // a ditch, not a mountain stream
        return new Path(pi, pj, len, tarn);
    }

    /** Places reached so far, by number in the order they were found; the open ones as a heap by height, then number. */
    private static final class Front {
        double[] y = new double[256];
        int[] i = new int[256], j = new int[256], from = new int[256], heap = new int[256], seen = new int[1024];
        int nodes, open;

        void clear() { if (nodes > 0) Arrays.fill(seen, 0); nodes = open = 0; }

        /** False if it is known already. */
        boolean see(int pi, int pj) {
            int mask = seen.length - 1, at = slot(pi, pj, mask);
            for (; seen[at] != 0; at = at + 1 & mask) if (i[seen[at] - 1] == pi && j[seen[at] - 1] == pj) return false;
            if (nodes == y.length) {
                int n = 2 * nodes;
                y = Arrays.copyOf(y, n); i = Arrays.copyOf(i, n); j = Arrays.copyOf(j, n); from = Arrays.copyOf(from, n); heap = Arrays.copyOf(heap, n);
                seen = new int[4 * n];
                mask = seen.length - 1;
                for (int q = 0; q < nodes; q++) { at = slot(i[q], j[q], mask); while (seen[at] != 0) at = at + 1 & mask; seen[at] = q + 1; }
                at = slot(pi, pj, mask);
                while (seen[at] != 0) at = at + 1 & mask;
            }
            i[nodes] = pi; j[nodes] = pj;
            seen[at] = ++nodes;
            return true;
        }
        private static int slot(int i, int j, int mask) { int h = i * 0x9E3779B9 + j * 0x85EBCA6B; return (h ^ h >>> 15) & mask; }

        /** Opens the place seen last. */
        void open(double height, int parent) {
            int n = nodes - 1, at = open++;
            y[n] = height; from[n] = parent;
            for (int up; at > 0 && height < y[heap[up = at - 1 >> 1]]; at = up) heap[at] = heap[up];        // the newest number: never before an equal height
            heap[at] = n;
        }
        int lowest() {
            int top = heap[0], n = heap[--open], at = 0;
            for (int c; (c = 2 * at + 1) < open; at = c) {
                if (c + 1 < open && before(heap[c + 1], heap[c])) c++;
                if (!before(heap[c], n)) break;
                heap[at] = heap[c];
            }
            heap[at] = n;
            return top;
        }
        private boolean before(int a, int b) { return y[a] != y[b] ? y[a] < y[b] : a < b; }
    }

    /** Out of a hollow: the lowest way to lower ground or water. Depends on the hollow only. Number of points added, 0 if there is none. */
    private int spill(View v, int i0, int j0, double y0, int[] pi, int[] pj, int len) {
        Front f = v.front == null ? v.front = new Front() : v.front;
        f.clear();
        f.see(i0, j0);
        f.open(y0, -1);
        for (int pops = 0; pops < POPS && f.open > 0; pops++) {
            int c = f.lowest(), ci = f.i[c], cj = f.j[c];
            double y = f.y[c];
            if (y > y0 + MAX_RIM) return 0;
            if (c != 0 && (y < y0 || v.end(ci, cj) != DRY)) {
                int m = 0;
                for (int q = c; q != 0; q = f.from[q]) m++;
                if (len + m > 390) return 0;
                int at = len + m;
                for (int q = c; q != 0; q = f.from[q]) { pi[--at] = f.i[q]; pj[at] = f.j[q]; }
                return m;
            }
            for (int o = 0; o < 8; o++) {
                int i = ci + DX[o], j = cj + DZ[o];
                if (!v.closed(i, j) && f.see(i, j)) f.open(v.y(i, j), c);
            }
        }
        return 0;
    }

    private Stream shape(View v, Path p) {
        int len = p.len, ei = p.i[len - 1], ej = p.j[len - 1];
        double mouth = p.tarn ? -1e9 : v.end(ei, ej);
        // the bank of a river: on into its channel
        float dist = v.dist(ei, ej);
        boolean on = !p.tarn && dist > 0 && dist < 6;
        double ux = 0, uz = 0;
        if (on) {
            ux = v.dist(ei - 1, ej) - v.dist(ei + 1, ej); uz = v.dist(ei, ej - 1) - v.dist(ei, ej + 1);
            double l = Math.sqrt(ux * ux + uz * uz);
            if (l > 1e-6) { ux /= l; uz /= l; } else on = false;
        }
        int n = len + (on ? 1 : 0);
        double[] x = new double[n], z = new double[n], lv = new double[n];
        double level = 1e9;
        for (int q = 0; q < len; q++) {
            long h = Hash.hash(seed ^ 0x9L, p.i[q], p.j[q]);                    // off the lattice, the same for every stream here
            x[q] = p.i[q] * STEP + 2.6 * Hash.signed(h); z[q] = p.j[q] * STEP + 2.6 * Hash.signed(Hash.mix(h));
            level = Math.min(level, v.y(p.i[q], p.j[q]) - 0.4);
            lv[q] = Math.max(mouth, level) + 0.02;
        }
        if (on) { x[len] = x[len - 1] + ux * (dist + 3); z[len] = z[len - 1] + uz * (dist + 3); lv[len] = mouth + 0.02; }
        if (p.tarn) lv[n - 1] = Math.floor(lv[n - 1]) + 0.02;
        x = cut(cut(x)); z = cut(cut(z)); lv = cut(cut(lv));
        n = x.length;
        Stream s = new Stream(p.tarn ? n + 2 : n);
        double run = 0;
        for (int q = 0; q < n; q++) {
            if (q > 0) run += Math.sqrt((x[q] - x[q - 1]) * (x[q] - x[q - 1]) + (z[q] - z[q - 1]) * (z[q] - z[q - 1]));
            s.x[q] = x[q]; s.z[q] = z[q]; s.level[q] = lv[q];
            s.half[q] = 0.85 + Math.min(1.0, run / 500);
        }
        double r = 0;
        if (p.tarn) {                                                          // no way on: a small tarn in the hollow, the same for every stream here
            r = 5 + 4 * Hash.unit(Hash.hash(seed ^ 0x7A2L, ei, ej));
            for (int q = n; q < n + 2; q++) { s.x[q] = x[n - 1]; s.z[q] = z[n - 1]; s.level[q] = lv[n - 1]; s.half[q] = r; }
        }
        for (int q = 0; q < s.n; q++) {
            s.minX = Math.min(s.minX, s.x[q] - r); s.maxX = Math.max(s.maxX, s.x[q] + r); s.minZ = Math.min(s.minZ, s.z[q] - r); s.maxZ = Math.max(s.maxZ, s.z[q] + r);
        }
        return s;
    }

    /** Cuts the corners of a line (one coordinate of it), the ends stay. */
    private static double[] cut(double[] a) {
        int n = a.length, m = 0;
        double[] b = new double[2 * n];
        b[m++] = a[0];
        for (int q = 0; q + 1 < n; q++) {
            if (q > 0) b[m++] = 0.75 * a[q] + 0.25 * a[q + 1];
            if (q + 2 < n) b[m++] = 0.25 * a[q] + 0.75 * a[q + 1];
        }
        b[m++] = a[n - 1];
        return Arrays.copyOf(b, m);
    }
}
