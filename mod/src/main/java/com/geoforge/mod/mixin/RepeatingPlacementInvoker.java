package com.geoforge.mod.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.placement.RepeatingPlacement;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(RepeatingPlacement.class)
public interface RepeatingPlacementInvoker {
    @Invoker("count")
    int geoforge$count(RandomSource random, BlockPos pos);
}
