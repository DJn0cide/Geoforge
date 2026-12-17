package com.geoforge.mod.mixin;

import com.geoforge.mod.structure.StructureVariants;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.Holder;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Structure variant pools (StructureVariants): the host's site generates one randomly picked member. */
@Mixin(ChunkGenerator.class)
public abstract class StructureVariantsMixin {
    @WrapOperation(method = "*", require = 1, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/chunk/ChunkGenerator;tryGenerateStructure(Lnet/minecraft/world/level/levelgen/structure/StructureSet$StructureSelectionEntry;Lnet/minecraft/world/level/StructureManager;Lnet/minecraft/core/RegistryAccess;Lnet/minecraft/world/level/levelgen/RandomState;Lnet/minecraft/world/level/levelgen/structure/templatesystem/StructureTemplateManager;JLnet/minecraft/world/level/chunk/ChunkAccess;Lnet/minecraft/world/level/ChunkPos;Lnet/minecraft/core/SectionPos;)Z"))
    private boolean geoforge$variant(ChunkGenerator self, StructureSet.StructureSelectionEntry entry, StructureManager sm, RegistryAccess ra,
                                     RandomState rs, StructureTemplateManager stm, long seed, ChunkAccess chunk, ChunkPos cp, SectionPos sp,
                                     Operation<Boolean> op) {
        StructureVariants.Pool pool = StructureVariants.poolOf(entry.structure().value());
        if (pool == null) return op.call(self, entry, sm, ra, rs, stm, seed, chunk, cp, sp);
        for (Holder<Structure> m : StructureVariants.order(pool, seed, cp.x, cp.z)) {
            // unregistered holder: hooks that cancel "the vanilla X" by key don't recognise it
            Holder<Structure> h = Holder.direct(m.value());
            if (op.call(self, new StructureSet.StructureSelectionEntry(h, entry.weight()), sm, ra, rs, stm, seed, chunk, cp, sp)) return true;
        }
        return false;
    }
}
