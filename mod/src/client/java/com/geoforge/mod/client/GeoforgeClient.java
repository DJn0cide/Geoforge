package com.geoforge.mod.client;

import com.geoforge.core.GeoSettings;
import com.geoforge.mod.client.screen.GeoMapScreen;
import com.geoforge.mod.net.GeoNetwork;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

public final class GeoforgeClient implements ClientModInitializer {
    /** Settings of the Geoforge world we're in (from the server), or null. */
    public static volatile GeoSettings worldSettings;

    private static KeyMapping mapKey;
    /** Open the map on the next client tick (after chat/other screens have closed). */
    private static volatile boolean openMapRequested;

    private static void openMap(Minecraft mc) {
        if (worldSettings == null) {
            if (mc.player != null) mc.player.displayClientMessage(Component.literal("Geoforge map: not a Geoforge world (or the server lacks Geoforge)."), false);
            return;
        }
        try {
            com.geoforge.mod.Geoforge.LOG.info("Geoforge: opening world map");
            mc.setScreen(new GeoMapScreen(worldSettings));
        } catch (Throwable t) {
            com.geoforge.mod.Geoforge.LOG.error("Geoforge: world map failed to open", t);
            if (mc.player != null) mc.player.displayClientMessage(Component.literal("Geoforge map failed to open: " + t), false);
        }
    }

    @Override
    public void onInitializeClient() {
        mapKey = KeyBindingHelper.registerKeyBinding(new KeyMapping("key.geoforge.map", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_0, "key.categories.geoforge"));
        ClientPlayNetworking.registerGlobalReceiver(GeoNetwork.WorldInfo.TYPE, (p, ctx) -> {
            worldSettings = p.settings();
            com.geoforge.mod.Geoforge.LOG.info("Geoforge: world info received (seed {}), map available on key '{}' or /geoforgemap",
                    p.settings().seed(), mapKey.getTranslatedKeyMessage().getString());
            com.geoforge.mod.world.ModelCache.request(p.settings()); // start (or reuse) the model in the background
        });
        ClientPlayConnectionEvents.DISCONNECT.register((h, mc) -> worldSettings = null);
        // layout-independent way to open the map (and a fallback if the key is rebound or conflicts)
        net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback.EVENT.register((d, ctx) -> d.register(
                net.fabricmc.fabric.api.client.command.v2.ClientCommandManager.literal("geoforgemap").executes(c -> { openMapRequested = true; return 1; })));
        net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback.EVENT.register((d, ctx) -> d.register(
                net.fabricmc.fabric.api.client.command.v2.ClientCommandManager.literal("gmap").executes(c -> { openMapRequested = true; return 1; })));
        // local weather where you stand (what renderers such as Halcyon receive)
        net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback.EVENT.register((d, ctx) -> d.register(
                net.fabricmc.fabric.api.client.command.v2.ClientCommandManager.literal("gweather").executes(c -> {
                    var f = com.geoforge.mod.client.weather.GeoWeather.field();
                    var mc = Minecraft.getInstance();
                    if (f == null || mc.player == null || mc.level == null) {
                        c.getSource().sendFeedback(Component.literal("Geoforge weather: not available here (not a Geoforge overworld, or the planet is still loading)"));
                        return 0;
                    }
                    var s = new com.geoforge.core.model.WeatherField.Sample();
                    f.sample(mc.player.getX(), mc.player.getZ(), com.geoforge.mod.client.weather.GeoWeather.seconds(mc.level.getGameTime()), s);
                    c.getSource().sendFeedback(Component.literal(String.format(
                            "Geoforge weather: %s (w %.2f), sky cover %.0f%%, front %.0f%%, rain %.0f%%, storm %.0f%% | %.1f C, humidity %.0f%%"
                                    + " | wind %.1f / %.1f, aloft %.1f / %.1f blocks/s | ground y %.0f, water %.0f%%, vegetation %.0f%%",
                            com.geoforge.core.model.WeatherField.BAND_NAMES[com.geoforge.core.model.WeatherField.band(s.weather)], s.weather,
                            100 * s.cloudiness, 100 * s.frontal, 100 * s.precipitation, 100 * s.storm, s.temperatureC, 100 * s.humidity,
                            s.windX, s.windZ, s.windHighX, s.windHighZ, s.groundY, 100 * s.waterFraction, 100 * s.vegetation)));
                    return 1;
                })));
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            while (mapKey.consumeClick()) {
                com.geoforge.mod.Geoforge.LOG.info("Geoforge: map key pressed (screen={})", mc.screen);
                if (mc.player != null && mc.screen == null) openMapRequested = true;
            }
            if (openMapRequested && mc.player != null && mc.screen == null) {
                openMapRequested = false;
                openMap(mc);
            }
        });
    }
}
