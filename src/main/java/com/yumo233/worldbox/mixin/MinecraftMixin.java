package com.yumo233.worldbox.mixin;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ReceivingLevelScreen;
import net.minecraft.client.multiplayer.ClientLevel;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.yumo233.worldbox.client.render.ViewTransition;

/**
 * 维度进出的中心渐变过渡（ADR 0017 / Item 115）：在 {@code Minecraft.setLevel} 的 HEAD 抓旧帧。
 *
 * <p>为什么非得在这一行：{@code setLevel} 的 HEAD 是「{@code this.level} 还是旧的、
 * 主 render target 里还是旧维度最后那一帧」的最后一刻。晚一行（body 里先 post
 * {@code LevelEvent.Unload}）就还来得及，但等 {@code this.level = level} 之后就只剩新世界的空帧了。</p>
 *
 * <p>不是沙盘进出的维度切换直接返回，原版行为一字不变。</p>
 */
@Mixin(Minecraft.class)
public abstract class MinecraftMixin {

    @Inject(method = "setLevel", at = @At("HEAD"))
    private void worldbox$captureOldFrame(ClientLevel level, ReceivingLevelScreen.Reason reason,
            CallbackInfo ci) {
        Minecraft minecraft = (Minecraft) (Object) this;
        ViewTransition.onLevelChanging(minecraft.level, level);
    }
}
