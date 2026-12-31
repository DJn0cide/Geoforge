package com.geoforge.mod.client.mixin.sea;

import com.geoforge.mod.sea.SeaRide;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Where something is on the server's wave becomes where it is on ours. */
@Mixin(ClientPacketListener.class)
public class SeaPacketsMixin {
    @WrapOperation(method = {"handleMoveEntity", "handleTeleportEntity"}, at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;lerpTo(DDDFFI)V"))
    private void geoforge$ontoTheWave(Entity e, double x, double y, double z, float yaw, float pitch, int steps, Operation<Void> lerpTo) {
        lerpTo.call(e, x, SeaRide.arrives(e, x, y, z), z, yaw, pitch, steps);
    }
}
