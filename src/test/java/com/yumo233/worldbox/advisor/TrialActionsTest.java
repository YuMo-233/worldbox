package com.yumo233.worldbox.advisor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.order.ArmyOrderMode;
import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.worldbox.sim.CivicArea;

class TrialActionsTest {
    @Test void conversationalCityPoliciesConfirmTheNamedOrFrozenCity() {
        var cities = List.of(city(10, 1, "王城"), city(11, 1, "北关"), city(20, 2, "南关"));
        var selected = turn(11, 0, cities);
        var defend = new PlanConfirm.SetCityPolicy(List.of(11), CityPolicy.DEFEND, 0, 0);
        var expand = new PlanConfirm.SetCityPolicy(List.of(11), CityPolicy.EXPAND, 0, 0);
        var namedDefense = intent("policy", "defend", "named_city", "now");
        var namedExpansion = intent("policy", "expand", "named_city", "now");
        assertEquals(defend, plan(turn(0, 0, cities), "北关的人先留在家里", namedDefense));
        assertEquals(defend, plan(selected, "让这座城留守", intent("policy", "defend", "city", "now")));
        assertEquals(expand, plan(selected, "这座城恢复自主扩张", intent("policy", "expand", "city", "now")));
        assertEquals(expand, plan(selected, "让北关自己往外开拓", namedExpansion));
        assertEquals(expand, plan(selected, "北关放手让居民自己开拓", namedExpansion));
        assertThrows(IllegalArgumentException.class, () -> plan(selected, "北关的人先留在家里", namedExpansion));
        assertThrows(IllegalArgumentException.class, () -> plan(selected, "让南关留守", namedDefense));
        assertThrows(IllegalArgumentException.class, () -> plan(turn(10, 0, cities), "北关的人先留在家里",
                intent("policy", "defend", "city", "now")));
        assertThrows(IllegalArgumentException.class, () -> plan(turn(0, 0, cities), "让这座城留守",
                intent("policy", "defend", "city", "now")));
        var duplicate = turn(11, 0, List.of(city(11, 1, "北关"), city(20, 2, "北关")));
        assertThrows(IllegalArgumentException.class, () -> plan(duplicate, "北关的人先留在家里", namedDefense));
    }

    @Test void conversationalPolicyFragmentsAndTimedOrdersCannotStageACityPolicy() {
        var turn = turn(11, 0, List.of(city(10, 1, "王城"), city(11, 1, "北关")));
        var defend = intent("policy", "defend", "city", "now");
        var expand = intent("policy", "expand", "city", "now");
        for (String words : List.of("先留在家里", "让这座城留守吗", "别让这座城留守",
                "全国恢复自主扩张", "全国暂停开拓", "这座城派人往外建城", "这座城留三十人守城",
                "让这座城留守，顺便征兵", "我在想这座城恢复自主扩张的事")) {
            assertThrows(IllegalArgumentException.class, () -> plan(turn, words, defend), words);
            assertThrows(IllegalArgumentException.class, () -> plan(turn, words, expand), words);
        }
        assertThrows(IllegalArgumentException.class, () -> plan(turn, "明天让这座城留守",
                intent("policy", "defend", "city", "day")));
        assertThrows(IllegalArgumentException.class, () -> plan(turn, "等兵力达到30，再让这座城自己往外开拓",
                intent("policy", "expand", "city", "troops")));
    }

    @Test void stagesTheSpokenCityPolicyWithoutMapSelection() {
        var turn = turn(0, 0);
        String words = "军师，帮我把 Dev 城的城策改成守城吧。";
        var defend = new PlanConfirm.SetCityPolicy(List.of(1), CityPolicy.DEFEND, 0, 0);
        assertEquals(AdvisorTurn.Mode.ACT, AdvisorTurn.mode(words));
        assertEquals(defend, plan(turn, words, intent("policy", "defend", "named_city", "now")));
        assertEquals(defend, plan(turn, words, intent("policy", "defend", "city", "now")));
        assertEquals(defend, plan(turn, "把城 #1 的城策改成守城", intent("policy", "defend", "city", "now")));
        assertEquals(defend, plan(turn, "把城 ＃１ 的城策改成守城", intent("policy", "defend", "city", "now")));
        assertThrows(IllegalArgumentException.class,
                () -> plan(turn, words, intent("policy", "expand", "named_city", "now")));
        assertThrows(IllegalArgumentException.class,
                () -> plan(turn(11, 0), words, intent("policy", "defend", "city", "now")));
    }

