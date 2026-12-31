package com.yumo233.worldbox.mixin;

import com.yumo233.worldbox.client.ui.SandboxCameraController;
import net.minecraft.client.Camera;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/** 在第三人称退距和投影计算前只偏移眼高，所有图层共用同一台相机。 */
@Mixin(Camera.class)
public abstract class SandboxCameraMixin {
    @ModifyArg(method = "setup", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/Camera;setPosition(DDD)V"), index = 1)
    private double worldbox$scrollHeight(double eyeY) {
        return eyeY + SandboxCameraController.cameraOffset((Camera) (Object) this);
    }
}
