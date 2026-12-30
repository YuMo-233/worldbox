package dev.descent.mixin;

import dev.descent.Probe;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = com.mojang.blaze3d.systems.RenderSystem.class, remap = false)
abstract class Swap {
    @Inject(method = "flipFrame", at = @At(value = "INVOKE",
            target = "Lorg/lwjgl/glfw/GLFW;glfwSwapBuffers(J)V"))
    private static void start(CallbackInfo ci) {
        Probe.beforeSwap();
    }

    @Inject(method = "flipFrame", at = @At(value = "INVOKE",
            target = "Lorg/lwjgl/glfw/GLFW;glfwSwapBuffers(J)V", shift = At.Shift.AFTER))
    private static void finish(CallbackInfo ci) {
        Probe.swapped();
    }
}
