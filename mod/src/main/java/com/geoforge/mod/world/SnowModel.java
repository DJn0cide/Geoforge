package com.geoforge.mod.world;

import com.geoforge.core.math.Hash;
import com.geoforge.core.math.Noise;
import com.geoforge.core.model.ColumnSampler;
import com.geoforge.core.model.WorldModel;

import java.util.concurrent.ConcurrentHashMap;

/**
 * Where snow lies. Not a height cut-off: a score from the temperature at true altitude and dryness, then
 * terrain: steep faces shed snow (bare rock walls), pole-facing (shaded) slopes keep more, convex crests are
 * wind-scoured, hollows and couloirs collect drifts, plus small-scale patchiness.
 * Score >= 0.5: snow layer; >= 0.75: snow block surface; >= 1.05 on gentle ground: firn/glacier (packed ice below).
 */
public final class SnowModel {
    private SnowModel() {}

    public static final double LAYER = 0.5, FIELD = 0.75, GLACIER = 1.05;

    /**
     * @param slope  rise per block (max of the two axes' central differences)
     * @param curv   Laplacian of the surface (blocks per block^2): + in hollows, - on crests
     * @param dhdz   height change per block towards +z (south): > 0 means the slope faces north
     */
    public static double score(WorldModel m, int gx, int gz, int y, double slope, double curv, double dhdz, long seed) {
        double mx = m.toMapX(gx), mz = m.toMapZ(gz);
        double t = m.l0.temperature(mx, mz, y - ColumnSampler.SEA_Y);
        if (t > 4) return 0;
        double hum = m.l0.humidity(mx, mz);
        double base = Noise.smoothstep(2.0, -10.0, t) * (0.55 + 0.45 * Noise.clamp(hum / 0.6, 0, 1));
        // shade: pole-facing slopes (north in the northern hemisphere)
        double hemi = mz < m.settings.mapHeight() / 2.0 ? 1 : -1;
        double facing = slope > 1e-3 ? Noise.clamp(dhdz / slope, -1, 1) * hemi : 0;
        double sc = base
                + 0.18 * facing * Math.min(1, slope * 2)
                + Noise.clamp(curv * 0.08, -0.28, 0.28)               // wind: scoured crests, filled hollows
                - 0.95 * Noise.smoothstep(0.8, 1.7, slope)             // steep faces don't hold snow
                + 0.12 * Noise.fbm(Hash.hash(seed, 0x5A0L), gx / 34.0, gz / 34.0, 2)
                + 0.06 * Noise.fbm(Hash.hash(seed, 0x5A1L), gx / 9.0, gz / 9.0, 1);
        return sc;
    }

    // per-chunk scores computed while building the surface, consumed by the vanilla snow-layer feature
    private static final ConcurrentHashMap<Long, float[]> CACHE = new ConcurrentHashMap<>();

    static void put(int cx, int cz, float[] scores) {
        if (CACHE.size() > 40_000) CACHE.clear(); // chunks that never reach decoration; scores are recomputed at runtime
        CACHE.put(key(cx, cz), scores);
    }
    public static float[] get(int cx, int cz) { return CACHE.get(key(cx, cz)); }
    static void drop(int cx, int cz) { CACHE.remove(key(cx, cz)); }
    public static void clear() { CACHE.clear(); }

    private static long key(int cx, int cz) { return ((long) cx << 32) ^ (cz & 0xFFFFFFFFL); }
}
