package com.geoforge.mod.api;

import com.geoforge.core.model.Weather;
import com.geoforge.core.model.WorldModel;
import net.minecraft.world.level.Level;

/** The state of the air of a Geoforge world, on the server and on the client. Nothing is saved or sent. */
public final class GeoWeather {
    private GeoWeather() {}

    private record Known(WorldModel model, Weather weather) {}
    private static volatile Known last;

    /** The weather of a planet; kept for the last one asked. Any thread. */
    public static Weather of(WorldModel model) {
        Known k = last;
        if (k == null || k.model != model) last = k = new Known(model, new Weather(model));
        return k.weather;
    }

    /** The weather's clock in this level, seconds (see {@link Weather#seconds}). */
    public static double seconds(Weather weather, Level level) { return weather.seconds(GeoCalendar.climateTime(level)); }
}
