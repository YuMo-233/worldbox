package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 终局结算 / 成就（Item 304）的单测：只测不碰 Minecraft 类的那部分 —— 排序截断规则、名册、
 * 淡出配色、状态存取。面板那层走云端截图（本机不占客户端槽）。
 */
class Item304EndingTest {

    // ---------------------------------------------------------------- 落位算式

    @Test
    @DisplayName("成就提示条数按视口高切：两档都挂得满三条，再矮就往下减")
    void toastRowsFitViewport() {
        assertEquals(CommandReceiptLines.MAX_VISIBLE,
                EndingToastBand.rows(480, EndingPanel.PANEL_TOP, EndingToastBand.panelMaxHeight(480)),
                "854×480 那条带子够挂满三条");
        assertEquals(CommandReceiptLines.MAX_VISIBLE,
                EndingToastBand.rows(360, EndingPanel.PANEL_TOP, EndingToastBand.panelMaxHeight(360)),
                "640×360 面板收矮（maxHeight=215）之后也挂得满三条");
        // 老口径留个对照：面板还按 256 摆的时候，640 档只剩 22px，一条都画不顺
        assertEquals(1, EndingToastBand.rows(360, EndingPanel.PANEL_TOP, EndingPanel.PANEL_MAX_HEIGHT),
                "面板不随视口收的时候，640×360 只够一条 —— 这就是要收的理由");
        // 面板有 MIN_PANEL_HEIGHT 兜底，再矮也不会继续缩 —— 那一档靠「一条都挂不下」收场
        assertEquals(0, EndingToastBand.rows(210, EndingPanel.PANEL_TOP, EndingToastBand.panelMaxHeight(210)),
                "视口矮到面板缩到底了，提示一条都挂不下，宁可不画");
    }

    @Test
    @DisplayName("结算面板下沿给快捷栏留出带子：两档都停在快捷栏上沿之上，小视口还得留出三条提示")
    void panelLeavesBandForHotbar() {
        for (int vh : new int[] {480, 360}) {
            int panelBottom = EndingPanel.PANEL_TOP + EndingToastBand.panelMaxHeight(vh);
            assertTrue(panelBottom < vh - OverlayBudget.VANILLA_HOTBAR_HEIGHT,
                    vh + " 档：结算面板必须停在快捷栏上沿之上");
            assertTrue(panelBottom + EndingToastBand.TOP_SAFE
                            + CommandReceiptLines.MAX_VISIBLE * EndingToastBand.ROW_PITCH
                    <= vh - OverlayBudget.VANILLA_HOTBAR_HEIGHT - EndingToastBand.BOTTOM_SAFE,
                    vh + " 档：面板下沿到快捷栏之间要放得下三条提示（不留就得少挂提示）");
        }
        assertEquals(EndingPanel.PANEL_MAX_HEIGHT, EndingToastBand.panelMaxHeight(480),
                "大视口不能缩：上限就是 CSS 里那 256");
        assertTrue(EndingToastBand.panelMaxHeight(360) < EndingPanel.PANEL_MAX_HEIGHT,
                "640×360 必须比 256 矮，否则三条提示挤不进那条带子");
        assertEquals(EndingPanel.MIN_PANEL_HEIGHT, EndingToastBand.panelMaxHeight(200),
                "再矮也不缩到连标题都放不下，靠少挂提示过日子");
    }

    // ---------------------------------------------------------------- EndingRows

    @Test
    @DisplayName("积分榜按 rank 升序排，rank 相同时保持原顺序（稳定排序）")
    void scoreboardSortsByRank() {
        EndingData.ScoreRow row3 = new EndingData.ScoreRow(3, 3, "丙", 100, 10, 1);
        EndingData.ScoreRow row1 = new EndingData.ScoreRow(1, 1, "甲", 300, 30, 3);
        EndingData.ScoreRow row1b = new EndingData.ScoreRow(1, 5, "戊", 250, 25, 2);
        List<EndingData.ScoreRow> sorted = EndingRows.scoreboard(List.of(row3, row1, row1b));
        assertEquals(3, sorted.size());
        assertEquals("甲", sorted.get(0).name());
        assertEquals("戊", sorted.get(1).name(), "同 rank 保持原顺序");
        assertEquals("丙", sorted.get(2).name());
    }

