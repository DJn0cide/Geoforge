package com.geoforge.mod.world;

import com.geoforge.core.model.WorldModel;

/** Process-wide state for the active Geoforge world (one integrated/dedicated server at a time). */
public final class GeoState {
    private GeoState() {}

    /** Structure spacing multiplier for the active world (1 = vanilla). */
    public static volatile double structureSpacing = 1.0;
    /** Active world model (server side, or client after sync); null when not in a Geoforge world. */
    public static volatile WorldModel activeModel;

    /** The running server of a Geoforge world (structure templates), or null. */
    public static volatile net.minecraft.server.MinecraftServer server;

    /** datum - 63 at a game position (0 when not in a Geoforge world). */
    public static int datumOffset(int gx, int gz) {
        WorldModel m = activeModel;
        if (m == null) return 0;
        double d = m.l0.datum(m.toMapX(gx), m.toMapZ(gz));
        return 4 * (int) Math.round(Math.max(0, d) / 4.0);
    }

    public static void reset() {
        structureSpacing = 1.0;
        activeModel = null;
        server = null;
    }
}
