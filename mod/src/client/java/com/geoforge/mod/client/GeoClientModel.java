package com.geoforge.mod.client;

import com.geoforge.core.GeoSettings;
import com.geoforge.core.model.WorldModel;
import com.geoforge.mod.world.ModelCache;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.Level;

/**
 * The planet model of the Geoforge world the client is in (overworld only), for renderer bridges such as Halcyon's
 * far terrain. Null until the model is ready, outside Geoforge worlds and in other dimensions.
 */
public final class GeoClientModel {
    private GeoClientModel() {}

    public static WorldModel current() {
        Minecraft mc = Minecraft.getInstance();
        GeoSettings s = GeoforgeClient.worldSettings;
        if (s == null || mc.level == null || mc.level.dimension() != Level.OVERWORLD) return null;
        return ModelCache.request(s).getNow(null);
    }
}
