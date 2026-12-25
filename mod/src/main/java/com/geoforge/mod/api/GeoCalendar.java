package com.geoforge.mod.api;

import com.geoforge.core.GeoSettings;
import com.geoforge.core.model.Calendar;
import com.geoforge.core.model.WorldModel;
import com.geoforge.mod.world.ModelCache;
import net.minecraft.world.level.Level;

import java.util.Locale;

/** The date of a Geoforge world, for other mods. Works on the server and on the client; no chunk is read. */
public final class GeoCalendar {
    private GeoCalendar() {}

    /** Settings of the running Geoforge world, as the server and as the client know them; null outside such worlds. Set by the entry points. */
    public static volatile GeoSettings server, client;

    /** Debug (-Dgeoforge.seasonDay=0..59): the climate is that of this day, whatever the clock says. */
    private static final Integer FIXED_DAY = Integer.getInteger("geoforge.seasonDay");

    private static GeoSettings settings(Level level) { return level.isClientSide ? client : server; }

    /** Whether the seasons move this level's temperature: a Geoforge overworld with seasons on. */
    public static boolean seasonsOn(Level level) {
        GeoSettings s = settings(level);
        return s != null && s.seasons() && level.dimension() == Level.OVERWORLD;
    }

    /** Whether a Geoforge world with seasons is being played here, by either side. */
    public static boolean seasonsOn() {
        GeoSettings s = server, c = client;
        return s != null && s.seasons() || c != null && c.seasons();
    }

    /** Whether this level's world has seasons, in any of its dimensions: the date is the same in all of them. */
    public static boolean worldHasSeasons(Level level) {
        GeoSettings s = settings(level);
        return s != null && s.seasons();
    }

    /** Days since the world's day 0, the first day of spring in the north. */
    public static long day(Level level) { return Calendar.day(level.getDayTime()); }
    /** 0 to 59. */
    public static int dayOfYear(Level level) { return Calendar.dayOfYear(level.getDayTime()); }
    /** The first year is 1. */
    public static int year(Level level) { return Calendar.year(level.getDayTime()); }

    /** The day time the climate goes by. */
    public static long climateTime(Level level) { return climateTime(level.getDayTime()); }

    static long climateTime(long dayTime) { return FIXED_DAY == null ? dayTime : FIXED_DAY * (long) Calendar.DAY_TICKS; }

    /** How many game ticks a day takes here: 24000, more where the world's days are longer. */
    public static int dayLength(Level level) {
        GeoSettings s = settings(level);
        return s == null ? Calendar.DAY_TICKS : GeoSettings.dayLength(s.dayMinutes());
    }

    /** The day time plant colours go by: eight steps a day, the same for loaded chunks and far land. */
    public static long plantTime(Level level) { return Math.floorDiv(climateTime(level), PLANT_STEP) * PLANT_STEP; }
    private static final long PLANT_STEP = Calendar.DAY_TICKS / 8;

    /** The season at a block's z; null outside Geoforge worlds, and on a client whose planet model is not there yet if it is needed. */
    public static Calendar.Season season(Level level, double z) {
        GeoSettings s = settings(level);
        if (s == null) return null;
        double mapZ;
        if (s.spawnZ() != GeoSettings.AUTO && s.spawnX() != GeoSettings.AUTO) mapZ = z * s.horizontalScale() + s.spawnZ();
        else {
            WorldModel m = ModelCache.isReady(s) ? ModelCache.get(s) : null;
            if (m == null) return null;
            mapZ = m.toMapZ(z);
        }
        return Calendar.season(level.getDayTime(), 90 - 180 * mapZ / s.mapHeight());
    }

    /** As "Year 1, summer, day 3 of 15"; null when there is no season. */
    public static String text(Level level, double z) {
        Calendar.Season s = season(level, z);
        return s == null ? null : "Year " + year(level) + ", " + s.name().toLowerCase(Locale.ROOT) + ", day " + Calendar.dayOfSeason(level.getDayTime()) + " of " + Calendar.SEASON_DAYS;
    }
}
