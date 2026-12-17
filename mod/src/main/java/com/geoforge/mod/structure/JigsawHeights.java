package com.geoforge.mod.structure;

import com.geoforge.mod.mixin.JigsawStructureAccessor;
import com.geoforge.mod.world.Datum;
import com.geoforge.mod.world.GeoChunkGenerator;
import net.minecraft.world.level.levelgen.Heightmap;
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

    /**
     * Start height of a jigsaw structure in a Geoforge world (see JigsawStartHeightMixin): v is the sampled start height
     * (already shifted by the datum), projected whether it is an offset on a heightmap.
     */
    public static int anchor(int v, boolean projected, Structure.GenerationContext ctx) {
        if (!(ctx.chunkGenerator() instanceof GeoChunkGenerator g)) return v;
        // projected starts: the height is an offset added to the heightmap (usually 0), not a level - undo the datum
        // shift, or the structure floats datum-63 blocks above the ground (villages on high plateaus, ...)
        if (projected) return v - Datum.offset();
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
