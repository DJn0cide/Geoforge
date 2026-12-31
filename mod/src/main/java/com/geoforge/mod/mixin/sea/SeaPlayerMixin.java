package com.geoforge.mod.mixin.sea;

import com.geoforge.mod.sea.Afloat;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** A swimmer who looks up rises as long as there is water over them: in a crest, too. */
@Mixin(Player.class)
public class SeaPlayerMixin {
    @ModifyExpressionValue(method = "travel", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/material/FluidState;isEmpty()Z"))
    private boolean geoforge$waterAbove(boolean empty) {
        Player p = (Player) (Object) this;
        Afloat a = Afloat.of(p);
        double y = p.getY() + 0.9;
        return a == null || y < a.bottom ? empty : !a.water(y);
    }
}
