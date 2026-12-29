package com.yumo233.worldbox.advisor;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.yumo233.worldbox.sim.Army;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.worldbox.sim.ColonyOrderResult;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimEvent;
import com.yumo233.worldbox.sim.SimEventKind;

/**
 * 长线多步计划（纯 Java 状态机，仿 {@link PendingOrders}）：一句上级指令拆成 2–4 步。
 * 从下一天起每天最多办一步。开拓队抵达并建城后，后续步骤才可引用新城。
 */
public final class Plans {
    public static final int MIN_STEPS = 2;
    public static final int MAX_STEPS = 4;

    private Plans() {}

    public record Step(String kind, List<String> args, String label) {
        public Step {
            kind = kind == null ? "" : kind.trim();
            args = args == null ? List.of() : List.copyOf(args);
            label = label == null ? "" : label;
        }
    }

    /** 开拓和新城城策配对，第二步只作用于这支队伍实际建成的城市。 */
    public static List<Step> develop(int x, int z, CityPolicy policy) {
        return List.of(new Step(AdvisorTools.SETTLE, List.of(Integer.toString(x), Integer.toString(z)),
                        "向 (" + x + "," + z + ") 附近派开拓队"),
                new Step(AdvisorTools.SET_CITY_POLICY, List.of(policy.id(), "$city"),
                        "抵达建城后将新城设为" + policy.displayName()));
    }

    public record Outcome(boolean ok, String message, ColonyOrderResult expedition) {
        public static Outcome ok(String message) {
            return new Outcome(true, message, null);
        }
        public static Outcome fail(String message) {
            return new Outcome(false, message, null);
        }
        public static Outcome dispatched(String message, ColonyOrderResult expedition) {
            return new Outcome(true, message, expedition);
        }
    }

    public record Notice(UUID playerId, String message) {}

    public record Start(String title, List<Step> steps) {}

    public interface Executor {
        Outcome execute(SimControl sim, UUID playerId, int polityId, Step step);
    }

    private record Undo(int cityId, CityPolicy previous) {}
    private record Expedition(int armyId, int x, int z) {}

    private static final class Plan {
        final UUID playerId;
        final int polityId;
        final String title;
        final List<Step> steps;
        final List<Undo> undo = new ArrayList<>();
        final Map<Integer, ArmyDirective> armies = new LinkedHashMap<>();
        int next;
        long lastDay;
        int lastCityId;
        int reversibleSteps;
        Expedition expedition;

        Plan(UUID playerId, int polityId, String title, List<Step> steps, long day) {
            this.playerId = playerId;
            this.polityId = polityId;
            this.title = title;
            this.steps = steps;
            this.lastDay = day;
        }
    }

    private static final Map<UUID, Plan> PLANS = new LinkedHashMap<>();
    private static SimControl boundSim;

    private static void bind(SimControl sim) {
        if (boundSim != sim) {
            PLANS.clear();
            boundSim = sim;
        }
    }

