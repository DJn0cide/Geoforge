package com.geoforge.mod.mixin;

import com.geoforge.mod.world.GeoState;
import net.minecraft.world.level.levelgen.structure.placement.ConcentricRingsStructurePlacement;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Stronghold ring distance scales with the structure spacing multiplier (rings stay centred on spawn). */
@Mixin(ConcentricRingsStructurePlacement.class)
public abstract class ConcentricRingsPlacementMixin {
    @Shadow @Final private int distance;

    @Inject(method = "distance", at = @At("HEAD"), cancellable = true)
    private void geoforge$distance(CallbackInfoReturnable<Integer> cir) {
        double m = GeoState.structureSpacing;
        if (m != 1.0) cir.setReturnValue(Math.max(1, (int) Math.round(this.distance * m)));
    }
}
