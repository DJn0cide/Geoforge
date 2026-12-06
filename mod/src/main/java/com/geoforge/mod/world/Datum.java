package com.geoforge.mod.world;

/**
 * Thread-local "current datum" (game y of the local base level). While set, vertical anchors resolve
 * relative to a virtual vanilla column centred on the datum (see VerticalAnchorMixin).
 */
public final class Datum {
    private Datum() {}

    public static final int NONE = Integer.MIN_VALUE;
    private static final ThreadLocal<int[]> CURRENT = ThreadLocal.withInitial(() -> new int[]{NONE});

    public static int get() { return CURRENT.get()[0]; }

    /** Sets the datum and returns the previous value (restore it in a finally block). */
    public static int set(int y) {
        int[] c = CURRENT.get();
        int prev = c[0];
        c[0] = y;
        return prev;
    }

    public static void restore(int prev) { CURRENT.get()[0] = prev; }

    /** Offset to add to a vanilla absolute y (vanilla sea level 63 maps onto the datum). */
    public static int offset() {
        int d = get();
        return d == NONE ? 0 : d - 63;
    }
}
