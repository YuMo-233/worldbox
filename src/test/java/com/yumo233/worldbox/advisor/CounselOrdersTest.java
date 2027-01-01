package com.yumo233.worldbox.advisor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.net.SimSnapshot.CityInfo;
import com.yumo233.worldbox.net.SimSnapshot.PolityInfo;
import com.yumo233.worldbox.net.SimSnapshot.StanceInfo;
import com.yumo233.worldbox.sim.ColonySurvey;
import com.yumo233.worldbox.sim.Mission;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.SiteResources;
import com.yumo233.worldbox.sim.Stance;

class CounselOrdersTest {
    private static final CouncilSite LAND = new CouncilSite(130, 80, false, new SiteResources(3, 42, 30));
    private static final CityInfo HOME = new CityInfo(5, 1, "云港", 120, 80, 120, 480, 35, 80, 0, 1, 2, 8);
    private static final ColonySurvey.Point LANDING = new ColonySurvey.Point(132, 82);
    private static final ColonySurvey READY = new ColonySurvey(List.of(new ColonySurvey.Candidate(5, "云港", LANDING,
            List.of(new ColonySurvey.Point(120, 80), LANDING), 42, 18, 90, 8, 27, 14)), "");

    @Test void readHistoryWithoutGivingOrders() {
        var world = context(new MapReadings()).snapshot();
        assertEquals(new TrendQuestion(5, 7), TrendQuestion.parse("首都最近七天粮食收支", world, 1, 0));
        assertEquals(new TrendQuestion(0, 30), TrendQuestion.parse("全国最近人口变化", world, 1, 0));
        assertNull(TrendQuestion.parse("如果驻军变化能否派队", world, 1, 0));
        assertNull(TrendQuestion.parse("人口到60提醒我", world, 1, 0));
        assertThrows(IllegalArgumentException.class, () -> TrendQuestion.parse("#99最近人口变化", world, 1, 0));
        assertThrows(IllegalArgumentException.class, () -> TrendQuestion.parse("最近90天粮食变化", world, 1, 0));
    }

    @Test
    void openingUsesServerSurveyAndOnlyProposesTheVerifiedCandidate() {
        var map = new MapReadings();
        var ctx = context(map);
        var waiting = CounselOrders.resolve("现在干什么好啊？", ctx);
        assertTrue(waiting.awaitingSurvey());
        assertNull(waiting.draft());
        assertEquals("5:ANY", map.request);
        assertTrue(CounselOrders.resolvePending("现在干什么好啊？", ctx).awaitingSurvey());
        assertEquals(1, map.requests);

        map.result = READY;
        var answer = CounselOrders.resolvePending("现在干什么好啊？", ctx);
        assertFalse(answer.awaitingSurvey());
        assertEquals("EXPANSION", answer.draft().kind());
        assertEquals(List.of("5", "132", "82", "0"), answer.draft().args());
        assertFalse(answer.draft().direct());
        assertTrue(answer.message().contains("14 格"));
        assertTrue(answer.message().contains("27 兵"));
        assertTrue(answer.message().contains("口粮 90"));
        assertTrue(CounselOrders.resolve("那就这么做！", ctx).confirmPrevious());
        assertNull(CounselOrders.resolve("那就这么做？", ctx));
    }

    @Test
    void openingSuggestsPopulationOrDefenseWhenTheReadingsWarrantIt() {
        var map = new MapReadings();
        var hungry = new CityInfo(5, 1, "云港", 120, 80, 120, 80, 35, 80, 0, 1, 2, 8);
        var shortage = context(map, hungry, List.of(), List.of(), List.of());
        var opening = CounselOrders.resolve("开局问计", shortage);
        assertEquals(List.of("defend", "5"), opening.draft().args());
        assertFalse(opening.draft().direct());
        assertTrue(opening.message().contains("暂停从本城开拓"));
        assertTrue(opening.message().contains("粮 80"));
        assertTrue(opening.message().contains("每天可省 5 粮"));
        assertEquals(opening.draft(), CounselOrders.resolve("首都缺粮怎么办？", shortage).draft());
        assertEquals("low-food:5", CounselOrders.proactive(shortage).key());

        var alert = new RealmAlert.Alert(RealmAlert.Kind.INCOMING, 5, 2, 7, "山国正攻向云港。", "应当留出增援。", 40, 4);
        var threatened = context(map, hungry, List.of(), List.of(alert), List.of());
        var defense = CounselOrders.resolve("开局问计", threatened);
        assertEquals(AiActionService.KIND_SET_CITY_POLICY, defense.draft().kind());
        assertTrue(defense.message().contains("山国正攻向云港"));
        assertNull(CounselOrders.proactive(threatened));
        assertEquals(0, map.requests);
    }

