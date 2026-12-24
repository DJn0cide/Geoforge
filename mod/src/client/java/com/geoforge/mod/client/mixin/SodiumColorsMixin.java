package com.geoforge.mod.client.mixin;

import com.geoforge.mod.season.PlantKinds;
import net.minecraft.world.level.block.Block;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Sodium puts its own colours in the place of the game's for grass, oak-like leaves and vines; without that it uses the registered ones, which have the season. */
@Pseudo
@Mixin(targets = "net.caffeinemc.mods.sodium.client.model.color.ColorProviderRegistry", remap = false)
public class SodiumColorsMixin {
    @Inject(method = "registerBlocks", at = @At("HEAD"), cancellable = true, require = 0)
    private void geoforge$keepRegistered(@Coerce Object provider, Block[] blocks, CallbackInfo ci) {
        if (blocks.length > 0 && PlantKinds.of(blocks[0].defaultBlockState()) != null) ci.cancel();
    }
}
