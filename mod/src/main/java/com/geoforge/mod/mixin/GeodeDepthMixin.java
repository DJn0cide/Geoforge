package com.geoforge.mod.mixin;

import com.geoforge.mod.world.GeoChunkGenerator;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.GeodeFeature;
import net.minecraft.world.level.levelgen.feature.configurations.GeodeConfiguration;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * Geodes form in cavities deep in the rock. Their height range follows the regional datum, which in valleys, gorges and
 * under the sea can lie at or above the local ground: each geode is sunk below the lowest ground around it.
 */
@Mixin(GeodeFeature.class)
public abstract class GeodeDepthMixin {
    private static final int GEOFORGE$COVER = 26;     // centre to surface: ~10 blocks of geode, the rest rock

    @ModifyVariable(method = "place", at = @At("HEAD"), argsOnly = true)
    private FeaturePlaceContext<GeodeConfiguration> geoforge$sink(FeaturePlaceContext<GeodeConfiguration> ctx) {
        WorldGenLevel level = ctx.level();
        if (level.getMinBuildHeight() != GeoChunkGenerator.MIN_Y) return ctx;
        BlockPos o = ctx.origin();
        int low = Integer.MAX_VALUE;
        for (int dz = -12; dz <= 12; dz += 6) for (int dx = -12; dx <= 12; dx += 6)
            low = Math.min(low, level.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, o.getX() + dx, o.getZ() + dz));
        int max = low - GEOFORGE$COVER;
        if (o.getY() <= max || max < GeoChunkGenerator.MIN_Y + 30) return ctx;
        int y = max - ctx.random().nextInt(Math.min(60, max - GeoChunkGenerator.MIN_Y - 29));
        return new FeaturePlaceContext<>(ctx.topFeature(), level, ctx.chunkGenerator(), ctx.random(), o.atY(y), ctx.config());
    }
}
