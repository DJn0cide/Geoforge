package com.geoforge.mod.mixin;

import com.geoforge.core.model.ColumnSampler;
import com.geoforge.mod.Geoforge;
import com.geoforge.mod.world.GeoChunkGenerator;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.storage.ServerLevelData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** World spawn = game (0,0) (the user-chosen map point), nudged to the nearest dry land. */
@Mixin(MinecraftServer.class)
public abstract class MinecraftServerMixin {
    @Inject(method = "setInitialSpawn", at = @At("HEAD"), cancellable = true)
    private static void geoforge$spawn(ServerLevel level, ServerLevelData data, boolean bonusChest, boolean debug, CallbackInfo ci) {
        if (debug || !(level.getChunkSource().getGenerator() instanceof GeoChunkGenerator gen)) return;
        ColumnSampler cs = new ColumnSampler(gen.model(), GeoChunkGenerator.MIN_Y, GeoChunkGenerator.MIN_Y + GeoChunkGenerator.HEIGHT);
        cs.noErosion = true;
        int bx = 0, bz = 0;
        search:
        for (int r = 0; r <= 256; r += 8) {
            for (int dz = -r; dz <= r; dz += 8) {
                for (int dx = -r; dx <= r; dx += 8) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != r) continue;
                    cs.prepare(dx, dz, 1, 1);
                    if (cs.waterY[0] == ColumnSampler.NO_WATER) { bx = dx; bz = dz; break search; }
                }
            }
        }
        cs.prepare(bx, bz, 1, 1);
        BlockPos p = new BlockPos(bx, cs.surfaceY[0] + 1, bz);
        data.setSpawn(p, 0.0F);
        Geoforge.LOG.info("Geoforge spawn set to {}", p);
        ci.cancel();
    }
}
