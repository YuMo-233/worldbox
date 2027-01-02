package com.yumo233.worldbox.advisor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.net.SimSnapshot.ArmyInfo;
import com.yumo233.worldbox.net.SimSnapshot.CityInfo;
import com.yumo233.worldbox.net.SimSnapshot.EventInfo;
import com.yumo233.worldbox.net.SimSnapshot.PolityInfo;
import com.yumo233.worldbox.net.SimSnapshot.WarInfo;
import com.yumo233.worldbox.sim.SimEventKind;
import com.yumo233.worldbox.sim.SimRules;

class FieldBriefTest {
    @Test void shortagesAreNotNegativeStock() {
        assertEquals("0（上次日结缺口 61）", AdvisorContext.foodAmount(-61));
        assertEquals("30", AdvisorContext.foodAmount(30));
    }

    private static final String DATE = "快照第 42 天。";

    @Test
    void questionNamesOverrideSelectionAndStaleIdsNeverFallBack() {
        var snap = snapshot(List.of(city(1, 1, "东关", 0, 420, 10, "expand"),
                city(5, 2, "云杉港", 0, 140, 2, "defend")), List.of(army(5, 2, 1, 3, 4, 17, true)));
        for (String q : List.of("城 #5 的驻军", "云杉港有几人", "5 号城粮食", "city_id=5")) {
            String report = TurnBrief.describe(snap, 0, q, SimSnapshot.SELECT_CITY, 1);
            assertTrue(report.contains("驻军 2") && report.contains("存粮 140") && report.contains(DATE));
        }
        assertTrue(TurnBrief.describe(snap, 1, "这座城", SimSnapshot.SELECT_CITY, 1).contains("东关"));
        assertTrue(TurnBrief.describe(snap, 1, "这支军", SimSnapshot.SELECT_ARMY, 5).contains("兵力 17"));
        assertTrue(TurnBrief.describe(snap, 1, "城 #888", SimSnapshot.SELECT_CITY, 1).contains("未找到"));
        assertTrue(TurnBrief.describe(snap, 1, "城 #99999999999", 0, 0).contains("超出范围"));
    }

    @Test
    void handlesMissingSnapshotEmptyBoardAndInvalidSelection() {
        assertTrue(FieldBrief.describe(null, 0, "overview", 0).contains("不在对局"));
        SimSnapshot empty = snapshot(List.of(), List.of());
        assertTrue(FieldBrief.describe(empty, 0, "overview", 0).startsWith("沙盘里还没有城市"));
        assertTrue(FieldBrief.describe(empty, 0, "defense", 99).contains("找不到城市 #99"));
        assertTrue(FieldBrief.describe(empty, 0, "supply", -1).contains("编号须为正数"));
        assertTrue(FieldBrief.describe(empty, 0, "Overview", 0).startsWith("没有这个简报主题"));
        assertTrue(FieldBrief.describe(empty, 0, null, 0).endsWith(DATE));

        SimSnapshot active = snapshot(List.of(city(1, 2, "东关", 0, 200, 8, "expand")), List.of());
        assertTrue(FieldBrief.describe(active, 1, "city", 0).startsWith("请先选一座城"));
        assertTrue(FieldBrief.describe(active, 1, "overview", 0).startsWith("本国没有可查的城市"));
    }

    @Test
    void supplyUsesSettlementThresholdsAndReportsTheWorstCityFirst() {
        int seed = 100 * SimRules.EXPAND_MIN_FOOD_DAYS;
        CityInfo seeded = city(1, 1, "东关", 0, seed, 10, "expand");
        CityInfo rationed = city(2, 1, "西关", 0, seed - 1, 10, "defend");
        CityInfo famine = city(3, 1, "南关", 0, -7, 10, "muster");
        CityInfo full = city(4, 2, "北仓", 0, 100 * SimRules.FOOD_STORE_MAX_DAYS, 10, "expand");
        SimSnapshot snap = snapshot(List.of(rationed, famine, full, seeded), List.of());

        String summary = FieldBrief.describe(snap, 1, "supply", 0);
        assertTrue(summary.startsWith("「南关」（#3）断粮"));
        assertTrue(summary.contains("本国断粮 1 座、种粮不足 1 座"));
        assertTrue(summary.contains("存粮 0（上次日结缺口 7）"));
        assertTrue(summary.contains("可考虑改用守城"));
        assertTrue(summary.endsWith(DATE));
        assertTrue(FieldBrief.describe(snap, 1, "supply", 1).startsWith("「东关」（#1）种粮充足"));
        assertTrue(FieldBrief.describe(snap, 1, "supply", 2).contains("暂停人口增长"));
        assertTrue(FieldBrief.describe(snap, 1, "supply", 4).contains("达到粮仓上限"));
    }