    @Test
    @DisplayName("积分榜超过 8 行只画前 8 行，截掉的条数报给面板写「另有 N 国未列出」")
    void scoreboardTruncatesAtEight() {
        List<EndingData.ScoreRow> rows = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            rows.add(new EndingData.ScoreRow(i + 1, i + 1, "国" + i, 100 - i, 10, 1));
        }
        List<EndingData.ScoreRow> kept = EndingRows.scoreboard(rows);
        assertEquals(EndingRows.SCOREBOARD_LIMIT, kept.size(), "画行数必须被截断到上限");
        assertEquals("国0", kept.get(0).name(), "留下的必须是排名最前的");
        assertEquals(4, EndingRows.scoreboardHidden(rows), "截掉 4 条要报出来");
        assertEquals(0, EndingRows.scoreboardHidden(kept), "没截就不报");
    }

    @Test
    @DisplayName("null 行不炸：输入里夹 null 就当它不在")
    void nullRowsAreSkipped() {
        List<EndingData.ScoreRow> rows = new ArrayList<>();
        rows.add(null);
        rows.add(new EndingData.ScoreRow(2, 2, "乙", 50, 5, 1));
        rows.add(null);
        rows.add(new EndingData.ScoreRow(1, 1, "甲", 99, 9, 2));
        List<EndingData.ScoreRow> kept = EndingRows.scoreboard(rows);
        assertEquals(2, kept.size());
        assertEquals("甲", kept.get(0).name());
        assertEquals(0, EndingRows.scoreboardHidden(rows));
        assertEquals(0, EndingRows.scoreboard(List.of()).size());
    }

    @Test
    @DisplayName("年表按 day 升序排，只留前 50 条（契约上限），原始条数另报")
    void chronicleSortsAndTruncates() {
        List<EndingData.ChronicleRow> rows = new ArrayList<>();
        for (int i = 0; i < 60; i++) {
            rows.add(new EndingData.ChronicleRow(59 - i, "k", 1, "国" + (59 - i)));
        }
        List<EndingData.ChronicleRow> kept = EndingRows.chronicle(rows);
        assertEquals(EndingRows.CHRONICLE_LIMIT, kept.size());
        assertEquals(0, kept.get(0).day(), "最早的排第一");
        assertEquals(49, kept.get(kept.size() - 1).day());
        assertEquals(60, EndingRows.chronicleTotal(rows));
        assertEquals(0, EndingRows.chronicleTotal(null));
    }

    // ---------------------------------------------------------------- AchievementCatalog

    @Test
    @DisplayName("成就名册固定 5 项，id 与语言键一一对应，顺序稳定")
    void catalogIsFixedFive() {
        assertEquals(5, AchievementCatalog.size());
        List<String> ids = List.of("world_united", "time_survivor", "great_city", "first_alliance", "war_victor");
        for (int i = 0; i < ids.size(); i++) {
            String id = ids.get(i);
            assertEquals(id, AchievementCatalog.entries().get(i).id(), "第 " + i + " 项 id 不对");
            assertTrue(AchievementCatalog.known(id), "名册里必须有它");
            assertEquals(i, AchievementCatalog.indexOf(id), "indexOf 与 entries 顺序要一致");
            assertEquals("worldbox.ach." + id, AchievementCatalog.nameKey(id));
        }
        assertFalse(AchievementCatalog.known("not_a_real_achievement"));
        assertEquals(-1, AchievementCatalog.indexOf("not_a_real_achievement"));
        assertNull(AchievementCatalog.nameKey("not_a_real_achievement"));
    }

    // ---------------------------------------------------------------- EndingToastStyle

    @Test
    @DisplayName("淡出配色：满不透明是正文字色，完全透明融进底衬；底色始终带 alpha")
    void toastStyleFades() {
        // 数值 = ending.css 的 --wb-color-text-primary / --wb-color-bg-raised / --wb-color-accent-success，
        // 出处与同步规则见 EndingToastStyle 顶部常量块，两处一致性由 EndingToastStyleTest 钉住。
        assertEquals("#2B2419", EndingToastStyle.textColor(255), "满不透明就是正文色");
        assertEquals("#FDFAF2", EndingToastStyle.textColor(0), "完全透明要融进底衬，视觉上消失");
        assertEquals("rgba(253, 250, 242, 0.86)", EndingToastStyle.background(255));
        assertEquals("rgba(253, 250, 242, 0.00)", EndingToastStyle.background(0));
        assertTrue(EndingToastStyle.borderColor(255).startsWith("rgba(47, 107, 58, 0.45)"));
        assertEquals("#2B2419", EndingToastStyle.textColor(300), "超过 255 夹到 255");
        assertEquals("#FDFAF2", EndingToastStyle.textColor(-5), "负数夹到 0");
    }

    @Test
    @DisplayName("成就提示寿命跟命令回执同一条规则：前半程满不透明、最后 800 毫秒渐隐、过 6 秒消失")
    void toastLifetimeMatchesReceipts() {
        long born = 1000L;
        assertEquals(255, CommandReceiptLines.alpha(born + 1000L, born), "1 秒时满不透明");
        assertEquals(255, CommandReceiptLines.alpha(born + 5000L, born), "淡出起点之前仍是 255");
        int mid = CommandReceiptLines.alpha(born + 5500L, born);
        assertTrue(mid > 0 && mid < 255, "寿命末尾透明度在往下走：" + mid);
        assertEquals(0, CommandReceiptLines.alpha(born + 6000L, born), "到寿命整条消失");
        CommandReceiptLines lines = new CommandReceiptLines();
        lines.push("成就达成：大城", true, born);
        assertEquals(1, lines.visible(born + 1000L).size(), "刚弹出要马上看得见");
        assertEquals(0, lines.visible(born + 7000L).size(), "过寿命的行被清掉");
    }

    // ---------------------------------------------------------------- EndingClientState

    @Test
    @DisplayName("状态存取：accept 灌真数据、reset 清干净；成就只认名册里的 id")
    void stateStoresData() {
        try {
            EndingClientState.reset();
            assertNull(EndingClientState.ending());
            assertTrue(EndingClientState.achievements().isEmpty());

            EndingData data = new EndingData(EndingData.KIND_LAST_POLITY, 137, 1, "甲", 2, "乙", 0, List.of(), List.of());
            EndingClientState.accept(data, List.of(
                    new AchievementInfo("world_united", true, 137),
                    new AchievementInfo("first_alliance", true, 20),
                    new AchievementInfo("ghost_id", true, 1)));
            assertEquals(data, EndingClientState.ending());
            assertEquals(2, EndingClientState.unlockedCount(), "成就列表只数名册里的：3 条里 1 条是噪音");
            assertTrue(EndingClientState.unlocked("world_united"));
            assertFalse(EndingClientState.unlocked("ghost_id"), "名册外的 id 不算达成");
            assertFalse(EndingClientState.unlocked("time_survivor"), "没收到就是没达成，不编天数");
            assertEquals(2, EndingClientState.unlockedIds().size());
            String catalog = EndingClientState.describeCatalog();
            assertTrue(catalog.contains("world_united=已达成"), catalog);
            assertTrue(catalog.contains("time_survivor=未达成"), catalog);

            EndingClientState.applyPreview(null, List.of());
            assertTrue(EndingClientState.isPreview());
            EndingClientState.clearPreview();
            assertFalse(EndingClientState.isPreview());
        } finally {
            EndingClientState.reset();
        }
    }

    @Test
    @DisplayName("夹具期间不吞真数据：accept 在 preview 开着时不生效（截图不被换屏）")
    void previewDoesNotEatRealData() {
        try {
            EndingClientState.reset();
            EndingData real = new EndingData(EndingData.KIND_TIME_UP, 300, 1, "甲", 0, "", 980, List.of(), List.of());
            EndingClientState.accept(real, List.of());
            assertEquals(EndingData.KIND_TIME_UP, EndingClientState.ending().kind());

            EndingData preview = new EndingData(EndingData.KIND_LAST_POLITY, 137, 1, "甲", 2, "乙", 0, List.of(), List.of());
            EndingClientState.applyPreview(preview, List.of());
            EndingClientState.accept(new EndingData(EndingData.KIND_LAST_POLITY, 999, 1, "甲", 2, "乙", 0, List.of(), List.of()), List.of());
            assertEquals(137, EndingClientState.ending().day(), "夹具在跑时真数据得先放着");
            assertTrue(EndingClientState.unlockedIds().isEmpty());
        } finally {
            EndingClientState.reset();
        }
    }
}
