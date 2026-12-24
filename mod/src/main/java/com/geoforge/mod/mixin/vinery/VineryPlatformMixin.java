package com.geoforge.mod.mixin.vinery;

import com.geoforge.core.model.Calendar;
import com.geoforge.mod.api.GeoCalendar;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Vinery's config as new bottles take it, so that they are equal to old ones ({@link WineYearComponentMixin}) and stack with them. */
@Pseudo
@Mixin(targets = "net.satisfy.vinery.platform.PlatformHelper", remap = false)
public class VineryPlatformMixin {
    /** Years per level in Vinery's own config; asked for before the duration whenever a bottle is made. */
    @Unique private static volatile int geoforge$configured = 6;

    @Inject(method = "getWineDaysPerYear", at = @At("RETURN"), cancellable = true)
    private static void geoforge$daysPerYear(CallbackInfoReturnable<Integer> cir) { if (GeoCalendar.seasonsOn()) cir.setReturnValue(Calendar.YEAR_DAYS); }

    @Inject(method = "getWineYearsPerEffectLevel", at = @At("RETURN"), cancellable = true)
    private static void geoforge$yearsPerLevel(CallbackInfoReturnable<Integer> cir) {
        if (!GeoCalendar.seasonsOn()) return;
        geoforge$configured = Math.max(1, cir.getReturnValueI());
        cir.setReturnValue(1);
    }

    @Inject(method = "getWineDurationPerYear", at = @At("RETURN"), cancellable = true)
    private static void geoforge$durationPerYear(CallbackInfoReturnable<Integer> cir) {
        if (GeoCalendar.seasonsOn()) cir.setReturnValue(cir.getReturnValueI() * geoforge$configured);
    }
}
