package com.yumo233.worldbox.mixin;

import net.minecraft.client.KeyboardHandler;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.yumo233.worldbox.client.render.ViewTransition;

/**
 * 过渡期间的键盘拦截（ADR 0017：过渡期间输入全部吃掉）。
 *
 * <p>掐在最外层 {@code KeyboardHandler.keyPress}：这个方法是所有按键的第一站，
 * 里面先做 {@code KeyMapping.set(...)} 再发 NeoForge 的 {@code InputEvent.Key}，
 * 而后者不可取消——所以只能在这里拦，否则「按下」那一刻映射已经置位了。</p>
 *
 * <p>过渡只有 0.3 / 0.6 秒，拦的是全部按键（含 Esc）：短暂不能开背包/暂停是预期行为，
 * 换来的是一整段动画期间玩家操作不会漏进世界里。结束后 {@link ViewTransition#active()} 变 false，
 * 立刻恢复正常。</p>
 */
@Mixin(KeyboardHandler.class)
public abstract class KeyboardHandlerMixin {

    @Inject(method = "keyPress", at = @At("HEAD"), cancellable = true)
    private void worldbox$blockKeysDuringFade(long windowPointer, int key, int scanCode, int action,
            int modifiers, CallbackInfo ci) {
        if (ViewTransition.active()) {
            ci.cancel();
        }
    }
}