    @Test
    void trialFoodShortageSuggestsFoodWorkWithoutChangingPolicy() throws ReflectiveOperationException {
        var board = snapshot(List.of(city(1, 1, "东关", 0, -7, 10, "muster"),
                city(2, 2, "西关", 15, -7, 10, "expand")), List.of());
        var markTrial = SimSnapshot.class.getDeclaredMethod("withTrialTime", int.class);
        markTrial.setAccessible(true);
        var trial = (SimSnapshot) markTrial.invoke(board, 1);

        for (String topic : List.of("supply", "overview", "city")) {
            String brief = FieldBrief.describe(trial, 1, topic, 1);
            assertTrue(brief.contains("熟麦") && brief.contains("打猎"));
            assertFalse(brief.contains("改用守城") || brief.contains("同国余粮"));
        }
        String city = FieldBrief.describe(trial, 1, "city", 1);
        assertTrue(city.contains("驻军 10") && city.contains("城策为征兵"));
        assertFalse(FieldBrief.describe(trial, 1, "supply", 2).contains("安排打猎"));
    }

    @Test
    void defenseUsesActualMarchesAndCurrentGarrisonAcrossWarAndPeace() {
        CityInfo home = city(1, 1, "东关", 15, 200, 5, "expand");
        CityInfo other = city(2, 2, "西关", 0, 200, 15, "expand");
        SimSnapshot snap = snapshot(List.of(home, other), List.of(
                army(11, 2, 1, 0, 1, 12, true),
                army(12, 2, 1, 10, 13, 4, true),
                army(13, 1, 1, 17, 17, 70, true),
                army(14, 2, 1, 14, 0, 90, false),
                army(15, 2, 1, 15, 0, 0, true),
                army(16, 1, 2, 0, 0, 10, false)));

        String ours = FieldBrief.describe(snap, 1, "defense", 0);
        assertTrue(ours.startsWith("「东关」（#1）有来军"));
        assertTrue(ours.contains("军队 #12"));
        assertTrue(ours.contains("距城 13 格，按当前速度约 4 天抵达"));
        assertTrue(ours.contains("来军共 16 兵"));
        assertTrue(ours.contains("驻军 5，城策为"));
        assertFalse(ours.contains("城墙"));
        assertTrue(ours.contains("可考虑切到守城"));
        assertTrue(ours.endsWith(DATE));

        String observed = FieldBrief.describe(snap, 0, "defense", 0);
        assertTrue(observed.startsWith("「西关」（#2）有来军"));
        assertTrue(observed.contains("已到城下"));
        assertFalse(observed.contains("可考虑切到守城"));
    }

    @Test
    void allTopicsHonorAnExplicitCityAndKeepForeignAdviceReadOnly() {
        CityInfo ours = city(1, 1, "东关", 0, -5, 0, "expand");
        CityInfo foreign = city(2, 2, "西关", 10, 100, 5, "muster");
        SimSnapshot snap = snapshot(List.of(ours, foreign), List.of(army(5, 1, 2, 9, 3, 8, true)));
        for (String topic : List.of("overview", "supply", "defense", "city")) {
            String brief = FieldBrief.describe(snap, 1, topic, 2);
            assertTrue(brief.startsWith("「西关」（#2）"));
            assertFalse(brief.contains("东关"));
            assertFalse(brief.contains("可考虑"));
            assertTrue(brief.endsWith(DATE));
        }
        String city = FieldBrief.describe(snap, 1, "city", 2);
        assertTrue(city.contains("有来军"));
        assertTrue(city.contains("种粮不足"));
        assertTrue(city.contains("城策为征兵"));
    }

    @Test
    void tiedBriefsAreStableAndKeepTheDateWithAnUnusuallyLongCityName() {
        String longName = "青".repeat(25) + "\n关";
        List<CityInfo> cities = List.of(city(1, 1, longName, 0, -9, 0, "expand"),
                city(2, 1, "西关", 0, -9, 0, "expand"));
        List<ArmyInfo> armies = List.of(army(9, 2, 1, 4, 4, 10, true),
                army(7, 2, 1, 4, 4, 10, true), army(3, 2, 2, 4, 4, 10, true));
        SimSnapshot first = snapshot(cities, armies);
        SimSnapshot second = snapshot(cities.reversed(), armies.reversed());

        assertEquals(FieldBrief.describe(first, 1, "supply", 0), FieldBrief.describe(second, 1, "supply", 0));
        String brief = FieldBrief.describe(first, 1, "overview", 0);
        assertEquals(brief, FieldBrief.describe(second, 1, "overview", 0));
        assertTrue(brief.contains("（#1）有来军"));
        assertTrue(brief.contains("军队 #7"));
        assertTrue(brief.contains("约 1 天抵达"));
        assertTrue(brief.endsWith(DATE));
        assertTrue(brief.length() <= 240);
        assertFalse(brief.contains("\n"));
    }

    @Test
    void overviewReportsBothTheNationalAndObserverScopesWhenNoCityNeedsHelp() {
        SimSnapshot snap = snapshot(List.of(city(1, 1, "东关", 0, 200, 8, "expand"),
                city(2, 2, "西关", 0, 200, 12, "expand")), List.of(), List.of(new WarInfo(1, 2)));
        String ours = FieldBrief.describe(snap, 1, "overview", 0);
        assertTrue(ours.startsWith("本国各城种粮充足，未见来军"));
        assertTrue(ours.contains("1 座城、100 人"));
        assertTrue(ours.contains("1 个交战对手"));
        assertFalse(ours.contains("西关"));
        String observer = FieldBrief.describe(snap, 0, "overview", 0);
        assertTrue(observer.startsWith("全图各城种粮充足，未见来军"));
        assertTrue(observer.contains("2 座城、200 人"));
        assertFalse(observer.contains("本国"));
    }

