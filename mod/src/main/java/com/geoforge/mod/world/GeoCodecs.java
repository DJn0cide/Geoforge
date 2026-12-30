package com.geoforge.mod.world;

import com.geoforge.core.GeoSettings;
import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

/** Codec for {@link GeoSettings} (stored in level.dat inside the generator). */
public final class GeoCodecs {
    private GeoCodecs() {}

    record MapSize(int width, int height, double horizontalScale, double worldScale, int dayMinutes, boolean seasons, boolean localWeather, int highestWaves) {}
    record Spawn(int x, int z) {}
    record Resources(double ore, double geothermal) {}

    static final Codec<MapSize> MAP_SIZE = RecordCodecBuilder.create(i -> i.group(
            Codec.intRange(65_536, 20_000_000).fieldOf("width").forGetter(MapSize::width),
            Codec.intRange(32_768, 10_000_000).fieldOf("height").forGetter(MapSize::height),
            Codec.doubleRange(0.5, 8).optionalFieldOf("horizontal_scale", GeoSettings.DEFAULT_HSCALE).forGetter(MapSize::horizontalScale),
            Codec.doubleRange(1, 20).optionalFieldOf("world_scale", GeoSettings.DEFAULT_WSCALE).forGetter(MapSize::worldScale),
            // here because the settings group below is at the codec's limit of 16 fields
            Codec.intRange(GeoSettings.MIN_DAY_MINUTES, GeoSettings.MAX_DAY_MINUTES).optionalFieldOf("day_minutes", GeoSettings.MIN_DAY_MINUTES).forGetter(MapSize::dayMinutes),
            Codec.BOOL.optionalFieldOf("seasons", true).forGetter(MapSize::seasons),
            Codec.BOOL.optionalFieldOf("local_weather", true).forGetter(MapSize::localWeather),
            Codec.intRange(0, GeoSettings.MOST_WAVES).optionalFieldOf("highest_waves", GeoSettings.MOST_WAVES).forGetter(MapSize::highestWaves)
    ).apply(i, MapSize::new));

    static final Codec<Spawn> SPAWN = RecordCodecBuilder.create(i -> i.group(
            Codec.INT.fieldOf("x").forGetter(Spawn::x),
            Codec.INT.fieldOf("z").forGetter(Spawn::z)
    ).apply(i, Spawn::new));

    static final Codec<Resources> RESOURCES = RecordCodecBuilder.create(i -> i.group(
            Codec.doubleRange(0, 4).optionalFieldOf("ore_strength", 1.0).forGetter(Resources::ore),
            Codec.doubleRange(0, 4).optionalFieldOf("geothermal_strength", 1.0).forGetter(Resources::geothermal)
    ).apply(i, Resources::new));

    public static final Codec<GeoSettings> SETTINGS = RecordCodecBuilder.create(i -> i.group(
            Codec.LONG.optionalFieldOf("seed", 0L).forGetter(GeoSettings::seed),
            MAP_SIZE.optionalFieldOf("map", new MapSize(GeoSettings.DEFAULT_WIDTH, GeoSettings.DEFAULT_HEIGHT, GeoSettings.DEFAULT_HSCALE, GeoSettings.DEFAULT_WSCALE, GeoSettings.MIN_DAY_MINUTES, true, true, GeoSettings.MOST_WAVES))
                    .forGetter(s -> new MapSize(s.mapWidth(), s.mapHeight(), s.horizontalScale(), s.worldScale(), s.dayMinutes(), s.seasons(), s.localWeather(), s.highestWaves())),
            Codec.doubleRange(0.05, 0.95).optionalFieldOf("land_fraction", 0.30).forGetter(GeoSettings::landFraction),
            Codec.intRange(4, 200).optionalFieldOf("plate_count", 7).forGetter(GeoSettings::plateCount),
            Codec.doubleRange(0.1, 3).optionalFieldOf("mountain_height", 1.0).forGetter(GeoSettings::mountainHeight),
            Codec.doubleRange(0, 3).optionalFieldOf("erosion", 1.0).forGetter(GeoSettings::erosion),
            Codec.doubleRange(0.05, 8).optionalFieldOf("river_density", 1.0).forGetter(GeoSettings::riverDensity),
            Codec.doubleRange(0.05, 8).optionalFieldOf("lake_density", 1.0).forGetter(GeoSettings::lakeDensity),
            Codec.doubleRange(-30, 30).optionalFieldOf("temperature_offset", 0.0).forGetter(GeoSettings::temperatureOffset),
            Codec.doubleRange(-1, 1).optionalFieldOf("humidity_offset", 0.0).forGetter(GeoSettings::humidityOffset),
            Codec.doubleRange(0.2, 4).optionalFieldOf("polar_extent", 1.0).forGetter(GeoSettings::polarExtent),
            Codec.intRange(-1, 3).optionalFieldOf("polar_layout", -1).forGetter(GeoSettings::polarLayout),
            Codec.intRange(1000, 500_000).optionalFieldOf("biome_size", 12_000).forGetter(GeoSettings::biomeSize),
            Codec.doubleRange(0.25, 16).optionalFieldOf("structure_spacing", GeoSettings.DEFAULT_SPACING).forGetter(GeoSettings::structureSpacing),
            RESOURCES.optionalFieldOf("resources", new Resources(1, 1)).forGetter(s -> new Resources(s.oreStrength(), s.geothermalStrength())),
            SPAWN.optionalFieldOf("spawn").forGetter(s -> s.spawnX() == GeoSettings.AUTO ? java.util.Optional.empty()
                    : java.util.Optional.of(new Spawn(s.spawnX(), s.spawnZ())))
    ).apply(i, (seed, map, land, plates, mh, ero, riv, lake, tOff, hOff, polar, layout, bsize, spacing, res, spawn) ->
            new GeoSettings(seed, map.width(), map.height(), land, plates, mh, ero, riv, lake, tOff, hOff, polar, layout,
                    bsize, spacing, res.ore(), res.geothermal(),
                    spawn.map(Spawn::x).orElse(GeoSettings.AUTO), spawn.map(Spawn::z).orElse(GeoSettings.AUTO), map.horizontalScale(), map.worldScale(), map.dayMinutes(), map.seasons(), map.localWeather(), map.highestWaves())));

    public static final MapCodec<GeoSettings> SETTINGS_FIELD = SETTINGS.fieldOf("settings");
}
