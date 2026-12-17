package com.geoforge.mod.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

/**
 * Architectury (modpack) dispatches every loop event listener through {@code MethodHandles.unreflect().bindTo()
 * .invokeWithArguments()}, which builds new method types on each call: about 750 MB/s of garbage on the render thread
 * from HUD listeners alone. Plain reflection does the same call without it.
 */
@Pseudo
@Mixin(targets = "dev.architectury.event.EventFactory", remap = false)
public class ArchitecturyInvokeMixin {
    @Inject(method = "invokeMethod", at = @At("HEAD"), cancellable = true, require = 0)
    private static void geoforge$invoke(Object listener, Method method, Object[] args, CallbackInfoReturnable<Object> cir) throws Throwable {
        if (!method.canAccess(listener) && !method.trySetAccessible()) return;   // fall back to Architectury's own path
        try {
            cir.setReturnValue(method.invoke(listener, args));
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }
}
