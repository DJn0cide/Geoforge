package com.geoforge.mod.mixin;

import com.geoforge.mod.structure.StructureBiomes;
import net.minecraft.core.HolderSet;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.structure.Structure;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Biome-specific structures also accept modded biomes of the same kind (StructureBiomes). */
@Mixin(Structure.class)
public abstract class StructureBiomesMixin {
    @Inject(method = "biomes", at = @At("HEAD"), cancellable = true)
    private void geoforge$widen(CallbackInfoReturnable<HolderSet<Biome>> cir) {
        HolderSet<Biome> w = StructureBiomes.widened((Structure) (Object) this);
        if (w != null) cir.setReturnValue(w);
    }
}
