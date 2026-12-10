package com.geoforge.mod.mixin;

import com.geoforge.mod.world.PlacementLoop;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.feature.ConfiguredFeature;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import net.minecraft.world.level.levelgen.placement.PlacementContext;
import net.minecraft.world.level.levelgen.placement.PlacementModifier;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

/** Feature placement as plain loops instead of a chain of streams (see {@link PlacementLoop}). */
@Mixin(PlacedFeature.class)
public abstract class PlacedFeatureLoopMixin {
    @Shadow @Final private Holder<ConfiguredFeature<?, ?>> feature;
    @Shadow @Final private List<PlacementModifier> placement;

    @Inject(method = "placeWithContext", at = @At("HEAD"), cancellable = true)
    private void geoforge$loop(PlacementContext ctx, RandomSource random, BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
        if (PlacementLoop.ON) cir.setReturnValue(PlacementLoop.run(feature.value(), placement, 0, ctx, random, pos));
    }
}
