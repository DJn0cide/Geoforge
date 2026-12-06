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

/** above_bottom(k) -> (datum - 127) + k : the virtual vanilla bottom (-64) sits 127 below the datum. */
@Mixin(VerticalAnchor.AboveBottom.class)
public abstract class AboveBottomAnchorMixin {
    @Shadow @Final private int offset;

    @Inject(method = "resolveY", at = @At("HEAD"), cancellable = true)
    private void geoforge$datum(WorldGenerationContext ctx, CallbackInfoReturnable<Integer> cir) {
        int d = Datum.get();
        if (d != Datum.NONE) cir.setReturnValue(Math.max(ctx.getMinGenY(), d - 127 + this.offset));
    }
}
