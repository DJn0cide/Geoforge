package com.geoforge.mod.mixin;

import net.minecraft.world.level.levelgen.placement.NoiseThresholdCountPlacement;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(NoiseThresholdCountPlacement.class)
public interface NoiseThresholdCountAccessor {
    @Accessor("noiseLevel") double geoforge$level();
    @Accessor("belowNoise") int geoforge$below();
    @Accessor("aboveNoise") int geoforge$above();
}
