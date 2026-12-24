package com.geoforge.mod.client.mixin;

import com.geoforge.mod.client.season.SeasonTint;
import net.minecraft.client.color.block.BlockColor;
import net.minecraft.client.color.block.BlockColors;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * Every block colour, the game's and the mods', comes in through here; renderers with tables of their own copy what is registered.
 * Low priority number = first: Sodium notes the colour at the same place, and would keep the plain one.
 */
@Mixin(value = BlockColors.class, priority = 500)
public class BlockColorsMixin {
    @ModifyVariable(method = "register", at = @At("HEAD"), argsOnly = true)
    private BlockColor geoforge$season(BlockColor base) { return SeasonTint.wrap(base); }
}
