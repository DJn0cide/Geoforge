package com.geoforge.mod.mixin;

import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

import java.util.List;

@Mixin(StructureTemplate.Palette.class)
public interface TemplatePaletteInvoker {
    @Invoker("<init>")
    static StructureTemplate.Palette geoforge$make(List<StructureTemplate.StructureBlockInfo> blocks) { throw new AssertionError(); }
}
