package com.yumo233.worldbox.mixin;

import com.yumo233.worldbox.sandbox.SandboxDimension;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiGraphics;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 沙盘维度里不画准星（工单 §2）。
 *
 * <p>鼠标已经被放出来了（{@code MouseHandlerMixin}），准星留在屏幕正中会让人以为还能瞄，
 * 所以直接在 {@code Gui#renderCrosshair} 入口取消。挑这个方法而不是 {@code hideGui}：
 * {@code hideGui} 会把整个 GUI 一起藏掉，AUI 顶部条和左上选中面板（Item 65 的地盘）也跟着没，
 * 属于动别人的东西。</p>
 *
 * <p>只影响准星本身：GUI 其它层、名牌、HUD 都不受影响。退出沙盘维度后下一帧自动恢复。</p>
 */
@Mixin(Gui.class)
public abstract class GuiMixin {

    @Inject(method = "renderCrosshair", at = @At("HEAD"), cancellable = true)
    private void worldbox$hideCrosshairInSandbox(GuiGraphics guiGraphics, DeltaTracker deltaTracker,
            CallbackInfo ci) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level != null && SandboxDimension.isSandbox(minecraft.level)) {
            ci.cancel();
        }
    }
}