    /** 记下一份长线计划：2–4 步，从下一天起每天最多办一步。 */
    public static Outcome start(SimControl sim, UUID playerId, int polityId, String title, List<Step> steps) {
        if (sim == null || playerId == null) {
            return Outcome.fail("长线计划要绑定模拟核心和玩家，这次没记。");
        }
        if (!ownsPolity(sim, playerId, polityId)) {
            return Outcome.fail("长线计划只能下给你自己的王国。");
        }
        if (steps == null || steps.size() < MIN_STEPS || steps.size() > MAX_STEPS) {
            return Outcome.fail("长线计划要 2–4 步，收到 " + (steps == null ? 0 : steps.size()) + " 步");
        }
        bind(sim);
        Plan existing = PLANS.get(playerId);
        if (existing != null) {
            return Outcome.fail("「" + existing.title + "」还在跑（还剩 "
                    + (existing.steps.size() - existing.next) + " 步），先等它办完或叫停。");
        }
        for (Step step : steps) {
            if (step == null || step.kind().isBlank()) {
                return Outcome.fail("长线计划里有一步没写动作");
            }
        }
        String t = title == null || title.isBlank() ? "长线计划" : title.trim();
        Plan plan = new Plan(playerId, polityId, t, List.copyOf(steps), sim.day());
        for (int i = 0; i < steps.size(); i++) {
            Step step = steps.get(i);
            if (AiActionService.KIND_ORDER_ARMY.equals(step.kind())) {
                try {
                    List<String> args = step.args();
                    if (PendingOrders.peekCondition(args) != null) {
                        args = PendingOrders.argsWithoutCondition(args);
                    }
                    plan.armies.put(i, ArmyDirective.parse(sim, polityId, args));
                } catch (IllegalArgumentException e) {
                    return Outcome.fail("第 " + (i + 1) + " 步军令无效：" + e.getMessage());
                }
            }
        }
        PLANS.put(playerId, plan);
        sim.recordPlanStarted(polityId, t, steps.size());
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < steps.size(); i++) {
            if (i > 0) {
                sb.append("；");
            }
            sb.append(i + 1).append(". ").append(steps.get(i).label());
        }
        return Outcome.ok("已记下长线计划「" + t + "」：共 " + steps.size() + " 步（" + sb
                + "），从明天起每天最多办一步。");
    }

    /** 每个模拟日调一次：每份计划最多推进一步，返回要通知玩家的回话。 */
    public static List<Notice> tickDay(SimControl sim, Executor executor) {
        List<Notice> notices = new ArrayList<>();
        if (sim == null || executor == null) {
            return notices;
        }
        bind(sim);
        Iterator<Map.Entry<UUID, Plan>> it = PLANS.entrySet().iterator();
        while (it.hasNext()) {
            Plan plan = it.next().getValue();
            if (sim.day() <= plan.lastDay) {
                continue;
            }
            plan.lastDay = sim.day();
            int index = plan.next;
            String tag = "计划「" + plan.title + "」第 " + (index + 1) + "/" + plan.steps.size() + " 步";
            Outcome outcome;
            try {
                if (!ownsPolity(sim, plan.playerId, plan.polityId)) {
                    outcome = Outcome.fail("你已不再指挥这个王国");
                } else if (plan.expedition != null) {
                    Army army = sim.army(plan.expedition.armyId());
                    if (army != null && army.settling) {
                        continue;
                    }
                    outcome = finishExpedition(sim, plan);
                } else {
                    Step raw = plan.steps.get(index);
                    List<String> args = resolve(raw.args(), plan.lastCityId);
                    if (AiActionService.KIND_SETTLE.equals(raw.kind())) {
                        args = withoutConfirmation(args);
                        PendingOrders.Condition condition = PendingOrders.settlementCondition(args);
                        if (condition != null) {
                            if (sim.day() < condition.whenDay()) {
                                continue;
                            }
                            args = PendingOrders.argsWithoutCondition(args);
                        }
                    }
                    outcome = executeStep(sim, executor, plan, index, new Step(raw.kind(), args, raw.label()));
                }
            } catch (IllegalArgumentException e) {
                outcome = Outcome.fail(e.getMessage());
            } catch (RuntimeException e) {
                outcome = Outcome.fail("执行出错：" + e);
            }
            if (outcome == null || !outcome.ok()) {
                it.remove();
                notices.add(new Notice(plan.playerId, tag + "没办成："
                        + (outcome == null ? "没回话" : outcome.message())
                        + "，后面的先停了。" + expeditionStillMarching(plan)));
                continue;
            }
            if (outcome.expedition() != null) {
                ColonyOrderResult dispatched = outcome.expedition();
                plan.expedition = new Expedition(dispatched.armyId(), dispatched.x(), dispatched.z());
                notices.add(new Notice(plan.playerId, tag + "已派遣。" + outcome.message()));
                continue;
            }
            plan.next = index + 1;
            if (plan.next >= plan.steps.size()) {
                it.remove();
                sim.recordPlanCompleted(plan.polityId, plan.title, plan.steps.size());
                notices.add(new Notice(plan.playerId,
                        tag + "办成：" + outcome.message() + "；「" + plan.title + "」全部办完了。"));
            } else {
                notices.add(new Notice(plan.playerId,
                        tag + "办成：" + outcome.message() + "；还剩 " + (plan.steps.size() - plan.next) + " 步。"));
            }
        }
        return notices;
    }

    private static boolean ownsPolity(SimControl sim, UUID playerId, int polityId) {
        return polityId > 0 && sim.playerPolityId(playerId.toString()) == polityId && sim.polity(polityId) != null;
    }

    /** 取掉动作参数中的计划确认标记，再解析条件和业务参数。 */
    static List<String> withoutConfirmation(List<String> args) {
        if (!args.contains(AiActionService.CONFIRMED)) {
            return args;
        }
        List<String> plain = new ArrayList<>(args);
        plain.remove(AiActionService.CONFIRMED);
        return plain;
    }

    private static List<String> resolve(List<String> args, int lastCityId) {
        if (!args.contains("$city")) {
            return args;
        }
        if (lastCityId <= 0) {
            throw new IllegalArgumentException("这一步需要开拓队先建成新城");
        }
        List<String> out = new ArrayList<>(args.size());
        for (String arg : args) {
            out.add("$city".equals(arg) ? Integer.toString(lastCityId) : arg);
        }
        return out;
    }

    private static Outcome executeStep(SimControl sim, Executor executor, Plan plan, int index, Step step) {
        ArmyDirective army = plan.armies.get(index);
        String problem = army == null ? null : army.problem(sim, plan.polityId);
        if (problem != null) {
            return Outcome.fail(problem);
        }
        List<Undo> before = policyUndo(sim, plan, step);
        Outcome outcome = executor.execute(sim, plan.playerId, plan.polityId, step);
        if (outcome != null && outcome.ok() && !before.isEmpty()) {
            plan.undo.addAll(before);
            plan.reversibleSteps++;
        }
        return outcome;
    }

    private static List<Undo> policyUndo(SimControl sim, Plan plan, Step step) {
        if (!AiActionService.KIND_SET_CITY_POLICY.equals(step.kind())) {
            return List.of();
        }
        PendingOrders.Condition condition = PendingOrders.peekCondition(step.args());
        if (condition != null && !condition.none()) {
            return List.of();
        }
        List<Undo> before = new ArrayList<>();
        for (int i = 1; i < step.args().size(); i++) {
            Integer id = parseInt(step.args().get(i));
            if (id == null || id <= 0) {
                continue;
            }
            City city = sim.city(id);
            if (city != null && city.polityId == plan.polityId) {
                before.add(new Undo(id, city.policy));
            }
        }
        return before;
    }

    private static Integer parseInt(String raw) {
        if (raw == null) {
            return null;
        }
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Outcome finishExpedition(SimControl sim, Plan plan) {
        Expedition expedition = plan.expedition;
        plan.expedition = null;
        // 真实开拓的建城事件在城市名、王国名后附带开拓队号和新城号。
        for (SimEvent event : sim.recentEvents(SimControl.MAX_EVENTS)) {
            if (event.kind() != SimEventKind.CITY_FOUNDED || event.polityId() != plan.polityId
                    || event.x() != expedition.x() || event.z() != expedition.z()) {
                continue;
            }
            Object[] params = event.params();
            if (params.length == 4 && Integer.valueOf(expedition.armyId()).equals(params[2])
                    && params[3] instanceof Integer cityId) {
                City city = sim.city(cityId);
                if (city != null && city.polityId == plan.polityId) {
                    plan.lastCityId = cityId;
                    return Outcome.ok("开拓队已建成城 #" + cityId + "「" + city.name + "」。");
                }
            }
        }
        return Outcome.fail("开拓队 #" + expedition.armyId() + " 未能在指定落点留下本国新城");
    }

    /** 叫停：剩下的步不做了，已办成的不回退。 */
    public static String interrupt(UUID playerId) {
        if (playerId == null) {
            return "没带玩家身份，叫停不了长线计划。";
        }
        Plan plan = PLANS.remove(playerId);
        if (plan == null) {
            return "眼下没有在跑的长线计划。";
        }
        return "已叫停长线计划「" + plan.title + "」，还有 " + unstartedSteps(plan) + " 步未执行。"
                + expeditionStillMarching(plan);
    }

    /** 撤销：取消计划，并把已经改过的城策逐座改回原样；建城等改世界的动作撤不回。 */
    public static String undo(SimControl sim, UUID playerId) {
        if (playerId == null) {
            return "没带玩家身份，撤不了长线计划。";
        }
        if (sim == null || sim != boundSim) {
            return "眼下没有在跑的长线计划。";
        }
        Plan plan = PLANS.remove(playerId);
        if (plan == null) {
            return "眼下没有在跑的长线计划。";
        }
        int restored = 0;
        if (ownsPolity(sim, playerId, plan.polityId)) {
            for (int i = plan.undo.size() - 1; i >= 0; i--) {
                Undo u = plan.undo.get(i);
                City city = sim.city(u.cityId());
                if (city != null && city.polityId == plan.polityId) {
                    sim.setCityPolicy(u.cityId(), u.previous());
                    restored++;
                }
            }
        }
        StringBuilder sb = new StringBuilder("已撤销长线计划「").append(plan.title).append("」，剩下的 ")
                .append(unstartedSteps(plan)).append(" 步不做了");
        if (restored > 0) {
            sb.append("，把 ").append(restored).append(" 项城策改回原样");
        }
        if (restored < plan.undo.size()) {
            sb.append("，另有 ").append(plan.undo.size() - restored).append(" 项城策因失去管辖权无法恢复");
        }
        int irreversible = plan.next - plan.reversibleSteps;
        if (irreversible > 0) {
            sb.append("，已经执行的 ").append(irreversible).append(" 步（开拓或调兵等）无法撤回");
        }
        return sb.append("。").append(expeditionStillMarching(plan)).toString();
    }

    private static int unstartedSteps(Plan plan) {
        return plan.steps.size() - plan.next - (plan.expedition == null ? 0 : 1);
    }

    private static String expeditionStillMarching(Plan plan) {
        return plan.expedition == null ? "" : "已出发的开拓队会继续执行开拓令。";
    }

    public static int pendingCount() {
        return PLANS.size();
    }

    public static int pendingCount(UUID playerId) {
        return playerId != null && PLANS.containsKey(playerId) ? 1 : 0;
    }

    public static void clear() {
        PLANS.clear();
        boundSim = null;
    }

    static void write(SimControl sim, DataOutputStream out) throws IOException {
        out.writeInt(sim == boundSim ? PLANS.size() : 0);
        if (sim != boundSim) return;
        for (Plan plan : PLANS.values()) {
            out.writeUTF(plan.playerId.toString());
            out.writeInt(plan.polityId);
            AdvisorSave.strings(out, encodePayload(plan.title, plan.steps));
            out.writeInt(plan.next);
            out.writeLong(plan.lastDay);
            out.writeInt(plan.lastCityId);
            out.writeInt(plan.reversibleSteps);
            out.writeInt(plan.undo.size());
            for (Undo undo : plan.undo) {
                out.writeInt(undo.cityId());
                out.writeUTF(CityPolicy.orDefault(undo.previous()).id());
            }
            for (int i = 0; i < plan.steps.size(); i++) {
                if (plan.armies.containsKey(i)) AdvisorSave.army(out, plan.armies.get(i));
            }
            out.writeBoolean(plan.expedition != null);
            if (plan.expedition != null) {
                out.writeInt(plan.expedition.armyId());
                out.writeInt(plan.expedition.x());
                out.writeInt(plan.expedition.z());
            }
        }
    }

    static void read(SimControl sim, DataInputStream in) throws IOException {
        bind(sim);
        int total = AdvisorSave.count(in, 4096);
        for (int n = 0; n < total; n++) {
            UUID player = UUID.fromString(in.readUTF());
            int polity = in.readInt();
            Start start = decodePayload(AdvisorSave.strings(in));
            int next = AdvisorSave.count(in, start.steps().size() - 1);
            long day = in.readLong();
            if (day > sim.day() || day < 0 || start.steps().size() < MIN_STEPS) throw new IOException("计划进度异常");
            Plan plan = new Plan(player, polity, start.title(), start.steps(), day);
            plan.next = next;
            plan.lastCityId = in.readInt();
            plan.reversibleSteps = AdvisorSave.count(in, next);
            int undos = AdvisorSave.count(in, 256);
            for (int i = 0; i < undos; i++) {
                int city = in.readInt();
                CityPolicy previous = CityPolicy.fromId(in.readUTF());
                if (previous == null) throw new IOException("未知城策");
                plan.undo.add(new Undo(city, previous));
            }
            for (int i = 0; i < plan.steps.size(); i++) {
                if (AiActionService.KIND_ORDER_ARMY.equals(plan.steps.get(i).kind())) {
                    plan.armies.put(i, AdvisorSave.army(in));
                }
            }
            if (in.readBoolean()) {
                if (!AiActionService.KIND_SETTLE.equals(plan.steps.get(next).kind())) throw new IOException("开拓步骤不符");
                plan.expedition = new Expedition(in.readInt(), in.readInt(), in.readInt());
                Army army = sim.army(plan.expedition.armyId());
                if (army == null || !army.settling || army.polityId != polity) continue;
            }
            if (ownsPolity(sim, player, polity)) PLANS.put(player, plan);
        }
    }

    /** 把计划编成一条扁平的参数表（给 {@link AiActionPayload} 用）。 */
    public static List<String> encodePayload(String title, List<Step> steps) {
        List<String> out = new ArrayList<>();
        out.add(title == null ? "" : title);
        List<Step> list = steps == null ? List.of() : steps;
        out.add(Integer.toString(list.size()));
        for (Step s : list) {
            out.add(s.kind());
            out.add(s.label());
            out.add(Integer.toString(s.args().size()));
            out.addAll(s.args());
        }
        return out;
    }

    public static Start decodePayload(List<String> args) {
        if (args == null || args.size() < 2) {
            throw new IllegalArgumentException("长线计划的参数不全");
        }
        String title = args.get(0) == null ? "" : args.get(0);
        int count = decodeInt(args.get(1), "步数");
        if (count < 1 || count > MAX_STEPS) {
            throw new IllegalArgumentException("长线计划要 2–4 步，收到 " + count);
        }
        int i = 2;
        List<Step> steps = new ArrayList<>();
        for (int k = 0; k < count; k++) {
            if (i + 3 > args.size()) {
                throw new IllegalArgumentException("长线计划的步骤不完整");
            }
            String kind = args.get(i++);
            String label = args.get(i++);
            int argc = decodeInt(args.get(i++), "参数个数");
            if (argc < 0 || i + argc > args.size()) {
                throw new IllegalArgumentException("长线计划的步骤参数不全");
            }
            List<String> stepArgs = new ArrayList<>();
            for (int j = 0; j < argc; j++) {
                stepArgs.add(args.get(i++));
            }
            steps.add(new Step(kind, stepArgs, label));
        }
        if (i != args.size()) {
            throw new IllegalArgumentException("长线计划的参数多了尾巴");
        }
        return new Start(title, List.copyOf(steps));
    }

    private static int decodeInt(String raw, String label) {
        if (raw == null) {
            throw new IllegalArgumentException("长线计划的" + label + "不是整数");
        }
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("长线计划的" + label + "不是整数：" + raw);
        }
    }
}
