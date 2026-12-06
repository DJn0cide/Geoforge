package com.geoforge.mod.mixin;

import com.geoforge.mod.world.CarveGuard;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.levelgen.carver.CarvingContext;
import net.minecraft.world.level.levelgen.carver.WorldCarver;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Caves very rarely reach the surface: refuse carving near the surface unless the carver start may breach. */
@Mixin(WorldCarver.class)
public abstract class CarverSurfaceGuardMixin {
    @Inject(method = "carveBlock", at = @At("HEAD"), cancellable = true)
    private void geoforge$guard(CarvingContext ctx, @org.spongepowered.asm.mixin.injection.Coerce Object config,
                                net.minecraft.world.level.chunk.ChunkAccess chunk,
                                java.util.function.Function<BlockPos, ?> biome,
                                net.minecraft.world.level.chunk.CarvingMask mask, BlockPos.MutableBlockPos pos,
                                BlockPos.MutableBlockPos check, net.minecraft.world.level.levelgen.Aquifer aquifer,
                                org.apache.commons.lang3.mutable.MutableBoolean reachedSurface, CallbackInfoReturnable<Boolean> cir) {
        CarveGuard g = CarveGuard.get();
        if (g != null && g.blocked(pos.getX(), pos.getY(), pos.getZ())) cir.setReturnValue(false);
    }
}
