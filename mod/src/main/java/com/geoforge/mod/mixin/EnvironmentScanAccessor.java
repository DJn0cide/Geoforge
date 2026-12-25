package com.geoforge.mod.mixin;

import net.minecraft.core.Direction;
import net.minecraft.world.level.levelgen.blockpredicates.BlockPredicate;
import net.minecraft.world.level.levelgen.placement.EnvironmentScanPlacement;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(EnvironmentScanPlacement.class)
public interface EnvironmentScanAccessor {
    @Accessor("directionOfSearch")
    Direction geoforge$direction();
    @Accessor("targetCondition")
    BlockPredicate geoforge$target();
    @Accessor("allowedSearchCondition")
    BlockPredicate geoforge$allowed();
    @Accessor("maxSteps")
    int geoforge$steps();
}
