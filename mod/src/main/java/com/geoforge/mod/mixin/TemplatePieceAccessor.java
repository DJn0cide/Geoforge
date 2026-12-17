package com.geoforge.mod.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.levelgen.structure.TemplateStructurePiece;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(TemplateStructurePiece.class)
public interface TemplatePieceAccessor {
    @Accessor("template") StructureTemplate geoforge$template();
    @Accessor("placeSettings") StructurePlaceSettings geoforge$settings();
    @Accessor("templatePosition") BlockPos geoforge$position();
}
