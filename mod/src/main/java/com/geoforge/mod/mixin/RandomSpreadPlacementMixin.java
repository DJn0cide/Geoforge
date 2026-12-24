package com.geoforge.mod.mixin;

import com.geoforge.mod.structure.SpreadRandom;
import com.geoforge.mod.world.GeoState;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadType;
import net.minecraft.world.level.levelgen.structure.placement.StructurePlacement;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Global structure spacing multiplier for random_spread placements. */
@Mixin(RandomSpreadStructurePlacement.class)
public abstract class RandomSpreadPlacementMixin {
    @Shadow @Final private int spacing;
    @Shadow @Final private int separation;
    @Shadow @Final private RandomSpreadType spreadType;

    @Inject(method = "getPotentialStructureChunk", at = @At("HEAD"), cancellable = true)
    private void geoforge$spacing(long seed, int cx, int cz, CallbackInfoReturnable<ChunkPos> cir) {
        double m = GeoState.structureSpacing * com.geoforge.mod.structure.StructureRarity.mul((RandomSpreadStructurePlacement) (Object) this);
        if (m == 1.0) return;
        cir.setReturnValue(SpreadRandom.chunk(seed, cx, cz, spacing, separation, m, ((StructurePlacementAccessor) this).geoforge$salt(), spreadType));
    }
}
