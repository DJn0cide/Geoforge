package com.geoforge.mod.mixin;

import net.minecraft.world.level.levelgen.placement.NoiseBasedCountPlacement;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(NoiseBasedCountPlacement.class)
public interface NoiseBasedCountAccessor {
    @Accessor("noiseToCountRatio") int geoforge$ratio();
    @Accessor("noiseFactor") double geoforge$factor();
    @Accessor("noiseOffset") double geoforge$offset();
}
