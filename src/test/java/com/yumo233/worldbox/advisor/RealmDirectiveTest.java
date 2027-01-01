package com.yumo233.worldbox.advisor;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.net.AiActionPayload;
import com.yumo233.worldbox.net.SimSnapshot.CityInfo;
import com.yumo233.worldbox.net.SimSnapshot.PolityInfo;
import com.yumo233.worldbox.net.SimSnapshot.StanceInfo;
import com.yumo233.worldbox.sim.SiteResources;
import com.yumo233.worldbox.sim.Stance;
import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.worldbox.sim.DevelopmentFocus;
import com.yumo233.worldbox.sim.internal.SandboxSim;

class RealmDirectiveTest {
    private static final CouncilSite BANK = new CouncilSite(120, 85, false, new SiteResources(2, 40, 30));
    private static final SimSnapshot WORLD = snapshot(2, "松岭", List.of());

    @Test
    void developmentRecognizesExplicitSingleOrdersAndKeepsTheirTarget() {
        assertEquals(List.of("4", "1", "RESEARCH", "0"),
                RealmDevelopment.parse("请优先发展科技。").args(WORLD, 1, 5, 4));
        assertEquals(List.of("4", "2", "POPULATION", "5"),
                RealmDevelopment.parse("让这座城发展人口").args(WORLD, 2, 5, 4));
        assertEquals(List.of("4", "2", "BALANCED", "5"),
                RealmDevelopment.parse("让都城恢复均衡发展").args(WORLD, 2, 0, 4));
        assertThrows(IllegalArgumentException.class, () -> RealmDevelopment.parse("让云港发展人口").args(WORLD, 1, 6, 4));
        assertThrows(IllegalArgumentException.class, () -> RealmDevelopment.parse("让这座城发展人口").args(WORLD, 2, 0, 4));
        for (String words : List.of("要不要发展科技", "发展人口好吗？", "先不发展人口", "如果要发展人口",
                "明天发展科技", "想知道怎么发展人口", "和我分析发展科技", "发展科技还是人口",
                "先发展科技再发展人口", "先攻打云港，再发展人口")) {
            assertNull(RealmDevelopment.parse(words), words);
            assertNull(RealmDirective.local(WORLD, 1, words, BANK, 5), words);
        }
    }

    @Test
    void developmentActionRequiresCurrentRoundAndAnOwnedCityWithoutChangingPolicy() {
        var sim = new SandboxSim(20261206L, 256);
        int mine = sim.foundPolity("山国", 0xFFFF0000);
        int other = sim.foundPolity("海国", 0xFF0000FF);
        int home = sim.foundCityForce(mine, 60, 60, 100, "山城");
        int abroad = sim.foundCityForce(other, 160, 160, 100, "海城");
        UUID player = UUID.randomUUID();
        sim.bindPlayerPolity(player.toString(), mine);
        sim.setCityPolicy(home, CityPolicy.MUSTER);
        var focus = development(mine, home, 4);
        assertFalse(AiActionService.apply(sim, other, player, new AiActionPayload(1,
                "set_city_policy", java.util.List.of(Integer.toString(abroad), "MUSTER", "confirmed")), 4).ok());
        assertFalse(AiActionService.apply(sim, mine, player,
                new AiActionPayload(2, "god_disaster", java.util.List.of("confirmed")), 4).ok());
        assertFalse(AiActionService.apply(sim, mine, player, focus, 5).ok());
        assertFalse(AiActionService.apply(sim, mine, UUID.randomUUID(), focus, 4).ok());
        assertFalse(AiActionService.apply(sim, mine, player, development(other, home, 4), 4).ok());
        assertFalse(AiActionService.apply(sim, mine, player, development(mine, abroad, 4), 4).ok());
        assertEquals(DevelopmentFocus.BALANCED, sim.city(home).developmentFocus);
        assertTrue(AiActionService.apply(sim, mine, player, development(mine, 0, 4), 4).ok());
        assertEquals(DevelopmentFocus.RESEARCH, sim.city(home).developmentFocus);
        assertEquals(DevelopmentFocus.BALANCED, sim.city(abroad).developmentFocus);
        assertEquals(CityPolicy.MUSTER, sim.city(home).policy);
    }

