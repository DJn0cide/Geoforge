package com.geoforge.mod.mixin;

import com.geoforge.mod.world.Datum;
import com.geoforge.mod.world.GeoChunkGenerator;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.WorldGenerationContext;
import net.minecraft.world.level.levelgen.heightproviders.HeightProvider;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.structures.JigsawStructure;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.injection.At;

import java.util.Optional;

/**
 * Jigsaw start heights in Geoforge worlds. Projected starts keep their vanilla offset above the ground.
 * Jigsaw structures that place their start at a fixed height instead of on the ground (common in structure mods:
 * towers at y=130 "on mountains", sky structures at y=200) assume vanilla terrain heights. Through the datum they would
 * end up relative to the regional base level, i.e. buried in or floating over Geoforge's much taller relief. Re-anchor
 * them to the local surface: surface structures (vanilla y 64..189) sit on the ground, sky structures (y >= 190) float
 * as high above the ground as they would over vanilla land (~y 120), underground ones (y <= 63) stay relative to the
 * datum but always under the surface.
 */
@Mixin(JigsawStructure.class)
public abstract class JigsawStartHeightMixin {
    @Shadow @Final private Optional<Heightmap.Types> projectStartToHeightmap;

    @WrapOperation(method = "findGenerationPoint", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/levelgen/heightproviders/HeightProvider;sample(Lnet/minecraft/util/RandomSource;Lnet/minecraft/world/level/levelgen/WorldGenerationContext;)I"))
    private int geoforge$anchor(HeightProvider hp, RandomSource rnd, WorldGenerationContext wgc, Operation<Integer> op,
                                @Local(argsOnly = true) Structure.GenerationContext ctx) {
        int v = op.call(hp, rnd, wgc);
        if (!(ctx.chunkGenerator() instanceof GeoChunkGenerator g)) return v;
        // projected starts: the height is an offset added to the heightmap (usually 0), not a level - undo the datum
        // shift, or the structure floats datum-63 blocks above the ground (villages on high plateaus, ...)
        if (projectStartToHeightmap.isPresent()) return v - Datum.offset();
        int vanilla = v - Datum.offset();
        int x = ctx.chunkPos().getMinBlockX(), z = ctx.chunkPos().getMinBlockZ();
        int surf = g.getBaseHeight(x, z, Heightmap.Types.WORLD_SURFACE_WG, ctx.heightAccessor(), ctx.randomState()) - 1;
        int floor = g.getBaseHeight(x, z, Heightmap.Types.OCEAN_FLOOR_WG, ctx.heightAccessor(), ctx.randomState()) - 1;
        // under the sea, starts at vanilla y 10..63 sit on (or just into) the sea floor - a vanilla deep-ocean floor is
        // at ~y 40 (data-pack monuments, sunken temples): keep that relation to the real floor
        if (surf > floor + 2 && vanilla <= 63 && vanilla >= 10) return floor + Math.max(-8, vanilla - 40);
        if (vanilla >= 190) return surf + (vanilla - 120);
        if (vanilla > 63) return surf - 1;
        return Math.min(v, surf - 12 - (63 - vanilla) / 4);
    }
}
