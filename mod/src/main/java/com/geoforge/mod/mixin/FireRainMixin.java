package com.geoforge.mod.mixin;

import com.geoforge.mod.world.LocalRain;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.FireBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Fire looks for rain around it only when it rains somewhere: with local rain it always looks, and finds it or not. */
@Mixin(FireBlock.class)
public class FireRainMixin {
    @ModifyExpressionValue(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerLevel;isRaining()Z"))
    private boolean geoforge$look(boolean everywhere, BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
        return everywhere || LocalRain.model(level) != null;
    }
}