    private static AiActionPayload development(int polity, int city, int round) {
        return new AiActionPayload(1, AiActionService.KIND_DEVELOP_REALM,
                List.of(Integer.toString(round), Integer.toString(polity), "RESEARCH", Integer.toString(city)));
    }

    @Test
    void clearOrdersGoToConfirmationWithoutModelText() {
        var colony = RealmDirective.local(WORLD, 1, "在这里建城，请派开拓队。", BANK, 0);
        assertEquals(List.of("120", "85"), colony.orders().getFirst().args());
        assertEquals(AiActionService.KIND_SETTLE, colony.orders().getFirst().kind());
        var advance = RealmDirective.local(WORLD, 1, "选兵力充足的城反攻云港", null, 6);
        assertEquals(List.of("2", "5"), advance.orders().getFirst().args());
        assertEquals(AiActionService.KIND_POLITY_ATTACK, advance.orders().getFirst().kind());
        assertEquals(List.of("2", "0"), RealmDirective.local(WORLD, 1, "攻打海国", null, 6).orders().getFirst().args());
        assertEquals(List.of("muster", "5"), RealmDirective.local(WORLD, 2, "让这座城征兵", null, 5).orders().getFirst().args());
        assertThrows(IllegalArgumentException.class, () -> RealmDirective.local(WORLD, 1, "让这座城守城", null, 5));
        assertTrue(PlanConfirm.commands(colony).getFirst().args().contains(AiActionService.CONFIRMED));
    }

    @Test
    void plainDefenseOrdersActOnTheOnlyCityWithoutMapSelection() {
        var single = snapshot(1, "Dev", 3, "松岭", List.of());
        var scope = new PlanBinding.Scope(1, new Object(), 1, 4);
        for (String words : List.of("把城守住吧。", "先让大家留在城里，把城守住吧。",
                "那就先留在家里把城守好。请把咱们这座 Dev 城从扩张改成守城。",
                "好，麻烦你现在就把咱们唯一这座城改成守城。")) {
            var order = RealmDirective.local(single, 1, words, null, 0);
            assertNotNull(order, words);
            assertEquals(AiActionService.KIND_SET_CITY_POLICY, order.orders().getFirst().kind(), words);
            assertEquals(List.of(CityPolicy.DEFEND.id(), "5"), order.orders().getFirst().args(), words);
            assertTrue(new AdvisorTurn(scope, words).direct(order), words);
            assertDoesNotThrow(() -> RealmDirective.validateImmediatePolicy(single, 1, words, 0,
                    new PlanConfirm.SetCityPolicy(List.of(5), CityPolicy.DEFEND, 0, 0)), words);
        }
    }

    @Test
    void directPolicyChecksOriginalOrderAndCity() {
        var single = snapshot(1, "Dev", 3, "松岭", List.of());
        var multiple = snapshot(1, "Dev", 1, "松岭", List.of());
        var defend = new PlanConfirm.SetCityPolicy(List.of(5), CityPolicy.DEFEND, 0, 0);
        for (String words : List.of("先别让大家留在城里，把城守住吧。", "先让大家留在城里，把城守住好吗？",
                "如果对方来袭，就把这座城改成守城。", "等到第8天再把这座城改成守城。",
                "别把咱们唯一这座城改成守城。")) {
            assertNull(RealmDirective.local(single, 1, words, null, 0), words);
            assertThrows(IllegalArgumentException.class, () ->
                    RealmDirective.validateImmediatePolicy(single, 1, words, 0, defend), words);
        }
        String implicit = "先让大家留在城里，把城守住吧。";
        assertThrows(IllegalArgumentException.class, () -> RealmDirective.local(multiple, 1, implicit, null, 5));
        assertThrows(IllegalArgumentException.class, () -> RealmDirective.validateImmediatePolicy(multiple, 1, implicit, 5, defend));
        assertThrows(IllegalArgumentException.class, () -> RealmDirective.local(single, 1, "把松岭改成守城", null, 0));
        assertThrows(IllegalArgumentException.class, () ->
                RealmDirective.validateImmediatePolicy(single, 1, "把松岭改成守城", 0, defend));
        assertThrows(IllegalArgumentException.class, () ->
                RealmDirective.validateImmediatePolicy(multiple, 1, "把 Dev 城从扩张改成守城", 0,
                        new PlanConfirm.SetCityPolicy(List.of(6), CityPolicy.DEFEND, 0, 0)));
        assertThrows(IllegalArgumentException.class, () ->
                RealmDirective.validateImmediatePolicy(single, 1, "把 Dev 城从扩张改成守城", 0,
                        new PlanConfirm.SetCityPolicy(List.of(5), CityPolicy.EXPAND, 0, 0)));
        assertDoesNotThrow(() -> RealmDirective.validateImmediatePolicy(WORLD, 2, "让首都守城", 0, defend));
        assertDoesNotThrow(() -> RealmDirective.validateImmediatePolicy(multiple, 1, "让 Dev 城守城", 0, defend));
    }

