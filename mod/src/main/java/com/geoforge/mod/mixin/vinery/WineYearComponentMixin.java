package com.geoforge.mod.mixin.vinery;

import com.geoforge.core.model.Calendar;
import com.geoforge.mod.api.GeoCalendar;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Every bottle carries the year it was made with (24 days, 6 years a level). With seasons it reads as 60 days and one year a level, and a year
 * gives what a whole level gave before. A bottle saved like that reads the same again: its years per level are then 1.
 */
@Pseudo
@Mixin(targets = "net.satisfy.vinery.core.component.WineYearComponent", remap = false)
public class WineYearComponentMixin {
    @Shadow(remap = false) @Final private int yearsPerEffectLevel;
    @Shadow(remap = false) @Final private int durationPerYear;

    @Inject(method = "daysPerYear", at = @At("HEAD"), cancellable = true)
    private void geoforge$daysPerYear(CallbackInfoReturnable<Integer> cir) { if (GeoCalendar.seasonsOn()) cir.setReturnValue(Calendar.YEAR_DAYS); }

    @Inject(method = "yearsPerEffectLevel", at = @At("HEAD"), cancellable = true)
    private void geoforge$yearsPerLevel(CallbackInfoReturnable<Integer> cir) { if (GeoCalendar.seasonsOn()) cir.setReturnValue(1); }

    @Inject(method = "durationPerYear", at = @At("HEAD"), cancellable = true)
    private void geoforge$durationPerYear(CallbackInfoReturnable<Integer> cir) {
        if (GeoCalendar.seasonsOn()) cir.setReturnValue(durationPerYear * Math.max(1, yearsPerEffectLevel));
    }
}
