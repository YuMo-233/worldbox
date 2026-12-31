package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sim.SimEnding;
import com.yumo233.worldbox.sim.SimEventKind;
import com.yumo233.worldbox.sim.internal.SandboxSim;

class Item304EndingTest {

    @Test void compactScoreboardFitsFiveRowsAndScrollReachesTheChronicle() throws Exception {
        String css = Files.readString(Path.of("src/main/resources/worldbox/pages/hud/ending.css"));
        String compact = css.substring(css.lastIndexOf("@media (max-width: 520px)"));
        assertTrue(compact.contains(".wb-end .wb-end-srow { padding: 0 3px; height: 17px; min-height: 17px;"));
        assertTrue(compact.contains(".wb-end .wb-end-score-rows { gap: 0;"));
        assertTrue(css.contains(".wb-end .wb-end-ccity { font-size: 14px; }"));
        for (int height : new int[] {240, 360, 720}) {
            int viewport = EndingPanel.maxHeight(height);
            double fifthBottom = 4 + 24 + 2 + 18 + 5 * 17;
            assertTrue(fifthBottom <= viewport - 1);
            double content = fifthBottom + 145.5;
            double scroll = 0;
            for (int i = 0; i < 32; i++) scroll = EndingRows.scrollTarget(scroll, -1, content, viewport);
            assertEquals(viewport - 4, content - scroll - 4);
        }
    }

    @Test
    void retiredPagesAndTranslationsAreAbsent() throws Exception {
        String pages = "worldbox/pages/hud/";
        for (String page : List.of("achievements.html", "ach-toast.html")) {
            assertNull(getClass().getClassLoader().getResource(pages + page));
            assertFalse(HudResources.UI_FILES.contains(page));
        }
        for (String page : List.of("ending.html", "ending.css", "maplayer.html")) {
            assertNotNull(getClass().getClassLoader().getResource(pages + page));
            assertTrue(HudResources.UI_FILES.contains(page));
        }
        String ending = Files.readString(Path.of("src/main/resources", pages, "ending.html"));
        for (String id : List.of("ending-victor", "ending-rival", "ending-score-rows", "ending-chronicle-rows")) {
            assertTrue(ending.contains("id=\"" + id + "\""));
        }
        assertFalse(ending.contains("ending-ach"));
        for (String language : List.of("en_us.json", "zh_cn.json")) {
            String text = Files.readString(Path.of("src/main/resources/assets/worldbox/lang", language));
            assertFalse(text.contains("worldbox.key.realm_map"));
            assertFalse(text.contains("worldbox.map."));
            assertFalse(text.contains("worldbox.ach."));
            assertTrue(text.contains("worldbox.ending.title"));
        }
    }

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

    @Test
    void realSnapshotArrivesDuringEmptyPreviewAndClearsOnReset() {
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
            EndingClientState.applyPreview(null);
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
            SimClientState.accept(running);
            assertNull(EndingClientState.ending());
            SimClientState.accept(ended);
            assertEquals(result, EndingClientState.ending());
            EndingClientState.applyPreview(result);
            SimClientState.reset();
            assertNull(EndingClientState.ending());
            assertFalse(EndingClientState.isPreview());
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
}