    @Test
    void developmentBindsTheMarkedSiteAndWaitsForItsNewCity() {
        var order = RealmDirective.local(WORLD, 1, "先在这里建城，再让新城守城。", BANK, 5);
        var spec = order.orders().getFirst();
        assertEquals(AiActionService.KIND_PLAN, spec.kind());
        var plan = Plans.decodePayload(spec.args());
        assertEquals(List.of("120", "85"), plan.steps().getFirst().args());
        assertEquals(List.of("defend", "$city"), plan.steps().getLast().args());
        assertEquals(2, plan.steps().size());
        assertEquals(AiActionService.CONFIRMED, PlanConfirm.commands(order).getFirst().args().getLast());
        var develop = RealmDirective.local(WORLD, 1, "把这片地发展起来", BANK, 0);
        assertEquals(List.of("expand", "$city"),
                Plans.decodePayload(develop.orders().getFirst().args()).steps().getLast().args());
        assertThrows(IllegalArgumentException.class, () -> RealmDirective.local(WORLD, 1, "发展这里", null, 0));
        assertNull(RealmDirective.local(WORLD, 1, "要不要先在这里建城再守城？", BANK, 0));
        assertNull(RealmDirective.local(WORLD, 1, "不要在这里建城再守城", BANK, 0));
    }

    @Test
    void chatAndConditionalCommandsBypassLocalOrders() {
        for (String words : List.of("这里建城合适吗", "不要攻打云港", "第1军攻打云港", "等兵够了再进攻云港",
                "请分析攻打云港的风险", "明天在这里建城", "还有多少移民", "这里的林地有什么用")) {
            assertNull(RealmDirective.local(WORLD, 1, words, BANK, 5), words);
        }
        for (String words : List.of("攻打云港和松岭", "攻打城市#999", "进攻这座城 6 号城", "攻打林国的云港",
                "在这里建城并反攻云港", "在 88,88 和 99,99 建城")) {
            assertThrows(IllegalArgumentException.class, () -> RealmDirective.local(WORLD, 1, words, BANK, 5), words);
        }
    }

    @Test
    void scheduledCommandsCannotUseImmediateLocalOrWoodlandOrders() {
        for (String words : List.of("过五天在这里建城", "五日后在这里建城", "第二十五天在这里建城",
                "等驻军达到十二再在这里建城", "等十二个兵后再在这里建城", "第2.5天在这里建城")) {
            assertTrue(RealmDirective.hasTiming(words), words);
            assertNull(RealmDirective.local(WORLD, 1, words, BANK, 5), words);
            assertThrows(IllegalArgumentException.class, () -> settle(words, BANK, 120, 85), words);
        }
        assertFalse(RealmDirective.hasTiming("第2军今天返城"));
        assertFalse(RealmDirective.woodlandOrder("再过三天在森林建城"));
        assertTrue(RealmDirective.woodlandOrder("在森林建城，然后方便砍树"));
        assertEquals(AdvisorTurn.Mode.ASK, AdvisorTurn.mode("过五天在这里建城合适吗？"));
        assertEquals(AdvisorTurn.Mode.PLAN, AdvisorTurn.mode("先做计划，过五天在这里建城"));
    }

