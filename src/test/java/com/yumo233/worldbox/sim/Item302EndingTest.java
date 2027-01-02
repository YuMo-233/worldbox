package com.yumo233.worldbox.sim;

import com.yumo233.worldbox.sim.internal.EventLog;
import com.yumo233.worldbox.sim.internal.SandboxSim;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * item 302：终局的纯 sim 单测（与 {@code Item302EndingGameTest} 同一套场景，改一处两边一起改）。
 *
 * <p>钉死三件事：只剩一个王国 → {@code LAST_POLITY}；走满天数上限 → {@code TIME_UP} 且排行榜按
 * 「分数降序 → 人口降序 → 王国 id 升序」排；终局存档往返，v8 老档视为进行中。</p>
 */
class Item302EndingTest {

    private static final long SEED = 20261206L;
    private static final int SIZE = 256;

    @Test
    void soleFounderDoesNotWinByDefault() {
        SandboxSim sim = new SandboxSim(SEED, SIZE);
        int self = sim.foundPolity("甲", 0xFFFF0000);
        sim.foundCityForce(self, 80, 80, 80, "甲城");
        sim.setMaxGameDays(3);
        sim.setSpeed(1);
        sim.tick();
        sim.tick();
        assertNull(sim.ending());
        assertEquals(1, sim.speed());
        sim.tick();
        assertEquals(SimEnding.Kind.TIME_UP, sim.ending().kind());
    }

    @Test
    void lastPolityEndingFreezesGame() {
        SandboxSim sim = new SandboxSim(SEED, SIZE);
        sim.setSettleMinDistance(16);
        int alpha = sim.foundPolity("甲", 0xFFFF0000);
        int beta = sim.foundPolity("乙", 0xFF0000FF);
        int gamma = sim.foundPolity("丙", 0xFF00FF00);
        sim.foundCityForce(alpha, 20, 20, 1000, "甲城");
        sim.foundCityForce(beta, 100, 100, 20, "乙城");
        sim.foundCityForce(gamma, 180, 180, 20, "丙城");
        sim.setSpeed(1);

        assertNull(sim.ending(), "三个王国都活着不该有终局");
        sim.tick();
        assertNull(sim.ending(), "第 1 天不该有终局");

        assault(sim, alpha, gamma, 180, 180);
        sim.tick();
        assertNull(sim.polity(gamma), "丙应该被灭了");
        assertNull(sim.ending(), "还剩两个王国不该有终局");

        assault(sim, alpha, beta, 100, 100);
        sim.tick();
        assertEquals(1, sim.polities().size(), "应该只剩一个王国");
        SimEnding ending = sim.ending();
        assertNotNull(ending, "只剩一个王国应产生终局");
        assertEquals(SimEnding.Kind.LAST_POLITY, ending.kind(), "终局类型应是 LAST_POLITY");
        assertEquals(sim.day(), ending.day(), "终局日应是当天");
        assertEquals(alpha, ending.victorPolityId(), "胜者应是甲");
        assertEquals("甲", ending.victorName(), "胜者名应是甲");
        assertEquals(beta, ending.lastRivalPolityId(), "宿敌应是最后被灭的乙");
        assertEquals("乙", ending.lastRivalName(), "宿敌名应是乙");
        assertEquals(1, ending.scoreboard().size(), "只剩一个王国时排行榜只有一行");
        SimEnding.ScoreRow top = ending.scoreboard().get(0);
        assertEquals(1, top.rank(), "名次从 1 起");
        assertEquals(alpha, top.polityId(), "排行榜头名应是甲");
        assertEquals(top.population() + top.cityCount() * SandboxSim.SCORE_PER_CITY, top.score(),
                "分数应是总人口 + 城数×100");
        assertEquals(top.score(), ending.topScore(), "topScore 应等于头名分数");
        assertFalse(ending.chronicle().isEmpty(), "编年史不该是空的");
        assertTrue(ending.chronicle().stream().anyMatch(row -> row.kind() == SimEventKind.POLITY_DESTROYED.ordinal()
                && row.name().equals("乙")), "灭国后仍能查到原国名");
        assertEquals(0, sim.speed(), "终局后时间应该按停（速度 0）");

        sim.tick();
        assertEquals(ending, sim.ending(), "终局产生后不该再变");
        assertEquals(ending.day(), sim.ending().day(), "终局日不该被后面的 tick 改掉");
    }

