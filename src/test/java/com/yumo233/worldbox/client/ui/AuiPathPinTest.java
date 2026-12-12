package com.yumo233.worldbox.client.ui;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.yumo233.yumoai.api.AuiPaths;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * yumoai HUD 页面路径的单一来源是 {@code AuiPaths.HUD_PATH}：worldbox 的代码不再自己写字符串，
 * 但这条单测故意留一份期望字面——yumoai 若改了页面路径（{@code AuiPaths} 常量跟着变），
 * 本仓构建会立刻红，而不是等探针 / 引擎提示兜底悄悄失效才发现。
 *
 * <p>用到这个路径的地方：{@link AuiHud} 的 {@code PROBE_ONLY_PATHS} 与 {@code rootIds()}
 * 分支、{@link EngineHintGuard} 的换行兜底、{@link GodPanel} 的聊天面板落位读取，
 * 都是按路径去 {@code Document.get}，路径错了不会编译失败，只会静默读不到文档。</p>
 */
@DisplayName("yumoai HUD 路径：AuiPaths 与 worldbox 期望字面一致")
class AuiPathPinTest {

    @Test
    @DisplayName("AuiPaths.HUD_PATH 就是 yumoai/ai/chat-hud.html")
    void hudPathMatchesLiteral() {
        assertEquals("yumoai/ai/chat-hud.html", AuiPaths.HUD_PATH);
    }
}
