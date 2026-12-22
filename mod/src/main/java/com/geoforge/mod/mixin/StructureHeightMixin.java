package com.geoforge.mod.mixin;

import com.geoforge.mod.structure.StructureGround;
import com.geoforge.mod.structure.StructureHeights;
import com.geoforge.mod.world.GeoState;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.core.Holder;
import net.minecraft.core.RegistryAccess;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.TerrainAdjustment;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.function.Predicate;

/** Start heights (StructureHeights), and room around surface structures for the ground that is fitted to them (StructureGround). */
@Mixin(Structure.class)
public abstract class StructureHeightMixin {
    @WrapMethod(method = "generate")
    private StructureStart geoforge$heights(RegistryAccess ra, ChunkGenerator gen, BiomeSource bs, RandomState rs, StructureTemplateManager tm, long seed,
                                            ChunkPos cp, int refs, LevelHeightAccessor h, Predicate<Holder<Biome>> biome, Operation<StructureStart> op) {
        Structure self = (Structure) (Object) this;
        return StructureHeights.generate(self, new Structure.GenerationContext(ra, gen, bs, rs, tm, seed, cp, h, biome),
                () -> op.call(ra, gen, bs, rs, tm, seed, cp, refs, h, biome));
    }

    @Inject(method = "adjustBoundingBox", at = @At("HEAD"), cancellable = true)
    private void geoforge$room(BoundingBox bb, CallbackInfoReturnable<BoundingBox> cir) {
        Structure self = (Structure) (Object) this;
        if (GeoState.server != null && self.terrainAdaptation() == TerrainAdjustment.NONE && self.step() == GenerationStep.Decoration.SURFACE_STRUCTURES)
            cir.setReturnValue(bb.inflatedBy(StructureGround.REACH));
    }
}
