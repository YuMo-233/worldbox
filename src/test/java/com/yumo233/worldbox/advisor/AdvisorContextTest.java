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
 * {@link AdvisorContext} 的组装测试（工单 §2，G251 / G435~G437）。
 *
 * <p>四条主线：空快照、城多到要折行、没有军队、没有事件。另外把「世界合计与各国人口」、
 * 「总量 ≤ 1400 字」和关系文案钉住 —— 这几条一破，模型每轮就开始吃垃圾。</p>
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
    void worldTotalsComeFromCities() {
        List<CityInfo> cities = List.of(
                city(1, SELF, "甲城", 120),
                city(2, SELF, "乙城", 80),
                city(3, 2, "丙城", 200),
                city(4, 3, "丁城", 300));

        String text = AdvisorContext.build(snapshot(
                List.of(new PolityInfo(SELF, "我方", 0xFFFF0000, 1, 2, 20),
                        new PolityInfo(2, "黄沙联盟", 0xFF00FF00, 3, 1, 5),
                        new PolityInfo(3, "北国", 0xFF0000FF, 4, 1, 6)),
                cities, List.of(), List.of(), List.of()), SELF);

        int worldCityCount = cities.size();
        int worldPopulation = 0;
        int selfPopulation = 0;
        for (CityInfo c : cities) {
            worldPopulation += c.population();
            if (c.polityId() == SELF) {
                selfPopulation += c.population();
            }
        }

        assertTrue(text.contains("世界：共 " + worldCityCount + " 座城、" + worldPopulation
                        + " 人、3 个国；我占 2 座、" + selfPopulation + " 人"),
                "世界合计应等于各城之和对，实际：" + text);
    }

    @Test
    void polityPopulationSumsThatPolitysCities() {
        List<CityInfo> cities = List.of(
                city(1, SELF, "甲城", 120),
                city(2, 2, "乙城", 200),
                city(3, 2, "丙城", 300),
                city(4, 3, "丁城", 400));

        String text = AdvisorContext.build(snapshot(
                List.of(new PolityInfo(SELF, "我方", 0xFFFF0000, 1, 1, 10),
                        new PolityInfo(2, "黄沙联盟", 0xFF00FF00, 3, 2, 55),
                        new PolityInfo(3, "北国", 0xFF0000FF, 4, 1, 6)),
                cities, List.of(), List.of(), List.of()), SELF);

        int enemyPopulation = 0;
        for (CityInfo c : cities) {
            if (c.polityId() == 2) {
                enemyPopulation += c.population();
            }
        }

        assertTrue(text.contains("各国：#2 黄沙联盟，城 2，人 " + enemyPopulation + "，兵 55"),
                "某国人口应等于该国各城之和对，实际：" + text);
    }

    @Test
    void tenPolitiesFortyCitiesStayUnderLimit() {
        List<PolityInfo> polities = new ArrayList<>();
        List<CityInfo> cities = new ArrayList<>();
        int cityId = 1;
        for (int polityId = 1; polityId <= 10; polityId++) {
            polities.add(new PolityInfo(polityId, polityId == SELF ? "我方" : "国" + polityId,
                    0xFF000000 + polityId, cityId, 4, 40));
            for (int i = 0; i < 4; i++) {
                int id = cityId++;
                cities.add(city(id, polityId, "城市" + id, 100 + id));
            }
        }
        List<EventInfo> events = new ArrayList<>();
        String longText = "风调雨顺".repeat(60);
        for (int i = 0; i < 10; i++) {
            events.add(new EventInfo(i + 1, 20 + i, 0, SELF, 2, 0, 0, "worldbox.event.test",
                    List.of(longText)));
        }

        String text = AdvisorContext.build(snapshot(polities, cities, List.of(), events, List.of()), SELF);

        assertEquals(40, cities.size());
        assertTrue(text.length() <= 1400, "10 国 40 城上下文应 ≤ 1400 字，实际 " + text.length());
        // 超长先砍最旧的事件：最新一条在，最老一条被砍
        assertTrue(text.contains("[第29天]"), "最新事件应保留，实际：" + text);
        assertFalse(text.contains("[第20天]"), "最旧事件应先被砍，实际：" + text);
    }

    @Test
    void overlongCityDetailsFoldToFit() {
        List<CityInfo> cities = new ArrayList<>();
        String longName = "长".repeat(200);
        for (int i = 1; i <= 20; i++) {
            cities.add(city(i, SELF, longName + i, 100 + i));
        }

        String text = AdvisorContext.build(snapshot(
                List.of(new PolityInfo(SELF, "我方", 0xFFFF0000, 1, 20, 200)),
                cities, List.of(), List.of(), List.of()), SELF);

        assertTrue(text.length() <= 1400, "城明细过长时也应收进 1400 字，实际 " + text.length());
        assertTrue(text.contains(" 座：总人口 ") && text.contains(" 总兵 "),
                "砍掉的城明细应并进「另 N 座」折叠行，实际：" + text);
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


    @Test
    void worldOverviewHasWorldTotalsAndOneLinePerPolity() {
        // 与云端 seed 20261206 的世界同形：3 国、18 城、共 1027 人，我占 6 座 345 人
        List<PolityInfo> polities = List.of(
                new PolityInfo(SELF, "我方", 0xFFFF0000, 1, 6, 12),
                new PolityInfo(2, "黄沙联盟", 0xFF00FF00, 7, 6, 12),
                new PolityInfo(3, "北国", 0xFF0000FF, 13, 6, 12));
        List<CityInfo> cities = new ArrayList<>();
        int[] populations = {57, 57, 57, 58, 58, 58, 57, 57, 58, 58, 58, 57, 56, 56, 56, 56, 57, 56};
        for (int i = 0; i < 18; i++) {
            cities.add(city(i + 1, polities.get(i / 6).id(), "城" + (i + 1), populations[i]));
        }
        // #1 与 #2 已在打：态度那列要认出来
        List<StanceInfo> stances = List.of(new StanceInfo(SELF, 2, Stance.WAR.ordinal(), 0));
        SimSnapshot snap = snapshot(polities, cities, List.of(), List.of(), stances);

        String text = AdvisorContext.worldOverview(snap, SELF);

        assertTrue(text.startsWith("世界总览：共 18 座城、1027 人、3 个国，总兵 36；我占 6 座、345 人"),
                "合计行要跟上下文「世界」行同口径，实际：" + text);
        assertTrue(text.contains("各国：#1 我方（我），城 6，人 345，兵 12"), "自己那一行要标（我）：" + text);
        assertTrue(text.contains("各国：#2 黄沙联盟，城 6，人 345，兵 12 战争中"), "别国行要带态度：" + text);
        assertTrue(text.contains("各国：#3 北国，城 6，人 337，兵 12 和平"), "没开打的国写和平：" + text);
        // 各国那行的兵加起来要正好等于合计的总兵（模型会自己加，两套数就穿帮）
        int rowTroops = 0;
        for (PolityInfo p : polities) {
            rowTroops += p.totalTroops();
        }
        assertTrue(text.contains("总兵 " + rowTroops), "总兵应等于各国兵之和：" + text);
        assertTrue(text.length() <= AdvisorTools.MAX_BULK_REPLY_CHARS,
                "三国总览不该超工具回执上限，实际 " + text.length());
    }

    @Test
    void worldOverviewNeedsAGame() {
        assertEquals(AdvisorContext.NOT_IN_GAME, AdvisorContext.worldOverview(null, SELF));
        assertEquals(AdvisorContext.NOT_IN_GAME, AdvisorContext.worldOverview(snapshot(
                List.of(new PolityInfo(9, "别人", 0xFF00FF00, 1, 1, 10)),
                List.of(), List.of(), List.of(), List.of()), SELF));
    }

    // ---------------------------------------------------------------- 工具

    private static CityInfo city(int id, int polityId, String name, int population) {
        return new CityInfo(id, polityId, name, id * 4, id * 3, population, 50, 10, 60, 1, 0, 30, 4, "defend");
    }

    private static SimSnapshot snapshot(List<PolityInfo> polities, List<CityInfo> cities,
            List<ArmyInfo> armies, List<EventInfo> events, List<StanceInfo> stances) {
        return new SimSnapshot(42L, 2, 1024, 1234L, SimSnapshot.SELECT_NONE, 0,
                true, true, true, false, true, true, true, true, 4,
                polities, cities, armies, events, SimSnapshot.PHASE_RUNNING, stances, List.of(), List.of());
    }
}
