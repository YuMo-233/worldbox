package com.yumo233.worldbox.mixin;

import net.minecraft.client.KeyboardHandler;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.yumo233.worldbox.client.render.ViewTransition;

/**
 * 过渡期间的键盘拦截（ADR 0017）：过渡只有 0.3 / 0.6 秒，拦的是全部按键（含 Esc），
 * 短暂不能开背包/暂停是预期行为，换来的是一整段动画期间玩家操作不会漏进世界里。
 *
 * <p>Item 363 起这里不再接管 E：近景段按 E 就是原版背包，上帝详细面板挂在背包界面上
 * （见 {@code GodPanelInventoryOverlay}），不再另开一层假面板吞键。</p>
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
