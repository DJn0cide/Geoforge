package com.geoforge.core.ore;

import com.geoforge.core.math.Hash;
import com.geoforge.core.math.Noise;
import com.geoforge.core.model.MacroL0;

/**
 * Geological ore richness: multiplier on vanilla ore attempts for a column, by ore category.
 * richness = max(FLOOR, province(0.3..4) * district(1, or 5..10 in rare districts) * strength).
 * Pure function of (seed, category, x, z) in map coordinates: deterministic and thread-safe.
 */
public final class OreProvinces {
    public enum Category { COAL, IRON, COPPER, GOLD, REDSTONE, LAPIS, DIAMOND, EMERALD, OTHER }

    public static final double FLOOR = 0.15;
    public static final double DEEP_BONUS_MAX = 1.5;
    private static final int DISTRICT_CELL = 6144;
    private static final double DISTRICT_CHANCE = 0.035;

    private OreProvinces() {}

    public static Category categorize(String blockPath) {
        String p = blockPath;
        if (p.contains("coal")) return Category.COAL;
        if (p.contains("iron")) return Category.IRON;
        if (p.contains("copper")) return Category.COPPER;
        if (p.contains("gold")) return Category.GOLD;
        if (p.contains("redstone")) return Category.REDSTONE;
        if (p.contains("lapis")) return Category.LAPIS;
        if (p.contains("diamond")) return Category.DIAMOND;
        if (p.contains("emerald")) return Category.EMERALD;
        return Category.OTHER;
    }

    /** Province factor in [0.3, 4] from tectonic setting. */
    public static double province(MacroL0 m, Category c, double x, double z) {
        double arc = m.arc(x, z), cr = m.craton(x, z), rift = m.rift(x, z), geo = m.geothermal(x, z), hum = m.humidity(x, z);
        double base = switch (c) {
            case COAL -> 0.5 + 2.6 * hum * (1 - arc) * (1 - 0.5 * cr);
            case IRON -> 0.4 + 3.2 * cr;
            case COPPER -> 0.4 + 3.4 * arc;
            case GOLD -> 0.3 + 2.4 * arc + 1.3 * cr;
            case REDSTONE -> 0.4 + 3.0 * Math.max(rift, geo);
            case LAPIS -> 0.4 + 1.6 * arc + 1.8 * rift;
            case DIAMOND -> 0.3 + 3.7 * cr * Math.sqrt(cr);
            case EMERALD -> 0.3 + 3.5 * arc * arc;
            case OTHER -> 0.6 + 1.6 * Math.max(arc, Math.max(cr, rift));
        };
        long s = Hash.hash(m.settings.seed(), 0x0E0L + c.ordinal());
        base *= 0.65 + 0.7 * (0.5 + 0.5 * Noise.fbm(s, x / 160_000.0, z / 160_000.0, 3));
        return Noise.clamp(base, 0.3, 4.0);
    }

    /** District factor: 1 almost everywhere, 5..10 at the centre of rare districts (~1-2 km radius). */
    public static double district(long seed, Category c, double x, double z) {
        int cx = Noise.fastFloor(x / DISTRICT_CELL), cz = Noise.fastFloor(z / DISTRICT_CELL);
        double best = 1.0;
        for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) {
            long h = Hash.hash(seed ^ (0xD15L + c.ordinal() * 0x9E37L), cx + dx, cz + dz);
            if (Hash.unit(h) >= DISTRICT_CHANCE) continue;
            long h2 = Hash.mix(h);
            double px = (cx + dx + 0.15 + 0.7 * Hash.unit(h2)) * DISTRICT_CELL;
            double pz = (cz + dz + 0.15 + 0.7 * Hash.unit(Hash.mix(h2))) * DISTRICT_CELL;
            double radius = 900 + 1200 * Hash.unit(Hash.mix(h2 ^ 0x55));
            double peak = 5 + 5 * Hash.unit(Hash.mix(h2 ^ 0xAA));
            double d = Noise.hypot(x - px, z - pz);
            if (d < radius * 1.6) best = Math.max(best, 1 + (peak - 1) * Noise.smoothstep(radius * 1.6, radius * 0.4, d));
        }
        return best;
    }

    public static double richness(MacroL0 m, Category c, double x, double z, double strength) {
        double r = province(m, c, x, z) * district(m.settings.seed(), c, x, z) * strength;
        return Math.max(FLOOR, r);
    }

    /** Deep bonus applied by distance below the local datum: 1 at datum, up to 1.5 by 600 blocks below. */
    public static double deepBonus(int blocksBelowDatum) {
        return 1 + (DEEP_BONUS_MAX - 1) * Noise.clamp(blocksBelowDatum / 600.0, 0, 1);
    }
}
