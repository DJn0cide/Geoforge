package com.geoforge.mod.mixin;

import com.geoforge.mod.world.GeoChunkGenerator;
import net.minecraft.world.level.levelgen.placement.CountOnEveryLayerPlacement;
import net.minecraft.world.level.levelgen.placement.PlacementContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * count_on_every_layer (a Nether placement some mods use for surface puddles and plants) searches every floor down to
 * bedrock, for every try. A Geoforge column goes hundreds of blocks deep with many caves: search the first 48 blocks only
 * (surface, overhangs and shallow caves; deeper floors belong to cave biomes and fail the biome check anyway).
 */
@Mixin(CountOnEveryLayerPlacement.class)
public abstract class EveryLayerScanMixin {
    @Redirect(method = "findOnGroundYPosition", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/levelgen/placement/PlacementContext;getMinBuildHeight()I"))
    private static int geoforge$boundedScan(PlacementContext ctx, PlacementContext ctx2, int x, int y, int z, int layer) {
        int min = ctx.getMinBuildHeight();
        return min == GeoChunkGenerator.MIN_Y ? Math.max(min, y - 48) : min;
    }
}
