package com.geoforge.mod.mixin;

import com.geoforge.mod.world.GeoChunkGenerator;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.pieces.PiecesContainer;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePiecesBuilder;
import net.minecraft.world.level.levelgen.structure.structures.OceanMonumentStructure;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Vanilla builds the ocean monument at a fixed y=39 (just above a vanilla deep-ocean floor) and props it on pillars
 * down to the ground. Geoforge oceans are far deeper, so the monument would hang near the surface on enormous
 * pillars: lower it onto the sea floor. The monument is rebuilt from scratch when its chunk reloads (only x/z are
 * kept), so the same vertical offset is re-applied there.
 */
@Mixin(OceanMonumentStructure.class)
public abstract class OceanMonumentMixin {
    @Inject(method = "generatePieces", at = @At("TAIL"))
    private static void geoforge$toSeaFloor(StructurePiecesBuilder builder, Structure.GenerationContext ctx, CallbackInfo ci) {
        if (!(ctx.chunkGenerator() instanceof GeoChunkGenerator g)) return;
        ChunkPos cp = ctx.chunkPos();
        int floor = g.getBaseHeight(cp.getMiddleBlockX(), cp.getMiddleBlockZ(), Heightmap.Types.OCEAN_FLOOR_WG,
                ctx.heightAccessor(), ctx.randomState());
        int minY = builder.getBoundingBox().minY();
        int dy = Math.min(0, floor - 1 - minY);   // only ever lower it (a shallow sea keeps the vanilla height)
        if (dy != 0) builder.offsetPiecesVertically(dy);
    }

    @Inject(method = "regeneratePiecesAfterLoad", at = @At("RETURN"))
    private static void geoforge$keepHeight(ChunkPos pos, long seed, PiecesContainer old, CallbackInfoReturnable<PiecesContainer> cir) {
        PiecesContainer ret = cir.getReturnValue();
        if (ret == old || old.isEmpty() || ret.isEmpty()) return;
        int dy = old.pieces().get(0).getBoundingBox().minY() - ret.pieces().get(0).getBoundingBox().minY();
        if (dy == 0) return;
        for (StructurePiece p : ret.pieces()) p.move(0, dy, 0);
    }
}
