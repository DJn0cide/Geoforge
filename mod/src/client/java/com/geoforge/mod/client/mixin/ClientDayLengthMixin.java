package com.geoforge.mod.client.mixin;

import com.geoforge.core.GeoSettings;
import com.geoforge.mod.client.GeoforgeClient;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import net.minecraft.client.multiplayer.ClientLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** The client's own clock between two time packets, or the sun would jump back every second. */
@Mixin(ClientLevel.class)
public abstract class ClientDayLengthMixin {
    @WrapWithCondition(method = "tickTime", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/multiplayer/ClientLevel;setDayTime(J)V"))
    private boolean geoforge$dayLength(ClientLevel level, long time) {
        GeoSettings s = GeoforgeClient.worldSettings;
        return s == null || GeoSettings.dayTicks(level.getGameTime(), s.dayMinutes());
    }
}
