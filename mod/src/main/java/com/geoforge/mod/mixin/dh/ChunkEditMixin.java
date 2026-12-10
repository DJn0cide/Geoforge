package com.geoforge.mod.mixin.dh;

import com.geoforge.mod.compat.dh.LodRebuild;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Remembers chunks whose surface changes after generation (see {@link LodRebuild}). */
@Mixin(LevelChunk.class)
public abstract class ChunkEditMixin {
    @Inject(method = "setBlockState", at = @At("RETURN"))
    private void geoforge$edited(BlockPos pos, BlockState state, boolean moved, CallbackInfoReturnable<BlockState> cir) {
        if (LodRebuild.active == null) return;
        BlockState old = cir.getReturnValue();
        if (old != null) LodRebuild.changed((LevelChunk) (Object) this, pos.getX(), pos.getY(), pos.getZ(), old, state);
    }
}