    @Test
    void timeUpEndingAndScoreboardOrder() {
        SandboxSim sim = new SandboxSim(SEED, SIZE);
        sim.setSettleMinDistance(16);
        int alpha = sim.foundPolity("甲", 0xFFFF0000);
        int beta = sim.foundPolity("乙", 0xFF0000FF);
        int gamma = sim.foundPolity("丙", 0xFF00FF00);
        sim.foundCityForce(alpha, 20, 20, 500, "甲城");
        sim.foundCityForce(beta, 100, 100, 300, "乙城");
        sim.foundCityForce(gamma, 180, 180, 100, "丙城");
        sim.setMaxGameDays(2);
        sim.setSpeed(1);

        assertEquals(2, sim.maxGameDays(), "天数上限应灌进去了");
        sim.tick();
        assertNull(sim.ending(), "还没到天数上限不该有终局");
        sim.tick();
        SimEnding ending = sim.ending();
        assertNotNull(ending, "走满天数上限应产生终局");
        assertEquals(SimEnding.Kind.TIME_UP, ending.kind(), "终局类型应是 TIME_UP");
        assertEquals(2, ending.day(), "终局日应是上限那天");
        List<SimEnding.ScoreRow> board = ending.scoreboard();
        assertEquals(3, board.size(), "三个王国都在榜上");
        for (int i = 0; i < board.size(); i++) {
            SimEnding.ScoreRow row = board.get(i);
            assertEquals(i + 1, row.rank(), "名次应从 1 起连续");
            assertEquals(row.population() + row.cityCount() * SandboxSim.SCORE_PER_CITY, row.score(),
                    "分数应是总人口 + 城数×100");
            if (i > 0) {
                SimEnding.ScoreRow prev = board.get(i - 1);
                assertTrue(prev.score() >= row.score(), "排行榜应按分数降序");
                if (prev.score() == row.score()) {
                    assertTrue(prev.population() >= row.population(), "同分应按人口降序");
                    if (prev.population() == row.population()) {
                        assertTrue(prev.polityId() < row.polityId(), "再同就按王国 id 升序");
                    }
                }
            }
        }
        assertEquals(board.get(0).polityId(), ending.victorPolityId(), "TIME_UP 的胜者应是榜首");
        assertEquals(board.get(1).polityId(), ending.lastRivalPolityId(), "TIME_UP 的宿敌应是第二名");
        assertEquals(board.get(0).score(), ending.topScore(), "topScore 应是榜首分数");
        assertEquals(0, sim.speed(), "终局后时间应该按停（速度 0）");

        SandboxSim open = new SandboxSim(SEED, SIZE);
        open.setSettleMinDistance(16);
        int o1 = open.foundPolity("甲", 0xFFFF0000);
        int o2 = open.foundPolity("乙", 0xFF0000FF);
        open.foundCityForce(o1, 20, 20, 200, "甲城");
        open.foundCityForce(o2, 180, 180, 200, "乙城");
        assertEquals(0, open.maxGameDays(), "默认应是不限天数");
        open.setSpeed(1);
        for (int i = 0; i < 5; i++) {
            open.tick();
        }
        assertNull(open.ending(), "不限天数的世界不该 TIME_UP");
    }

    @Test
    void campaignHistorySurvivesReloadAndAmbientEventFlood() {
        SandboxSim sim = new SandboxSim(SEED, SIZE);
        int first = sim.foundPolity("北国", 0xFFFF0000);
        int second = sim.foundPolity("南国", 0xFF0000FF);
        sim.foundCityForce(first, 20, 20, 100, "北城");
        sim.foundCityForce(second, 180, 180, 100, "南城");
        sim.setStance(first, second, Stance.WAR);
        for (int i = 0; i < 250; i++) {
            sim.recordPlanStarted(first, "军务筹备", 2);
        }
        var recent = sim.recentEvents(250);
        assertEquals(EventLog.MAX_EVENTS, recent.size());
        assertTrue(recent.stream().allMatch(event -> event.kind() == SimEventKind.PLAN_STARTED));
        var state = sim.currentState();
        assertEquals(-1, state.endingKind);
        var loaded = new SandboxSim(SEED, SIZE);
        loaded.restoreState(SimStateRecord.decode(state.encode()));
        loaded.setMaxGameDays(1);
        loaded.setSpeed(1);
        loaded.tick();
        var history = loaded.ending().chronicle();
        assertTrue(history.stream().anyMatch(row -> row.kind() == SimEventKind.WAR_DECLARED.ordinal()
                && row.name().equals("北国")));
        assertEquals(2, history.stream().filter(row -> row.kind() == SimEventKind.CITY_FOUNDED.ordinal()).count());
        assertFalse(history.stream().anyMatch(row -> row.kind() == SimEventKind.PLAN_STARTED.ordinal()));
        loaded.resetToEmpty();
        assertTrue(loaded.currentState().chronicle.isEmpty());
        state.dataVersion = 13;
        assertTrue(SimStateRecord.decode(state.encode()).chronicle.isEmpty());
    }

