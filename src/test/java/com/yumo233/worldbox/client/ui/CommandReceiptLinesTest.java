package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 命令回执队列的单测（Item 255）：上限、淘汰、淡出时机。
 *
 * <p>只测纯状态 {@link CommandReceiptLines}：时间由调用方喂进来，不碰 Minecraft、
 * 不碰网络，单测里换个假时钟就能逐条验。</p>
 */
class CommandReceiptLinesTest {

    @Test
    @DisplayName("最多同时挂 3 条：再来新的挤掉最旧的，留下最新的三条")
    void keepsOnlyTheNewestThree() {
        CommandReceiptLines lines = new CommandReceiptLines();
        for (int i = 0; i < 5; i++) {
            lines.push("回执 " + i, i % 2 == 0, 1000L + i * 100L);
        }
        List<CommandReceiptLines.Line> visible = lines.visible(5000L);
        assertEquals(3, visible.size(), "超过 3 条必须把最旧的挤掉");
        assertEquals("回执 2", visible.get(0).text(), "留下的是从第 3 条开始的三条");
        assertEquals("回执 4", visible.get(2).text(), "最新的一条压在最后");
    }

    @Test
    @DisplayName("压到上限后顺序不变：按出生先后排列，旧的在上")
    void visibleOrderIsBirthOrder() {
        CommandReceiptLines lines = new CommandReceiptLines();
        lines.push("a", true, 100L);
        lines.push("b", true, 200L);
        lines.push("c", true, 300L);
        List<CommandReceiptLines.Line> visible = lines.visible(1000L);
        assertEquals(List.of("a", "b", "c"), visible.stream().map(CommandReceiptLines.Line::text).toList());
    }

    @Test
    @DisplayName("活够 6 秒的回执过期，自己从屏幕上消失")
    void expiredLinesArePruned() {
        CommandReceiptLines lines = new CommandReceiptLines();
        lines.push("新鲜的", true, 5000L);
        lines.push("过期的", true, 0L);
        List<CommandReceiptLines.Line> visible = lines.visible(CommandReceiptLines.LIFETIME_MILLIS);
        assertEquals(1, visible.size(), "活满寿命的那条不该还在屏上");
        assertEquals("新鲜的", visible.get(0).text(), "留下的是没过期的那条");
    }

    @Test
    @DisplayName("越过淡出段但还没到寿命的：透明度按比例往下走")
    void alphaFadesOnlyAtTheTail() {
        assertTrue(CommandReceiptLines.alpha(1000L, 0L) == 255, "刚出生是满的");
        long fadeStart = CommandReceiptLines.LIFETIME_MILLIS - CommandReceiptLines.FADE_MILLIS;
        assertTrue(CommandReceiptLines.alpha(fadeStart, 0L) == 255, "淡出段起点还没开始淡");
        int mid = CommandReceiptLines.alpha(fadeStart + 400L, 0L);
        assertTrue(mid < 255 && mid > 0, "淡出中段必须介于 0 和 255 之间，实际 " + mid);
        assertTrue(CommandReceiptLines.alpha(CommandReceiptLines.LIFETIME_MILLIS, 0L) == 0, "到寿命彻底不可见");
    }

    @Test
    @DisplayName("空文案与纯空白不进队列：不能把空行顶在屏幕上")
    void blankTextIsDropped() {
        CommandReceiptLines lines = new CommandReceiptLines();
        lines.push(null, true, 0L);
        lines.push("   \n  ", false, 0L);
        assertTrue(lines.isEmpty(), "空文案不该占位");
        lines.push("有内容的", true, 0L);
        assertFalse(lines.isEmpty(), "正常内容还是要收");
    }

    @Test
    @DisplayName("回执的成败只影响颜色，不影响排队与寿命")
    void okOnlyAffectsColour() {
        CommandReceiptLines lines = new CommandReceiptLines();
        lines.push("成功的", true, 0L);
        lines.push("失败的", false, 0L);
        List<CommandReceiptLines.Line> visible = lines.visible(100L);
        assertTrue(visible.get(0).ok(), "第一条是成功");
        assertFalse(visible.get(1).ok(), "第二条是失败");
        assertEquals(2, visible.size(), "成败不影响条数");
    }
}
