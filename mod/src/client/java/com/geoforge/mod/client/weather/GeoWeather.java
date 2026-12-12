package com.geoforge.mod.client.weather;

import com.geoforge.core.GeoSettings;
import com.geoforge.core.model.WeatherField;
import com.geoforge.core.model.WorldModel;
import com.geoforge.mod.client.GeoforgeClient;
import com.geoforge.mod.world.ModelCache;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.Level;

import java.util.concurrent.CompletableFuture;

/**
 * The local weather of the Geoforge world the client is in (overworld only), for renderers that want it. Null until
 * the planet model is ready, outside Geoforge worlds and in other dimensions. Has no dependency on any renderer.
 */
public final class GeoWeather {
    private GeoWeather() {}

    private static volatile WeatherField field;
    private static volatile WorldModel building;

    public static WeatherField field() {
        Minecraft mc = Minecraft.getInstance();
        GeoSettings s = GeoforgeClient.worldSettings;
        if (s == null || mc.level == null || mc.level.dimension() != Level.OVERWORLD) return null;
        WorldModel m = ModelCache.request(s).getNow(null);
        if (m == null) return null;
        WeatherField f = field;
        if (f != null && f.model() == m) return f;
        if (building != m) {                         // build the noise maps off the render thread (~0.1 s)
            building = m;
            CompletableFuture.runAsync(() -> field = new WeatherField(m));
        }
        return null;
    }

    /** Game time in seconds as the weather field counts it. */
    public static double seconds(double gameTicks) { return gameTicks / 20.0; }
}
