package dev.descent.mixin;

import dev.descent.Probe;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = net.minecraft.client.MouseHandler.class, remap = false)
abstract class Wheel {
    @Inject(method = "onScroll", at = @At("HEAD"))
    private void receive(long window, double dx, double dy, CallbackInfo ci) {
        Probe.receive(window, dy);
    }
}
