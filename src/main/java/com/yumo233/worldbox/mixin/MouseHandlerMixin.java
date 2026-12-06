package com.yumo233.worldbox.mixin;

import net.minecraft.client.MouseHandler;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.yumo233.worldbox.client.render.ViewTransition;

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
@Mixin(MouseHandler.class)
public abstract class MouseHandlerMixin {

    @Inject(method = "onMove", at = @At("HEAD"), cancellable = true)
    private void worldbox$blockLookDuringFade(long windowPointer, double xpos, double ypos,
            CallbackInfo ci) {
        if (ViewTransition.active()) {
            ci.cancel();
        }
    }
}
