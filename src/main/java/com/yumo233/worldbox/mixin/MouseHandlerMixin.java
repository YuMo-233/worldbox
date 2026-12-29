package com.yumo233.worldbox.mixin;

import com.yumo233.worldbox.client.ViewPhase;
import com.yumo233.worldbox.client.render.ViewTransition;
import com.yumo233.worldbox.client.ui.SandboxInputHandler;

import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MouseHandler.class)
public abstract class MouseHandlerMixin {

    /**
     * 过渡期间的鼠标 look 拦截（ADR 0017：过渡期间输入全部吃掉）。
     *
     * <p>掐 {@code onMove} 而不是 {@code turnPlayer}：{@code onMove} 只负责把位移累进
     * {@code accumulatedDX/DY}，在 HEAD 直接 cancel 等于既不让视角转、也不留残余位移；
     * 反过来只掐 {@code turnPlayer} 的话，累积量还在，过渡一结束会一次性甩一下视角。</p>
     *
     * <p>{@code xpos/ypos} 不更新也没关系：下一次真正的 onMove 会重新取当前位置，
     * 中间最多丢一小段位移，正是「吃掉输入」要的效果。</p>
     */
    @Inject(method = "onMove", at = @At("HEAD"), cancellable = true)
    private void worldbox$blockLookDuringFade(long windowPointer, double xpos, double ypos,
            CallbackInfo ci) {
        SandboxInputHandler.onPointerMove(windowPointer, xpos, ypos);
        if (ViewTransition.active()) {
            ci.cancel();
        }
    }

    /**
     * 俯瞰段不抓鼠标（ADR 0016 §3）。
     *
     * <p>原版关掉界面 / 进世界时会调 {@code MouseHandler.grabMouse()} 把鼠标锁进窗口；沙盘俯瞰段
     * 要的是「鼠标能动、能拖能点」，所以这里拦掉。判定只问 {@link ViewPhase#overview}（状态机的
     * phase），不在这里另写高度阈值。</p>
     *
     * <p>近景段放行：鼠标被抓回去，原版视角操作照旧。Item 363 起近景段按 E 开的是原版背包界面
     * （屏幕自己管鼠标，不走 grabMouse 拦截），不再有「不建 Screen 的详情面板」例外。</p>
     */
    @Inject(method = "grabMouse", at = @At("HEAD"), cancellable = true)
    private void worldbox$skipGrabInOverview(CallbackInfo ci) {
        Minecraft minecraft = Minecraft.getInstance();
        if (ViewPhase.overview(minecraft)) {
            ci.cancel();
        }
    }
}
