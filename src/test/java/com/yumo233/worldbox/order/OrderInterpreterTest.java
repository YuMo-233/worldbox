package com.yumo233.worldbox.order;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.advisor.AdvisorMailKind;
import com.yumo233.worldbox.advisor.AdvisorTools;
import com.yumo233.worldbox.advisor.AiActionService;
import com.yumo233.worldbox.advisor.PlanConfirm;
import com.yumo233.worldbox.advisor.Plans;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.net.SimSnapshot.ArmyInfo;
import com.yumo233.worldbox.net.SimSnapshot.CityInfo;
import com.yumo233.worldbox.net.SimSnapshot.PolityInfo;
import com.yumo233.worldbox.net.SimSnapshot.StanceInfo;
import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.worldbox.sim.Stance;

/**
 * OrderInterpreter 纯 Java 单测：不加载 Minecraft、不加载模型库，塞假 LlmPort + 假 Backend + 假 PlanGate。
 */
class OrderInterpreterTest {

    private static final int SELF = 1;

    // ------------------------------------------------------------------ 假实现

    static final class FakeLlm implements LlmPort {
        Intent intent;
        boolean throwParse;
        boolean throwPolish;
        boolean engineUnavailable;
        String polishPrefix;
        final List<String> parseCalls = new ArrayList<>();
        final List<String> contexts = new ArrayList<>();

        FakeLlm(Intent intent) {
            this.intent = intent;
        }

        @Override
        public Intent parseOrder(String text, String context) {
            parseCalls.add(text);
            contexts.add(context);
            if (throwParse) {
                throw new IllegalStateException("模型挂了");
            }
            return intent;
        }

        @Override
        public LlmAvailability availability() {
            return engineUnavailable ? LlmAvailability.UNAVAILABLE : LlmAvailability.READY;
        }

        @Override
        public String polish(String text) {
            if (throwPolish) {
                throw new IllegalStateException("模型挂了");
            }
            return polishPrefix == null ? text : polishPrefix + text;
        }
    }

    static final class FakePlanGate implements PlanGate {
        final List<PlanRequest> requests = new ArrayList<>();

        @Override
        public void submit(PlanRequest request) {
            requests.add(request);
        }
    }

    static final class FakeBackend implements AdvisorTools.Backend {
        final List<String> calls = new ArrayList<>();
        String refuse;
        String world = "世界：3 国 5 城";
        String polityText = "国家 #2 黄沙联盟：1 城，兵 80";
        String allianceText = "联盟：无";

        private AdvisorTools.Result write(String call) {
            calls.add(call);
            return refuse == null ? AdvisorTools.Result.ok("好") : AdvisorTools.Result.fail(refuse);
        }

        @Override
        public String worldSummary() {
            calls.add("worldSummary");
            return world;
        }

        @Override
        public String worldOverview() {
            calls.add("worldOverview");
            return world;
        }

        @Override
        public String politySummary(int polityId) {
            calls.add("politySummary(" + polityId + ")");
            return polityText;
        }

        @Override
        public AdvisorTools.Result setCityPolicy(List<Integer> cityIds, CityPolicy policy, int whenDay,
                int whenTroops, boolean confirmed) {
            return write("setCityPolicy(" + cityIds + "," + policy.id() + "," + whenDay + "," + whenTroops
                    + "," + confirmed + ")");
        }

        @Override
        public AdvisorTools.Result orderArmy(int armyId, int targetCityId, int whenDay, int whenTroops,
                boolean confirmed) {
            return write("orderArmy(" + armyId + "," + targetCityId + "," + whenDay + "," + whenTroops
                    + "," + confirmed + ")");
        }

        @Override
        public AdvisorTools.Result orderArmy(int armyId, int targetCityId, int whenDay, int whenTroops,
                boolean confirmed, ArmyOrderMode mode, int expectedTargetPolityId) {
            return orderArmy(armyId, targetCityId, whenDay, whenTroops, confirmed);
        }

        @Override
        public AdvisorTools.Result sendMail(int toPolityId, AdvisorMailKind kind, String text, boolean confirmed) {
            return write("sendMail(" + toPolityId + "," + kind.kind() + "," + confirmed + ")");
        }

        @Override
        public String mailboxText() {
            calls.add("mailboxText");
            return "没有信";
        }

        @Override
        public String allianceText() {
            calls.add("allianceText");
            return allianceText;
        }

        @Override
        public AdvisorTools.Result draftMail(long mailId, String option, AdvisorMailKind counterKind, String text) {
            return write("draftMail(" + mailId + "," + option + ")");
        }
    }

    // ------------------------------------------------------------------ 测试夹具

    private static SimSnapshot snap(int selectedKind, int selectedId, List<PolityInfo> polities,
            List<CityInfo> cities, List<ArmyInfo> armies, List<StanceInfo> stances) {
        return new SimSnapshot(42L, 2, 1024, 1234L, selectedKind, selectedId,
                true, true, true, false, true, true, true, true, 4,
                polities, cities, armies, List.of(), SimSnapshot.PHASE_RUNNING, stances, List.of(), List.of());
    }

