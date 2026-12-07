package com.geoforge.mod.structure;

import com.geoforge.mod.mixin.JigsawStructureAccessor;
import net.minecraft.world.level.levelgen.VerticalAnchor;
import net.minecraft.world.level.levelgen.heightproviders.ConstantHeight;
import net.minecraft.world.level.levelgen.heightproviders.HeightProvider;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.structures.JigsawStructure;

/** Reads the fixed start height of jigsaw structures that are not projected onto a heightmap. */
public final class JigsawHeights {
    private JigsawHeights() {}

    /** Absolute start y of a non-projected jigsaw structure, or Integer.MIN_VALUE if not applicable. */
    public static int absoluteStart(Structure s) {
        if (!(s instanceof JigsawStructure js)) return Integer.MIN_VALUE;
        JigsawStructureAccessor a = (JigsawStructureAccessor) (Object) js;
        if (a.geoforge$project().isPresent()) return Integer.MIN_VALUE;
        HeightProvider hp = a.geoforge$startHeight();
        if (hp instanceof ConstantHeight ch && ch.getValue() instanceof VerticalAnchor.Absolute ab) return ab.y();
        return Integer.MIN_VALUE;
    }
}
