package com.geoforge.mod.mixin;

import com.geoforge.mod.world.GeoChunkGenerator;
import com.geoforge.mod.world.SnowModel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Snow layers (worldgen "freeze top layer" feature and runtime snowfall) follow the Geoforge snow model in a
 * Geoforge overworld instead of the biome's height-based snow line.
 */
@Mixin(Biome.class)
public abstract class BiomeSnowMixin {
    @Inject(method = "shouldSnow", at = @At("HEAD"), cancellable = true)
    private void geoforge$snow(LevelReader level, BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
        GeoChunkGenerator gen = GeoChunkGenerator.ACTIVE;
        if (gen == null || level.getMinBuildHeight() != GeoChunkGenerator.MIN_Y) return;
        int x = pos.getX(), z = pos.getZ(), y = pos.getY();
        double score;
        float[] cached = SnowModel.get(x >> 4, z >> 4);
        if (cached != null) score = cached[(z & 15) * 16 + (x & 15)];
        else {
            // runtime: terrain from the heightmap (ignores leaves)
            Heightmap.Types t = Heightmap.Types.MOTION_BLOCKING_NO_LEAVES;
            int h = level.getHeight(t, x, z), hn = level.getHeight(t, x, z - 2), hs = level.getHeight(t, x, z + 2),
                    hw = level.getHeight(t, x - 2, z), he = level.getHeight(t, x + 2, z);
            double dhdx = (he - hw) / 4.0, dhdz = (hs - hn) / 4.0;
            double curv = (hn + hs + hw + he - 4.0 * h) / 4.0;
            score = SnowModel.score(gen.model(), x, z, y, Math.max(Math.abs(dhdx), Math.abs(dhdz)), curv, dhdz, gen.model().settings.seed());
        }
        if (score < SnowModel.LAYER) { cir.setReturnValue(false); return; }
        boolean ok = y >= level.getMinBuildHeight() && y < level.getMaxBuildHeight()
                && level.getBrightness(LightLayer.BLOCK, pos) < 10
                && level.getBlockState(pos).isAir()
                && Blocks.SNOW.defaultBlockState().canSurvive(level, pos);
        cir.setReturnValue(ok);
    }
}
