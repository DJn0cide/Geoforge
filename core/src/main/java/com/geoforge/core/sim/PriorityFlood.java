package com.geoforge.core.sim;

/**
 * Priority-Flood (Barnes, Lehman, Mulla 2014, 'Improved' variant with a FIFO pit queue) on an 8-connected grid with integer keys
 * (fixed-point elevation). Bucket queue (O(n)), FIFO within a bucket, so the result is fully
 * deterministic. Produces a drainage tree: {@code order} lists cells receiver-first (a topological
 * order from the outlets upstream), {@code rcvDir} the direction to each cell's receiver
 * (0..7, {@link #NONE} for outlets), {@code fill} the depression-filled keys (= water level of pits/lakes).
 */
public final class PriorityFlood {
    public static final byte NONE = 8;
    private static final byte UNSET = 9;
    public static final int[] DX = {1, 1, 0, -1, -1, -1, 0, 1};
    public static final int[] DZ = {0, 1, 1, 1, 0, -1, -1, -1};

    public final int w, h;
    public final int[] order;
    public final byte[] rcvDir;
    public final int[] fill;

    private PriorityFlood(int w, int h, int[] order, byte[] rcvDir, int[] fill) {
        this.w = w; this.h = h; this.order = order; this.rcvDir = rcvDir; this.fill = fill;
    }

    public int receiver(int i) {
        byte d = rcvDir[i];
        if (d >= NONE) return -1;
        return i + DZ[d] * w + DX[d];
    }

    public interface OutletTest { boolean isOutlet(int index, int key); }

    /**
     * @param key   fixed-point elevation per cell (not modified)
     * @param outlet which cells drain freely (map border is always an outlet)
     */
    public static PriorityFlood run(int w, int h, int[] key, OutletTest outlet) {
        return run(w, h, key, outlet, false);
    }

    /** @param inPlace if true, {@code key} is overwritten with the filled keys (saves memory). */
    public static PriorityFlood run(int w, int h, int[] key, OutletTest outlet, boolean inPlace) {
        final int n = w * h;
        int min = Integer.MAX_VALUE, max = Integer.MIN_VALUE;
        for (int k : key) { if (k < min) min = k; if (k > max) max = k; }
        final int nb = max - min + 1;
        final int[] head = new int[nb];
        final int[] tail = new int[nb];
        java.util.Arrays.fill(head, -1);
        final int[] next = new int[n];
        final int[] fill = inPlace ? key : key.clone();
        final byte[] dir = new byte[n];
        java.util.Arrays.fill(dir, UNSET);
        final int[] order = new int[n];
        int orderLen = 0;
        // FIFO pit queue (ring buffer, grows)
        int[] pit = new int[1 << 16];
        int pitHead = 0, pitTail = 0, pitSize = 0;

        // seed outlets
        int cur = Integer.MAX_VALUE;
        for (int i = 0; i < n; i++) {
            int z = i / w, x = i - z * w;
            boolean border = x == 0 || z == 0 || x == w - 1 || z == h - 1;
            if (border || outlet.isOutlet(i, fill[i])) {
                dir[i] = NONE;
                int b = fill[i] - min;
                next[i] = -1;
                if (head[b] < 0) head[b] = i; else next[tail[b]] = i;
                tail[b] = i;
                if (b < cur) cur = b;
            }
        }
        if (cur == Integer.MAX_VALUE) cur = nb; // nothing seeded (cannot happen: border)

        final int[] step = new int[8];                 // a neighbour's distance in the arrays, for cells off the border
        for (int d = 0; d < 8; d++) step[d] = DZ[d] * w + DX[d];
        while (true) {
            int c;
            if (pitSize > 0) {
                c = pit[pitHead];
                pitHead = (pitHead + 1) & (pit.length - 1);
                pitSize--;
            } else {
                while (cur < nb && head[cur] < 0) cur++;
                if (cur >= nb) break;
                c = head[cur];
                head[cur] = next[c];
            }
            order[orderLen++] = c;
            int cz = c / w, cx = c - cz * w;
            boolean inside = cx > 0 && cz > 0 && cx < w - 1 && cz < h - 1;
            int fc = fill[c];
            for (int d = 0; d < 8; d++) {
                if (!inside) {
                    int x = cx + DX[d], z = cz + DZ[d];
                    if (x < 0 || z < 0 || x >= w || z >= h) continue;
                }
                int j = c + step[d];
                if (dir[j] != UNSET) continue;
                dir[j] = (byte) ((d + 4) & 7); // points back to c
                if (fill[j] <= fc) {
                    fill[j] = fc; // water level (no epsilon: the parent pointer already defines the drainage tree)
                    if (pitSize == pit.length) {
                        int[] np = new int[pit.length * 2];
                        for (int k = 0; k < pitSize; k++) np[k] = pit[(pitHead + k) & (pit.length - 1)];
                        pit = np; pitHead = 0; pitTail = pitSize;
                    }
                    pit[pitTail] = j;
                    pitTail = (pitTail + 1) & (pit.length - 1);
                    pitSize++;
                } else {
                    int b = fill[j] - min;
                    next[j] = -1;
                    if (head[b] < 0) head[b] = j; else next[tail[b]] = j;
                    tail[b] = j;
                    if (b < cur) cur = b;
                }
            }
        }
        if (orderLen != n) throw new IllegalStateException("flood visited " + orderLen + "/" + n);
        return new PriorityFlood(w, h, order, dir, fill);
    }
}
