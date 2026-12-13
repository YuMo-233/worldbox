package com.yumo233.worldbox.mixin;

import net.minecraft.client.KeyboardHandler;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.yumo233.worldbox.client.render.ViewTransition;
import com.yumo233.worldbox.client.ui.GodPanel;
/**
 * 沙盘里的键盘接管点（两件事共用一个注入）。
 *
 * <p><b>一、过渡期间的键盘拦截（ADR 0017）</b>：过渡只有 0.3 / 0.6 秒，拦的是全部按键（含 Esc），
 * 短暂不能开背包/暂停是预期行为，换来的是一整段动画期间玩家操作不会漏进世界里。</p>
 *
 * <p><b>二、上帝面板详情面板（Item 245）</b>：E 原版是 {@code key.inventory}，而主人定的口径是
 * 「3D 段按 E 开能力详情面板、再按 E 关」，不是开背包 —— 所以命中时要在这里吃掉。</p>
 *
 * <p>为什么挂在 {@code KeyboardHandler.keyPress} 而不订 {@code InputEvent.Key}：后者
 * <b>不可取消</b>，且里面已经把 {@code KeyMapping.set(...)} 做完了，到那里再想拦已经晚了
 * （背包会在同一帧被 {@code Minecraft.handleKeybinds} 打开）。所以拦截点只能放在最外层。</p>
 */
@Mixin(KeyboardHandler.class)
public abstract class KeyboardHandlerMixin {

    @Inject(method = "keyPress", at = @At("HEAD"), cancellable = true)
    private void worldbox$blockKeysDuringFade(long windowPointer, int key, int scanCode, int action,
            int modifiers, CallbackInfo ci) {
        if (ViewTransition.active()) {
            ci.cancel();
            return;
        }
        // 只管「按下」：松开 / 重复不能把面板开关两次
        if (action != org.lwjgl.glfw.GLFW.GLFW_PRESS) {
            return;
        }
        if (GodPanel.onKeyPress(key)) {
            ci.cancel();
        }
    }
}