    private static PolityInfo polity(int id, String name, int capital) {
        return new PolityInfo(id, name, 0xFFFFAA00, capital, 1, 100);
    }

    private static CityInfo city(int id, int polityId, String name, int x, int z, int troops, int walls, int radius) {
        return new CityInfo(id, polityId, name, x, z, 100, 50, troops, 70, 5, 1, walls, radius);
    }

    private static ArmyInfo army(int id, int polityId, int homeCityId, int strength) {
        return new ArmyInfo(id, polityId, homeCityId, 10, 10, strength, 0, false);
    }

    private static List<PolityInfo> polities() {
        return List.of(polity(1, "大梁", 1), polity(2, "黄沙联盟", 12), polity(3, "北国", 21));
    }

    private static List<CityInfo> cities() {
        return List.of(
                city(1, 1, "老家", 0, 0, 40, 1, 30),
                city(2, 1, "北城", 0, -60, 20, 1, 30),
                city(12, 2, "赤岸城", 80, 80, 80, 1, 30),
                city(13, 2, "青石城", -80, 80, 60, 1, 30),
                city(21, 3, "寒堡", -80, -80, 100, 2, 30));
    }

    /** 默认世界：自己 2 城（老家/北城），敌国 2 城（东南赤岸城、西南青石城），北国 1 城，第 7 军 150 兵。 */
    private static SimSnapshot base() {
        return snap(SimSnapshot.SELECT_NONE, 0, polities(), cities(), List.of(army(7, 1, 1, 150)), List.of());
    }

    private static OrderOutcome run(FakeLlm llm, FakeBackend backend, SimSnapshot snapshot, Aim aim) {
        return new OrderInterpreter(llm, backend).handle(snapshot, SELF, "随便说句话", aim);
    }

    private static OrderOutcome run(FakeLlm llm, FakeBackend backend, FakePlanGate gate, SimSnapshot snapshot) {
        return new OrderInterpreter(llm, backend, gate).handle(snapshot, SELF, "随便说句话", Aim.none());
    }

    @Test
    void numberedFieldOrdersLockTheExactArmyAndDestinationWithoutAModel() {
        FakeLlm llm = new FakeLlm(Intent.unknown());
        llm.throwParse = true;
        FakeBackend backend = new FakeBackend();
        FakePlanGate gate = new FakePlanGate();
        OrderInterpreter interpreter = new OrderInterpreter(llm, backend, gate);
        SimSnapshot snapshot = snap(SimSnapshot.SELECT_ARMY, 3, polities(), cities(),
                List.of(army(3, 1, 2, 90), army(7, 1, 1, 150)), List.of());
        for (String input : List.of("第七军回撤", "请让第7军撤回母城", "军队 #7 增援北城",
                "第７军停止行军", "第7军改道去赤岸城", "第7军改道去城 #2")) {
            OrderOutcome outcome = interpreter.handle(snapshot, SELF, input, Aim.point(80, 80));
            assertEquals(OrderOutcome.Status.NEED_CONFIRM, outcome.status(), input);
            assertEquals(new Target.Army(7), outcome.target());
            assertEquals(outcome.commands(), gate.requests.getLast().commands());
        }
        assertEquals(List.of(List.of("7", "1", "return_home"), List.of("7", "1", "return_home"),
                List.of("7", "2", "reinforce"), List.of("7", "0"), List.of("7", "12", "attack:2"),
                List.of("7", "2", "reinforce")),
                gate.requests.stream().map(plan -> plan.commands().getFirst().args()).toList());
        assertTrue(llm.parseCalls.isEmpty());
        assertTrue(backend.calls.isEmpty());
    }

    @Test
    void queriesMissingArmyAndAmbiguousCitiesDoNotSubmitAPlan() {
        FakeLlm llm = new FakeLlm(Intent.attack("赤岸城", ""));
        FakeBackend backend = new FakeBackend();
        FakePlanGate gate = new FakePlanGate();
        OrderInterpreter interpreter = new OrderInterpreter(llm, backend, gate);
        SimSnapshot snapshot = snap(SimSnapshot.SELECT_NONE, 0, polities(),
                List.of(city(1, 1, "老家", 0, 0, 40, 1, 30), city(2, 1, "北城", 0, -60, 20, 1, 30),
                        city(3, 1, "北城", 60, 0, 20, 1, 30), city(12, 2, "赤岸城", 80, 80, 80, 1, 30)),
                List.of(army(7, 1, 1, 150), army(8, 2, 12, 120)), List.of());
        var cases = List.of("第7军要不要回撤", "请问第7军撤回母城", "第7军增援北城？",
                "第7军增援北城", "第7军增援城 #12", "第7军改道去", "第999军停止", "第8军回撤");
        for (String input : cases) {
            OrderOutcome outcome = interpreter.handle(snapshot, SELF, input, Aim.none());
            assertEquals(OrderOutcome.Status.REFUSED, outcome.status(), input);
            assertTrue(outcome.commands().isEmpty());
        }
        OrderOutcome sameName = interpreter.handle(snapshot, SELF, "第7军增援北城", Aim.none());
        assertTrue(sameName.message().contains("#2、#3"));
        assertTrue(gate.requests.isEmpty());
        assertTrue(llm.parseCalls.isEmpty());
        assertTrue(backend.calls.isEmpty());
    }

