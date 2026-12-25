package com.geoforge.mod.mixin;

import com.geoforge.mod.world.LocalRain;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.world.entity.animal.Bee;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(Bee.class)
public class BeeRainMixin {
    @ModifyExpressionValue(method = "wantsToEnterHive", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;isRaining()Z"))
    private boolean geoforge$home(boolean everywhere) {
        Bee bee = (Bee) (Object) this;
        return LocalRain.raining(bee.level(), bee.blockPosition(), everywhere);
    }
}
