package com.geoforge.mod.mixin;

import com.geoforge.mod.world.Datum;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePiecesBuilder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** Mineshafts and strongholds pick a level between the world's bottom and the sea: the virtual vanilla column, not 2000 blocks. */
@Mixin(StructurePiecesBuilder.class)
public abstract class BelowSeaLevelMixin {
    @ModifyVariable(method = "moveBelowSeaLevel", at = @At("HEAD"), ordinal = 0, argsOnly = true)
    private int geoforge$sea(int sea) { return Datum.get() == Datum.NONE ? sea : Datum.get(); }

    @ModifyVariable(method = "moveBelowSeaLevel", at = @At("HEAD"), ordinal = 1, argsOnly = true)
    private int geoforge$bottom(int minY) { return Datum.get() == Datum.NONE ? minY : Math.max(minY, Datum.get() - 127); }
}