    @Test void refusesAmbiguousOrUnauthorizedCityPolicyTargets() {
        var turn = turn(0, 0);
        var city = intent("policy", "defend", "city", "now");
        for (String words : List.of("把这座城的城策改成守城", "把德夫城的城策改成守城", "把MyDev 城的城策改成守城",
                "把 Dev 城 #11 的城策改成守城", "把 Dev 城和王城的城策改成守城", "把城 #1 和城 #11 改成守城",
                "把城 #1.5 的城策改成守城", "把城 #99 的城策改成守城", "把城 #20 的城策改成守城",
                "把北境城的城策改成守城", "军师，别把 Dev 城的城策改成守城。",
                "军师，帮我把 Dev 城的城策改成守城好吗？")) {
            assertThrows(IllegalArgumentException.class, () -> plan(turn, words, city), words);
        }
        var duplicate = turn(0, 0, List.of(city(1, 1, "Dev城"), city(20, 2, "Dev 城")));
        assertThrows(IllegalArgumentException.class, () -> plan(duplicate, "把 Dev 城的城策改成守城", city));
        assertThrows(IllegalArgumentException.class, () -> plan(duplicate, "把 Dev 城的城策改成守城",
                intent("policy", "defend", "named_city", "now")));
    }

    @Test void usesTheFrozenCityForConversationalReferences() {
        var defend = new PlanConfirm.SetCityPolicy(List.of(11), CityPolicy.DEFEND, 0, 0);
        for (String words : List.of("把这座城改成守城吧", "把那座城改成守城", "刚才那座城改守城", "另一座城改守城")) {
            assertEquals(defend, plan(turn(11, 0), words, intent("policy", "defend", "city", "now")));
        }
    }

    @Test void keepsTheFrozenCapitalAndBothPolicyConditions() {
        var capitalOrder = intent("policy", "defend", "capital", "both");
        var action = plan(turn(20, 0), "第12天，等兵力达到30，再把首都城策改成守城", capitalOrder);
        assertEquals(new PlanConfirm.SetCityPolicy(List.of(10), CityPolicy.DEFEND, 12, 30), action);
        var selectedOrder = intent("policy", "defend", "city", "now");
        assertThrows(IllegalArgumentException.class, () -> plan(turn(20, 0), "把这座城改成守城", selectedOrder));
        assertThrows(IllegalArgumentException.class, () -> plan(turn(10, 0), "把城#11改成守城", selectedOrder));
        assertThrows(IllegalArgumentException.class, () -> plan(turn(10, 0), "不要把这座城改成守城", selectedOrder));
    }

    @Test void retainsDevelopmentFocusAndRejectsTimedDevelopment() {
        var action = (PlanConfirm.Orders) plan(turn(10, 0), "请让首都优先发展人口",
                intent("policy", "population", "capital", "now"));
        assertEquals(List.of(new PlanConfirm.Orders.Spec(AiActionService.KIND_DEVELOP_REALM,
                List.of("5", "1", "POPULATION", "10"))), action.orders());
        assertThrows(IllegalArgumentException.class, () -> plan(turn(10, 0), "明天请让首都优先发展人口",
                intent("policy", "population", "capital", "day")));
    }

    @Test void developmentChecksModelFocusAndNamedCityAndStagesConfirmation() {
        var turn = turn(0, 0);
        String words = "把河谷城的城策改成科研";
        var research = (PlanConfirm.Orders) plan(turn, words, intent("policy", "research", "named_city", "now"));
        assertEquals(List.of(new PlanConfirm.Orders.Spec(AiActionService.KIND_DEVELOP_REALM,
                List.of("5", "1", "RESEARCH", "11"))), research.orders());
        assertEquals("把「河谷城」的发展方向调整为科技", research.label());
        assertThrows(IllegalArgumentException.class,
                () -> plan(turn, words, intent("policy", "balanced", "named_city", "now")));
        assertThrows(IllegalArgumentException.class,
                () -> plan(turn, words, intent("policy", "research", "local", "now")));
        assertThrows(IllegalArgumentException.class,
                () -> plan(turn, "让北境城优先发展科技", intent("policy", "research", "named_city", "now")));
        var balance = (PlanConfirm.Orders) plan(turn, "让首都恢复均衡发展",
                intent("policy", "balanced", "capital", "now"));
        assertEquals(List.of("5", "1", "BALANCED", "10"), balance.orders().getFirst().args());
    }

