package com.yumo233.worldbox.mixin;

import com.yumo233.worldbox.sandbox.SandboxDimension;

import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 沙盘维度里不让原版把鼠标抓回去（工单 §2，ADR 0013）。
 *
 * <p>{@code grabMouse()} 只有两个入口：<b>窗口里按下鼠标键</b>（{@code onPress} 里
 * {@code screen == null && !mouseGrabbed} 时）和 <b>关掉界面</b>
 * （{@code Minecraft#setScreen(null)}）。沙盘里两条都不能生效，否则刚放出来的鼠标点一下就没了。</p>
 *
 * <p>只拦 {@code grabMouse}：{@code releaseMouse()} 一个字不动，所以关界面、切窗口这些
 * 原版自己的释放逻辑照旧；退出沙盘后 {@link com.yumo233.worldbox.client.ui.SandboxCameraController}
 * 会把鼠标重新抓回去（{@code grabbed=true}，G71）。这里不碰 {@code hideGui}：那是另一单（Item 65）的地盘。</p>
 */
@Mixin(MouseHandler.class)
public abstract class MouseHandlerMixin {

    @Inject(method = "grabMouse", at = @At("HEAD"), cancellable = true)
    private void worldbox$keepMouseFreeInSandbox(CallbackInfo ci) {
        Minecraft minecraft = Minecraft.getInstance();
        boolean sandbox = minecraft.level != null && SandboxDimension.isSandbox(minecraft.level);
        if (sandbox) {
            ci.cancel();
        }
    }
}
