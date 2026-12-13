// Compile-time copy of Halcyon's API (not shipped in the Geoforge jar; Halcyon provides the real class). Keep in sync with
// Halcyon src/main/java/net/vulkanmod/halcyon/api/AtmosphereSample.java.
package net.vulkanmod.halcyon.api;

/**
 * What the atmosphere is doing over one world column, as a world generator reports it to Halcyon. Halcyon turns it
 * into cloud, fog and rain maps; providers only describe the weather, never how it looks. Mutable, reused per
 * call: providers overwrite every field.
 */
public final class AtmosphereSample {
    /** Lower edges of the weather bands: below LIGHT_RAIN it is dry. */
    public static final float LIGHT_RAIN = 0.5f, RAIN = 0.7f, STORM = 0.9f;

    /** Weather float 0..1: 0-0.5 clear (cloud cover rising towards 0.5), 0.5-0.7 light rain, 0.7-0.9 rain, 0.9-1 storm. */
    public float weather;
    /** Rain/snow intensity 0..1 (0 below the light rain band). */
    public float precipitation;
    /** Storm strength 0..1 (0 below the storm band). */
    public float storm;
    /** Sky cover 0 (blue) .. 1 (overcast); 1 wherever it rains, varies independently in the clear band. */
    public float cloudiness;
    /** Frontal factor 0..1: under and ahead of large weather systems (drives sheets of high cloud). */
    public float frontal;
    /** Air temperature near the ground, deg C. */
    public float temperatureC;
    /** Relative humidity 0..1. */
    public float humidity;
    /** Wind at low cloud level and high up (jet level), blocks per second along world X / Z. */
    public float windX, windZ, windHighX, windHighZ;
    /** Regional ground level, block Y (smooth macro terrain; the water surface over the sea). */
    public float groundY;
    /** Share of open water around the column 0..1 (more fog over lakes and the sea). */
    public float waterFraction;
    /** Tree cover density 0..1 (more fog over forests). */
    public float vegetation;
    /**
     * Convective potential 0..1: how readily the air builds towering clouds (warm humid unstable air; 1 in storms).
     * Climatological, without the daily cycle: the renderer adds afternoon heating itself.
     */
    public float instability;
    /** Strength of a capping temperature inversion 0..1 (marine layers, subtropical highs, polar air): flat stratiform decks. */
    public float inversion;

    /** Weather band: 0 clear, 1 light rain, 2 rain, 3 storm. */
    public static int band(float w) { return w < LIGHT_RAIN ? 0 : w < RAIN ? 1 : w < STORM ? 2 : 3; }

    public static final String[] BAND_NAMES = {"clear", "light rain", "rain", "storm"};

    public void set(AtmosphereSample o) {
        weather = o.weather; precipitation = o.precipitation; storm = o.storm; cloudiness = o.cloudiness;
        frontal = o.frontal; temperatureC = o.temperatureC; humidity = o.humidity;
        windX = o.windX; windZ = o.windZ; windHighX = o.windHighX; windHighZ = o.windHighZ;
        groundY = o.groundY; waterFraction = o.waterFraction; vegetation = o.vegetation;
        instability = o.instability; inversion = o.inversion;
    }
}
