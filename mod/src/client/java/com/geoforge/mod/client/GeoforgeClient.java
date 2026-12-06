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
                net.fabricmc.fabric.api.client.command.v2.ClientCommandManager.literal("geoforgemap").executes(c -> {
                    Minecraft mc = Minecraft.getInstance();
                    if (worldSettings == null) { c.getSource().sendError(Component.literal("Not a Geoforge world.")); return 0; }
                    mc.execute(() -> mc.setScreen(new GeoMapScreen(worldSettings)));
                    return 1;
                })));
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            while (mapKey.consumeClick()) {
                if (mc.player == null || mc.screen != null) continue;
                if (worldSettings == null) mc.player.displayClientMessage(Component.literal("Geoforge map: not a Geoforge world (or the server lacks Geoforge)."), true);
                else mc.setScreen(new GeoMapScreen(worldSettings));
            }
        });
    }
}
