package com.geoforge.mod.mixin;

import com.geoforge.mod.world.GeoChunkGenerator;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.levelgen.feature.ReplaceBlobsFeature;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * replace_blobs features (used by mods on surface strata, e.g. Nature's Spirit terracotta/kaolin layers) scan down
 * the whole column for their target block. In a 2080-block Geoforge column that is ~1800 reads per attempt and
 * thousands of attempts per chunk; bound the search to 64 blocks in Geoforge worlds.
 */
@Mixin(ReplaceBlobsFeature.class)
public abstract class ReplaceBlobsScanMixin {
    @Inject(method = "findTarget", at = @At("HEAD"), cancellable = true)
    private static void geoforge$boundedScan(LevelAccessor level, BlockPos.MutableBlockPos pos, Block target, CallbackInfoReturnable<BlockPos> cir) {
        if (level.getMinBuildHeight() != GeoChunkGenerator.MIN_Y) return;
        int stop = Math.max(level.getMinBuildHeight() + 1, pos.getY() - 64);
        while (pos.getY() > stop) {
            if (level.getBlockState(pos).is(target)) { cir.setReturnValue(pos); return; }
            pos.move(Direction.DOWN);
        }
        cir.setReturnValue(null);
    }
}
