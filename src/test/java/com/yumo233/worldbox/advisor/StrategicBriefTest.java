package com.yumo233.worldbox.advisor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.net.SimSnapshot.ArmyInfo;
import com.yumo233.worldbox.net.SimSnapshot.CityInfo;
import com.yumo233.worldbox.net.SimSnapshot.EventInfo;
import com.yumo233.worldbox.net.SimSnapshot.PolityInfo;
import com.yumo233.worldbox.net.SimSnapshot.ResidentInfo;
import com.yumo233.worldbox.net.SimSnapshot.StanceInfo;
import com.yumo233.worldbox.net.SimSnapshot.WarInfo;
import com.yumo233.worldbox.sim.Mission;
import com.yumo233.worldbox.sim.ResidentActivity;
import com.yumo233.worldbox.sim.ResidentJob;
import com.yumo233.worldbox.sim.SimEventKind;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.Stance;

class StrategicBriefTest {
    private static final long MINUTE = TimeUnit.MINUTES.toNanos(1);
    private static final int POPULATION = SimRules.EXPAND_MIN_POPULATION;
    private static final int FOOD = POPULATION * SimRules.EXPAND_MIN_FOOD_DAYS;
    private static final List<PolityInfo> POLITIES = List.of(new PolityInfo(1, "海国", 0, 5, 2, 20),
            new PolityInfo(2, "山国", 0, 8, 1, 21), new PolityInfo(3, "外邦", 0, 9, 1, 21));

    @Test
    void immediateAttackAndAnotherCityFamineOutrankOpeningAndKeepCurrentMissionVisible() {
        var mission = mission(7, 1, Mission.Type.EXPANSION, Mission.State.EN_ROUTE, 5, 0, "开拓队在路上");
        var alert = new RealmAlert.Alert(RealmAlert.Kind.INCOMING, 5, 2, 10, "山国军队正攻向云港。",
                "核对增援时间。", 25, 1);
        var ctx = context(10, 1, SimSnapshot.PHASE_RUNNING, List.of(city(5, 1, "云港", FOOD, 20),
                city(6, 1, "西城", -3, 5), city(8, 2, "山城", 0, 1)), List.of(mission), List.of(alert),
                List.of(), List.of(), List.of(), List.of());
        String result = StrategicBrief.priority(ctx);
        assertTrue(result.startsWith("山国军队正攻向云港。 核对增援时间。"));
        assertTrue(result.contains("西城") && result.contains("已断粮"));
        assertTrue(result.contains("#7 在途，开拓队在路上"));
        assertFalse(result.contains("山城"));
    }

    @Test
    void effectiveFloorComesFromNewestActiveIdAndIgnoresPausedAndForeignMissions() {
        var older = mission(1, 1, Mission.Type.GARRISON_FLOOR, Mission.State.ACTIVE, 5, 50, "旧底线");
        var latest = mission(2, 1, Mission.Type.GARRISON_FLOOR, Mission.State.ACTIVE, 5, 15, "新底线");
        var paused = mission(3, 1, Mission.Type.GARRISON_FLOOR, Mission.State.PAUSED, 5, 25, "已暂停");
        var foreign = mission(4, 2, Mission.Type.GARRISON_FLOOR, Mission.State.ACTIVE, 5, 60, "外部底线");
        var ctx = readings(10, 1, FOOD, 10, List.of(older, latest, paused, foreign), List.of());
        String result = StrategicBrief.priority(ctx);
        assertTrue(result.contains("驻军 10，低于委托 #2 的下限 15"));
        assertFalse(result.contains("50") || result.contains("25") || result.contains("60"));
        assertEquals("floor:5", new StrategicBrief.Tracker().poll(ctx, 0).key());
    }

    @Test
    void strategyFollowsExistingWorkAndUsesPopulationGateWithoutInventingASite() {
        var paused = mission(8, 1, Mission.Type.EXPANSION, Mission.State.PAUSED, 5, 0, "已暂停");
        var review = mission(7, 1, Mission.Type.POPULATION_REVIEW, Mission.State.NEEDS_REVIEW, 5, 0, "等待复查");
        var growing = new CityInfo(5, 1, "云港", 120, 80, POPULATION - 1, FOOD, 20, 80, 0, 1, 2, 8);
        var ctx = context(10, 1, SimSnapshot.PHASE_RUNNING, List.of(growing), List.of(paused), List.of(),
                List.of(), List.of(), List.of(), List.of());
        assertTrue(StrategicBrief.priority(ctx).contains("发展人口"));
        assertTrue(StrategicBrief.priority(readings(10, 1, FOOD, 20, List.of(), List.of())).contains("勘察城址与陆路"));
        String follow = StrategicBrief.priority(readings(10, 1, FOOD, 20, List.of(paused, review), List.of()));
        assertTrue(follow.contains("#7 待复查"));
        assertFalse(follow.contains("#8"));
    }

