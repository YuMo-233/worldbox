package com.yumo233.worldbox.mixin;

import com.yumo233.worldbox.client.ViewPhase;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiGraphics;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 准星按视角段开关（ADR 0016 §3）。
 *
 * <p>俯瞰段画准星没意义（相机钉死正俯、鼠标是自由指针），拦掉；近景段原版照画，玩家看得见
 * 自己的准星。判定只问 {@link ViewPhase#overview}，不另写高度阈值。</p>
 *
 * <p>注意沙盘维度里原版 HUD 层是按维度整体藏掉的（{@code SandboxHud}），准星那一层已经从
 * 隐藏名单里摘掉，就是为了让这里按段生效。</p>
 */
@Mixin(Gui.class)
public abstract class GuiMixin {

    @Inject(method = "renderCrosshair", at = @At("HEAD"), cancellable = true)
    private void worldbox$hideCrosshairInOverview(GuiGraphics guiGraphics, DeltaTracker deltaTracker, CallbackInfo ci) {
        Minecraft minecraft = Minecraft.getInstance();
        if (ViewPhase.overview(minecraft)) {
            // Item 261：准星没了，改用「落点指示」——把 pick() 会落到的那一格按世界坐标投影画出来。
            // 位置就在 cancel 之前这一行：面板 / HUD 尚未画，指示压在世界画面上，不会盖住按钮。
            com.yumo233.worldbox.client.ui.GodLanding.render(guiGraphics, minecraft);
            ci.cancel();
        }
    }
}
