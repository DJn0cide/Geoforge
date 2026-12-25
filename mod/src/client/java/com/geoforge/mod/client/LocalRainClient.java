package com.geoforge.mod.client;

import com.geoforge.core.model.WorldModel;
import com.geoforge.mod.net.GeoNetwork;
import com.geoforge.mod.world.LocalRain;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.util.Mth;

/**
 * The game's rain level on the client follows the air over the camera, so its sounds, splashes and dimming do. While a command holds the weather the server's own messages rule, as without
 * local weather.
 */
public final class LocalRainClient {
    private static boolean held;
    private static float rain, thunder;
    private static boolean fresh = true;
    private static volatile float[] heldAir;

    private LocalRainClient() {}

    /** While a command holds the weather: the game's rain and thunder levels, 0 to 1, for the renderer's sky; else null. Any thread. */
    public static float[] held() { return heldAir; }

    static void init() {
        LocalRain.client = level -> !held && GeoforgeClient.worldSettings != null && GeoforgeClient.worldSettings.localWeather() ? GeoClientModel.current() : null;
        ClientPlayNetworking.registerGlobalReceiver(GeoNetwork.HeldWeather.TYPE, (p, ctx) -> {
            held = p.held();
            ClientLevel level = ctx.client().level;
            if (held && level != null) { level.setRainLevel(p.rain()); level.setThunderLevel(p.thunder()); }
            fresh = true;
        });
        ClientPlayConnectionEvents.DISCONNECT.register((h, mc) -> { held = false; fresh = true; heldAir = null; });
        ClientTickEvents.END_CLIENT_TICK.register(LocalRainClient::tick);
    }

    private static void tick(Minecraft mc) {
        ClientLevel level = mc.level;
        heldAir = held && level != null ? new float[] {level.getRainLevel(1), level.getThunderLevel(1)} : null;
        WorldModel m = level == null || mc.isPaused() ? null : LocalRain.model(level);
        if (m == null) { fresh = true; return; }
        var eye = mc.gameRenderer.getMainCamera().getBlockPosition();
        float toRain = Math.min(1, 2 * LocalRain.at(level, m, eye, false)), toThunder = Mth.clamp((LocalRain.at(level, m, eye, true) - 0.2f) / 0.4f, 0, 1) * Math.min(1, 4 * toRain);
        // over some seconds: the air is asked by the cell and by turns of ten seconds
        rain = fresh ? toRain : Mth.approach(rain + (toRain - rain) * 0.02f, toRain, 0.002f);
        thunder = fresh ? toThunder : Mth.approach(thunder + (toThunder - thunder) * 0.02f, toThunder, 0.002f);
        fresh = false;
        level.setRainLevel(rain);
        level.setThunderLevel(thunder);
    }
}
