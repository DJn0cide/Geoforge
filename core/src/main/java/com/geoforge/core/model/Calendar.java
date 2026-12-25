package com.geoforge.core.model;

import com.geoforge.core.math.Trig;

/**
 * The planet's year: 60 days, 15 a season. Everything follows from the level's day time (24000 steps a day, at whatever speed they
 * pass), so nothing is saved or sent. Day 0 is the first day of spring in the north; the south is half a year apart.
 */
public final class Calendar {
    private Calendar() {}

    public static final int DAY_TICKS = 24000, SEASON_DAYS = 15, YEAR_DAYS = 4 * SEASON_DAYS;
    /** The year's warmth runs this many days behind the sun: warmest on day 20 of the north, coldest on day 50. */
    private static final int LAG_DAYS = 5;

    public enum Season { SPRING, SUMMER, AUTUMN, WINTER }

    /** Days since the world's day 0. */
    public static long day(long dayTime) { return Math.floorDiv(dayTime, (long) DAY_TICKS); }

    /** 0 to 59. */
    public static int dayOfYear(long dayTime) { return (int) Math.floorMod(day(dayTime), (long) YEAR_DAYS); }

    /** The first year is 1. */
    public static int year(long dayTime) { return (int) Math.floorDiv(day(dayTime), (long) YEAR_DAYS) + 1; }

    /** @param latitude degrees, north positive; the equator goes with the north */
    public static Season season(long dayTime, double latitude) {
        return Season.values()[(dayOfYear(dayTime) / SEASON_DAYS + (latitude < 0 ? 2 : 0)) % 4];
    }

    /** 1 to 15. */
    public static int dayOfSeason(long dayTime) { return dayOfYear(dayTime) % SEASON_DAYS + 1; }

    /** The same hour on another day. */
    public static long withDay(long dayTime, long day) { return day * DAY_TICKS + Math.floorMod(dayTime, (long) DAY_TICKS); }

    /** Where the year's warmth stands in the north: 1 on the warmest day, -1 on the coldest; moves on smoothly within the day. */
    public static double wave(long dayTime) { return Trig.sin(angle(dayTime)); }

    /** How fast it rises (above 0) or falls: 1 on day 5, -1 on day 35. */
    public static double trend(long dayTime) { return Trig.cos(angle(dayTime)); }

    private static double angle(long dayTime) {
        double days = Math.floorMod(dayTime, (long) YEAR_DAYS * DAY_TICKS) / (double) DAY_TICKS;
        return 2 * Math.PI * (days - LAG_DAYS) / YEAR_DAYS;
    }
}