    @Test
    void selectedArmyUsesThePlayersSelectionAndShowsItsCurrentMarch() {
        var llm = new FakeLlm(Intent.hold("", ""));
        var gate = new FakePlanGate();
        var interpreter = new OrderInterpreter(llm, new FakeBackend(), gate);
        var snapshot = snap(SimSnapshot.SELECT_ARMY, 3, polities(), cities(),
                List.of(army(3, SELF, 2, 90), new ArmyInfo(7, SELF, 1, 5, 10, 150, 12, true)), List.of());
        var outcome = interpreter.handle(snapshot, SELF, "把这支军队撤回母城", Aim.none(), 7);
        assertEquals(OrderOutcome.Status.NEED_CONFIRM, outcome.status());
        assertEquals(new Target.Army(7), outcome.target());
        assertEquals(List.of("7", "1", "return_home"), outcome.commands().getFirst().args());
        assertTrue(gate.requests.getFirst().risk().contains("150 兵，正向城 #12「赤岸城」行军"));
        var hold = interpreter.handle(snapshot, SELF, "这支部队先停下，原地待命", Aim.none(), 7);
        assertEquals(OrderOutcome.Status.NEED_CONFIRM, hold.status());
        assertEquals(List.of("7", "0"), hold.commands().getFirst().args());
        assertEquals(OrderOutcome.Status.NEED_CLARIFY,
                interpreter.handle(snapshot, SELF, "让选中的部队停下", Aim.none(), 0).status());
        assertTrue(llm.parseCalls.isEmpty());
    }

    @Test
    void chatToolCannotPickAnArmyOrCityForAnAmbiguousExplicitOrder() {
        var snapshot = snap(SimSnapshot.SELECT_ARMY, 7, polities(),
                List.of(city(1, SELF, "老家", 0, 0, 40, 1, 30), city(2, SELF, "北城", 0, -60, 20, 1, 30),
                        city(3, SELF, "北城", 60, 0, 20, 1, 30)),
                List.of(army(7, SELF, 1, 150), army(8, SELF, 1, 150)), List.of());
        var proposed = PlanConfirm.OrderArmy.prepare(snapshot, SELF, 7, 2, 0, 0, ArmyOrderMode.REINFORCE, 0);
        assertNull(FieldOrders.toolOrderProblem(snapshot, SELF, "这支军队增援城 #2", 7, proposed));
        assertTrue(FieldOrders.toolOrderProblem(snapshot, SELF, "这支军队增援城 #2", 8, proposed).contains("不一致"));
        assertTrue(FieldOrders.toolOrderProblem(snapshot, SELF, "第7军增援北城", 7, proposed).contains("#2、#3"));
        assertNotNull(FieldOrders.toolOrderProblem(snapshot, SELF, "第7军或第8军增援城 #2", 7, proposed));
        assertNotNull(FieldOrders.toolOrderProblem(snapshot, SELF, "第7军先别打", 7, proposed));
    }

    @Test
    void fallbackAttackCannotTreatConsultationAsAnOrderAndLocksTheOwner() {
        var llm = new FakeLlm(Intent.attack("赤岸城", ""));
        var backend = new FakeBackend();
        var gate = new FakePlanGate();
        var interpreter = new OrderInterpreter(llm, backend, gate);
        var snapshot = snap(SimSnapshot.SELECT_ARMY, 7, polities(), cities(), List.of(army(7, SELF, 1, 300)), List.of());
        var inquiry = interpreter.handle(snapshot, SELF, "先别打赤岸城", Aim.none());
        assertEquals(OrderOutcome.Status.REFUSED, inquiry.status());
        assertTrue(backend.calls.isEmpty());
        assertTrue(gate.requests.isEmpty());
        var issued = interpreter.handle(snapshot, SELF, "打下赤岸城", Aim.none());
        assertEquals(OrderOutcome.Status.NEED_CONFIRM, issued.status());
        assertEquals(List.of("7", "12", "attack:2"), issued.commands().getFirst().args());
    }

    // ------------------------------------------------------------------ ① 解析 / 失败降级

    @Test
    void unknownIntentAsksWhatThePlayerWants() {
        FakeBackend backend = new FakeBackend();
        OrderOutcome out = run(new FakeLlm(Intent.unknown()), backend, base(), Aim.none());
        assertEquals(OrderOutcome.Status.UNPARSED, out.status());
        assertTrue(out.message().contains("没听懂"));
        assertTrue(backend.calls.isEmpty(), "没听懂就不能乱动手");
        assertFalse(out.acted());
    }