    @Test void onlyExplicitNationwideDevelopmentAppliesToAllCities() {
        var local = intent("policy", "research", "local", "now");
        var wholeRealm = (PlanConfirm.Orders) plan(turn(11, 0), "让全国优先发展科技", local);
        assertEquals(List.of("5", "1", "RESEARCH", "0"), wholeRealm.orders().getFirst().args());
        var selected = (PlanConfirm.Orders) plan(turn(11, 0), "优先发展科技", local);
        assertEquals(List.of("5", "1", "RESEARCH", "11"), selected.orders().getFirst().args());
        var onlyCity = turn(0, 0, List.of(city(10, 1, "王城"), city(20, 2, "北境城")));
        var unambiguous = (PlanConfirm.Orders) plan(onlyCity, "发展科技", local);
        assertEquals(List.of("5", "1", "RESEARCH", "10"), unambiguous.orders().getFirst().args());
        assertThrows(IllegalArgumentException.class, () -> plan(turn(0, 0), "发展科技", local));
        assertThrows(IllegalArgumentException.class, () -> plan(turn(20, 0), "发展科技", local));
        assertThrows(IllegalArgumentException.class, () -> plan(turn(11, 0), "让全国发展科技",
                intent("policy", "research", "city", "now")));
    }

    @Test void shortAnswersApproveOnlyTheAdjacentImmediateCityPolicy() {
        var turn = turn(11, 0);
        var defend = intent("policy", "defend", "city", "now");
        var defense = plan(turn, "让这座城留守", defend);
        var timedDefense = plan(turn, "明天把这座城改成守城", intent("policy", "defend", "city", "day"));
        var research = plan(turn, "把这座城的城策改成科研", intent("policy", "research", "city", "now"));
        var settlement = plan(turn, "请在这里建城", new FunctionIntent("settle", Map.of("target", "point")));

        for (String assent : List.of("好", "可以", "行")) {
            assertTrue(TrialConsent.permits(defense, assent, true), assent);
            assertFalse(TrialConsent.permits(defense, assent, false), assent);
            assertFalse(TrialConsent.permits(timedDefense, assent, true), assent);
            assertFalse(TrialConsent.permits(research, assent, true), assent);
            assertFalse(TrialConsent.permits(settlement, assent, true), assent);
            assertThrows(IllegalArgumentException.class, () -> plan(turn, assent, defend), assent);
        }
        assertThrows(IllegalArgumentException.class, () -> plan(turn, "让这座城留守",
                intent("policy", "research", "city", "now")));
        assertThrows(IllegalArgumentException.class, () -> plan(turn, "把这座城的城策改成科研", defend));
    }

    @Test void verifiesArmyModeAndKeepsTheOriginalRouteAndDay() {
        var action = (PlanConfirm.OrderArmy) plan(turn(0, 0), "明天让第3军增援河谷城",
                intent("army", "move", "named_city", "day"));
        assertEquals(ArmyOrderMode.REINFORCE, action.mode());
        assertEquals(3, action.armyId());
        assertEquals(11, action.targetCityId());
        assertEquals(8, action.whenDay());
        assertEquals(new PlanConfirm.ArmyRoute(3, 10, 20, true), action.route());
        assertThrows(IllegalArgumentException.class, () -> plan(turn(0, 0), "第3军改道去北境城",
                intent("army", "move", "named_city", "now")));
        assertThrows(IllegalArgumentException.class, () -> plan(turn(0, 0), "第3军增援河谷城",
                intent("army", "attack", "named_city", "now")));
        assertThrows(IllegalArgumentException.class, () -> plan(turn(0, 4), "这支军队撤回母城",
                intent("army", "retreat", "army", "now")));
    }

