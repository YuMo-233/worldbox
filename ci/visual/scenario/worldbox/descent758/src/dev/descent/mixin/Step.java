package dev.descent.mixin;

import dev.descent.Probe;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = com.yumo233.worldbox.client.ui.SandboxCameraController.class, remap = false)
abstract class Step {
    @Inject(method = "scrollStep", at = @At("HEAD"))
    private static void before(double direction, CallbackInfo ci) {
        Probe.step(direction, false);
    }

    @Inject(method = "scrollStep", at = @At("RETURN"))
    private static void after(double direction, CallbackInfo ci) {
        Probe.step(direction, true);
    }
}