    @Test
    void directionsUseSeparateAuthoritativeQueriesAndReadOnlyQuestionsStayReadOnly() {
        var map = new MapReadings();
        var ctx = context(map);
        assertTrue(CounselOrders.resolve("往东建新城", ctx).awaitingSurvey());
        assertEquals("5:EAST", map.request);
        assertTrue(CounselOrders.resolve("去林地建城", ctx).awaitingSurvey());
        assertEquals("5:WOODLAND", map.request);
        assertTrue(CounselOrders.resolve("在这里建城", ctx).awaitingSurvey());
        assertEquals("130,80", map.request);
        map.result = READY;
        var shortSurvey = CounselOrders.resolve("勘察林地", ctx);
        assertNotNull(shortSurvey);
        assertNull(shortSurvey.draft());
        var asked = CounselOrders.resolve("这里建城合适吗？", ctx);
        assertNull(asked.draft());
        assertTrue(asked.message().contains("所选点附近的可建落点为 (132,82)"));
        assertTrue(CounselOrders.resolve("在（130，80）建城", ctx).draft().direct());
        for (String phrase : List.of("不要往东建城", "明天到林地建城", "先在这里建城，再让新城守城", "在这里建城并攻打山国")) {
            assertNull(CounselOrders.resolve(phrase, ctx), phrase);
        }
    }

    @Test
    void enoughPeopleUsesPreviousSpecificTargetOnlyAndDifferentiateReviewFromAuthorization() {
        var map = new MapReadings();
        map.result = ColonySurvey.refused("人口至少需要 50，当前 30");
        var small = new CityInfo(5, 1, "云港", 120, 80, 30, 180, 15, 80, 0, 1, 2, 8);
        var ctx = context(map, small, List.of(), List.of(), List.of());
        var refusal = CounselOrders.resolve("向东建城", ctx);
        assertNull(refusal.draft());
        assertTrue(refusal.message().contains("还差 20 人"));
        assertEquals(0, map.requests);
        assertNull(CounselOrders.resolve("够人就走", ctx).draft());
        var withTarget = ctx.withFollowUp(refusal.followUp());
        var growth = CounselOrders.resolve("先发展人口", withTarget).draft();
        assertEquals("POPULATION_REVIEW", growth.kind());
        assertTrue(growth.direct());
        assertEquals(List.of("5", "256", "0", Integer.toString(SimRules.EXPAND_MIN_POPULATION)), growth.args());
        assertFalse(CounselOrders.resolve("够人就走吗？", withTarget).draft().direct());
        var auto = CounselOrders.resolve("够人就走", withTarget).draft();
        assertEquals("AUTO_EXPANSION", auto.kind());
        assertTrue(auto.direct());
        assertEquals(List.of("5", "256", "0", Integer.toString(SimRules.EXPAND_MIN_POPULATION)), auto.args());

        var review = CounselOrders.resolve("先发展人口，等人口到100人再建城", ctx);
        assertEquals("POPULATION_REVIEW", review.draft().kind());
        assertFalse(review.draft().direct());
        assertEquals("POPULATION_REVIEW", CounselOrders.resolve("人口到120人提醒我", ctx).draft().kind());
        assertEquals("GARRISON_FLOOR", CounselOrders.resolve("首都至少留守5人", ctx).draft().kind());
        assertEquals(List.of("5", "-1", "-1", "100"), review.draft().args());
        assertEquals("AUTO_EXPANSION", CounselOrders.resolve("人口达到120就自动往东建城", ctx).draft().kind());
    }

