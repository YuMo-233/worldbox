package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sim.SimAchievement;
import com.yumo233.worldbox.sim.SimEnding;
import com.yumo233.worldbox.sim.SimEventKind;
import com.yumo233.worldbox.sim.internal.SandboxSim;

/**
 * 终局结算 / 成就（Item 304）的单测：只测不碰 Minecraft 类的那部分 —— 排序截断规则、名册、
 * 淡出配色、状态存取。面板那层走云端截图（本机不占客户端槽）。
 */
class Item304EndingTest {

    @Test void compactScoreboardFitsFiveRowsAndScrollReachesTheLastAchievement() throws Exception {
        String css = java.nio.file.Files.readString(java.nio.file.Path.of("src/main/resources/worldbox/pages/hud/ending.css"));
        String compact = css.substring(css.lastIndexOf("@media (max-width: 520px)"));
        assertTrue(compact.contains(".wb-end .wb-end-srow { padding: 0 3px; height: 17px; min-height: 17px;"));
        assertTrue(compact.contains(".wb-end .wb-end-score-rows { gap: 0;"));
        assertTrue(css.contains(".wb-end .wb-end-ccity { font-size: 14px; }"));
        for (int height : new int[] {240, 360, 720}) {
            int viewport = EndingToastBand.panelMaxHeight(height);
            double fifthBottom = 4 + 24 + 2 + 18 + 5 * 17;
            assertTrue(fifthBottom <= viewport - 1);
            double content = fifthBottom + 145.5 + 7 * 22 + 4;
            double scroll = 0;
            for (int i = 0; i < 32; i++) scroll = EndingRows.scrollTarget(scroll, -1, content, viewport);
            assertEquals(viewport - 4, content - scroll - 4);
            assertTrue(content - scroll - 4 - 22 >= 0);
        }
    }

    // ---------------------------------------------------------------- 落位算式

    @Test
    void endingScrollReachesBothEndsWithoutOvershooting() {
        double target = 0;
        for (int step = 0; step < 100; step++) {
            target = EndingRows.scrollTarget(target, -1, 1371.5, 136);
        }
        assertEquals(1235.5, target);
        assertEquals(1215.5, EndingRows.scrollTarget(target, 1, 1371.5, 136));
        assertEquals(0, EndingRows.scrollTarget(target, 100, 1371.5, 136));
        assertEquals(0, EndingRows.scrollTarget(target, -1, 90, 136));
    }

    @Test
    void compactScoreboardKeepsFourthRowAndOneNoticeAboveTools() {
        int height = EndingToastBand.panelMaxHeight(240);
        assertEquals(38, EndingPanel.PANEL_TOP);
        assertTrue(height >= 132, "四行示例排名、列头和题头必须完整");
        assertEquals(1, EndingToastBand.rows(240, EndingPanel.PANEL_TOP, height));
        assertTrue(EndingPanel.PANEL_TOP + height + EndingToastBand.TOP_SAFE
                <= 240 - EndingHudSlot.TOAST_BOTTOM - EndingToastBand.ROW_PITCH);
        assertTrue(EndingHudSlot.TOAST_BOTTOM >= 38);
    }

