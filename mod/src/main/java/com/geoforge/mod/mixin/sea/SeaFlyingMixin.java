package com.geoforge.mod.mixin.sea;

import com.geoforge.mod.sea.SeaRide;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** On a crest there are no blocks around, but nobody flies there: the server does not throw them out. */
@Mixin(ServerGamePacketListenerImpl.class)
public class SeaFlyingMixin {
    @ModifyReturnValue(method = "noBlocksAround", at = @At("RETURN"))
    private boolean geoforge$onAWave(boolean none, Entity e) { return none && !SeaRide.carried(e); }
}
