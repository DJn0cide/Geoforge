package com.geoforge.mod.structure;

import com.geoforge.mod.mixin.JigsawStructureAccessor;
import com.geoforge.mod.mixin.StructureInvoker;
import com.geoforge.mod.world.Datum;
import com.geoforge.mod.world.GeoChunkGenerator;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.structures.JigsawStructure;

import java.util.function.Supplier;

/**
 * Start heights of all structures in Geoforge worlds (StructureHeightMixin wraps Structure.generate). Vanilla jigsaws are corrected
 * where they read their start height (JigsawHeights). Structure types of other mods read it in their own code, so what they mean is
 * found by asking: their start point is computed once in plain vanilla heights. Close to the ground here = the height is an offset on
 * the ground, and it stays; anything else is a vanilla level and is re-anchored like a jigsaw's.
 */
public final class StructureHeights {
    private StructureHeights() {}

    private static final int VANILLA = 63;                     // a datum at vanilla sea level: anchors resolve to vanilla heights
    private static final int COVER = 6;

    public static StructureStart generate(Structure s, Structure.GenerationContext ctx, Supplier<StructureStart> original) {
        if (!(ctx.chunkGenerator() instanceof GeoChunkGenerator g) || Datum.get() == Datum.NONE) return original.get();
        String cls = s.getClass().getName();
        boolean fixed;                                                                       // a level, not an offset on the ground
        StructureStart st;
        int cx = ctx.chunkPos().getMinBlockX(), cz = ctx.chunkPos().getMinBlockZ();
        if (s instanceof JigsawStructure) {
            fixed = ((JigsawStructureAccessor) s).geoforge$project().isEmpty();
            st = original.get();
        } else if (cls.startsWith("net.minecraft.") || cls.startsWith("com.finndog.moogs_structures.")) {
            return original.get();
        } else {
            int datum = Datum.get(), y0, ground;
            Datum.set(VANILLA);
            try {
                var stub = ((StructureInvoker) s).geoforge$findGenerationPoint(open(ctx));
                if (stub.isEmpty()) { Datum.set(datum); return original.get(); }
                y0 = stub.get().position().getY();
                ground = g.topAt(stub.get().position().getX(), stub.get().position().getZ());
                fixed = y0 < ground - 64 || y0 > ground + 100;
                if (!fixed) return original.get();
                Datum.set(datum);
                int target = JigsawHeights.anchor(y0 + datum - VANILLA, false, ctx);
                Datum.set(VANILLA + target - y0);
                var again = ((StructureInvoker) s).geoforge$findGenerationPoint(open(ctx));
                st = original.get();
                int rest = again.isEmpty() ? 0 : target - again.get().position().getY();   // heights written into the code ignore the datum
                if (Math.abs(rest) > 2) move(st, rest);
            } finally {
                Datum.set(datum);
            }
        }
        if (fixed && st.isValid()) settle(s, st, g, cx, cz);
        return st;
    }

    /** The start height was taken at the chunk corner: sit on the ground of the first piece / stay under it on steep land. */
    private static void settle(Structure s, StructureStart st, GeoChunkGenerator g, int cx, int cz) {
        BoundingBox f = st.getPieces().get(0).getBoundingBox();
        int corner = g.topAt(cx, cz), here = g.topAt(f.getCenter().getX(), f.getCenter().getZ());
        if (s.step() == GenerationStep.Decoration.SURFACE_STRUCTURES) {
            if (Math.abs(f.minY() - corner) <= 16 && here != corner) move(st, here - corner);
            return;
        }
        if (f.minY() > corner - 8) return;
        // under the sea they lie on or in the sea floor; tall ones come up to the surface on purpose (mines, shafts with an entrance)
        if (here > g.groundAt(f.getCenter().getX(), f.getCenter().getZ()) + 2 || span(st) > 64) return;
        if (s.step() != GenerationStep.Decoration.UNDERGROUND_STRUCTURES && s.step() != GenerationStep.Decoration.UNDERGROUND_DECORATION
                || hasEntrance(st, g)) return;
        // every piece, lowest ground under its corners and centre: on slopes the centre alone let rooms break out of the hillside
        int need = 0;
        for (StructurePiece p : st.getPieces()) {
            BoundingBox b = p.getBoundingBox();
            int lo = Math.min(g.groundAt(b.getCenter().getX(), b.getCenter().getZ()),
                    Math.min(Math.min(g.groundAt(b.minX(), b.minZ()), g.groundAt(b.maxX(), b.minZ())),
                             Math.min(g.groundAt(b.minX(), b.maxZ()), g.groundAt(b.maxX(), b.maxZ()))));
            need = Math.max(need, b.maxY() + COVER - lo);
        }
        if (need > 0) move(st, -Math.min(need, 160));
    }

    /**
     * A shaft that comes up on purpose: a tall narrow piece reaching the ground. A wide piece above the ground is a room breaking out of a
     * slope (epic:large_dungeon's 48-block start room stood 34 blocks out of a hillside when the first piece's top decided this).
     */
    private static boolean hasEntrance(StructureStart st, GeoChunkGenerator g) {
        for (StructurePiece p : st.getPieces()) {
            BoundingBox b = p.getBoundingBox();
            int h = b.getYSpan(), w = Math.max(b.getXSpan(), b.getZSpan());
            if (h >= 24 && h > 2 * w && b.maxY() >= g.groundAt(b.getCenter().getX(), b.getCenter().getZ())) return true;
        }
        return false;
    }

    private static int span(StructureStart st) {
        int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
        for (StructurePiece p : st.getPieces()) { lo = Math.min(lo, p.getBoundingBox().minY()); hi = Math.max(hi, p.getBoundingBox().maxY()); }
        return hi - lo;
    }

    private static void move(StructureStart st, int dy) {
        if (st.isValid() && dy != 0) for (StructurePiece p : st.getPieces()) {
            p.move(0, dy, 0);
            PieceFields.shift(p, dy);
        }
    }

    private static Structure.GenerationContext open(Structure.GenerationContext c) {
        return new Structure.GenerationContext(c.registryAccess(), c.chunkGenerator(), c.biomeSource(), c.randomState(), c.structureTemplateManager(),
                c.seed(), c.chunkPos(), c.heightAccessor(), b -> true);
    }
}
