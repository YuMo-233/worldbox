package com.yumo233.worldbox.advisor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.net.SimSnapshot.ArmyInfo;
import com.yumo233.worldbox.net.SimSnapshot.CityInfo;
import com.yumo233.worldbox.net.SimSnapshot.PolityInfo;
import com.yumo233.worldbox.sim.Mission;
import org.junit.jupiter.api.Test;

class ColonyAdviceTest {
    @Test void hungerComesBeforeMustering() {
        String answer = ColonyAdvice.next(snapshot(74, -60, 7, "expand", List.of()), 1, 0, List.of());
        assertTrue(answer.contains("缺了 60") && answer.contains("暂缓征兵"));
        assertFalse(answer.contains("还差 241"));
    }

    @Test void woodlandAndWildlifeAreAdviceOnly() {
        assertTrue(ColonyAdvice.wildlifeQuestion("我们现在干什么好，周围好多动物，应该去有树的地方啊"));
        assertFalse(ColonyAdvice.wildlifeQuestion("派开拓队去林地"));
        var answer = ColonyAdvice.wildlife(snapshot(51, 1525, 5, "expand", List.of()), 1, List.of());
        assertTrue(answer.contains("未派队") && answer.contains("兵还差 3 人") && answer.contains("猎人"));
    }
    @Test
    void recommendsMusteringInTheCapitalForTheTrialOpening() {
        SimSnapshot snapshot = snapshot(51, 1525, 5, "expand", List.of());
        String advice = ColonyAdvice.describe(snapshot, 1, 0, List.of());

        assertTrue(advice.contains("「初城」（#2）当前 51 人、5 名驻军、存粮 1525"), advice);
        assertTrue(advice.contains("开拓要派 5 人护卫、至少留 3 人守城，出发前共需 8 名驻军。兵还差 3 人"), advice);
        assertTrue(advice.contains("人口门槛 50 人，已达标"), advice);
        assertTrue(advice.contains("迁出 7 人、携粮 35，母城至少留粮 88，粮库门槛 123，粮已够"), advice);
        assertTrue(advice.contains("征兵有 8 名驻军，扩张有 5 名"), advice);
        assertTrue(advice.contains("征兵至少需 50 人，扩张至少需 80 人（还差 29 人）"), advice);
        assertTrue(advice.contains("现在可以先把城策改成征兵"), advice);
        assertTrue(advice.contains("开拓队出发前保持征兵档"), advice);
        assertTrue(advice.contains("粮耗系数增加 10%（按当前人口，每日约从 40 增至 44）"), advice);
        assertTrue(advice.contains("人口增长系数下降 10%，分城基础冷却从 200 天增至 400 天"), advice);
        assertTrue(advice.contains("先发起开拓勘察"), advice);
    }

    @Test
    void respectsTheLatestActiveFloorAndReportsKnownBlockers() {
        ArmyInfo colony = new ArmyInfo(4, 1, 2, 20, 20, 5, 0, true);
        SimSnapshot snapshot = snapshot(49, 118, 7, "defend", List.of(colony));
        List<Mission> missions = List.of(
                floor(1, 2, Mission.State.ACTIVE, 14),
                floor(2, 2, Mission.State.ACTIVE, 9),
                floor(3, 2, Mission.State.PAUSED, 20),
                floor(4, 3, Mission.State.ACTIVE, 20),
                new Mission(5, 1, Mission.Type.EXPANSION, Mission.State.EN_ROUTE, 2, 20, 20, 0, 4, 5, ""));
        String advice = ColonyAdvice.describe(snapshot, 1, 2, missions);

        assertTrue(advice.contains("至少留 9 人守城，出发前共需 14 名驻军。兵还差 7 人"), advice);
        assertTrue(advice.contains("守城暂停自动分城，仍可直接下令开新城"), advice);
        assertTrue(advice.contains("人口门槛 50 人，还差 1 人"), advice);
        assertTrue(advice.contains("粮库门槛 119，还差 1"), advice);
        assertTrue(advice.contains("本国已有开拓队在外"), advice);
        assertTrue(advice.contains("母城出兵名额已用满"), advice);
        assertTrue(advice.contains("征兵至少需 90 人（还差 41 人），扩张至少需 140 人（还差 91 人）"), advice);
    }

    @Test
    void checksActualTroopsAndIgnoresFormerOwnersArmy() {
        ArmyInfo formerOwnersArmy = new ArmyInfo(4, 3, 2, 20, 20, 5, 0, true);
        SimSnapshot snapshot = snapshot(51, 123, 7, "muster", List.of(formerOwnersArmy));
        String advice = ColonyAdvice.describe(snapshot, 1, 2, null);

        assertTrue(advice.contains("生效的留守委托待核"), advice);
        assertTrue(advice.contains("本城已经在征兵，先等实际驻军补到 8 名"), advice);
        assertFalse(advice.contains("母城出兵名额已用满"), advice);
        assertEquals("请指定本国的一座现有城市，作为开拓队的出发城。",
                ColonyAdvice.describe(snapshot, 3, 2, List.of()));
    }

    private static Mission floor(int id, int cityId, Mission.State state, int troops) {
        return new Mission(id, 1, Mission.Type.GARRISON_FLOOR, state, cityId, 0, 0, troops, 0, id, "");
    }

    private static SimSnapshot snapshot(int population, int food, int troops, String policy, List<ArmyInfo> armies) {
        CityInfo city = new CityInfo(2, 1, "初城", 0, 0, population, food, troops, 70, 0, 2, 0, 16, policy);
        PolityInfo polity = new PolityInfo(1, "本国", 0, city.id(), 1, troops);
        return new SimSnapshot(1, 1, 512, 0, SimSnapshot.SELECT_NONE, 0,
                true, true, true, true, List.of(polity), List.of(city), armies);
    }
}
