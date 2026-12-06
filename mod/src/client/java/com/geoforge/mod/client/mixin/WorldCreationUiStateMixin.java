package com.geoforge.mod.client.mixin;

import com.geoforge.mod.Geoforge;
import com.geoforge.mod.client.screen.GeoCustomizeScreen;
import net.minecraft.client.gui.screens.worldselection.PresetEditor;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.Holder;
import net.minecraft.world.level.levelgen.presets.WorldPreset;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Enables the vanilla "Customize" button for the Geoforge world preset. */
@Mixin(WorldCreationUiState.class)
public abstract class WorldCreationUiStateMixin {
    @Shadow public abstract WorldCreationUiState.WorldTypeEntry getWorldType();

    @Inject(method = "getPresetEditor", at = @At("HEAD"), cancellable = true)
    private void geoforge$editor(CallbackInfoReturnable<PresetEditor> cir) {
        Holder<WorldPreset> h = getWorldType().preset();
        if (h != null && h.unwrapKey().map(k -> k.location().equals(Geoforge.id("planet"))).orElse(false)) {
            cir.setReturnValue(GeoCustomizeScreen::new);
        }
    }
}
