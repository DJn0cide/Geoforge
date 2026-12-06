package com.geoforge.mod.mixin;

import com.geoforge.mod.world.GeoState;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.biome.Biome;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** Snow/rain height adjustment is measured from the local datum instead of absolute y. */
@Mixin(Biome.class)
public abstract class BiomeTemperatureMixin {
    @ModifyVariable(method = "getHeightAdjustedTemperature", at = @At("HEAD"), argsOnly = true)
    private BlockPos geoforge$datumRelative(BlockPos pos) {
        int off = GeoState.datumOffset(pos.getX(), pos.getZ());
        return off == 0 ? pos : pos.below(off);
    }
}