    @Test
    void llmFailureDegradesWithoutCrashingOrActing() {
        FakeLlm llm = new FakeLlm(Intent.attack("", "东南"));
        llm.throwParse = true;
        llm.throwPolish = true;
        FakeBackend backend = new FakeBackend();
        OrderOutcome out = run(llm, backend, base(), Aim.none());
        assertEquals(OrderOutcome.Status.UNPARSED, out.status());
        assertFalse(out.message().isBlank());
        assertTrue(backend.calls.isEmpty());
    }

    @Test
    void engineUnavailableIsDistinguishableFromModelNotAnswering() {
        // 「模型没开 / 引擎不可用」和「模型在、但没听懂」必须能靠 degradation 分开：
        // 前者是 ENGINE_UNAVAILABLE，后者是 MODEL_UNANSWERED，HUD 据此给不同文案。
        FakeLlm engineDown = new FakeLlm(Intent.unknown());
        engineDown.engineUnavailable = true;
        OrderOutcome engineOut = run(engineDown, new FakeBackend(), base(), Aim.none());
        assertEquals(OrderOutcome.Status.UNPARSED, engineOut.status());
        assertEquals(OrderOutcome.Degradation.ENGINE_UNAVAILABLE, engineOut.degradation(),
                "引擎不可用要标成 ENGINE_UNAVAILABLE，别跟「没听懂」混");

        FakeLlm engineUp = new FakeLlm(Intent.unknown());
        OrderOutcome modelOut = run(engineUp, new FakeBackend(), base(), Aim.none());
        assertEquals(OrderOutcome.Status.UNPARSED, modelOut.status());
        assertEquals(OrderOutcome.Degradation.MODEL_UNANSWERED, modelOut.degradation(),
                "引擎在、模型没听懂要标成 MODEL_UNANSWERED");

        // 两条降级都不许动手：没听懂不能动世界。
        assertFalse(engineOut.acted());
        assertFalse(modelOut.acted());
    }

    @Test
    void polishIsAppliedToReport() {
        FakeLlm llm = new FakeLlm(Intent.attack("", "东南"));
        llm.polishPrefix = "臣遵旨：";
        OrderOutcome out = run(llm, new FakeBackend(), base(), Aim.none());
        // Item 495：调兵是大动作，先等点头（NEED_CONFIRM）；润色照旧作用在这句预览人话上
        assertEquals(OrderOutcome.Status.NEED_CONFIRM, out.status());
        assertTrue(out.message().startsWith("臣遵旨："));
    }

    // ------------------------------------------------------------------ ② 定位优先级

    @Test
    void directionAttackSendsTheArmyWhenTroopsAreEnough() {
        FakeLlm llm = new FakeLlm(Intent.attack("", "东南"));
        FakeBackend backend = new FakeBackend();
        OrderOutcome out = run(llm, backend, base(), Aim.none());
        // Item 495：调兵先等玩家点头，命令只被记下（confirmed=false），不许谎称已出兵
        assertEquals(OrderOutcome.Status.NEED_CONFIRM, out.status());
        assertEquals(new Target.City(12), out.target());
        assertEquals(List.of("orderArmy(7,12,0,0,false)"), backend.calls);
        assertEquals(1, out.orders().size());
        assertEquals(Order.Action.ORDER_ARMY, out.orders().get(0).action());
        assertEquals(new Target.City(12), out.orders().get(0).target());
        assertTrue(out.message().contains("赤岸城"));
        assertTrue(out.message().contains("还没真的动兵"), out.message());
        assertTrue(out.message().contains("守军 80，估计至少要 80 兵"), out.message());
    }

    @Test
    void aimBeatsTextDirection() {
        // 文字说东南（会指到赤岸城），但玩家亲手拍的是西南的青石城 → 听玩家的手
        FakeLlm llm = new FakeLlm(Intent.attack("", "东南"));
        FakeBackend backend = new FakeBackend();
        OrderOutcome out = run(llm, backend, base(), Aim.point(-75, 85));
        assertEquals(OrderOutcome.Status.NEED_CONFIRM, out.status());
        assertEquals(new Target.City(13), out.target());
        assertEquals(List.of("orderArmy(7,13,0,0,false)"), backend.calls);
    }

    @Test
    void aimBeatsSelection() {
        SimSnapshot snapshot = snap(SimSnapshot.SELECT_CITY, 21, polities(), cities(),
                List.of(army(7, 1, 1, 150)), List.of());
        FakeLlm llm = new FakeLlm(Intent.attack("", ""));
        FakeBackend backend = new FakeBackend();
        OrderOutcome out = run(llm, backend, snapshot, Aim.point(75, 85));
        assertEquals(OrderOutcome.Status.NEED_CONFIRM, out.status());
        assertEquals(new Target.City(12), out.target());
        assertEquals(List.of("orderArmy(7,12,0,0,false)"), backend.calls);
    }

