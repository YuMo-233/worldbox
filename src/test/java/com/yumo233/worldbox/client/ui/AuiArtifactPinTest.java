package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.yumo233.yumoai.api.AuiPaths;

/**
 * 钉住依赖里那份 yumoai 制品的 AUI 表面：HUD 页面路径的字面，和 HUD 空态那条 CSS 规则。
 *
 * <p>两件事都会「版本号对、内容不对」：{@code 1.1.12} 这个坐标下先后有两个提交，只有后一个
 * （{@code 6dc7fbb6}「HUD 空态整块隐藏」）把 micro 形态下 176×22 的空黑框收掉，前一个
 * （{@code f2d5c95e}，PR #40）只加了 api 包。光看 {@code gradle.properties} 的
 * {@code mod_version} 分不出是哪一个，所以这里直接读 jar 里的资源把内容钉住——
 * 钉错 ref 会立刻红，而不是等玩家那边空黑框照旧才发现。</p>
 *
 * <p>路径那条同理：{@link AuiHud} 的探针白名单与 {@code rootIds()} 分支、{@link EngineHintGuard}
 * 的换行兜底、{@link GodPanel} 的聊天面板落位都按 {@code AuiPaths.HUD_PATH} 去 {@code Document.get}，
 * 路径变了不会编译失败，只会静默读不到文档。</p>
 */
@DisplayName("yumoai 制品：HUD 路径字面与空态 CSS")
class AuiArtifactPinTest {

    @Test
    @DisplayName("AuiPaths.HUD_PATH 就是 yumoai/ai/chat-hud.html")
    void hudPathMatchesLiteral() {
        assertEquals("yumoai/ai/chat-hud.html", AuiPaths.HUD_PATH);
    }

    @Test
    @DisplayName("jar 里的 chat.css 带 HUD 空态规则（YUMOAI_REF 必须含 6dc7fbb6）")
    void chatCssCarriesHudEmptyStateRule() throws IOException {
        String css = readJarResource("yumoai-ai/pages/chat.css");

        assertTrue(css.contains("body.hud-empty.form-persistent-micro .ya-hud-panel"),
                "chat.css 里没有 HUD 空态规则：依赖的 yumoai 制品不含空黑框修复（YUMOAI_REF 钉错了？）");
    }

    private static String readJarResource(String path) throws IOException {
        try (InputStream in = AuiArtifactPinTest.class.getClassLoader().getResourceAsStream(path)) {
            assertNotNull(in, "yumoai jar 里要有这个资源：" + path + "（依赖版本对不对？）");
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
