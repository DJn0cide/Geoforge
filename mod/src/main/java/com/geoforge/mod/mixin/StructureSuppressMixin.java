package com.geoforge.mod.mixin;

import com.geoforge.mod.structure.StructureVariants;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.levelgen.structure.placement.StructurePlacement;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Structure sets made only of pool variants (StructureVariants) place nothing by themselves. */
@Mixin(StructurePlacement.class)
public abstract class StructureSuppressMixin {
    @Inject(method = "isStructureChunk", at = @At("HEAD"), cancellable = true)
    private void geoforge$suppress(ChunkGeneratorStructureState state, int cx, int cz, CallbackInfoReturnable<Boolean> cir) {
        if (StructureVariants.suppressed((StructurePlacement) (Object) this)) cir.setReturnValue(false);
    }
}
