package com.geoforge.mod.mixin;

import com.geoforge.mod.world.GeoChunkGenerator;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.levelgen.WorldDimensions;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** A Geoforge overworld is a supported configuration: don't flag it as "experimental" on create/load. */
@Mixin(WorldDimensions.class)
public abstract class WorldDimensionsStabilityMixin {
    @Inject(method = "isStableOverworld", at = @At("RETURN"), cancellable = true)
    private static void geoforge$stable(LevelStem stem, CallbackInfoReturnable<Boolean> cir) {
        if (!cir.getReturnValue() && stem.generator() instanceof GeoChunkGenerator) cir.setReturnValue(true);
    }
}
