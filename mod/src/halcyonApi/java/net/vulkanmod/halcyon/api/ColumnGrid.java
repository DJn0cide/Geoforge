// Compile-time copy of Halcyon's API (not shipped in the Geoforge jar; Halcyon provides the real class). Keep in sync with
// Halcyon src/main/java/net/vulkanmod/halcyon/api/ColumnGrid.java.
package net.vulkanmod.halcyon.api;

import java.util.Arrays;

/**
 * Output of a tier-2 column request ({@link TerrainLodProvider#columns}): per column a short list of solid or liquid
 * segments [bottom, top) in world y, bottom to top, with the block (a Minecraft {@code BlockState}, typed Object so
 * the API stays free of game classes), plus the column's biome tints. Air is left out.
 */
public final class ColumnGrid {
    public static final int MAX = 64, MAX_SEGMENTS = 12;

    public int n;
    public final int[] count = new int[MAX * MAX];
    public final int[] bottom = new int[MAX * MAX * MAX_SEGMENTS], top = new int[MAX * MAX * MAX_SEGMENTS];
    public final Object[] block = new Object[MAX * MAX * MAX_SEGMENTS];
    /** Biome tints per column, 0xRRGGBB. */
    public final int[] grassColor = new int[MAX * MAX], foliageColor = new int[MAX * MAX], waterColor = new int[MAX * MAX];

    public void reset(int n) {
        this.n = n;
        Arrays.fill(count, 0, n * n, 0);
    }

    /** Appends [bottom, top) to column c (segments must come bottom to top); merges with the previous one when it continues it. */
    public void add(int c, int bottom, int top, Object block) {
        if (top <= bottom || block == null) return;
        int k = count[c], base = c * MAX_SEGMENTS;
        if (k > 0) {
            int last = base + k - 1;
            if (this.block[last] == block && this.top[last] == bottom) { this.top[last] = top; return; }
            if (k == MAX_SEGMENTS) { this.top[last] = top; return; }   // out of room: stretch the last one
        }
        this.bottom[base + k] = bottom; this.top[base + k] = top; this.block[base + k] = block;
        count[c] = k + 1;
    }
}
