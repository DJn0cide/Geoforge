package com.geoforge.mod.mixin;

import com.geoforge.mod.world.LocalRain;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** "Is it raining here" is asked of the air over that place (farmland, fire, wet creatures, rods: all ask this). */
@Mixin(Level.class)
public class LocalRainMixin {
    @ModifyExpressionValue(method = "isRainingAt", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;isRaining()Z"))
    private boolean geoforge$here(boolean everywhere, BlockPos pos) {
        return LocalRain.raining((Level) (Object) this, pos, everywhere);
    }
}
