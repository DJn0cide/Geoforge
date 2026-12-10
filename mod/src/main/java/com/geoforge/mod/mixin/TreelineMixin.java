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
    @Inject(method = "place", at = @At("RETURN"))
    private void geoforge$result(FeaturePlaceContext<TreeConfiguration> ctx, CallbackInfoReturnable<Boolean> cir) {
        if (cir.getReturnValueZ() && ctx.level().getMinBuildHeight() == GeoChunkGenerator.MIN_Y && GeoState.activeModel != null)
            com.geoforge.mod.world.TreeCalibration.placed(ctx.level().getBiome(ctx.origin()), ctx.config());
        if (!com.geoforge.mod.world.TreeMask.DEBUG) return;
        String k = String.valueOf(net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(ctx.config().foliageProvider.getState(ctx.random(), ctx.origin()).getBlock()).getPath());
        long[] a = com.geoforge.mod.world.TreeMask.STATS.computeIfAbsent(k, kk -> new long[4]);
        synchronized (a) { a[0]++; if (!cir.getReturnValueZ()) a[2]++; }
        if (cir.getReturnValueZ() && k.equals("spruce_leaves")) com.geoforge.mod.world.TreeMask.PLACED.add(ctx.origin().immutable());
        // success by local slope (height range within 2 blocks) and by crowding (logs within 3 blocks)
        WorldGenLevel level = ctx.level();
        BlockPos p = ctx.origin();
        int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE, logs = 0;
        for (int dz = -2; dz <= 2; dz += 2) for (int dx = -2; dx <= 2; dx += 2) {
            int h = level.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, p.getX() + dx, p.getZ() + dz);
            lo = Math.min(lo, h); hi = Math.max(hi, h);
        }
        for (int dz = -3; dz <= 3; dz++) for (int dx = -3; dx <= 3; dx++)
            if ((dx != 0 || dz != 0) && level.getBlockState(p.offset(dx, 2, dz)).is(net.minecraft.tags.BlockTags.LOGS)) logs++;
        String b = "slope" + Math.min(6, hi - lo) + (logs > 0 ? " crowded" : "");
        long[] c = com.geoforge.mod.world.TreeMask.STATS.computeIfAbsent("~" + b, kk -> new long[4]);
        synchronized (c) { c[0]++; if (!cir.getReturnValueZ()) c[2]++; }
    }

    @Inject(method = "place", at = @At("HEAD"), cancellable = true)
    private void geoforge$treeline(FeaturePlaceContext<TreeConfiguration> ctx, CallbackInfoReturnable<Boolean> cir) {
        WorldGenLevel level = ctx.level();
        if (level.getMinBuildHeight() != GeoChunkGenerator.MIN_Y) return;
        WorldModel m = GeoState.activeModel;
        if (m == null) return;
        BlockPos p = ctx.origin();
        int top = level.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, p.getX(), p.getZ());
        if (p.getY() < top - 8) return;                       // cave trees (azaleas): not concerned
        com.geoforge.mod.world.TreeCalibration.tried(level.getBiome(p), ctx.config());
        // the cover factor of the column (climatic treeline, stand age, burns, windthrow, avalanche tracks), the same
        // one the LODs use; without it (saplings, older sessions) only the treeline
        double keep = com.geoforge.mod.world.TreeMask.at(p.getX(), p.getZ());
        if (Double.isNaN(keep)) {
            if (level instanceof net.minecraft.server.level.WorldGenRegion) {
                double mx = m.toMapX(p.getX()), mz = m.toMapZ(p.getZ());
                keep = m.l0.treeline(mx, mz, m.l0.temperature(mx, mz, p.getY() - 63));
            } else return;                                       // a player's sapling: let it grow
        }
        // steep rock: compare the ground 2 blocks around
        int hx = Math.abs(level.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, p.getX() + 2, p.getZ()) - level.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, p.getX() - 2, p.getZ()));
        int hz = Math.abs(level.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, p.getX(), p.getZ() + 2) - level.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, p.getX(), p.getZ() - 2));
        keep *= Noise.smoothstep(7, 4, Math.max(hx, hz));      // > ~1.5 blocks rise per block: a wall
        if (keep >= 1) return;
        double u = Hash.unit(Hash.hash(m.settings.seed() ^ 0x7EEL, p.getX(), p.getY(), p.getZ()));
        if (u >= keep) {
            com.geoforge.mod.world.TreeCalibration.rejected(level.getBiome(p), ctx.config());
            if (com.geoforge.mod.world.TreeMask.DEBUG) {
                String k = String.valueOf(net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(ctx.config().foliageProvider.getState(ctx.random(), p).getBlock()).getPath());
                long[] a = com.geoforge.mod.world.TreeMask.STATS.computeIfAbsent(k, kk -> new long[4]);
                synchronized (a) { a[1]++; if (Double.isNaN(com.geoforge.mod.world.TreeMask.at(p.getX(), p.getZ()))) a[3]++; }
            }
            cir.setReturnValue(false);
        }
    }
}