    @Test
    void selectionBeatsTextDirection() {
        // 选中北国的寒堡，嘴里却说东南 → 以选中的寒堡为准
        SimSnapshot snapshot = snap(SimSnapshot.SELECT_CITY, 21, polities(), cities(),
                List.of(army(7, 1, 1, 150)), List.of());
        FakeLlm llm = new FakeLlm(Intent.attack("", "东南"));
        FakeBackend backend = new FakeBackend();
        OrderOutcome out = run(llm, backend, snapshot, Aim.none());
        assertEquals(OrderOutcome.Status.NEED_CONFIRM, out.status());
        assertEquals(new Target.City(21), out.target());
        assertEquals(List.of("orderArmy(7,21,0,0,false)"), backend.calls);
    }

    @Test
    void selectedOwnCityDoesNotHijackAnAttack() {
        SimSnapshot snapshot = snap(SimSnapshot.SELECT_CITY, 1, polities(), cities(),
                List.of(army(7, 1, 1, 150)), List.of());
        FakeLlm llm = new FakeLlm(Intent.attack("", "东南"));
        FakeBackend backend = new FakeBackend();
        OrderOutcome out = run(llm, backend, snapshot, Aim.none());
        assertEquals(OrderOutcome.Status.NEED_CONFIRM, out.status());
        assertEquals(new Target.City(12), out.target());
    }

    @Test
    void aimAtOwnCityRefusesToAttackIt() {
        FakeLlm llm = new FakeLlm(Intent.attack("", "东南"));
        FakeBackend backend = new FakeBackend();
        OrderOutcome out = run(llm, backend, base(), Aim.point(5, 5));
        assertEquals(OrderOutcome.Status.REFUSED, out.status());
        assertTrue(out.message().contains("老家"));
        assertTrue(out.message().contains("自己的城"));
        assertTrue(backend.calls.isEmpty());
    }

    @Test
    void tieInDirectionAsksOneQuestionInsteadOfApproving() {
        List<CityInfo> cities = List.of(
                city(1, 1, "老家", 0, 0, 40, 1, 30),
                city(12, 2, "赤岸城", 40, 60, 80, 1, 30),
                city(15, 2, "青石城", 60, 40, 80, 1, 30));
        List<PolityInfo> ps = List.of(polity(1, "大梁", 1), polity(2, "黄沙联盟", 12));
        SimSnapshot snapshot = snap(SimSnapshot.SELECT_NONE, 0, ps, cities,
                List.of(army(7, 1, 1, 150)), List.of());
        FakeLlm llm = new FakeLlm(Intent.attack("", "东南"));
        FakeBackend backend = new FakeBackend();
        OrderOutcome out = run(llm, backend, snapshot, Aim.none());
        assertEquals(OrderOutcome.Status.NEED_CLARIFY, out.status());
        assertEquals(2, out.choices().size());
        assertTrue(out.message().contains("赤岸城"));
        assertTrue(out.message().contains("青石城"));
        assertTrue(out.message().endsWith("？"));
        assertTrue(backend.calls.isEmpty(), "反问不是审批，也不能先斩后奏");
    }

    @Test
    void unknownCityNameDoesNotInventAnId() {
        FakeLlm llm = new FakeLlm(Intent.attack("无名城", ""));
        FakeBackend backend = new FakeBackend();
        OrderOutcome out = run(llm, backend, base(), Aim.none());
        assertEquals(OrderOutcome.Status.NEED_CLARIFY, out.status());
        assertFalse(out.choices().isEmpty());
        for (Target t : out.choices()) {
            assertTrue(t instanceof Target.City);
            assertNotNull(base().city(((Target.City) t).cityId()), "候选必须是快照里真有的城");
        }
        assertTrue(out.message().contains("无名城"));
        assertTrue(out.message().contains("？"));
        assertTrue(backend.calls.isEmpty());
    }

    @Test
    void explicitMissingIdIsRefused() {
        FakeLlm llm = new FakeLlm(Intent.attack("#999", ""));
        FakeBackend backend = new FakeBackend();
        OrderOutcome out = run(llm, backend, base(), Aim.none());
        assertEquals(OrderOutcome.Status.REFUSED, out.status());
        assertTrue(out.message().contains("#999"));
        assertTrue(backend.calls.isEmpty());
    }

    @Test
    void developWithoutAPointRequiresThePlayerToPickOne() {
        var backend = new FakeBackend();
        var gate = new FakePlanGate();
        OrderOutcome outcome = run(new FakeLlm(Intent.develop()), backend, gate, base());
        assertEquals(OrderOutcome.Status.REFUSED, outcome.status());
        assertTrue(outcome.message().contains("拍下要发展的格子"));
        assertTrue(gate.requests.isEmpty());
        assertTrue(backend.calls.isEmpty());
    }

