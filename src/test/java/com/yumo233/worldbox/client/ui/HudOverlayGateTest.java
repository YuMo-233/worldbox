package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * item 144：HUD 浮层总闸。
 *
 * <p>病根是 hud off 之后 {@code SandboxHud} 仍然每 tick 调 {@code EventLogPanel.tick()}，
 * 而 tick 只看 {@code snapshot.log()}、不看 hud，于是刚被拆掉的文档又被 {@code Document.create}
 * 重建一次；新文档还没套上 CSS 就被画出来，黑字直接铺在画面上面（本机 clean 帧纯黑 13.21%）。</p>
 *
 * <p>这里只测 {@link HudOverlayGate#shouldTick(boolean, boolean)} 这个纯函数，不碰 Minecraft / AUI：
 * 「hud 开 + 已挂载」才允许跑，其余三种组合一律不跑（总闸优先于挂载标记）。</p>
 */
class HudOverlayGateTest {

    @Test
    @DisplayName("hud 关：不管挂没挂载，都不许跑（也不许重建文档）")
    void hudOffNeverTicks() {
        assertFalse(HudOverlayGate.shouldTick(false, false), "hud 关 + 未挂载不该跑");
        assertFalse(HudOverlayGate.shouldTick(false, true), "hud 关 + 还挂着也不该跑（总闸优先）");
    }

    @Test
    @DisplayName("hud 开但 HUD 文档没挂上：不跑，避免在没挂载的树上自己建文档")
    void hudOnWithoutMountDoesNotTick() {
        assertFalse(HudOverlayGate.shouldTick(true, false), "hud 开 + 未挂载不该跑");
    }

    @Test
    @DisplayName("hud 开且 HUD 已挂载：正常跑")
    void hudOnAndMountedTicks() {
        assertTrue(HudOverlayGate.shouldTick(true, true), "hud 开 + 已挂载应该跑");
    }
}
