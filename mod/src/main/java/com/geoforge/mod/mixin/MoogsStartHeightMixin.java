package com.geoforge.mod.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.WorldGenerationContext;
import net.minecraft.world.level.levelgen.heightproviders.HeightProvider;
import net.minecraft.world.level.levelgen.structure.Structure;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Moog's Structure Lib (Moog's Voyager Structures and others) has its own jigsaw structure type: same start height
 * correction as vanilla jigsaws (JigsawStartHeightMixin), or its structures float datum-63 blocks over the ground.
 */
@Pseudo
@Mixin(targets = "com.finndog.moogs_structures.world.structures.GenericJigsawStructure", remap = false)
public abstract class MoogsStartHeightMixin {
    @WrapOperation(method = {"findGenerationPoint", "method_38676"}, require = 0, remap = true, at = @At(value = "INVOKE", remap = true,
            target = "Lnet/minecraft/world/level/levelgen/heightproviders/HeightProvider;sample(Lnet/minecraft/util/RandomSource;Lnet/minecraft/world/level/levelgen/WorldGenerationContext;)I"))
    private int geoforge$anchor(HeightProvider hp, RandomSource rnd, WorldGenerationContext wgc, Operation<Integer> op,
                                @Local(argsOnly = true) Structure.GenerationContext ctx) {
        boolean projected = false;
        try {
            projected = ((java.util.Optional<?>) this.getClass().getField("projectStartToHeightmap").get(this)).isPresent();
        } catch (ReflectiveOperationException ignored) {}
        return com.geoforge.mod.structure.JigsawHeights.anchor(op.call(hp, rnd, wgc), projected, ctx);
    }
}