    @Test
    void developUsesTheExactPointAndRequiresConfirmation() {
        var backend = new FakeBackend();
        var gate = new FakePlanGate();
        var interpreter = new OrderInterpreter(new FakeLlm(Intent.develop()), backend, gate);
        OrderOutcome outcome = interpreter.handle(base(), SELF, "把这片地发展起来", Aim.point(-37, 52));

        assertEquals(OrderOutcome.Status.NEED_CONFIRM, outcome.status());
        assertTrue(backend.calls.isEmpty());
        assertEquals(1, gate.requests.size());
        var request = gate.requests.getFirst();
        assertEquals(outcome.commands(), request.commands());
        assertEquals(1, request.commands().size());
        var command = request.commands().getFirst();
        assertEquals(AiActionService.KIND_PLAN, command.kind());
        assertEquals(Plans.develop(-37, 52, CityPolicy.EXPAND), Plans.decodePayload(command.args()).steps());
    }

    // ------------------------------------------------------------------ ③ 规划：兵不够 / 停战 / 多军

    @Test
    void troopsShortMustersThenSchedulesPendingOrderAndNeverClaimsConscription() {
        // 赤岸城有 80 名守军。我方只有 60 名，还差 20 名。
        SimSnapshot snapshot = snap(SimSnapshot.SELECT_NONE, 0, polities(), cities(),
                List.of(army(7, 1, 1, 60)), List.of());
        FakeLlm llm = new FakeLlm(Intent.attack("", "东南"));
        FakeBackend backend = new FakeBackend();
        OrderOutcome out = run(llm, backend, snapshot, Aim.none());
        // Item 495：改城策 + 挂条件调兵都是大动作，整批等玩家点头
        assertEquals(OrderOutcome.Status.NEED_CONFIRM, out.status());
        assertEquals(List.of("setCityPolicy([1],muster,0,0,false)", "orderArmy(7,12,0,80,false)"), backend.calls);
        assertEquals(2, out.orders().size());
        assertEquals(Order.Action.SET_CITY_POLICY, out.orders().get(0).action());
        assertEquals(new Target.City(1), out.orders().get(0).target());
        assertEquals(Order.Action.ORDER_ARMY, out.orders().get(1).action());
        assertEquals(80, out.orders().get(1).whenTroops());
        String msg = out.message();
        assertTrue(msg.contains("「老家」改成征兵"), msg);
        assertTrue(msg.contains("还差 20"), msg);
        assertTrue(msg.contains("还没真的"), "没点头前不许谎称已办：" + msg);
        assertFalse(msg.contains("征了"), "没有征兵数量这回事，不能谎报：" + msg);
        assertFalse(msg.contains("征到"), msg);
    }

    @Test
    void noArmyAtAllOnlyMustersAndSaysSoHonestly() {
        SimSnapshot snapshot = snap(SimSnapshot.SELECT_NONE, 0, polities(), cities(), List.of(), List.of());
        FakeLlm llm = new FakeLlm(Intent.attack("", "东南"));
        FakeBackend backend = new FakeBackend();
        OrderOutcome out = run(llm, backend, snapshot, Aim.none());
        // Item 495：只征兵也要点头；如实说「还没改」，不许谎报已征
        assertEquals(OrderOutcome.Status.NEED_CONFIRM, out.status());
        assertEquals(List.of("setCityPolicy([1],muster,0,0,false)"), backend.calls);
        assertTrue(out.message().contains("「老家」改成征兵"));
        assertTrue(out.message().contains("还没真的改"));
        assertFalse(out.message().contains("征了"));
    }

    @Test
    void truceRefusesTheAttackWithTheRealReason() {
        SimSnapshot snapshot = snap(SimSnapshot.SELECT_NONE, 0, polities(), cities(),
                List.of(army(7, 1, 1, 150)),
                List.of(new StanceInfo(1, 2, Stance.TRUCE.ordinal(), 12)));
        FakeLlm llm = new FakeLlm(Intent.attack("", "东南"));
        FakeBackend backend = new FakeBackend();
        OrderOutcome out = run(llm, backend, snapshot, Aim.none());
        assertEquals(OrderOutcome.Status.REFUSED, out.status());
        assertTrue(out.message().contains("停战"));
        assertTrue(out.message().contains("12"));
        assertTrue(backend.calls.isEmpty());
    }

    @Test
    void severalArmiesAreCombinedWhenNeeded() {
        SimSnapshot snapshot = snap(SimSnapshot.SELECT_NONE, 0, polities(), cities(),
                List.of(army(7, 1, 1, 60), army(8, 1, 1, 50)), List.of());
        FakeLlm llm = new FakeLlm(Intent.attack("", "东南"));
        FakeBackend backend = new FakeBackend();
        OrderOutcome out = run(llm, backend, snapshot, Aim.none());
        assertEquals(OrderOutcome.Status.NEED_CONFIRM, out.status());
        assertEquals(List.of("orderArmy(7,12,0,0,false)", "orderArmy(8,12,0,0,false)"), backend.calls);
        assertTrue(out.message().contains("还没真的动兵"), out.message());
    }

