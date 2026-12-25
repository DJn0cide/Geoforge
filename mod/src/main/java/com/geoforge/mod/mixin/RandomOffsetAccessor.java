package com.geoforge.mod.mixin;

import net.minecraft.util.valueproviders.IntProvider;
import net.minecraft.world.level.levelgen.placement.RandomOffsetPlacement;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(RandomOffsetPlacement.class)
public interface RandomOffsetAccessor {
    @Accessor("xzSpread")
    IntProvider geoforge$xz();
    @Accessor("ySpread")
    IntProvider geoforge$y();
}