    @Test void verifiesDiplomaticDirectionAndExplicitPendingMail() {
        var declaration = intent("diplomacy", "declare_war", "named_polity", "");
        assertEquals(new PlanConfirm.SendMail(2, AdvisorMailKind.DECLARE_WAR, ""),
                plan(turn(10, 0), "向北国宣战", declaration));
        assertThrows(IllegalArgumentException.class, () -> plan(turn(10, 0), "向北国求和", declaration));
        var vassal = intent("diplomacy", "vassal", "named_polity", "");
        assertEquals(new PlanConfirm.SendMail(2, AdvisorMailKind.VASSAL, ""),
                plan(turn(10, 0), "要求北国称臣", vassal));
        assertThrows(IllegalArgumentException.class, () -> plan(turn(10, 0), "向北国称臣", vassal));
        var reply = intent("diplomacy", "counter", "mail", "");
        assertEquals(new PlanConfirm.ReplyMail(73, "counter", AdvisorMailKind.PEACE, ""),
                plan(turn(10, 0), "反提信件#73，改提求和", reply));
        assertThrows(IllegalArgumentException.class, () -> plan(turn(10, 0), "反提信件#74，改提求和", reply));
        assertThrows(IllegalArgumentException.class, () -> plan(turn(10, 0), "反提信件#73", reply));
    }

    @Test void settlementUsesOneFrozenPointAndRejectsWaterOrChangedCoordinates() {
        var settlement = new FunctionIntent("settle", Map.of("target", "point"));
        var turn = turn(10, 0);
        var action = (PlanConfirm.Orders) plan(turn, "请在（12，35）建一座新城", settlement);
        assertEquals(List.of(new PlanConfirm.Orders.Spec(AiActionService.KIND_SETTLE, List.of("12", "35"))),
                action.orders());
        assertThrows(IllegalArgumentException.class, () -> plan(turn, "在 (13,35) 建一座新城", settlement));
        assertThrows(IllegalArgumentException.class, () -> plan(turn, "明天在 (12,35) 建城", settlement));
        assertThrows(IllegalArgumentException.class, () -> plan(turn, "请在这里建城，再开垦农田", settlement));
        var wet = new AdvisorDispatch.Turn(turn.identity(), turn.snapshot(), turn.selectedKind(), turn.selectedId(),
                new CouncilSite(12, 35, true, null), turn.area(), "", "", List.of(), turn.binding());
        assertThrows(IllegalArgumentException.class, () -> plan(wet, "在 (12,35) 建城", settlement));
    }

    @Test void refusesAlteredBoundParametersEvenWhenTheWordsAreValid() {
        var turn = turn(10, 0);
        String words = "明天把首都城策改成守城";
        var intent = intent("policy", "defend", "capital", "day");
        var differentCity = new FunctionIntentBinding.Bound(intent, 11, 0, 0, 0, null, 8, 0);
        var differentDay = new FunctionIntentBinding.Bound(intent, 10, 0, 0, 0, null, 9, 0);
        assertThrows(IllegalArgumentException.class, () -> TrialActions.plan(turn, words, differentCity));
        assertThrows(IllegalArgumentException.class, () -> TrialActions.plan(turn, words, differentDay));
    }

    @Test void autoSettlementRequiresOneUnlocatedUnconditionalOrder() {
        var pinned = turn(10, 0);
        var unlocated = withoutPoint(pinned);
        TrialActions.validateAuto(unlocated, "我的意思是去别的地方再建一座城");
        TrialActions.validateAuto(unlocated, "去别处建城");
        TrialActions.validateAuto(unlocated, "军师，帮我另找个合适的地方建一座新城吧。");
        for (String words : List.of("如果粮食够就建城", "明天建一座城", "可以去别的地方建城吗？",
                "先别建城", "在这里建城", "在（12，35）建城", "去林地建城", "去河边建城",
                "把这座城的城策改成扩张", "建一座城，再改城策")) {
            assertThrows(IllegalArgumentException.class, () -> TrialActions.validateAuto(unlocated, words), words);
        }
        assertThrows(IllegalArgumentException.class, () -> TrialActions.validateAuto(pinned, "再建一座城"));
    }