    @Test
    void explicitWhenDayIsPassedThroughAsPendingCondition() {
        FakeLlm llm = new FakeLlm(Intent.attack("", "东南").when(30, 0));
        FakeBackend backend = new FakeBackend();
        OrderOutcome out = run(llm, backend, base(), Aim.none());
        assertEquals(OrderOutcome.Status.NEED_CONFIRM, out.status());
        assertEquals(List.of("orderArmy(7,12,30,0,false)"), backend.calls);
        assertTrue(out.commands().get(0).line().contains("when:30:0"));
        assertTrue(out.message().contains("第 30 天"));
    }

    // ------------------------------------------------------------------ 城策 / 驻守

    @Test
    void musterWithoutAnyTargetAppliesToAllOwnCities() {
        FakeLlm llm = new FakeLlm(Intent.policy(Intent.Action.MUSTER, "", ""));
        FakeBackend backend = new FakeBackend();
        OrderOutcome out = run(llm, backend, base(), Aim.none());
        assertEquals(OrderOutcome.Status.NEED_CONFIRM, out.status());
        assertEquals(List.of("setCityPolicy([1, 2],muster,0,0,false)"), backend.calls);
        assertTrue(out.message().contains("2 座城改成征兵"));
        assertTrue(out.message().contains("不是立刻"));
        assertFalse(out.message().contains("征了"));
    }

    @Test
    void cityPolicyOnNamedOwnCityAndWithCondition() {
        FakeLlm llm = new FakeLlm(Intent.policy(Intent.Action.MUSTER, "北城", "").when(10, 20));
        FakeBackend backend = new FakeBackend();
        OrderOutcome out = run(llm, backend, base(), Aim.none());
        assertEquals(OrderOutcome.Status.NEED_CONFIRM, out.status());
        assertEquals(List.of("setCityPolicy([2],muster,10,20,false)"), backend.calls);
        assertTrue(out.message().contains("不早于第 10 天"));
        assertTrue(out.message().contains("北城"));
    }

    @Test
    void aimAtEnemyCityRefusesACityPolicyChange() {
        FakeLlm llm = new FakeLlm(Intent.policy(Intent.Action.MUSTER, "", ""));
        FakeBackend backend = new FakeBackend();
        OrderOutcome out = run(llm, backend, base(), Aim.point(85, 85));
        assertEquals(OrderOutcome.Status.REFUSED, out.status());
        assertTrue(out.message().contains("别的国家的城"));
        assertTrue(backend.calls.isEmpty());
    }

    @Test
    void holdWithSelectedArmySendsOrderArmyWithZeroTarget() {
        SimSnapshot snapshot = snap(SimSnapshot.SELECT_ARMY, 7, polities(), cities(),
                List.of(army(7, 1, 1, 150)), List.of());
        FakeLlm llm = new FakeLlm(Intent.hold("", ""));
        FakeBackend backend = new FakeBackend();
        OrderOutcome out = run(llm, backend, snapshot, Aim.none());
        assertEquals(OrderOutcome.Status.NEED_CONFIRM, out.status());
        assertEquals(List.of("orderArmy(7,0,0,0,false)"), backend.calls);
        assertEquals(new Target.Army(7), out.orders().get(0).target());
        assertTrue(out.message().contains("驻守"));
    }

    // ------------------------------------------------------------------ 大动作 / 发信 / 侦察

    @Test
    void declareWarNeedsPlanConfirmAndNeverClaimsItIsAlreadyDeclared() {
        FakeLlm llm = new FakeLlm(Intent.mail(Intent.Action.DECLARE_WAR, "黄沙联盟", "", ""));
        FakeBackend backend = new FakeBackend();
        FakePlanGate gate = new FakePlanGate();
        OrderOutcome out = run(llm, backend, gate, base());
        assertEquals(OrderOutcome.Status.NEED_CONFIRM, out.status());
        assertEquals(1, gatewaySize(gate));
        assertTrue(gate.requests.get(0).summary().contains("黄沙联盟"));
        assertEquals(out.commands(), gate.requests.getFirst().commands());
        assertEquals(1, backend.calls.size());
        assertTrue(backend.calls.get(0).startsWith("sendMail(2,"), backend.calls.get(0));
        assertTrue(backend.calls.get(0).endsWith(",false)"), "没确认前只能是 confirmed=false");
        assertFalse(out.commands().get(0).args().contains("confirmed"));
        String msg = out.message();
        assertTrue(msg.contains("点头"), msg);
        assertTrue(msg.contains("还没真的发出去"), msg);
        assertFalse(msg.contains("已宣战"), "不许谎报已经宣战：" + msg);
        assertFalse(msg.contains("已经宣战"), msg);
    }