    @Test
    void trialWoodlandOrdersRequireASinglePositiveInstruction() {
        assertTrue(RealmDirective.trialWoodlandOrder("派开拓队去林地"));
        assertTrue(RealmDirective.trialWoodlandOrder("帮我扩张找最近的森林建一个城市然后方便砍树"));
        assertTrue(RealmDirective.trialWoodlandOrder("就在森林边找块能安家的空地建城"));
        assertTrue(RealmDirective.trialWoodlandOrder("从能走过去的林地里选一处定居吧"));
        assertFalse(RealmDirective.trialWoodlandOrder("派开拓队去林地这件事先放一放"));
        assertFalse(RealmDirective.trialWoodlandOrder("派开拓队去林地的事先搁置"));
        assertFalse(RealmDirective.trialWoodlandOrder("先找林地建城，再到森林边建城"));
        assertFalse(RealmDirective.trialWoodlandOrder("再过三天在森林建城"));
        assertFalse(RealmDirective.trialWoodlandOrder("找林地建城怎么样"));
    }

    @Test
    void trialPolicyRecognizesMotherCityAsADifferentTroopSource() {
        assertTrue(RealmDirective.waitsForMotherCity("等母城驻军达到30，再把河谷城城策改成守城"));
        assertTrue(RealmDirective.waitsForMotherCity("等母城有30名士兵，再把河谷城城策改成守城"));
        assertFalse(RealmDirective.waitsForMotherCity("等兵力达到30，再把河谷城城策改成守城"));
    }

    @Test
    void siteComesFromMapOrOneExplicitPair() {
        var order = settle("在这里建城", BANK, 120, 85);
        assertEquals(List.of("120", "85"), order.orders().getFirst().args());
        assertEquals(20, BANK.foodGain());
        assertEquals(List.of("61", "70"), settle("在 61\t， 70 建一座新城", BANK, 61, 70).orders().getFirst().args());
        assertThrows(IllegalArgumentException.class, () -> settle("在这里建城", BANK, 121, 85));
        assertThrows(IllegalArgumentException.class, () -> settle("在 61,70 建城", BANK, 120, 85));
        assertThrows(IllegalArgumentException.class, () -> settle("在 -120,85 建城", BANK, 120, 85));
        assertThrows(IllegalArgumentException.class, () -> settle("在 61,70 和 90,90 建城", null, 61, 70));
        assertThrows(IllegalArgumentException.class, () -> settle("在这里建城", null, 120, 85));
        assertThrows(IllegalArgumentException.class, () -> settle("在这里建城",
                new CouncilSite(120, 85, true, SiteResources.NONE), 120, 85));
    }

    @Test
    void questionsPlansAndNegationDoNotAuthorizeOrders() {
        for (String text : List.of("这里适合建城吗", "别在这里建城", "如果在这里建城", "这里的开拓队在哪里", "在别处建城")) {
            assertThrows(IllegalArgumentException.class, () -> settle(text, BANK, 120, 85), text);
        }
        for (String text : List.of("进攻这座城怎么样", "别去攻打云港", "我不进攻云港", "第1军攻打云港", "让部队 2 拿下云港")) {
            assertThrows(IllegalArgumentException.class, () -> attack(WORLD, text, 5, 2, 5), text);
        }
    }

    @Test
    void anotherPlaceIsNotARefusalButStillNeedsAnExplicitPointForOrdinarySettlement() {
        String order = "我的意思是去别的地方再建一座城";
        assertFalse(RealmDirective.isConsultation(order));
        assertFalse(RealmDirective.isConsultation("去别处建城"));
        assertTrue(RealmDirective.isConsultation("别去别的地方建城"));
        assertTrue(RealmDirective.isConsultation("去别的地方再建一座城吗？"));
        assertThrows(IllegalArgumentException.class, () -> settle(order, BANK, 120, 85));
    }

