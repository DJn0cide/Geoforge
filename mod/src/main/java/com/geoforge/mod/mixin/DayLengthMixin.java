package com.geoforge.mod.mixin;

import com.geoforge.core.GeoSettings;
import com.geoforge.mod.Geoforge;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** The world's day length: the time of day skips ticks. ClientDayLengthMixin skips the same ones. */
@Mixin(ServerLevel.class)
public abstract class DayLengthMixin {
    @WrapWithCondition(method = "tickTime", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerLevel;setDayTime(J)V"))
    private boolean geoforge$dayLength(ServerLevel level, long time) {
        return GeoSettings.dayTicks(level.getGameTime(), Geoforge.dayMinutes);
    }
}
