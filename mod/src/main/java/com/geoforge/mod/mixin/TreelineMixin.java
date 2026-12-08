package com.geoforge.mod.mixin;

import com.geoforge.core.math.Hash;
import com.geoforge.core.math.Noise;
import com.geoforge.core.model.WorldModel;
import com.geoforge.mod.world.GeoChunkGenerator;
import com.geoforge.mod.world.GeoState;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.TreeFeature;
import net.minecraft.world.level.levelgen.feature.configurations.TreeConfiguration;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Treeline and cliffs in Geoforge worlds: forests thin out over the last few degrees below the climatic treeline
 * (altitude temperature, so it is lower towards the poles and on the cold side of ranges) and stop above it; no
 * trees on rock walls. Biomes keep their vegetation below.
 */
@Mixin(TreeFeature.class)
public abstract class TreelineMixin {
    @Inject(method = "place", at = @At("HEAD"), cancellable = true)
    private void geoforge$treeline(FeaturePlaceContext<TreeConfiguration> ctx, CallbackInfoReturnable<Boolean> cir) {
        WorldGenLevel level = ctx.level();
        if (level.getMinBuildHeight() != GeoChunkGenerator.MIN_Y) return;
        WorldModel m = GeoState.activeModel;
        if (m == null) return;
        BlockPos p = ctx.origin();
        int top = level.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, p.getX(), p.getZ());
        if (p.getY() < top - 8) return;                       // cave trees (azaleas): not concerned
        double t = m.l0.temperature(m.toMapX(p.getX()), m.toMapZ(p.getZ()), p.getY() - 63);
        double keep = Noise.smoothstep(-1.5, 2.5, t);
        // steep rock: compare the ground 2 blocks around
        int hx = Math.abs(level.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, p.getX() + 2, p.getZ()) - level.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, p.getX() - 2, p.getZ()));
        int hz = Math.abs(level.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, p.getX(), p.getZ() + 2) - level.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, p.getX(), p.getZ() - 2));
        keep *= Noise.smoothstep(7, 4, Math.max(hx, hz));      // > ~1.5 blocks rise per block: a wall
        keep *= com.geoforge.mod.world.TreeMask.at(p.getX(), p.getZ());   // stand age, burns, windthrow, avalanche tracks
        if (keep >= 1) return;
        double u = Hash.unit(Hash.hash(m.settings.seed() ^ 0x7EEL, p.getX(), p.getY(), p.getZ()));
        if (u >= keep) cir.setReturnValue(false);
    }
}