    @Test
    void refusalIsConsultationWithoutChangingDirectWorkOrStopOrders() {
        assertTrue(RealmDirective.isConsultation("我不希望你安排伐木"));
        assertTrue(RealmDirective.isConsultation("我并非同意你安排开垦农田"));
        assertFalse(RealmDirective.isConsultation("请安排伐木"));
        assertFalse(RealmDirective.isConsultation("停止伐木"));
        assertFalse(RealmDirective.isConsultation("请停止采矿"));
    }

    @Test
    void namedOrSelectedTargetCannotBeSubstituted() {
        assertNotNull(attack(WORLD, "派兵攻打这座城", 5, 2, 5));
        assertNotNull(attack(WORLD, "反攻云港", 6, 2, 5));
        assertNotNull(attack(WORLD, "进攻海国", 6, 2, 0));
        assertNotNull(attack(WORLD, "派兵拿下 5 号城", 0, 2, 5));
        assertThrows(IllegalArgumentException.class, () -> attack(WORLD, "进攻松岭", 5, 2, 5));
        assertThrows(IllegalArgumentException.class, () -> attack(WORLD, "进攻这座城", 5, 2, 0));
        assertThrows(IllegalArgumentException.class, () -> attack(WORLD, "进攻云港", 5, 3, 5));
        assertThrows(IllegalArgumentException.class, () -> attack(WORLD, "攻打山国", 0, 1, 0));
        var duplicate = snapshot(2, "云港", List.of());
        assertThrows(IllegalArgumentException.class, () -> attack(duplicate, "进攻云港", 0, 2, 5));
        assertNotNull(attack(duplicate, "进攻云港城 #5", 0, 2, 5));
    }

    @Test
    void confirmationRechecksDiplomacyAndOwnership() {
        var order = attack(WORLD, "进攻云港", 0, 2, 5);
        assertNull(PlanConfirm.confirmationProblem(order, WORLD, 1));
        assertNotNull(PlanConfirm.confirmationProblem(order, snapshot(3, "松岭", List.of()), 1));
        for (Stance s : List.of(Stance.TRUCE, Stance.ALLIANCE, Stance.VASSAL)) {
            var changed = snapshot(2, "松岭", List.of(new StanceInfo(1, 2, s.ordinal(), 4)));
            assertNotNull(PlanConfirm.confirmationProblem(order, changed, 1));
        }
    }

    private static PlanConfirm.Orders settle(String words, CouncilSite site, int x, int z) {
        return RealmDirective.prepare(WORLD, 1, words, site, 0, AiActionService.KIND_SETTLE, x, z);
    }

    private static PlanConfirm.Orders attack(SimSnapshot snapshot, String text, int selected, int polity, int city) {
        return RealmDirective.prepare(snapshot, 1, text, null, selected, AiActionService.KIND_POLITY_ATTACK, polity, city);
    }

    private static SimSnapshot snapshot(int owner, String otherName, List<StanceInfo> stances) {
        return snapshot(owner, "云港", 3, otherName, stances);
    }

    private static SimSnapshot snapshot(int owner, String name, int otherOwner, String otherName, List<StanceInfo> stances) {
        var polities = List.of(new PolityInfo(1, "山国", 0, 1, 1, 8), new PolityInfo(2, "海国", 0, 5, 1, 8),
                new PolityInfo(3, "林国", 0, 6, 1, 8));
        var cities = List.of(new CityInfo(5, owner, name, 120, 80, 100, 300, 8, 65, 0, 1, 2, 8),
                new CityInfo(6, otherOwner, otherName, 86, 90, 100, 300, 8, 65, 0, 1, 2, 8));
        return new SimSnapshot(3, 1, 256, 0, SimSnapshot.SELECT_CITY, 5, true, true, true, false,
                true, true, true, true, 4, polities, cities, List.of(), List.of(),
                SimSnapshot.PHASE_RUNNING, stances, List.of(), List.of());
    }
}