    @Test
    void missionOperationsStayWithinTheCurrentRealmAndRequireUnambiguousTargets() {
        var map = new MapReadings();
        var review = new Mission(4, 1, Mission.Type.POPULATION_REVIEW, Mission.State.NEEDS_REVIEW, 5, -1, -1, 100, 0, 2, "人口已达标");
        var auto = new Mission(3, 1, Mission.Type.AUTO_EXPANSION, Mission.State.PAUSED, 5, -1, -1, 100, 0, 4, "自动开拓已暂停");
        var foreign = new Mission(9, 2, Mission.Type.AUTO_EXPANSION, Mission.State.ACTIVE, 8, -1, -1, 60, 0, 9, "他国委托");
        var ctx = context(map, HOME, List.of(review, auto, foreign), List.of(), List.of());
        assertNull(CounselOrders.resolve("取消委托", ctx).draft());
        assertNull(CounselOrders.resolve("取消委托#9", ctx).draft());
        assertEquals(CounselOrders.MISSION_DISPATCH, CounselOrders.resolve("派出委托#4", ctx).draft().kind());
        assertEquals(CounselOrders.MISSION_RESUME, CounselOrders.resolve("恢复3号委托", ctx).draft().kind());
        var adjusted = CounselOrders.resolve("把委托#3的门槛改为150", ctx).draft();
        assertEquals(CounselOrders.MISSION_ADJUST, adjusted.kind());
        assertEquals(List.of("3", "150"), adjusted.args());
        var floor = CounselOrders.resolve("让云港的驻军不低于12", ctx);
        assertNotNull(floor);
        assertEquals(List.of("5", "-1", "-1", "12"), floor.draft().args());
        assertFalse(CounselOrders.resolve("查看我的委托", ctx).message().contains("他国委托"));
    }

    @Test
    void spokenPopulationMineralAndConflictQuestionsUseTheCurrentReadings() {
        var map = new MapReadings();
        map.owner = 2;
        var tense = new StanceInfo(1, 2, Stance.TENSION.ordinal(), 0);
        var ctx = context(map, HOME, List.of(), List.of(), List.of(tense));
        var people = CounselOrders.resolve("能不能那优先发展一下人口呢多弄一点房子什么", ctx);
        assertEquals(List.of("9", "1", "POPULATION", "5"), people.draft().args());
        assertTrue(people.draft().direct());
        assertNull(CounselOrders.resolve("先发展人口", ctx));
        var mineral = CounselOrders.resolve("能不能派军队占领旁边矿物点", ctx);
        assertNull(mineral.draft());
        assertTrue(mineral.message().contains("山国疆域内"));
        assertTrue(mineral.message().contains("30%"));
        assertTrue(CounselOrders.resolve("刚才怎么样了", ctx).message().contains("第 7 天"));
        assertTrue(CounselOrders.resolve("有冲突吗？", ctx).message().contains("山国"));
    }

    private static CounselOrders.Context context(MapReadings map) {
        return context(map, HOME, List.of(), List.of(), List.of());
    }

    private static CounselOrders.Context context(MapReadings map, CityInfo home, List<Mission> missions,
                                                  List<RealmAlert.Alert> alerts, List<StanceInfo> stances) {
        var polities = List.of(new PolityInfo(1, "海国", 0, 5, 1, 35), new PolityInfo(2, "山国", 0, 8, 1, 40));
        var cities = List.of(home, new CityInfo(8, 2, "山城", 60, 90, 140, 400, 40, 65, 0, 1, 2, 8));
        var snapshot = new SimSnapshot(7, 1, 256, 0, SimSnapshot.SELECT_CITY, 5, true, true, true, false,
                true, true, true, true, 4, polities, cities, List.of(), List.of(),
                SimSnapshot.PHASE_RUNNING, stances, List.of(), List.of());
        return new CounselOrders.Context(snapshot, 1, 9, 5, LAND, missions, alerts, map);
    }

    private static final class MapReadings implements CounselOrders.Survey {
        ColonySurvey result;
        int owner;
        int requests;
        String request;

        @Override public ColonySurvey site(int x, int z) { return result; }
        @Override public ColonySurvey candidates(int city, String preference) { return result; }
        @Override public boolean requestSite(int x, int z) {
            request = x + "," + z;
            requests++;
            return true;
        }
        @Override public boolean requestCandidates(int city, String preference) {
            request = city + ":" + preference;
            requests++;
            return true;
        }
        @Override public int siteOwner(SimSnapshot snapshot, int x, int z) { return owner; }
    }
}
