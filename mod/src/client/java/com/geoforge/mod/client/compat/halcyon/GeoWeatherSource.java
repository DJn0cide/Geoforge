package com.geoforge.mod.client.compat.halcyon;

import com.geoforge.core.model.Weather;
import com.geoforge.core.model.WorldModel;
import com.geoforge.mod.Geoforge;
import com.geoforge.mod.api.GeoWeather;
import com.geoforge.mod.client.GeoClientModel;
import net.minecraft.client.Minecraft;
import net.vulkanmod.halcyon.api.WeatherSource;

import java.lang.reflect.Field;

/** The state of the air of a Geoforge overworld, for Halcyon (entrypoint "halcyon:weather"; only loaded when Halcyon asks). */
public final class GeoWeatherSource implements WeatherSource {
    /** Both lists of values say the same: Halcyon and Geoforge are built and updated apart. */
    private static final boolean SAME = same();

    private volatile Weather weather;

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
        return true;
    }

    @Override
    public double seconds() { return GeoWeather.seconds(weather, Minecraft.getInstance().level); }

    @Override
    public void fill(double seconds, double x0, double z0, double step, int across, float[] out) {
        Weather w = weather;
        for (int z = 0, at = 0; z < across; z++) for (int x = 0; x < across; x++, at += VALUES) w.at(x0 + x * step, z0 + z * step, seconds, out, at);
    }
}
