package com.geoforge.mod.mixin;

import com.geoforge.mod.world.GeoState;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.LegacyRandomSource;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadType;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Moog's Structure Lib's advanced_random_spread (all of Moog's Voyager Structures) computes its own grid, so the
 * Geoforge spacing multiplier (RandomSpreadPlacementMixin) has to be applied here too.
 */
@Pseudo
@Mixin(targets = "com.finndog.moogs_structures.world.structures.placements.AdvancedRandomSpread", remap = false)
public abstract class MoogsSpacingMixin {
    @Shadow(remap = false) @Final private int spacing;
    @Shadow(remap = false) @Final private int separation;
    @Shadow(remap = false) @Final private RandomSpreadType spreadType;

    @Inject(method = {"getPotentialStructureChunk", "method_40169"}, require = 0, at = @At("HEAD"), cancellable = true)
    private void geoforge$spacing(long seed, int cx, int cz, CallbackInfoReturnable<ChunkPos> cir) {
        double m = GeoState.structureSpacing * com.geoforge.mod.structure.StructureRarity.mul((RandomSpreadStructurePlacement) (Object) this);
        if (m == 1.0) return;
        int sp = Math.max(2, (int) Math.round(this.spacing * m));
        int se = Math.max(0, Math.min(sp - 1, (int) Math.round(this.separation * m)));
        int k = Math.floorDiv(cx, sp), l = Math.floorDiv(cz, sp);
        WorldgenRandom r = new WorldgenRandom(new LegacyRandomSource(0L));
        r.setLargeFeatureWithSalt(seed, k, l, ((StructurePlacementAccessor) this).geoforge$salt());
        int n = sp - se;
        cir.setReturnValue(new ChunkPos(k * sp + this.spreadType.evaluate(r, n), l * sp + this.spreadType.evaluate(r, n)));
    }
}