    @Test
    void legacyAreaSelectionKeepsItsEventTypeAfterReload() {
        int legacyKind = 20;
        SandboxSim sim = endingScene();
        var state = sim.currentState();
        state.chronicle.add(new SimStateRecord.ChronicleRowRecord(state.endingDay, legacyKind, 0, ""));

        var loaded = new SandboxSim(SEED, SIZE);
        loaded.restoreState(SimStateRecord.decode(state.encode()));

        var row = loaded.ending().chronicle().getLast();
        assertEquals(legacyKind, row.kind());
        assertEquals(SimEventKind.AREA_SELECTED, SimEventKind.values()[row.kind()]);
        assertEquals("worldbox.log.area_selected", SimEvent.defaultKey(SimEventKind.AREA_SELECTED));
    }

    @Test
    void endingSurvivesSaveLoad() {
        SandboxSim sim = endingScene();
        SimEnding ending = sim.ending();
        assertNotNull(ending, "前置场景应已经有终局");

        SimStateRecord record = sim.currentState();
        assertEquals(SimStateRecord.WORLD_PROGRESS_VERSION, record.dataVersion);
        SimStateRecord decoded = SimStateRecord.decode(record.encode());
        assertEquals(ending.kind().ordinal(), decoded.endingKind, "终局类型没存下来");

        SandboxSim reloaded = new SandboxSim(SEED, SIZE);
        reloaded.restoreState(decoded);
        assertEquals(ending, reloaded.ending(), "重载后的终局应与存档前一致");

        record.dataVersion = 8;
        record.endingKind = -1;
        SimStateRecord legacy = SimStateRecord.decode(record.encode());
        assertEquals(8, legacy.dataVersion, "v8 老档版本应保留");
        assertEquals(-1, legacy.endingKind, "v8 老档没有终局，应补 -1");
        SandboxSim legacySim = new SandboxSim(SEED, SIZE);
        legacySim.restoreState(legacy);
        assertNull(legacySim.ending(), "v8 老档读回来应按还没打完");
    }

    @Test
    void openRoundContinuesAfterTheLastRivalFalls() {
        SandboxSim sim = new SandboxSim(SEED, SIZE);
        sim.setEndingEnabled(false);
        sim.setMaxGameDays(1);
        int alpha = sim.foundPolity("甲", 0xFFFF0000);
        int beta = sim.foundPolity("乙", 0xFF0000FF);
        sim.foundCityForce(alpha, 20, 20, 1000, "甲城");
        sim.foundCityForce(beta, 100, 100, 20, "乙城");
        sim.setSpeed(1);

        assault(sim, alpha, beta, 100, 100);
        sim.tick();
        assertNull(sim.polity(beta));
        assertNull(sim.ending());
        assertEquals(1, sim.speed());
        sim.tick();
        assertEquals(2, sim.day());
    }

    @Test
    void openRoundRestoresLegacyEndingAsLiveChronicle() {
        SandboxSim legacy = endingScene();
        SimStateRecord saved = legacy.currentState();
        saved.dataVersion = SimStateRecord.SANDBOX_VERSION;
        SandboxSim open = new SandboxSim(SEED, SIZE);
        open.setEndingEnabled(false);
        open.restoreState(SimStateRecord.decode(saved.encode()));

        assertNull(open.ending());
        assertEquals(0, open.speed());
        assertEquals(saved.chronicle, open.currentState().chronicle);
        open.setSpeed(1);
        open.tick();
        int polity = open.polities().iterator().next().id;
        open.foundCityForce(polity, 55, 55, 25, "续建城");
        SimStateRecord continued = SimStateRecord.decode(open.currentState().encode());
        assertEquals(-1, continued.endingKind);
        assertEquals(saved.day + 1, continued.day);
        assertTrue(continued.chronicle.size() > saved.chronicle.size());
    }

