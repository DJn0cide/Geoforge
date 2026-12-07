package com.geoforge.mod.mixin;

import com.geoforge.mod.structure.StructureGroups;
import com.geoforge.mod.world.GeoState;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Structure groups: members share the group's grid, and only the picked member places at a site. */
@Mixin(value = RandomSpreadStructurePlacement.class, priority = 900)
public abstract class RandomSpreadGroupMixin {
    @Inject(method = "getPotentialStructureChunk", at = @At("HEAD"), cancellable = true)
    private void geoforge$groupGrid(long seed, int cx, int cz, CallbackInfoReturnable<ChunkPos> cir) {
        if (StructureGroups.isMember((RandomSpreadStructurePlacement) (Object) this))
            cir.setReturnValue(StructureGroups.candidate((RandomSpreadStructurePlacement) (Object) this, seed, cx, cz,
                    GeoState.structureSpacing * com.geoforge.mod.structure.StructureRarity.mul((RandomSpreadStructurePlacement) (Object) this)));
    }

    @Inject(method = "isPlacementChunk", at = @At("HEAD"), cancellable = true)
    private void geoforge$groupPick(ChunkGeneratorStructureState state, int cx, int cz, CallbackInfoReturnable<Boolean> cir) {
        RandomSpreadStructurePlacement self = (RandomSpreadStructurePlacement) (Object) this;
        if (!StructureGroups.isMember(self)) return;
        long seed = state.getLevelSeed();
        ChunkPos c = StructureGroups.candidate(self, seed, cx, cz, GeoState.structureSpacing * com.geoforge.mod.structure.StructureRarity.mul(self));
        cir.setReturnValue(c.x == cx && c.z == cz && StructureGroups.pickedHere(self, seed, cx, cz));
    }
}
