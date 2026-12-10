package com.geoforge.mod.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.chunk.ChunkAccess;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/**
 * Features read and write blocks in long runs in the same chunk, and every access looks the chunk up again (through
 * C2ME's chunk holders when it is installed). Remember the last one for all of them - blocks, fluids, heights, biomes: a
 * region is used by one thread for one step, its chunks don't change meanwhile.
 */
@Mixin(WorldGenRegion.class)
public abstract class WorldGenRegionChunkCacheMixin {
    @Unique private ChunkAccess geoforge$last;
    @Unique private int geoforge$lastX, geoforge$lastZ;

    @WrapMethod(method = "getChunk(II)Lnet/minecraft/world/level/chunk/ChunkAccess;")
    private ChunkAccess geoforge$cachedChunk(int x, int z, Operation<ChunkAccess> original) {
        ChunkAccess c = geoforge$last;
        if (c != null && geoforge$lastX == x && geoforge$lastZ == z) return c;
        c = original.call(x, z);
        geoforge$last = c; geoforge$lastX = x; geoforge$lastZ = z;
        return c;
    }
}
