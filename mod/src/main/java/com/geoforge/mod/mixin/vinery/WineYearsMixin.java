package com.geoforge.mod.mixin.vinery;

import com.geoforge.mod.api.GeoCalendar;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Vinery counts 20-minute days of game time; in worlds with seasons its wine goes by their date. */
@Pseudo
@Mixin(targets = "net.satisfy.vinery.core.wine.WineYears", remap = false)
public class WineYearsMixin {
    @Inject(method = "getDays", at = @At("HEAD"), cancellable = true)
    private static void geoforge$days(Level level, CallbackInfoReturnable<Integer> cir) {
        if (level != null && GeoCalendar.worldHasSeasons(level)) cir.setReturnValue((int) GeoCalendar.day(level));
    }

    @Inject(method = "getYear", at = @At("HEAD"), cancellable = true)
    private static void geoforge$year(Level level, int daysPerYear, CallbackInfoReturnable<Integer> cir) {
        if (level != null && GeoCalendar.worldHasSeasons(level)) cir.setReturnValue(GeoCalendar.year(level));
    }
}
