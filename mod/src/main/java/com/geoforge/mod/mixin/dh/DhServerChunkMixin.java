package com.geoforge.mod.mixin.dh;

import com.geoforge.mod.compat.dh.LodRebuild;
import com.seibel.distanthorizons.core.wrapperInterfaces.chunk.IChunkWrapper;
import com.seibel.distanthorizons.core.wrapperInterfaces.world.ILevelWrapper;
import net.minecraft.world.level.chunk.ChunkAccess;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.lang.reflect.Method;

/** Distant Horizons: don't convert server chunks that look like their generated LOD (see {@link LodRebuild}). */
@Mixin(targets = "com.seibel.distanthorizons.core.api.internal.ServerApi", remap = false)
public abstract class DhServerChunkMixin {
    @Unique private static volatile Method geoforge$getChunk;

    @Inject(method = {"serverChunkLoadEvent", "serverChunkSaveEvent"}, at = @At("HEAD"), cancellable = true, remap = false, require = 0)
    private void geoforge$onlyChanged(IChunkWrapper chunk, ILevelWrapper level, CallbackInfo ci) {
        if (LodRebuild.active == null || chunk == null || level == null) return;
        try {
            Method m = geoforge$getChunk;
            if (m == null || !m.getDeclaringClass().isInstance(chunk)) geoforge$getChunk = m = chunk.getClass().getMethod("getChunk");
            if (m.invoke(chunk) instanceof ChunkAccess c && LodRebuild.skip(level.getWrappedMcObject(), c)) ci.cancel();
        } catch (ReflectiveOperationException e) {
            LodRebuild.stop();       // another DH version: let it convert everything
            com.geoforge.mod.Geoforge.LOG.warn("Geoforge: Distant Horizons chunk filter off: {}", e.toString());
        }
    }
}