    @Test void miningConstructionRequiresAnExplicitBuildAndOneRealPoint() {
        var pinned = turn(10, 0);
        TrialActions.validateMine(pinned, "就在那造一个建筑去挖矿");
        TrialActions.validateMine(pinned, "请在坐标 12，35 建座矿场。");
        for (String words : List.of("在这里采矿", "去挖矿", "盖一座建筑", "在（13，35）修建矿场",
                "在照片里建矿场", "可以在这里建矿场吗？", "先别在这里建矿场", "等粮食够了再在这里建矿场")) {
            assertThrows(IllegalArgumentException.class, () -> TrialActions.validateMine(pinned, words), words);
        }
        assertThrows(IllegalArgumentException.class,
                () -> TrialActions.validateMine(withoutPoint(pinned), "就在那造一个建筑去挖矿"));
    }

    private static AdvisorDispatch.Turn withoutPoint(AdvisorDispatch.Turn turn) {
        var binding = turn.binding();
        var unlocated = new FunctionIntentBinding.Context(binding.cityId(), binding.armyId(), binding.polityId(),
                binding.mailId(), null, binding.cities(), binding.polities(), binding.currentDay(), binding.capitalId());
        return new AdvisorDispatch.Turn(turn.identity(), turn.snapshot(), turn.selectedKind(), turn.selectedId(),
                null, null, "", turn.words(), List.of(), unlocated);
    }

    private static FunctionIntent intent(String tool, String action, String target, String when) {
        return new FunctionIntent(tool, when.isEmpty() ? Map.of("action", action, "target", target)
                : Map.of("action", action, "target", target, "when", when));
    }

    private static PlanConfirm.Stashed plan(AdvisorDispatch.Turn turn, String words, FunctionIntent intent) {
        var bound = FunctionIntentBinding.bind(intent, words, turn.binding()).orElseThrow(IllegalArgumentException::new);
        return TrialActions.plan(turn, words, bound);
    }

    private static AdvisorDispatch.Turn turn(int selectedCity, int selectedArmy) {
        return turn(selectedCity, selectedArmy, List.of(city(10, 1, "王城"), city(11, 1, "河谷城"),
                city(20, 2, "北境城"), city(1, 1, "Dev城")));
    }

    private static AdvisorDispatch.Turn turn(int selectedCity, int selectedArmy, List<SimSnapshot.CityInfo> cities) {
        var polities = List.of(new SimSnapshot.PolityInfo(1, "本国", 0, 10, 3, 50),
                new SimSnapshot.PolityInfo(2, "北国", 0, 20, 1, 50));
        var armies = List.of(new SimSnapshot.ArmyInfo(3, 1, 10, 14, 14, 20, 20, true),
                new SimSnapshot.ArmyInfo(4, 2, 20, 28, 28, 30, 0, false));
        int kind = selectedArmy > 0 ? SimSnapshot.SELECT_ARMY : selectedCity > 0 ? SimSnapshot.SELECT_CITY : SimSnapshot.SELECT_NONE;
        int id = selectedArmy > 0 ? selectedArmy : selectedCity;
        var snapshot = new SimSnapshot(7, 1, 128, 0, kind, id, true, true, true, true, polities, cities, armies);
        var identity = new AdvisorDispatch.Identity(new PlanBinding.Scope(1, new Object(), 1, 5), new Object(), 2, 7);
        var target = new FunctionIntentBinding.Context(selectedCity, selectedArmy, selectedCity == 20 ? 2 : 1, 73,
                new FunctionIntentBinding.Point(12, 35),
                cities.stream().map(c -> new FunctionIntentBinding.Named(c.id(), c.name())).toList(),
                polities.stream().map(p -> new FunctionIntentBinding.Named(p.id(), p.name())).toList(), 7, 10);
        return new AdvisorDispatch.Turn(identity, snapshot, kind, id, null, new CivicArea("POINT", 12, 35, 12, 35),
                "", "", List.of(), target);
    }

    private static SimSnapshot.CityInfo city(int id, int polity, String name) {
        return new SimSnapshot.CityInfo(id, polity, name, 0, 0, 80, 200, 30, 70, 1, 1, 0, 5);
    }
}