    @Test
    void briefOnlyUsesRecentOwnEventsAndNeverTurnsOrdersIntoHistory() {
        var events = List.of(event(1, 7, SimEventKind.CITY_FOUNDED, 1, 0, "旧城"),
                event(2, 9, SimEventKind.CITY_FOUNDED, 1, 0, "东城"),
                event(3, 10, SimEventKind.CITY_FOUNDED, 2, 0, "外国城"),
                event(4, 10, SimEventKind.CITY_CAPTURED, 2, 1, "南城", "山国", "海国"),
                event(5, 11, SimEventKind.CITY_FOUNDED, 1, 0, "未来城"));
        var mission = mission(3, 1, Mission.Type.AUTO_EXPANSION, Mission.State.ACTIVE, 5, 0, "等待粮食");
        var ownArmy = new ArmyInfo(1, 1, 5, 30, 30, 4, 0, false);
        var foreignArmy = new ArmyInfo(2, 2, 8, 40, 40, 4, 0, false);
        var ctx = context(10, 1, SimSnapshot.PHASE_RUNNING, List.of(city(5, 1, "云港", FOOD, 10)),
                List.of(mission), List.of(), List.of(), List.of(), List.of(ownArmy, foreignArmy), events);
        String result = StrategicBrief.recent(ctx);
        assertTrue(result.contains("第 10 天") && result.contains("在外部队 1 支"));
        assertTrue(result.indexOf("南城易手") < result.indexOf("建城：东城"));
        assertFalse(result.contains("旧城") || result.contains("外国城") || result.contains("未来城"));
        assertTrue(result.contains("当前委托记录：#3 执行中，等待粮食"));
        assertTrue(StrategicBrief.recent(ctx, e -> "翻译 " + e.seq()).contains("第 10 天，翻译 4"));
        assertTrue(StrategicBrief.recent(ctx, EventInfo::messageKey).contains("南城易手"));
        assertTrue(StrategicBrief.recent(readings(10, 1, FOOD, 10, List.of(), List.of()))
                .contains("没有可简报的本国事件"));
    }

    @Test
    void trackerRateLimitsAcrossTopicsAndRearmsOnRecoveryOrEscalation() {
        var tense = new StanceInfo(1, 2, Stance.TENSION.ordinal(), 0);
        var tracker = new StrategicBrief.Tracker();
        var low = readings(10, 1, FOOD - 1, 20, List.of(), List.of(tense));
        assertEquals("food:5", tracker.poll(low, 0).key());
        assertNull(tracker.poll(low, MINUTE - 1));
        assertEquals("border:2", tracker.poll(low, MINUTE).key());
        assertNull(tracker.poll(low, 2 * MINUTE));
        String empty = tracker.poll(readings(11, 1, 0, 20, List.of(), List.of(tense)), 2 * MINUTE).message();
        assertTrue(empty.contains("粮仓见底"));
        assertFalse(empty.contains("断粮"));
        assertTrue(tracker.poll(readings(12, 1, -3, 20, List.of(), List.of(tense)), 3 * MINUTE)
                .message().contains("已断粮，口粮缺口 3"));
        assertNull(tracker.poll(readings(13, 1, FOOD - 1, 20, List.of(), List.of(tense)), 4 * MINUTE));
        assertNull(tracker.poll(readings(14, 1, FOOD, 20, List.of(), List.of(tense)), 4 * MINUTE));
        assertEquals("food:5", tracker.poll(readings(15, 1, FOOD - 1, 20, List.of(), List.of(tense)), 4 * MINUTE).key());
        assertEquals("food:5", tracker.poll(readings(1, 2, FOOD - 1, 20, List.of(), List.of()), 4 * MINUTE).key());
    }

    @Test
    void trialFoodAdviceUsesObservedWorkWithoutPushingASecondNotice() throws ReflectiveOperationException {
        var ownHunter = new ResidentInfo(1, 5, (byte) 0, 120, 80, ResidentJob.HUNTER, null, ResidentActivity.HUNTING);
        var foreignFarmer = new ResidentInfo(2, 8, (byte) 0, 120, 80, ResidentJob.FARMER, null, ResidentActivity.FARMING);
        var snapshot = new SimSnapshot(10, 1, 256, 0, SimSnapshot.SELECT_CITY, 5, true, true, true, false,
                true, true, true, true, 4, POLITIES, List.of(city(5, 1, "云港", 0, 20), city(8, 2, "山城", 0, 20)),
                List.of(), List.of(), SimSnapshot.PHASE_RUNNING, List.of(), List.of(), List.of(ownHunter, foreignFarmer));
        var method = SimSnapshot.class.getDeclaredMethod("withTrialTime", int.class);
        method.setAccessible(true);
        var trial = new CounselOrders.Context((SimSnapshot) method.invoke(snapshot, 0), 1, 1, 5, null,
                List.of(), List.of(), null);
        String advice = StrategicBrief.priority(trial);
        assertTrue(advice.contains("粮仓见底") && advice.contains("正在打猎") && advice.contains("农田工单进展"));
        assertFalse(advice.contains("做农活") || advice.contains("收熟粮") || advice.contains("打猎救急"));
        assertNull(new StrategicBrief.Tracker().poll(trial, 0));
        assertTrue(new StrategicBrief.Tracker().poll(readings(10, 1, 0, 20, List.of(), List.of()), 0)
                .message().contains("先收熟粮或打猎救急"));
    }

