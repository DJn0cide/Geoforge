package com.geoforge.mod.mixin.sea;

import com.geoforge.mod.sea.Afloat;
import com.geoforge.mod.sea.SeaRide;
import net.minecraft.world.entity.vehicle.Boat;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Boats float on the wave: never under it, they slide down its slope and it turns them. */
@Mixin(Boat.class)
public class SeaBoatMixin {
    @Shadow private double waterLevel;
    @Shadow private float deltaRotation;
    @Shadow private Boat.Status status;

    @Inject(method = "getStatus", at = @At("HEAD"), cancellable = true)
    private void geoforge$onTheWave(CallbackInfoReturnable<Boat.Status> cir) {
        Boat b = (Boat) (Object) this;
        Afloat a = Afloat.of(b);
        if (a == null || a.surface - b.getY() > 4 || b.getY() < a.bottom) return;       // sunk by something else
        if (a.water(b.getY())) waterLevel = a.surface;
        cir.setReturnValue(a.water(b.getY()) ? Boat.Status.IN_WATER : Boat.Status.IN_AIR);
    }

    @Inject(method = "getWaterLevelAbove", at = @At("HEAD"), cancellable = true)
    private void geoforge$levelOfTheWave(CallbackInfoReturnable<Float> cir) {
        Boat b = (Boat) (Object) this;
        Afloat a = Afloat.of(b);
        if (a != null && a.surface - b.getY() <= 4 && b.getY() >= a.bottom) cir.setReturnValue((float) a.surface);
    }

    @Inject(method = "floatBoat", at = @At("RETURN"))
    private void geoforge$slides(CallbackInfo ci) {
        if (status != Boat.Status.IN_WATER) return;
        Boat b = (Boat) (Object) this;
        Afloat a = Afloat.of(b);
        if (a != null) deltaRotation += SeaRide.slide(b, a);
    }
}
