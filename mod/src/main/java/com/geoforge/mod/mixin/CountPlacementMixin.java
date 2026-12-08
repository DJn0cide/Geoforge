package com.geoforge.mod.mixin;

import com.geoforge.mod.world.FeatureBudget;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.placement.CountPlacement;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Scales count placements by the running feature's try budget (Geoforge worlds only; 1 = untouched). */
@Mixin(CountPlacement.class)
public abstract class CountPlacementMixin {
    @Inject(method = "count", at = @At("RETURN"), cancellable = true)
    private void geoforge$budget(RandomSource random, BlockPos pos, CallbackInfoReturnable<Integer> cir) {
        double f = FeatureBudget.current();
        if (f >= 1) return;
        int c = cir.getReturnValueI();
        cir.setReturnValue((int) Math.floor(c * f + random.nextFloat()));
    }
}
