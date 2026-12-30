package dev.descent.mixin;

import dev.descent.Probe;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = net.minecraft.client.Camera.class, remap = false)
abstract class Eye {
    @Inject(method = "setup", at = @At("RETURN"))
    private void eye(CallbackInfo ci) {
        Probe.eye((net.minecraft.client.Camera) (Object) this);
    }
}
