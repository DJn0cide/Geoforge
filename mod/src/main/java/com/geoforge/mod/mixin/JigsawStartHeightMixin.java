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
        return com.geoforge.mod.structure.JigsawHeights.anchor(op.call(hp, rnd, wgc), projectStartToHeightmap.isPresent(), ctx);
    }
}
