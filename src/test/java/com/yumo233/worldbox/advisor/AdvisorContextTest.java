package com.yumo233.worldbox.advisor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.net.SimSnapshot.ArmyInfo;
import com.yumo233.worldbox.net.SimSnapshot.CityInfo;
import com.yumo233.worldbox.net.SimSnapshot.EventInfo;
import com.yumo233.worldbox.net.SimSnapshot.PolityInfo;
import com.yumo233.worldbox.net.SimSnapshot.StanceInfo;
import com.yumo233.worldbox.sim.Stance;

/**
 * {@link AdvisorContext} 的组装测试（工单 §2，G251）。
 *
 * <p>四条主线：空快照、城多到要折行、没有军队、没有事件。另外顺手把「总量 ≤ 1200 字」
 * 和关系文案钉住 —— 这两条一破，模型每轮就开始吃垃圾。</p>
 */
class AdvisorContextTest {

    private static final int SELF = 1;

    @Test
    void emptySnapshotSaysNotInGame() {
        assertEquals(AdvisorContext.NOT_IN_GAME, AdvisorContext.build(null, SELF));
        // 快照在、但没有自己的王国（还没落座 / UUID 对不上）也是同一句
        assertEquals(AdvisorContext.NOT_IN_GAME, AdvisorContext.build(
                snapshot(List.of(new PolityInfo(9, "别人", 0xFF00FF00, 1, 1, 10)),
                        List.of(), List.of(), List.of(), List.of()),
                SELF));
    }

    @Test
    void moreThanTwelveCitiesFoldsIntoOneLine() {
        List<CityInfo> cities = new ArrayList<>();
        for (int i = 1; i <= 15; i++) {
            cities.add(new CityInfo(i, SELF, "城" + i, i * 4, i * 3, 100 + i, 50, 10, 60, 1, 0, 30, 4,
                    i % 2 == 0 ? "muster" : "defend"));
        }
        String text = AdvisorContext.build(snapshot(
                List.of(new PolityInfo(SELF, "我方", 0xFFFF0000, 1, 15, 150)),
                cities, List.of(), List.of(), List.of()), SELF);

        assertTrue(text.contains("第 42 天"), "应带天数，实际：" + text);
        assertTrue(text.contains("阶段 RUNNING"), "应带阶段，实际：" + text);
        assertTrue(text.contains("我是「我方」(#1)：15 城"), "应带自己的城数，实际：" + text);
        // 前 12 座逐个列出
        assertTrue(text.contains("#1 城1"), "第 1 座应列出，实际：" + text);
        assertTrue(text.contains("#12 城12"), "第 12 座应列出，实际：" + text);
        // 第 13 座起折成一行
        assertFalse(text.contains("#13 城13"), "第 13 座不该展开，实际：" + text);
        assertTrue(text.contains("另 3 座：总人口 " + (113 + 114 + 115) + " 总兵 " + (10 * 3)),
                "折行应报剩下几座的总人口 / 总兵，实际：" + text);
        assertTrue(text.contains("城策 征兵"), "城策要翻成中文，实际：" + text);
        assertTrue(text.length() <= AdvisorContext.MAX_CHARS + 1, "总量不该超上限，实际 " + text.length());
    }

    @Test
    void noArmiesMeansNoArmyLine() {
        String text = AdvisorContext.build(snapshot(
                List.of(new PolityInfo(SELF, "我方", 0xFFFF0000, 1, 1, 10)),
                List.of(new CityInfo(1, SELF, "首府", 10, 10, 100, 50, 10, 60, 1, 0, 30, 4)),
                List.of(), List.of(), List.of()), SELF);

        assertFalse(text.contains("在外军队"), "没军队就不该有这一行，实际：" + text);

        String withArmy = AdvisorContext.build(snapshot(
                List.of(new PolityInfo(SELF, "我方", 0xFFFF0000, 1, 1, 10)),
                List.of(new CityInfo(1, SELF, "首府", 10, 10, 100, 50, 10, 60, 1, 0, 30, 4)),
                List.of(new ArmyInfo(7, SELF, 1, 12, 13, 33, 0, false)),
                List.of(), List.of()), SELF);
        assertTrue(withArmy.contains("在外军队：#7 兵力 33 驻守"), "驻守要写清楚，实际：" + withArmy);
    }

    @Test
    void noEventsMeansNoEventLine() {
        String text = AdvisorContext.build(snapshot(
                List.of(new PolityInfo(SELF, "我方", 0xFFFF0000, 1, 1, 10)),
                List.of(new CityInfo(1, SELF, "首府", 10, 10, 100, 50, 10, 60, 1, 0, 30, 4)),
                List.of(), List.of(), List.of()), SELF);

        assertFalse(text.contains("最近事件"), "没事件就不该有这一行，实际：" + text);
    }

    @Test
    void diplomacyAndEventsUsePlainChinese() {
        List<EventInfo> events = new ArrayList<>();
        for (int i = 0; i < 14; i++) {
            events.add(new EventInfo(i + 1, 30 + i, 0, SELF, 2, 0, 0, "worldbox.event.test",
                    List.of("参数" + i)));
        }
        String text = AdvisorContext.build(snapshot(
                List.of(new PolityInfo(SELF, "我方", 0xFFFF0000, 1, 1, 10),
                        new PolityInfo(2, "敌国", 0xFF0000FF, 2, 1, 20)),
                List.of(new CityInfo(1, SELF, "首府", 10, 10, 100, 50, 10, 60, 1, 0, 30, 4)),
                List.of(),
                events,
                List.of(new StanceInfo(1, 2, Stance.WAR.ordinal(), 0))), SELF);

        assertTrue(text.contains("各国：#2 敌国"), "应列出别的国家，实际：" + text);
        assertTrue(text.contains("战争中"), "开战要认出来，实际：" + text);
        // 只留最近 10 条：序号 5..14 在
        assertTrue(text.contains("[第43天]"), "第 14 条（day 43）应在，实际：" + text);
        assertFalse(text.contains("[第30天]"), "最老的 4 条应被截掉，实际：" + text);
    }

    // ---------------------------------------------------------------- 工具

    private static SimSnapshot snapshot(List<PolityInfo> polities, List<CityInfo> cities,
            List<ArmyInfo> armies, List<EventInfo> events, List<StanceInfo> stances) {
        return new SimSnapshot(42L, 2, 1024, 1234L, SimSnapshot.SELECT_NONE, 0,
                true, true, true, false, true, true, true, true, 4,
                polities, cities, armies, events, SimSnapshot.PHASE_RUNNING, stances, List.of(), List.of());
    }
}
