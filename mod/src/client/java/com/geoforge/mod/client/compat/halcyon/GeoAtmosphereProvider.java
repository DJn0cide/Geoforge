package com.geoforge.mod.client.compat.halcyon;

import com.geoforge.core.model.ColumnSampler;
import com.geoforge.core.model.WeatherField;
import com.geoforge.mod.client.weather.GeoWeather;
import net.vulkanmod.halcyon.api.AtmosphereProvider;
import net.vulkanmod.halcyon.api.AtmosphereSample;

/**
 * Feeds Geoforge's local weather to the Halcyon renderer (entrypoint "halcyon:atmosphere"; only loaded when Halcyon
 * is installed). Geoforge says what the weather is over each column - the weather float and its bands, sky cover,
 * fronts, temperature, humidity, wind low and high, ground level, water and vegetation - and Halcyon decides how
 * the sky looks. Unavailable (Halcyon falls back to its vanilla weather) outside Geoforge overworlds and until the
 * planet model is ready. Thread-safe: Halcyon samples from a worker thread too.
 */
public final class GeoAtmosphereProvider implements AtmosphereProvider {
    private static final ThreadLocal<WeatherField.Sample> TMP = ThreadLocal.withInitial(WeatherField.Sample::new);
    /** Terrain samplers per thread, rebuilt when the world (weather field) changes. */
    private static final ThreadLocal<ColumnSampler[]> COLUMNS = ThreadLocal.withInitial(() -> new ColumnSampler[1]);
    private static final ThreadLocal<WeatherField[]> COLUMNS_FOR = ThreadLocal.withInitial(() -> new WeatherField[1]);
    private volatile WeatherField field;
    private WeatherField announced;

    @Override public int priority() { return 100; }
    @Override public String name() { return "geoforge"; }

    /** Render thread, once per frame: picks up the current world's weather field (null outside Geoforge overworlds). */
    @Override
    public boolean available() {
        WeatherField f = GeoWeather.field();
        field = f;
        if (f != null && announced != f) {          // once per world
            announced = f;
            com.geoforge.mod.Geoforge.LOG.info("Geoforge: local weather now drives Halcyon's atmosphere (planet radius {} km)",
                    Math.round(planetRadius() / 1000));
        }
        return f != null;
    }

    /**
     * Radius of the Geoforge planet in blocks: the map spans pole to pole (half a circumference) over mapHeight map
     * units, and one block covers hScale map units.
     */
    @Override
    public double planetRadius() {
        WeatherField f = field;
        if (f == null) return 6_371_000.0;
        var m = f.model();
        return m.settings.mapHeight() / (Math.PI * m.hScale());
    }

    @Override
    public void sample(double x, double z, double gameTicks, AtmosphereSample out) {
        WeatherField f = field;
        if (f == null) return;
        WeatherField.Sample s = TMP.get();
        f.sample(x, z, GeoWeather.seconds(gameTicks), s);
        out.weather = (float) s.weather;
        out.precipitation = (float) s.precipitation;
        out.storm = (float) s.storm;
        out.cloudiness = (float) s.cloudiness;
        out.frontal = (float) s.frontal;
        out.temperatureC = (float) s.temperatureC;
        out.humidity = (float) s.humidity;
        out.windX = (float) s.windX;
        out.windZ = (float) s.windZ;
        out.windHighX = (float) s.windHighX;
        out.windHighZ = (float) s.windHighZ;
        out.groundY = (float) s.groundY;
        out.waterFraction = (float) s.waterFraction;
        out.vegetation = (float) s.vegetation;
        out.instability = (float) s.instability;
        out.inversion = (float) s.inversion;
    }

    /** Real surface and water heights from Geoforge's column sampler (the same one the chunk generator and LODs use). */
    @Override
    public boolean fillTerrain(int x0, int z0, int step, int n, float[] surfaceY, float[] waterY) {
        WeatherField f = field;
        if (f == null || n > ColumnSampler.MAX) return false;
        ColumnSampler[] cs = COLUMNS.get();
        WeatherField[] forField = COLUMNS_FOR.get();
        if (cs[0] == null || forField[0] != f) {
            cs[0] = new ColumnSampler(f.model(), ColumnSampler.WORLD_MIN, ColumnSampler.WORLD_MAX);
            forField[0] = f;
        }
        ColumnSampler c = cs[0];
        c.prepare(x0, z0, n, step);
        for (int k = 0; k < n * n; k++) {
            surfaceY[k] = c.surfaceY[k];
            waterY[k] = c.waterY[k] == ColumnSampler.NO_WATER ? Float.NaN : c.waterY[k];
        }
        return true;
    }
}
