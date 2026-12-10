package com.geoforge.mod.mixin;

import net.minecraft.util.BitStorage;
import net.minecraft.util.ZeroBitStorage;
import net.minecraft.world.level.chunk.Palette;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * A section whose palette grows is copied block by block through both palettes. Geoforge chunks hold dozens of sections of
 * plain rock that get their first cave or ore: all 4096 entries are then entry 0 of the new palette, which is what fresh
 * storage already holds. Other palettes are translated once per entry, not once per block. Same result, same order.
 */
@Mixin(targets = "net.minecraft.world.level.chunk.PalettedContainer$Data")
public abstract class PaletteCopyMixin<T> {
    @Shadow @Final private BitStorage storage;
    @Shadow @Final private Palette<T> palette;

    @Inject(method = "copyFrom", at = @At("HEAD"), cancellable = true)
    private void geoforge$copy(Palette<T> from, BitStorage old, CallbackInfo ci) {
        if (old == storage || old.getBits() > 8) return;
        int n = old.getSize();
        if (old instanceof ZeroBitStorage) {
            int id = palette.idFor(from.valueFor(0));
            if (id != 0) for (int i = 0; i < n; i++) storage.set(i, id);
            ci.cancel();
            return;
        }
        int[] ids = new int[1 << old.getBits()];                // 0 = not translated yet
        for (int i = 0; i < n; i++) {
            int o = old.get(i), id = ids[o];
            if (id == 0) ids[o] = id = palette.idFor(from.valueFor(o)) + 1;
            storage.set(i, id - 1);
        }
        ci.cancel();
    }
}