    @Test
    void legacyV19SaveKeepsTheEndingAndReadsPastTheRemovedBlock() {
        byte[] bytes = HexFormat.of().parseHex(
                "57425a3100000013"                         // 魔数和版本 19
                + "00000000000000010000000000000082"         // 种子 1，第 130 天
                + "0000000000000010000000070000000a"         // 速度、城距、行军、科技粮食
                + "00000000000000010000000100000001"         // 玩家王国和三个编号游标
                + "000000000000000000000000"                 // 王国、城和军队为空
                + "00000000000000010000000100000005"         // 外交编号游标和备战天数
                + "00000000000000000000000000000000"         // 外交各表为空
                + "00"                                       // 居民名册为空
                + "0000000000000000000000000000000000000000" // 未设殖民落点
                + "00000000000100000001"                     // 野兽和袭城为空，两个游标均为 1
                + "00000001820100000001000141000000020001420000007b" // 限时结局，A 胜 B
                + "0101000000010001417b1701"                 // 榜首 A，123 分、23 人、1 城
                + "0182010000000000000001000141"             // 一条王国年表
                + "02000d74696d655f7375727669766f72018201"   // 两条旧成就，首条解锁日占两个字节
                + "000a67726561745f636974790000"             // 第二条未解锁
                + "00000000000000000000000000000000"         // 外交、战争、空缺王位和玩家归属为空
                + "00000011"                                 // 下一个居民编号
                + "0000000000000000000000000000000000000000" // 五张军令与扩张表为空
                + "00000000"                                 // 参谋待办为空
                + "000000010000000100000007");               // 王国 1 的失都编号为 7

        SimStateRecord legacy = SimStateRecord.decode(bytes);
        assertEquals(19, legacy.dataVersion);
        assertEquals(SimEnding.Kind.TIME_UP.ordinal(), legacy.endingKind);
        assertEquals(130L, legacy.endingDay);
        assertEquals("A", legacy.endingVictorName);
        assertEquals(List.of(new SimStateRecord.ScoreRowRecord(1, 1, "A", 123, 23, 1)), legacy.scoreboard);
        assertEquals(List.of(new SimStateRecord.ChronicleRowRecord(130, 0, 1, "A")), legacy.chronicle);
        assertEquals(17, legacy.nextResidentId);
        assertEquals(List.of(new SimStateRecord.LostCapitalRecord(1, 7)), legacy.lostCapitals);

        int oldSizeWithoutEntries = legacy.encode().length;
        // v20 仅移除空计数。后续版本的新增数据单独做整档往返验证。
        legacy.dataVersion = 20;
        byte[] withoutAchievements = legacy.encode();
        assertEquals(oldSizeWithoutEntries - 1, withoutAchievements.length, "v20 不再写旧块的空计数");
        assertEquals(legacy.lostCapitals, SimStateRecord.decode(withoutAchievements).lostCapitals);
        legacy.dataVersion = SimStateRecord.DATA_VERSION;
        byte[] migrated = legacy.encode();
        SimStateRecord decoded = SimStateRecord.decode(migrated);
        assertEquals(SimStateRecord.DATA_VERSION, decoded.dataVersion);
        assertEquals(legacy.endingKind, decoded.endingKind);
        assertEquals(legacy.scoreboard, decoded.scoreboard);
        assertEquals(legacy.chronicle, decoded.chronicle);
        assertEquals(legacy.lostCapitals, decoded.lostCapitals);
    }

    private static SandboxSim endingScene() {
        SandboxSim sim = new SandboxSim(SEED, SIZE);
        sim.setSettleMinDistance(16);
        int alpha = sim.foundPolity("甲", 0xFFFF0000);
        int beta = sim.foundPolity("乙", 0xFF0000FF);
        int gamma = sim.foundPolity("丙", 0xFF00FF00);
        sim.foundCityForce(alpha, 20, 20, 1000, "甲城");
        sim.foundCityForce(beta, 100, 100, 20, "乙城");
        sim.foundCityForce(gamma, 180, 180, 20, "丙城");
        sim.setMaxGameDays(3);
        sim.setSpeed(1);
        for (int i = 0; i < 3; i++) {
            sim.tick();
        }
        return sim;
    }

    private static void assault(SandboxSim sim, int polityId, int targetPolityId, int x, int z) {
        sim.setStance(polityId, targetPolityId, Stance.WAR);
        City src = sim.cities().stream()
                .filter(c -> c.polityId == polityId && c.troops > 0)
                .max(Comparator.comparingInt(c -> c.troops))
                .orElseThrow(() -> new AssertionError("王国 " + polityId + " 没有可出兵的城"));
        int targetCityId = sim.cities().stream()
                .filter(c -> c.polityId == targetPolityId)
                .mapToInt(c -> c.id).findFirst().orElse(0);
        assertTrue(targetCityId > 0, "目标王国 " + targetPolityId + " 没有城");
        int armyId = sim.spawnArmy(src.id, src.troops);
        Army army = sim.army(armyId);
        army.x = x;
        army.z = z;
        army.targetCityId = targetCityId;
        army.marching = true;
    }
}
