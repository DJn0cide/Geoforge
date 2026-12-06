package com.geoforge.mod.world;

/**
 * Per-thread guard used while Geoforge runs the vanilla carvers: blocks may not be carved within a few blocks of
 * the surface, except for the rare carver start that is allowed to break through (cave mouths, open ravines).
 */
public final class CarveGuard {
    private static final ThreadLocal<CarveGuard> TL = new ThreadLocal<>();
    public final int[] surf = new int[256];
    public int minX, minZ;
    public boolean allowBreach;
    public long seed;

    public static CarveGuard get() { return TL.get(); }
    public static void set(CarveGuard g) { if (g == null) TL.remove(); else TL.set(g); }

    /** True if carving at (x,y,z) must be refused. */
    public boolean blocked(int x, int y, int z) {
        if (allowBreach) return false;
        int lx = x - minX, lz = z - minZ;
        if (lx < 0 || lz < 0 || lx > 15 || lz > 15) return false;
        int margin = 7 + (int) ((com.geoforge.core.math.Hash.hash(seed ^ 0xC6L, x >> 2, z >> 2) >>> 61)); // 7..14
        return y > surf[lz * 16 + lx] - margin;
    }
}
