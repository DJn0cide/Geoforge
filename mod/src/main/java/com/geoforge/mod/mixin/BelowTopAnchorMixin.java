package com.geoforge.mod.mixin;

import com.geoforge.mod.world.Datum;
import net.minecraft.world.level.levelgen.VerticalAnchor;
import net.minecraft.world.level.levelgen.WorldGenerationContext;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** below_top(k) -> (datum + 256) - k : the virtual vanilla top (319) sits 256 above the datum. */
@Mixin(VerticalAnchor.BelowTop.class)
public abstract class BelowTopAnchorMixin {
    @Shadow @Final private int offset;

    @Inject(method = "resolveY", at = @At("HEAD"), cancellable = true)
    private void geoforge$datum(WorldGenerationContext ctx, CallbackInfoReturnable<Integer> cir) {
        int d = Datum.get();
        if (d != Datum.NONE) cir.setReturnValue(d + 256 - this.offset);
    }
}
