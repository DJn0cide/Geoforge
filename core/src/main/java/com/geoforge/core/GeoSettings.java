package com.geoforge.core;

import com.geoforge.core.math.Hash;

/**
 * All world-generation settings. Immutable; part of the world's identity (see {@link #hash()}).
 * Coordinates: X = east-west, Z = north-south, map origin (0,0) = north-west corner,
 * equator at mapHeight/2. Game coordinate = map coordinate - spawn.
 */
public record GeoSettings(
        long seed,
        int mapWidth,
        int mapHeight,
        double landFraction,
        int plateCount,
        double mountainHeight,
        double erosion,
        double riverDensity,
        double lakeDensity,
        double temperatureOffset,
        double humidityOffset,
        double polarExtent,
        int polarLayout,
        int biomeSize,
        double structureSpacing,
        double oreStrength,
        double geothermalStrength,
        int spawnX,
        int spawnZ,
        /** Horizontal compression: map (planet) units per game block. Heights unchanged, so >1 = steeper, denser terrain. */
        double horizontalScale,
        /** World scale: the planet is shrunk by this factor in game distance (macro features only; local terrain keeps its size). */
        double worldScale,
        /** Real minutes a full day and night last (vanilla: 20). Only the clock's speed: in no hash, the terrain is the same. */
        int dayMinutes,
        /** Whether the temperature follows the year ({@link com.geoforge.core.model.Calendar}). In no hash: worldgen uses the yearly mean. */
        boolean seasons,
        /** Whether it rains where the air is wet enough ({@link com.geoforge.core.model.Weather}), not everywhere at once. In no hash: nothing generated changes. */
        boolean localWeather,
        /** How high the highest waves of the sea may get, blocks from trough to crest; 0: a flat sea. In no hash: nothing generated changes. */
        int highestWaves
) {
    public static final double DEFAULT_HSCALE = 1.0;
    /** Structure spacing multiplier (x the per-category multipliers): a planet-sized world is far less crowded than vanilla. */
    public static final double DEFAULT_SPACING = 2.0;
    public static final double DEFAULT_WSCALE = 2.0;
    public static final int MIN_DAY_MINUTES = 24, MAX_DAY_MINUTES = 60, MOST_WAVES = 15;
    /** Bump whenever ANY algorithm change would alter generated output. Never reuse. */
    public static final int WORLDGEN_VERSION = 24;

    public static final int DEFAULT_WIDTH = 5_000_000;
    public static final int DEFAULT_HEIGHT = 2_500_000;
    /** Spawn value meaning "choose automatically". */
    public static final int AUTO = Integer.MIN_VALUE;

    public static GeoSettings defaults(long seed) {
        return new GeoSettings(seed, DEFAULT_WIDTH, DEFAULT_HEIGHT, 0.30, 7, 1.0, 1.0, 1.0, 1.0,
                0.0, 0.0, 1.0, -1, 12_000, DEFAULT_SPACING, 1.0, 1.0, AUTO, AUTO, DEFAULT_HSCALE, DEFAULT_WSCALE, MIN_DAY_MINUTES, true, true, MOST_WAVES);
    }

    public GeoSettings withSeed(long s) {
        return new GeoSettings(s, mapWidth, mapHeight, landFraction, plateCount, mountainHeight, erosion, riverDensity,
                lakeDensity, temperatureOffset, humidityOffset, polarExtent, polarLayout, biomeSize, structureSpacing,
                oreStrength, geothermalStrength, spawnX, spawnZ, horizontalScale, worldScale, dayMinutes, seasons, localWeather, highestWaves);
    }

    public GeoSettings withSpawn(int x, int z) {
        return new GeoSettings(seed, mapWidth, mapHeight, landFraction, plateCount, mountainHeight, erosion, riverDensity,
                lakeDensity, temperatureOffset, humidityOffset, polarExtent, polarLayout, biomeSize, structureSpacing,
                oreStrength, geothermalStrength, x, z, horizontalScale, worldScale, dayMinutes, seasons, localWeather, highestWaves);
    }

    public GeoSettings withHorizontalScale(double hs) {
        return new GeoSettings(seed, mapWidth, mapHeight, landFraction, plateCount, mountainHeight, erosion, riverDensity,
                lakeDensity, temperatureOffset, humidityOffset, polarExtent, polarLayout, biomeSize, structureSpacing,
                oreStrength, geothermalStrength, spawnX, spawnZ, hs, worldScale, dayMinutes, seasons, localWeather, highestWaves);
    }

    public GeoSettings withWorldScale(double ws) {
        return new GeoSettings(seed, mapWidth, mapHeight, landFraction, plateCount, mountainHeight, erosion, riverDensity,
                lakeDensity, temperatureOffset, humidityOffset, polarExtent, polarLayout, biomeSize, structureSpacing,
                oreStrength, geothermalStrength, spawnX, spawnZ, horizontalScale, ws, dayMinutes, seasons, localWeather, highestWaves);
    }

    public GeoSettings withDayMinutes(int minutes) {
        return new GeoSettings(seed, mapWidth, mapHeight, landFraction, plateCount, mountainHeight, erosion, riverDensity,
                lakeDensity, temperatureOffset, humidityOffset, polarExtent, polarLayout, biomeSize, structureSpacing,
                oreStrength, geothermalStrength, spawnX, spawnZ, horizontalScale, worldScale, minutes, seasons, localWeather, highestWaves);
    }

    public GeoSettings withSeasons(boolean on) {
        return new GeoSettings(seed, mapWidth, mapHeight, landFraction, plateCount, mountainHeight, erosion, riverDensity,
                lakeDensity, temperatureOffset, humidityOffset, polarExtent, polarLayout, biomeSize, structureSpacing,
                oreStrength, geothermalStrength, spawnX, spawnZ, horizontalScale, worldScale, dayMinutes, on, localWeather, highestWaves);
    }

    public GeoSettings withLocalWeather(boolean on) {
        return new GeoSettings(seed, mapWidth, mapHeight, landFraction, plateCount, mountainHeight, erosion, riverDensity,
                lakeDensity, temperatureOffset, humidityOffset, polarExtent, polarLayout, biomeSize, structureSpacing,
                oreStrength, geothermalStrength, spawnX, spawnZ, horizontalScale, worldScale, dayMinutes, seasons, on, highestWaves);
    }

    public GeoSettings withHighestWaves(int blocks) {
        return new GeoSettings(seed, mapWidth, mapHeight, landFraction, plateCount, mountainHeight, erosion, riverDensity,
                lakeDensity, temperatureOffset, humidityOffset, polarExtent, polarLayout, biomeSize, structureSpacing,
                oreStrength, geothermalStrength, spawnX, spawnZ, horizontalScale, worldScale, dayMinutes, seasons, localWeather, Math.max(0, Math.min(MOST_WAVES, blocks)));
    }

    /** How many game ticks a day of that many minutes takes. */
    public static int dayLength(int dayMinutes) { return Math.max(20, dayMinutes) * 1200; }

    /**
     * Whether the time of day moves on in this game tick. A day keeps its 24000 steps, so other mods see normal hours;
     * they only come slower. Worked out from the game time alone: server and client agree and nothing is saved.
     */
    public static boolean dayTicks(long gameTime, int dayMinutes) {
        if (dayMinutes <= 20) return true;
        return Math.floorDiv(gameTime * 20, (long) dayMinutes) != Math.floorDiv((gameTime - 1) * 20, (long) dayMinutes);
    }

    public GeoSettings withMapSize(int w, int h) {
        return new GeoSettings(seed, w, h, landFraction, plateCount, mountainHeight, erosion, riverDensity,
                lakeDensity, temperatureOffset, humidityOffset, polarExtent, polarLayout, biomeSize, structureSpacing,
                oreStrength, geothermalStrength, spawnX, spawnZ, horizontalScale, worldScale, dayMinutes, seasons, localWeather, highestWaves);
    }

    /** Hash of everything that affects the macro simulation (spawn excluded: it only translates). */
    public long macroHash() {
        long h = Hash.mix(WORLDGEN_VERSION);
        h = Hash.hash(h, seed);
        h = Hash.hash(h, mapWidth);
        h = Hash.hash(h, mapHeight);
        h = Hash.hash(h, Double.doubleToLongBits(landFraction));
        h = Hash.hash(h, plateCount);
        h = Hash.hash(h, Double.doubleToLongBits(mountainHeight));
        h = Hash.hash(h, Double.doubleToLongBits(erosion));
        h = Hash.hash(h, Double.doubleToLongBits(riverDensity));
        h = Hash.hash(h, Double.doubleToLongBits(lakeDensity));
        h = Hash.hash(h, Double.doubleToLongBits(temperatureOffset));
        h = Hash.hash(h, Double.doubleToLongBits(humidityOffset));
        h = Hash.hash(h, Double.doubleToLongBits(polarExtent));
        h = Hash.hash(h, polarLayout);
        h = Hash.hash(h, Double.doubleToLongBits(worldScale)); // the L1 hydrology grid scales with it
        return h;
    }

    /** Hash of all settings (world identity). */
    public long hash() {
        long h = macroHash();
        h = Hash.hash(h, biomeSize);
        h = Hash.hash(h, Double.doubleToLongBits(structureSpacing));
        h = Hash.hash(h, Double.doubleToLongBits(oreStrength));
        h = Hash.hash(h, Double.doubleToLongBits(geothermalStrength));
        h = Hash.hash(h, spawnX);
        h = Hash.hash(h, spawnZ);
        h = Hash.hash(h, Double.doubleToLongBits(horizontalScale));
        return h;
    }

    /** Polar layout actually used: 0 = south continent + north ocean (Earth), 1 = mirrored, 2 = both oceans, 3 = both land. */
    public int effectivePolarLayout() {
        if (polarLayout >= 0) return polarLayout & 3;
        double r = Hash.unit(Hash.hash(seed, 0x9071AL));
        return r < 0.45 ? 0 : r < 0.80 ? 1 : r < 0.92 ? 2 : 3;
    }
}