    @Test
    void trackerDoesNotRepeatMilitaryAlertsAndWarEscalationIsGroundedInOwnRelations() {
        var tracker = new StrategicBrief.Tracker();
        var city = city(5, 1, "云港", FOOD, 20);
        var incoming = new RealmAlert.Alert(RealmAlert.Kind.INCOMING, 5, 2, 10, "军队来了。", "先守城。");
        var foreignWar = new WarInfo(2, 3);
        var ctx = context(10, 1, SimSnapshot.PHASE_RUNNING, List.of(city), List.of(), List.of(incoming),
                List.of(), List.of(foreignWar), List.of(), List.of());
        assertNull(tracker.poll(ctx, 0));
        var tense = new StanceInfo(2, 1, Stance.TENSION.ordinal(), 0);
        assertTrue(tracker.poll(readings(11, 1, FOOD, 20, List.of(), List.of(tense)), 0)
                .message().contains("山国」关系紧张"));
        var war = context(12, 1, SimSnapshot.PHASE_RUNNING, List.of(city), List.of(), List.of(),
                List.of(tense), List.of(foreignWar, new WarInfo(1, 2)), List.of(), List.of());
        assertNull(tracker.poll(war, MINUTE - 1));
        assertTrue(tracker.poll(war, MINUTE).message().contains("山国」正在交战"));
        assertFalse(StrategicBrief.priority(war).contains("外邦"));
        assertNull(tracker.poll(readings(11, 1, FOOD, 20, List.of(), List.of(tense)), 2 * MINUTE));
    }

    @Test
    void waitingAndEndedGamesDoNotAlertOrRecommendSendingOrders() {
        var missing = new CounselOrders.Context(null, 1, 1, 0, null, List.of(), List.of(), null);
        assertTrue(StrategicBrief.priority(missing).contains("还没有收到"));
        assertEquals(StrategicBrief.priority(missing), StrategicBrief.recent(missing));
        var ended = context(10, 1, SimSnapshot.PHASE_ENDED, List.of(city(5, 1, "云港", 0, 20)),
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
        assertTrue(StrategicBrief.priority(ended).contains("当前对局未在进行"));
        assertNull(new StrategicBrief.Tracker().poll(ended, 0));
    }

    private static CityInfo city(int id, int owner, String name, int food, int garrison) {
        return new CityInfo(id, owner, name, 120, 80, POPULATION, food, garrison, 80, 0, 1, 2, 8);
    }

    private static Mission mission(int id, int owner, Mission.Type type, Mission.State state, int city,
                                   int threshold, String report) {
        return new Mission(id, owner, type, state, city, 130, 80, threshold, 0, 10 - id, report);
    }

    private static EventInfo event(long seq, long day, SimEventKind kind, int owner, int other, String... params) {
        return new EventInfo(seq, day, kind.ordinal(), owner, other, 0, 0, "test.event." + seq, List.of(params));
    }

    private static CounselOrders.Context readings(long day, int round, int food, int troops,
                                                  List<Mission> missions, List<StanceInfo> stances) {
        return context(day, round, SimSnapshot.PHASE_RUNNING, List.of(city(5, 1, "云港", food, troops)),
                missions, List.of(), stances, List.of(), List.of(), List.of());
    }

    private static CounselOrders.Context context(long day, int round, int phase, List<CityInfo> cities,
                                                 List<Mission> missions, List<RealmAlert.Alert> alerts,
                                                 List<StanceInfo> stances, List<WarInfo> wars,
                                                 List<ArmyInfo> armies, List<EventInfo> events) {
        var snapshot = new SimSnapshot(day, 1, 256, 0, SimSnapshot.SELECT_CITY, 5, true, true, true, false,
                true, true, true, true, 4, POLITIES, cities, armies, events, phase, stances, wars, List.of());
        return new CounselOrders.Context(snapshot, 1, round, 5, null, missions, alerts, null);
    }
}
