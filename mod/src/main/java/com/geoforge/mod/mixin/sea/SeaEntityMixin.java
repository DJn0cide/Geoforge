package com.geoforge.mod.mixin.sea;

import com.geoforge.mod.sea.Afloat;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import it.unimi.dsi.fastutil.objects.Object2DoubleMap;
import net.minecraft.tags.FluidTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.vehicle.Boat;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Set;

/** Among waves there is water up to the wave, not up to the blocks: in a crest, too, and not in a trough. */
@Mixin(Entity.class)
public abstract class SeaEntityMixin implements Afloat.Holder {
    @Unique private Afloat geoforge$sea;
    @Shadow protected Object2DoubleMap<TagKey<Fluid>> fluidHeight;
    @Shadow @Final private Set<TagKey<Fluid>> fluidOnEyes;

    @Shadow public abstract AABB getBoundingBox();
    @Shadow public abstract double getEyeY();
    @Shadow public abstract Entity getVehicle();

    @Override public Afloat geoforge$afloat() { return geoforge$sea; }
    @Override public Afloat geoforge$makeAfloat() { return geoforge$sea == null ? geoforge$sea = new Afloat() : geoforge$sea; }

    @Inject(method = "updateFluidHeightAndDoFluidPushing", at = @At("HEAD"), cancellable = true)
    private void geoforge$inTheWave(TagKey<Fluid> fluid, double push, CallbackInfoReturnable<Boolean> cir) {
        if (fluid != FluidTags.WATER) return;
        Afloat a = Afloat.of((Entity) (Object) this);
        if (a == null) return;
        AABB box = getBoundingBox();
        if (box.minY < a.bottom) return;
        double deep = Math.min(a.surface, box.maxY + 1) - box.minY;
        fluidHeight.put(fluid, Math.max(0, deep));
        cir.setReturnValue(deep > 0);
    }

    @Inject(method = "updateFluidOnEyes", at = @At("RETURN"))
    private void geoforge$eyesInTheWave(CallbackInfo ci) {
        Afloat a = Afloat.of((Entity) (Object) this);
        if (a == null || getEyeY() < a.bottom) return;
        if (a.water(getEyeY()) && !(getVehicle() instanceof Boat b && !b.isUnderWater())) fluidOnEyes.add(FluidTags.WATER);
        else fluidOnEyes.clear();
    }

    /** One begins to swim where the block has water; a crest has none. */
    @ModifyExpressionValue(method = "updateSwimming", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;getFluidState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/material/FluidState;"))
    private FluidState geoforge$swimsInTheWave(FluidState block) {
        Afloat a = Afloat.of((Entity) (Object) this);
        double y = getBoundingBox().minY;
        return a == null || y < a.bottom ? block : a.water(y) ? Fluids.WATER.defaultFluidState() : Fluids.EMPTY.defaultFluidState();
    }
}
