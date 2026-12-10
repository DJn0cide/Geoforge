package com.geoforge.mod.world;

/**
 * Per-thread guard used while Geoforge runs the vanilla carvers: blocks may not be carved within a few blocks of
 * the surface, except where caves really open: a share of carver starts (many in limestone, few in soft sediments)
 * may break through, and only where the ground lets a passage meet daylight - valley sides and cliff feet, where a
 * level passage runs out of the slope, and in karst also dolines on flat ground. Never under water.
 */
public final class CarveGuard {
    private static final ThreadLocal<CarveGuard> TL = new ThreadLocal<>();
    public final int[] surf = new int[256];
    public int minX, minZ;
    public boolean allowBreach;
    public long seed;
    /** Columns where a breaching carver may open to the surface (valley sides, cliff feet; karst also on flat ground). */
    public final boolean[] open = new boolean[256];
    /** Share of carver starts allowed to break through here (by lithology). */
    public double breachP;

    public static CarveGuard get() { return TL.get(); }
    public static void set(CarveGuard g) { if (g == null) TL.remove(); else TL.set(g); }

    /** True if carving at (x,y,z) must be refused. */
    public boolean blocked(int x, int y, int z) {
        int lx = x - minX, lz = z - minZ;
        if (lx < 0 || lz < 0 || lx > 15 || lz > 15) return false;
        if (allowBreach && open[lz * 16 + lx]) return false;
        int margin = 7 + (int) ((com.geoforge.core.math.Hash.hash(seed ^ 0xC6L, x >> 2, z >> 2) >>> 61)); // 7..14
        return y > surf[lz * 16 + lx] - margin;
    }
}