    @Test
    void betrayWithoutAllianceIsRefused() {
        FakeLlm llm = new FakeLlm(Intent.mail(Intent.Action.BETRAY, "黄沙联盟", "", ""));
        FakeBackend backend = new FakeBackend();
        FakePlanGate gate = new FakePlanGate();
        OrderOutcome out = run(llm, backend, gate, base());
        assertEquals(OrderOutcome.Status.REFUSED, out.status());
        assertTrue(out.message().contains("没结盟"));
        assertTrue(backend.calls.isEmpty());
        assertTrue(gate.requests.isEmpty());
    }

    @Test
    void peaceMailGoesOutImmediately() {
        FakeLlm llm = new FakeLlm(Intent.mail(Intent.Action.MAKE_PEACE, "黄沙联盟", "", ""));
        FakeBackend backend = new FakeBackend();
        OrderOutcome out = run(llm, backend, base(), Aim.none());
        assertEquals(OrderOutcome.Status.DONE, out.status());
        assertEquals(1, backend.calls.size());
        assertTrue(backend.calls.get(0).startsWith("sendMail(2," + AdvisorMailKind.PEACE.kind() + ",false)"),
                backend.calls.get(0));
        assertTrue(out.message().contains("黄沙联盟"));
        assertEquals(Order.Action.SEND_MAIL, out.orders().get(0).action());
        assertEquals(new Target.Polity(2), out.orders().get(0).target());
    }

    @Test
    void scoutReturnsPolitySummaryAndRecordsTheQueryOrder() {
        FakeLlm llm = new FakeLlm(Intent.scout("黄沙联盟"));
        FakeBackend backend = new FakeBackend();
        OrderOutcome out = run(llm, backend, base(), Aim.none());
        assertEquals(OrderOutcome.Status.DONE, out.status());
        assertEquals(List.of("politySummary(2)"), backend.calls);
        assertTrue(out.message().contains("黄沙联盟"));
        assertEquals(Order.Action.QUERY_POLITY, out.orders().get(0).action());
    }

    @Test
    void worldOverviewCallsTheBackendAndReportsItsText() {
        FakeLlm llm = new FakeLlm(Intent.world());
        FakeBackend backend = new FakeBackend();
        OrderOutcome out = run(llm, backend, base(), Aim.none());
        assertEquals(OrderOutcome.Status.DONE, out.status());
        assertEquals(List.of("worldOverview"), backend.calls);
        assertEquals("世界：3 国 5 城", out.message());
        assertEquals(Order.Action.QUERY_WORLD, out.orders().get(0).action());
        assertTrue(out.orders().get(0).target() instanceof Target.None);
    }

    // ------------------------------------------------------------------ 执行失败 / 上下文 / whoAt

    @Test
    void backendRejectionIsReportedHonestlyAsFailed() {
        FakeBackend backend = new FakeBackend();
        backend.refuse = "城已经被别人占了";
        FakeLlm llm = new FakeLlm(Intent.attack("", "东南"));
        OrderOutcome out = run(llm, backend, base(), Aim.none());
        assertEquals(OrderOutcome.Status.FAILED, out.status());
        assertTrue(out.message().contains("没办成"));
        assertTrue(out.message().contains("城已经被别人占了"));
    }

    @Test
    void parseContextCarriesAimAndSelectionEvidence() {
        SimSnapshot snapshot = snap(SimSnapshot.SELECT_CITY, 12, polities(), cities(),
                List.of(army(7, 1, 1, 150)), List.of());
        FakeLlm llm = new FakeLlm(Intent.attack("", ""));
        FakeBackend backend = new FakeBackend();
        run(llm, backend, snapshot, Aim.point(75, 85));
        assertEquals(1, llm.parseCalls.size());
        String ctx = llm.contexts.get(0);
        assertTrue(ctx.contains("玩家刚拍了格子"), ctx);
        assertTrue(ctx.contains("赤岸城"), ctx);
        assertTrue(ctx.contains("玩家当前选中城 #12"), ctx);
    }

    @Test
    void whoAtFindsTheCityWhoseTerritoryContainsTheCellAndNeverGuesses() {
        SimSnapshot snapshot = base();
        assertEquals(1, OrderInterpreter.whoAt(snapshot, 5, 5).id());
        assertEquals(2, OrderInterpreter.whoAt(snapshot, 0, -58).id());
        assertEquals(12, OrderInterpreter.whoAt(snapshot, 85, 85).id());
        assertNull(OrderInterpreter.whoAt(snapshot, 400, 400));
        assertNull(OrderInterpreter.whoAt(snapshot, 100, -100));
        assertNull(OrderInterpreter.whoAt(null, 0, 0));
        // 不该拿 (0,0) 当兜底：老家在 (0,0)，但 (0, 300) 不在任何城里
        assertNull(OrderInterpreter.whoAt(snapshot, 0, 300));
    }

    private static int gatewaySize(FakePlanGate gate) {
        return gate.requests.size();
    }
}
