package com.geoforge.mod.client.compat.halcyon;

import com.geoforge.core.model.Weather;
import com.geoforge.core.model.WorldModel;
import com.geoforge.mod.Geoforge;
import com.geoforge.mod.api.GeoWeather;
import com.geoforge.mod.client.GeoClientModel;
import com.geoforge.mod.world.Geothermal;
import net.minecraft.client.Minecraft;
import net.vulkanmod.halcyon.api.WeatherSource;

import java.lang.reflect.Field;

/** The state of the air of a Geoforge overworld, for Halcyon (entrypoint "halcyon:weather"; only loaded when Halcyon asks). */
public final class GeoWeatherSource implements WeatherSource {
    /** Both lists of values say the same: Halcyon and Geoforge are built and updated apart. */
    private static final boolean SAME = same();

    private volatile Weather weather;
    private volatile WorldModel model;

    private static boolean same() {
        try {
            for (Field f : WeatherSource.class.getFields()) {
                int theirs = f.getInt(null), ours = Weather.class.getField(f.getName()).getInt(null);
                if (theirs != ours) throw new IllegalStateException(f.getName() + " is " + theirs + " for Halcyon and " + ours + " here");
            }
            return true;
        } catch (Throwable t) {
            Geoforge.LOG.error("This Halcyon and this Geoforge do not fit together: no weather for Halcyon", t);
            return false;
        }
    }

    @Override
    public boolean ready() {
        WorldModel m = SAME ? GeoClientModel.current() : null;      // null outside the overworld
        if (m == null) return false;
        weather = GeoWeather.of(m);
        model = m;
        return true;
    }

    @Override
    public double seconds() { return GeoWeather.seconds(weather, Minecraft.getInstance().level); }

    @Override
    public void fill(double seconds, double x0, double z0, double step, int across, float[] out) {
        weather.fill(seconds, x0, z0, step, across, out);
    }

    @Override
    public double lava(double x, double z) {
        int y = Geothermal.lavaY(model, (int) Math.floor(x), (int) Math.floor(z));
        return y == Integer.MIN_VALUE ? Double.NaN : y;
    }
}