    @Test
    @DisplayName("成就提示条数按视口高切：两档都挂得满三条，再矮就往下减")
    void toastRowsFitViewport() {
        assertEquals(CommandReceiptLines.MAX_VISIBLE,
                EndingToastBand.rows(480, EndingPanel.PANEL_TOP, EndingToastBand.panelMaxHeight(480)),
                "854×480 那条带子够挂满三条");
        assertEquals(CommandReceiptLines.MAX_VISIBLE,
                EndingToastBand.rows(360, EndingPanel.PANEL_TOP, EndingToastBand.panelMaxHeight(360)),
                "640×360 面板收矮后也挂得满三条");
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
    @DisplayName("成就名册固定 7 项，id 与语言键一一对应，顺序稳定")
    void catalogIsFixedFive() {
        assertEquals(7, AchievementCatalog.size());
        List<String> ids = List.of("world_united", "time_survivor", "great_city", "first_alliance", "war_victor",
                "land_surveyor", "plan_finisher");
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
    @DisplayName("淡出只动透明度：Java 不写颜色，底色 / 描边 / 文字色全在 ending.css 的 token 上")
    void toastStyleFades() {
        // Item 369 起这里不再有颜色：淡出 = 整个提示行一层 opacity，颜色唯一来源是 ending.css，
        // 谁把配色抄回 Java，EndingToastStyleTest 会直接红。
        assertEquals("1.000", EndingToastStyle.opacity(255), "满不透明");
        assertEquals("0.000", EndingToastStyle.opacity(0), "完全透明（行仍在，只是看不见）");
        assertEquals("1.000", EndingToastStyle.opacity(300), "超过 255 夹到 255");
        assertEquals("0.000", EndingToastStyle.opacity(-5), "负数夹到 0");
        assertEquals("0.502", EndingToastStyle.opacity(128), "128/255 ≈ 0.502");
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
    void realSnapshotReplacesPreviewAndResetsOnNewRoundOrDisconnect() {
        var sim = new SandboxSim(20261206L, 256);
        int one = sim.foundPolity("溪谷", 0xFFFF0000);
        int two = sim.foundPolity("林地", 0xFF0000FF);
        sim.foundCityForce(one, 20, 20, 300, "溪谷城");
        sim.foundCityForce(two, 180, 180, 80, "林地城");
        sim.setMaxGameDays(2);
        sim.setSpeed(1);
        try {
            SimClientState.reset();
            sim.tick();
            var running = packet(sim, SimSnapshot.PHASE_RUNNING);
            SimClientState.accept(running);
            assertNull(EndingClientState.ending());
            assertEquals(SimAchievement.COUNT, EndingClientState.achievements().size());
            EndingClientState.applyPreview(null, List.of());
            sim.tick();
            var ended = packet(sim, SimSnapshot.PHASE_ENDED);
            SimClientState.accept(ended);
            assertTrue(EndingClientState.isPreview());
            assertNull(EndingClientState.ending());
            EndingClientState.clearPreview();
            var result = EndingClientState.ending();
            assertTrue(result.timeUp());
            assertEquals("溪谷", result.victorName());
            assertEquals(2, result.day());
            assertEquals(sim.ending().topScore(), result.topScore());
            assertEquals(2, result.scoreboard().size());
            var top = sim.ending().scoreboard().getFirst();
            assertEquals(new EndingData.ScoreRow(1, one, "溪谷", top.score(), top.population(), 1),
                    result.scoreboard().getFirst());
            assertTrue(result.chronicle().stream().anyMatch(e -> e.kind().equals("city_founded")));
            assertEquals(2, EndingClientState.find(SimAchievement.TIME_SURVIVOR).unlockedDay());
            SimClientState.accept(running);
            assertNull(EndingClientState.ending());
            assertFalse(EndingClientState.unlocked(SimAchievement.TIME_SURVIVOR));
            SimClientState.accept(ended);
            assertEquals(result, EndingClientState.ending());
            SimClientState.reset();
            assertNull(EndingClientState.ending());
            assertTrue(EndingClientState.achievements().isEmpty());
            SimClientState.accept(ended);
            assertEquals(result, EndingClientState.ending());
        } finally {
            SimClientState.reset();
        }
    }

    private static SimSnapshot packet(SandboxSim sim, int phase) {
        var snapshot = SimSnapshot.from(sim.snapshot(), SimSnapshot.SELECT_NONE, 0, true, true, true, false,
                true, true, true, true, phase, List.of());
        return SimSnapshot.decode(snapshot.encode());
    }

    @Test
    void lastRealmUsesFrozenRivalAndChronicleEvenWithUnknownEvents() {
        long day = Integer.MAX_VALUE + 3L;
        var last = EndingData.from(new SimEnding(SimEnding.Kind.LAST_POLITY, day, 2, "林地", 1, "溪谷", 99,
                List.of(), List.of(new SimEnding.ChronicleRow(day, SimEventKind.ALLIANCE_FORMED.ordinal(), 2, "林地"),
                new SimEnding.ChronicleRow(day, 9999, 1, "溪谷"))));
        assertTrue(last.lastPolity());
        assertEquals("溪谷", last.lastRivalName());
        assertEquals(day, last.day());
        assertEquals(day, last.chronicle().getFirst().day());
        assertEquals("alliance", last.chronicle().getFirst().kind());
        assertEquals("", last.chronicle().getLast().kind());
        assertEquals("", EndingData.eventKey(-1));
        assertNull(EndingData.from(new SimEnding(SimEnding.Kind.TIME_UP, 1, 0, "", 0, "", 0, List.of(), List.of())));
    }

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
