package com.yumo233.worldbox.advisor;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/**
 * 计划卡的页面契约：聊天面板里有计划卡容器，点开是独立的详情页，三个按钮是中文人话。
 *
 * <p>页面都是 yumoai jar 里的资源（{@code yumoai-ai/pages/}），worldbox 不画卡片，
 * 所以这里直接读 jar 里的 HTML 钉住内容，升级时少改了东西能第一时间发现。</p>
 */
class PlanCardPageTest {

    @Test
    void chatScreenCarriesThePlanCardContainer() throws IOException {
        String html = readPage("yumoai-ai/pages/chat-screen.html");

        assertTrue(html.contains("id=\"ya-plan\""), "聊天面板里要有计划卡容器：" + html);
        assertTrue(html.contains("id=\"ya-plan-summary\""), "卡上要能放计划摘要：" + html);
        assertTrue(html.contains("id=\"ya-plan-steps\""), "卡上要能放步骤链：" + html);
        assertTrue(html.contains("id=\"ya-plan-risk\""), "卡上要能放风险：" + html);
        assertTrue(html.contains("id=\"ya-log\""), "聊天日志框还得在：" + html);
    }

    @Test
    void planDetailScreenCarriesThreeHumanButtons() throws IOException {
        String html = readPage("yumoai-ai/pages/plan-detail.html");

        assertTrue(html.contains("id=\"ya-detail-chain\""), "详情页要能放节点链：" + html);
        assertTrue(html.contains("id=\"ya-detail-summary\""), "详情页要能放计划摘要：" + html);

        // 三个按钮：取消 / 继续规划 / 执行。文本必须是中文人话，不是英文标识。
        assertTrue(html.contains("id=\"ya-detail-cancel\"") && html.contains("取消计划"),
                "要有「取消计划」按钮：" + html);
        assertTrue(html.contains("id=\"ya-detail-revise\"") && html.contains("继续规划"),
                "要有「继续规划」按钮：" + html);
        assertTrue(html.contains("id=\"ya-detail-exec\"") && html.contains("执行计划"),
                "要有「执行计划」按钮：" + html);
    }

    private static String readPage(String path) throws IOException {
        try (InputStream in = PlanCardPageTest.class.getClassLoader().getResourceAsStream(path)) {
            assertNotNull(in, "yumoai jar 里要有这个页面：" + path + "（依赖版本对不对？）");
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}