    @Test
    void raidsRespectOwnerLocationAndTopicWithoutClaimingAnArrival() {
        var cities = List.of(city(1, 1, "东关", 12, 300, 8, "expand"),
                city(2, 2, "西关", 20, 200, 9, "expand"));
        var warning = raid(1, 41, SimEventKind.RAID_WARNED, 1, 12);
        var snapshot = snapshot(cities, List.of(), List.of(), List.of(warning));
        String brief = FieldBrief.describe(snapshot, 1, "overview", 0);
        assertTrue(brief.contains("东关") && brief.contains("第 41 天收到强盗袭城预警"));
        assertTrue(brief.contains("驻军 8") && brief.contains("未见正规军来袭"));
        assertFalse(brief.contains("抵达"));
        assertTrue(FieldBrief.describe(snapshot, 1, "city", 1).contains("强盗"));
        assertFalse(FieldBrief.describe(snapshot, 1, "supply", 1).contains("强盗"));
        assertFalse(FieldBrief.describe(snapshot, 2, "overview", 0).contains("强盗"));
        assertFalse(FieldBrief.describe(snapshot, 1, "defense", 2).contains("强盗"));
        assertTrue(brief.endsWith(DATE) && brief.length() <= 240);
    }

    @Test
    void endedExpiredFutureAndPreviousOwnerAlertsDoNotRevive() {
        var cities = List.of(city(1, 1, "东关", 12, 300, 8, "expand"));
        var events = List.of(raid(4, 42, SimEventKind.RAID_ENDED, 1, 12),
                raid(2, 41, SimEventKind.RAID_STARTED, 1, 12),
                raid(1, 40, SimEventKind.RAID_WARNED, 1, 12));
        for (var obsolete : List.of(events, List.of(raid(6, 42, SimEventKind.RAID_WARNED, 2, 12)),
                List.of(raid(6, 42, SimEventKind.RAID_WARNED, 1, 13)),
                List.of(raid(6, 43, SimEventKind.RAID_STARTED, 1, 12)),
                List.of(raid(6, 41 - SimRules.CREATURE_RAID_WARN_DAYS, SimEventKind.RAID_WARNED, 1, 12)))) {
            var snap = snapshot(cities, List.of(), List.of(), obsolete);
            assertFalse(FieldBrief.describe(snap, 1, "defense", 0).contains("强盗"));
        }
    }

    @Test
    void aRaidAtAnotherCityCannotReplaceTheIncomingArmy() {
        var snap = snapshot(List.of(city(1, 1, "东关", 12, 300, 8, "expand"),
                        city(2, 1, "西关", 20, 200, 6, "defend")),
                List.of(army(7, 2, 1, 8, 0, 15, true)), List.of(),
                List.of(raid(8, 42, SimEventKind.RAID_STARTED, 1, 20),
                        raid(7, 41, SimEventKind.RAID_WARNED, 1, 20)));
        String brief = FieldBrief.describe(snap, 1, "defense", 0);
        assertTrue(brief.startsWith("「东关」（#1）有来军") && brief.contains("军队 #7"));
        assertTrue(brief.contains("西关") && brief.contains("强盗出发") && !brief.contains("预警"));
        assertTrue(brief.contains("驻军 8") && brief.endsWith(DATE) && brief.length() <= 240);
    }

    private static EventInfo raid(long seq, long day, SimEventKind kind, int owner, int x) {
        return new EventInfo(seq, day, kind.ordinal(), owner, 0, x, 0, "", List.of());
    }

    private static CityInfo city(int id, int owner, String name, int x, int food, int troops, String policy) {
        return new CityInfo(id, owner, name, x, 0, 100, food, troops, 65, 0, 1, 2, 8, policy);
    }

    private static ArmyInfo army(int id, int owner, int target, int x, int z, int troops, boolean marching) {
        return new ArmyInfo(id, owner, 0, x, z, troops, target, marching);
    }

    private static SimSnapshot snapshot(List<CityInfo> cities, List<ArmyInfo> armies) {
        return snapshot(cities, armies, List.of());
    }

    private static SimSnapshot snapshot(List<CityInfo> cities, List<ArmyInfo> armies, List<WarInfo> wars) {
        return snapshot(cities, armies, wars, List.of());
    }

    private static SimSnapshot snapshot(List<CityInfo> cities, List<ArmyInfo> armies, List<WarInfo> wars,
                                        List<EventInfo> events) {
        List<PolityInfo> polities = List.of(new PolityInfo(1, "山国", 0, 1, 1, 8),
                new PolityInfo(2, "海国", 0, 2, 1, 12));
        return new SimSnapshot(42, 1, 256, 0, 0, 0, true, true, true, false,
                true, true, true, true, 4, polities, cities, armies, events,
                SimSnapshot.PHASE_RUNNING, List.of(), wars, List.of(), false);
    }
}
