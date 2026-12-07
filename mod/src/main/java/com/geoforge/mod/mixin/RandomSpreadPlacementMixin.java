package com.geoforge.mod.mixin;

import com.geoforge.mod.world.GeoState;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.LegacyRandomSource;
import net.minecraft.world.level.levelgen.WorldgenRandom;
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
        int sp = Math.max(2, (int) Math.round(this.spacing * m));
        int se = Math.max(0, Math.min(sp - 1, (int) Math.round(this.separation * m)));
        int k = Math.floorDiv(cx, sp), l = Math.floorDiv(cz, sp);
        WorldgenRandom r = new WorldgenRandom(new LegacyRandomSource(0L));
        r.setLargeFeatureWithSalt(seed, k, l, ((StructurePlacementAccessor) this).geoforge$salt());
        int n = sp - se;
        int o = this.spreadType.evaluate(r, n), p = this.spreadType.evaluate(r, n);
        cir.setReturnValue(new ChunkPos(k * sp + o, l * sp + p));
    }
}
