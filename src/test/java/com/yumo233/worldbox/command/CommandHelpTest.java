package com.yumo233.worldbox.command;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Locale;

import org.junit.jupiter.api.Test;

/**
 * Item 324：帮助正文（{@link CommandHelp}）是<b>玩家该看的命令表</b>，
 * 画面调试旋钮（pixel / sprite / shade）一律不写进来。
 *
 * <p>钉的是「玩家敲 {@code /worldbox} 第一屏候选里混着调试项」这个观感问题：
 * 帮助正文里出现这些词，等于在文档层面把调试旋钮当日常命令推荐出去。</p>
 */
class CommandHelpTest {

    private static final List<String> DEBUG_WORDS = List.of("pixel", "sprite", "shade");

    @Test
    void helpBodyDoesNotMentionDebugKnobs() {
        for (String line : CommandHelp.LINES) {
            String lower = line.toLowerCase(Locale.ROOT);
            for (String word : DEBUG_WORDS) {
                assertFalse(lower.contains(word), "帮助正文不该出现调试旋钮「" + word + "」：" + line);
            }
        }
    }

    @Test
    void helpBodyListsThePlayerFacingCommands() {
        // 玩家能看懂「该敲什么」的最低保障：进沙盘、上帝视角、速度档、帮助本身。
        String text = CommandHelp.text();
        for (String token : List.of("/worldbox enter", "/worldbox leave", "/worldbox god",
                "/worldbox speed", "/worldbox help")) {
            assertTrue(text.contains(token), "帮助正文该列 " + token);
        }
    }
}
