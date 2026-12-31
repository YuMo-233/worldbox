package com.yumo233.worldbox;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * Item 372：yumoai LLM 面板（chat-hud / chat-screen / config / plan-detail）的「清新马卡龙」主题覆盖层。
 *
 * <p>WorldBoxModClient 在客户端初始化时把 {@code worldbox/aui/yumoai-theme.css} 读出来交给
 * {@code YumoAiTheme.setOverride(...)}。这里钉住资源本身的契约：文件在、内容非空、
 * 覆盖声明（{@code --ya-*} / {@code --ore-*}）至少 8 条，且每条右侧注释都写明对应的 {@code --wb-*} 变量。</p>
 */
class YumoAiThemeWiringTest {

    private static final String THEME_RESOURCE = "worldbox/aui/yumoai-theme.css";

    /** 匹配一行覆盖声明，例如 {@code --ya-surface: #F7F1E3;}（后面允许跟注释）。 */
    private static final Pattern DECLARATION =
            Pattern.compile("^\\s*(--(?:ya|ore)-[a-z0-9-]+)\\s*:.*;");

    @Test
    void councilControlsShareTheWorldBoxTheme() throws IOException {
        String css = readTheme();
        for (String selector : List.of("#ya-work-panel .button", "#ya-work-open:hover",
                "#ya-memory-open:hover", ".ya-memory-button:focus", ".ya-task-primary",
                ".ya-task-caution", ".ya-work-heading", "#ya-work-list")) {
            assertTrue(css.contains(selector), selector);
        }
    }

    @Test
    void themeResourceExistsAndIsNotEmpty() throws IOException {
        String css = readTheme();
        assertTrue(css.trim().length() > 0, "theme 资源不能是空的：" + THEME_RESOURCE);
    }

    @Test
    void atLeastEightOverridesEachPinnedToWbVariable() throws IOException {
        String css = readTheme();
        List<String> declarations = new ArrayList<>();
        List<String> missingWbRef = new ArrayList<>();
        for (String rawLine : css.split("\\R")) {
            String line = rawLine.trim();
            // 跳过纯注释行与空行，只看变量声明行。
            if (line.isEmpty() || line.startsWith("/*") || line.startsWith("*")) {
                continue;
            }
            // 去掉行尾注释，避免注释里的 : ; 误判成声明。
            int commentAt = line.indexOf("/*");
            String code = commentAt >= 0 ? line.substring(0, commentAt).trim() : line;
            Matcher m = DECLARATION.matcher(code);
            if (!m.matches()) {
                continue;
            }
            declarations.add(m.group(1));
            if (!line.contains("--wb-")) {
                missingWbRef.add(m.group(1));
            }
        }

        assertTrue(declarations.size() >= 8,
                "theme.css 至少要有 8 条 --ya-/--ore- 覆盖声明，实际 " + declarations.size()
                        + " 条：" + declarations);
        assertTrue(missingWbRef.isEmpty(),
                "每条覆盖声明的注释都要写明对应的 --wb-* 变量，缺引用的：" + missingWbRef);
    }

    private static String readTheme() throws IOException {
        try (InputStream in = YumoAiThemeWiringTest.class.getClassLoader().getResourceAsStream(THEME_RESOURCE)) {
            assertNotNull(in, "要能读到主题资源：" + THEME_RESOURCE);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
