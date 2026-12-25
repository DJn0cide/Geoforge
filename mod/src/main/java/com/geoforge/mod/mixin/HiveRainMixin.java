package com.geoforge.mod.mixin;

import com.geoforge.mod.world.LocalRain;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BeehiveBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Bees stay in while it rains on their hive. */
@Mixin(BeehiveBlockEntity.class)
public class HiveRainMixin {
    @ModifyExpressionValue(method = "releaseOccupant", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;isRaining()Z"))
    private static boolean geoforge$stay(boolean everywhere, Level level, BlockPos pos) {
        return LocalRain.raining(level, pos, everywhere);
    }
}
