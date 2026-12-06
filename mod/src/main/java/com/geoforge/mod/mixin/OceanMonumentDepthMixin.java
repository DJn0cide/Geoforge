package com.geoforge.mod.mixin;

import com.geoforge.mod.world.GeoChunkGenerator;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.structures.OceanMonumentStructure;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Optional;

/** Depth-zone rule: monuments only over shelf/slope floors (sea floor within ~70 blocks of sea level). */
@Mixin(OceanMonumentStructure.class)
public abstract class OceanMonumentDepthMixin {
    @Inject(method = "findGenerationPoint", at = @At("HEAD"), cancellable = true)
    private void geoforge$depth(Structure.GenerationContext ctx, CallbackInfoReturnable<Optional<Structure.GenerationStub>> cir) {
        if (!(ctx.chunkGenerator() instanceof GeoChunkGenerator)) return;
        int x = ctx.chunkPos().getMiddleBlockX(), z = ctx.chunkPos().getMiddleBlockZ();
        int floor = ctx.chunkGenerator().getBaseHeight(x, z, Heightmap.Types.OCEAN_FLOOR_WG, ctx.heightAccessor(), ctx.randomState());
        if (floor < GeoChunkGenerator.SEA - 70) cir.setReturnValue(Optional.empty());
    }
}
