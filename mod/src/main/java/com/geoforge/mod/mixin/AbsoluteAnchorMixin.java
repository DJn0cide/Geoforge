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

/** absolute(y) -> y + (datum - 63) while a Geoforge datum is active on this thread. */
@Mixin(VerticalAnchor.Absolute.class)
public abstract class AbsoluteAnchorMixin {
    @Shadow @Final private int y;

    @Inject(method = "resolveY", at = @At("HEAD"), cancellable = true)
    private void geoforge$datum(WorldGenerationContext ctx, CallbackInfoReturnable<Integer> cir) {
        int d = Datum.get();
        if (d != Datum.NONE) cir.setReturnValue(this.y + d - 63);
    }
}
