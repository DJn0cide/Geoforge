package com.geoforge.mod.world;

import java.util.concurrent.ConcurrentHashMap;

/**
 * Per-chunk tree cover factors (ColumnSampler.treeF: stand age, burns, windthrow, avalanche tracks, bogs) kept from
 * surface building to decoration, where the tree mixin thins vanilla and modded trees with them.
 */
public final class TreeMask {
    private TreeMask() {}

    public static final boolean DEBUG = System.getProperty("geoforge.selftest.treeSites") != null || Boolean.getBoolean("geoforge.selftest.treesOnly");
    public static final ConcurrentHashMap<String, long[]> STATS = new ConcurrentHashMap<>();
    public static final java.util.Queue<net.minecraft.core.BlockPos> PLACED = new java.util.concurrent.ConcurrentLinkedQueue<>();
    private static final ConcurrentHashMap<Long, float[]> CACHE = new ConcurrentHashMap<>();

    static void put(int cx, int cz, float[] f) {
        if (CACHE.size() > 40_000) CACHE.clear();   // chunks that never reach decoration
        com.geoforge.mod.api.PrivateChunks.trees(CACHE).put(key(cx, cz), f);
    }

    /** Factor at a block position, or NaN when the chunk's mask is not known (saplings, chunks from older sessions). */
    public static float at(int x, int z) {
        float[] f = com.geoforge.mod.api.PrivateChunks.trees(CACHE).get(key(x >> 4, z >> 4));
        return f == null ? Float.NaN : f[((z & 15) << 4) | (x & 15)];
    }

    static void drop(int cx, int cz) { com.geoforge.mod.api.PrivateChunks.trees(CACHE).remove(key(cx, cz)); }

    private static long key(int cx, int cz) { return ((long) cx << 32) ^ (cz & 0xFFFFFFFFL); }
}
