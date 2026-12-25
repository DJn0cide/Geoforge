package com.geoforge.mod.world;

import com.geoforge.core.model.RainCells;
import com.geoforge.core.model.Weather;
import com.geoforge.core.model.WorldModel;
import com.geoforge.mod.api.GeoCalendar;
import com.geoforge.mod.api.GeoWeather;
import com.geoforge.mod.net.GeoNetwork;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.ServerLevelData;

import java.util.function.Function;

/**
 * Rain where the air is wet enough (world setting "local weather"): what the game's own questions are answered with, on both sides. The game's one weather for the whole world is then only
 * what a command holds (/weather), and while it does, the game answers by itself.
 */
public final class LocalRain {
    /** From which share of rain it rains for the game, and from which share of a storm it thunders. */
    public static final float RAINS = 0.1f, STORMS = 0.35f;

    /** The client's planet of a level if its weather is local there, else null; set by the client. */
    public static volatile Function<Level, WorldModel> client = level -> null;

    private static volatile RainCells cells;
    private static volatile Weather of;
    private static boolean held;

    private LocalRain() {}

    /** The planet of a level whose rain is asked place by place just now; null: the game's own weather. */
    public static WorldModel model(Level level) {
        if (level.dimension() != Level.OVERWORLD) return null;
        if (level.isClientSide) return client.apply(level);
        if (!(level instanceof ServerLevel server) || !(server.getChunkSource().getGenerator() instanceof GeoChunkGenerator gen) || !gen.effectiveSettings().localWeather()) return null;
        return held(server) ? null : gen.model();
    }

    /** A command holds the weather: rain, thunder or clear for everyone, or it is just fading out. */
    public static boolean held(ServerLevel level) {
        ServerLevelData data = (ServerLevelData) level.getLevelData();
        return data.isRaining() || data.getClearWeatherTime() > 0 || level.getRainLevel(1) > 0;
    }

    private static RainCells cells(Weather weather) {
        RainCells c = cells;
        if (c == null || of != weather) { of = weather; cells = c = new RainCells(weather); }
        return c;
    }

    /** How hard it rains or snows at a place, 0 to 1, or with storm the thunderstorm over it. The level must have a model. */
    public static float at(Level level, WorldModel m, BlockPos pos, boolean storm) {
        Weather w = GeoWeather.of(m);
        double t = w.seconds(GeoCalendar.climateTime(level));
        RainCells c = cells(w);
        return storm ? c.storm(pos.getX(), pos.getZ(), t) : c.rain(pos.getX(), pos.getZ(), t);
    }

    /** The game's "is it raining" for a place; everywhere: what it would say for the whole world. */
    public static boolean raining(Level level, BlockPos pos, boolean everywhere) {
        WorldModel m = model(level);
        return m == null ? everywhere : at(level, m, pos, false) > RAINS;
    }

    public static boolean thundering(Level level, BlockPos pos, boolean everywhere) {
        WorldModel m = model(level);
        return m == null ? everywhere : at(level, m, pos, true) > STORMS && at(level, m, pos, false) > RAINS;
    }

    /** Tells the clients when a command takes the weather or gives it back. Server thread, once a tick. */
    public static void tick(ServerLevel level) {
        if (level.dimension() != Level.OVERWORLD) return;
        boolean now = held(level);
        if (now == held) return;
        held = now;
        for (ServerPlayer p : level.players()) GeoNetwork.sendWeather(p, level);
    }

    public static boolean isHeld() { return held; }

    public static void reset() { held = false; cells = null; of = null; }

    public static void onStop(MinecraftServer server) { reset(); }
}
