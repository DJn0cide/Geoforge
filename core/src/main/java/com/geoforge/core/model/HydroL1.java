package com.geoforge.core.model;

/**
 * Sparse L1 hydrology: river cells (with receiver direction, width and water level) and lakes.
 * Cell index = j * w + i on the L1 grid (cellSize blocks, map coordinates).
 */
public final class HydroL1 {
    public static final int FLAG_SALT_LAKE = 1, FLAG_SALT_FLAT = 2;

    public final int cellSize, w, h;
    /** packed: level(16 bits, +4096 offset) << 16 | dir(4) << 12 | width(12). */
    public final IntIntMap rivers;
    /** cell -> lake id */
    public final IntIntMap lakeCells;
    public final int[] lakeLevel;
    public final byte[] lakeFlags;
    public final int[] lakeDepth;
    /** Drainage incision per L1 node (blocks to subtract from the L1 elevation), null = none. */
    public final short[] incision;

    public HydroL1(int cellSize, int w, int h, IntIntMap rivers, IntIntMap lakeCells, int[] lakeLevel, byte[] lakeFlags, int[] lakeDepth,
                   short[] incision) {
        this.cellSize = cellSize; this.w = w; this.h = h; this.incision = incision;
        this.rivers = rivers; this.lakeCells = lakeCells;
        this.lakeLevel = lakeLevel; this.lakeFlags = lakeFlags; this.lakeDepth = lakeDepth;
    }

    public static int pack(int level, int dir, int width) {
        return ((level + 4096) << 16) | ((dir & 15) << 12) | Math.min(4095, width);
    }

    public static int level(int packed) { return (packed >>> 16) - 4096; }
    public static int dir(int packed) { return (packed >>> 12) & 15; }
    public static int width(int packed) { return packed & 4095; }

    public int river(int i, int j) {
        if (i < 0 || j < 0 || i >= w || j >= h) return 0;
        int p = rivers.get(j * w + i, 0);
        return p != 0 && level(p) < 0 ? pack(0, dir(p), width(p)) : p;   // hollows below sea level are flooded by the sea: no river lies lower
    }

    /** Incision at L1 node (i,j), 0 outside the grid. */
    public int incision(int i, int j) {
        if (incision == null || i < 0 || j < 0 || i >= w || j >= h) return 0;
        return incision[j * w + i];
    }

    public int lake(int i, int j) {
        if (i < 0 || j < 0 || i >= w || j >= h) return -1;
        int l = lakeCells.get(j * w + i, -1);
        return l >= 0 && lakeLevel[l] < 0 ? -1 : l;          // a lake below sea level would stand as a hole in the sea
    }

    public long contentHash() {
        long hsh = 0x7777L;
        for (int[] arr : new int[][]{rivers.sortedEntries()[0], rivers.sortedEntries()[1], lakeCells.sortedEntries()[0],
                lakeCells.sortedEntries()[1], lakeLevel, lakeDepth}) {
            for (int v : arr) hsh = hsh * 0x100000001B3L ^ v;
            hsh = com.geoforge.core.math.Hash.mix(hsh);
        }
        for (byte b : lakeFlags) hsh = hsh * 31 + b;
        if (incision != null) for (short v : incision) hsh = hsh * 0x100000001B3L ^ v;
        return com.geoforge.core.math.Hash.mix(hsh);
    }
}
