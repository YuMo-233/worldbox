package com.yumo233.worldbox.advisor;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.worldbox.sim.SimControl;

/**
 * 长线多步计划（纯 Java 状态机，仿 {@link PendingOrders}）：一句上级指令拆成 2–4 步，
 * 从下一天起每天只办一步；可以叫停（剩下的不办），也可以撤销（已改的城策改回原样）。
 */
public final class Plans {
    public static final int MIN_STEPS = 2;
    public static final int MAX_STEPS = 4;
    private static final Pattern CITY_TAG = Pattern.compile("城\\s*#(\\d+)");

    private Plans() {}

    public record Step(String kind, List<String> args, String label) {
        public Step {
            kind = kind == null ? "" : kind.trim();
            args = args == null ? List.of() : List.copyOf(args);
            label = label == null ? "" : label;
        }
    }

    public record Outcome(boolean ok, String message) {
        public static Outcome ok(String message) {
            return new Outcome(true, message);
        }
        public static Outcome fail(String message) {
            return new Outcome(false, message);
        }
    }

    public record Notice(UUID playerId, String message) {}

    public record Start(String title, List<Step> steps) {}

    public interface Executor {
        Outcome execute(SimControl sim, UUID playerId, int polityId, Step step);
    }

    private record Undo(int cityId, CityPolicy previous) {}

    /** Item 538：调兵的可撤销记录 —— 记下令之前这支军队的目标城，撤销时原样调回去。 */
    private record UndoArmy(int armyId, int previousTargetCityId) {}

    private static final class Plan {
        final UUID playerId;
        final int polityId;
        final String title;
        final List<Step> steps;
        final List<Undo> undo = new ArrayList<>();
        /** 调兵撤销记录，跟 {@link #undo} 分开：城策和调兵回退方式不一样。 */
        final List<UndoArmy> undoArmy = new ArrayList<>();
        int next;
        long lastDay;
        int lastCityId;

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

    private static String cityTag(int cityId) {
        return "城 #" + cityId;
    }

    /** 记下一份长线计划：2–4 步，从下一天起每天办一步。 */
    public static Outcome start(SimControl sim, UUID playerId, int polityId, String title, List<Step> steps) {
        if (sim == null || playerId == null) {
            return Outcome.fail("长线计划要绑定模拟核心和玩家，这次没记。");
        }
        if (steps == null || steps.size() < MIN_STEPS || steps.size() > MAX_STEPS) {
            return Outcome.fail("长线计划要 2–4 步，收到 " + (steps == null ? 0 : steps.size()) + " 步");
        }
        bind(sim);
        Plan existing = PLANS.get(playerId);
        if (existing != null) {
            return Outcome.fail("「" + existing.title + "」还在跑（还剩 "
                    + Math.max(0, existing.steps.size() - existing.next) + " 步），先等它办完或叫停。");
        }
        for (Step step : steps) {
            if (step == null || step.kind().isBlank()) {
                return Outcome.fail("长线计划里有一步没写动作");
            }
        }
        String t = title == null || title.isBlank() ? "长线计划" : title.trim();
        Plan plan = new Plan(playerId, polityId, t, List.copyOf(steps), sim.day());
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
                + "），从明天起每天办一步。");
    }

    /** 每个模拟日调一次：每份计划最多推进一步，返回要通知玩家的回话。 */
    public static List<Notice> tickDay(SimControl sim, Executor executor) {
        List<Notice> notices = new ArrayList<>();
        if (sim == null || executor == null) {
            return notices;
        }
        bind(sim);
        java.util.Iterator<Map.Entry<UUID, Plan>> it = PLANS.entrySet().iterator();
        while (it.hasNext()) {
            Plan plan = it.next().getValue();
            if (sim.day() <= plan.lastDay) {
                continue;
            }
            plan.lastDay = sim.day();
            int index = plan.next;
            Step raw = plan.steps.get(index);
            Step step = new Step(raw.kind(), resolve(raw.args(), plan.lastCityId), raw.label());
            if (AiActionService.KIND_SET_CITY_POLICY.equals(step.kind())) {
                recordUndo(sim, plan, step);
            } else if (AiActionService.KIND_ORDER_ARMY.equals(step.kind())) {
                // Item 538：调兵也记一笔可撤销的（记下军令前的目标城，撤销时原样调回去）。
                recordUndoArmy(sim, plan, step);
            }
            Outcome outcome;
            try {
                outcome = executor.execute(sim, plan.playerId, plan.polityId, step);
            } catch (RuntimeException e) {
                outcome = Outcome.fail("执行出错：" + e);
            }
            String tag = "计划「" + plan.title + "」第 " + (index + 1) + "/" + plan.steps.size() + " 步";
            if (outcome == null || !outcome.ok()) {
                it.remove();
                notices.add(new Notice(plan.playerId, tag + "没办成："
                        + (outcome == null ? "没回话" : outcome.message())
                        + "，后面的先停了（已办成的不回退）。"));
                continue;
            }
            if (AiActionService.KIND_SETTLE.equals(step.kind())) {
                int cityId = cityIdFrom(outcome.message());
                if (cityId > 0) {
                    plan.lastCityId = cityId;
                }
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

    private static List<String> resolve(List<String> args, int lastCityId) {
        if (lastCityId <= 0) {
            return args;
        }
        List<String> out = new ArrayList<>(args.size());
        for (String arg : args) {
            out.add("$city".equals(arg) ? Integer.toString(lastCityId) : arg);
        }
        return out;
    }

    private static void recordUndo(SimControl sim, Plan plan, Step step) {
        if (step.args().size() < 2) {
            return;
        }
        for (int i = 1; i < step.args().size(); i++) {
            Integer id = parseInt(step.args().get(i));
            if (id == null || id <= 0) {
                continue;
            }
            City city = sim.city(id);
            if (city != null) {
                plan.undo.add(new Undo(id, city.policy));
            }
        }
    }

    /**
     * Item 538：给调兵记撤销底账。参数是 {@code (armyId, targetCityId)}，目标城 id 可能为 0（原地驻守）；
     * 记的是**下令之前**这支军队实际的目标城，所以军队已经不在了就什么都不记（撤不回也就不必假装能撤回）。
     */
    private static void recordUndoArmy(SimControl sim, Plan plan, Step step) {
        if (step.args().size() < 2) {
            return;
        }
        Integer armyId = parseInt(step.args().get(0));
        if (armyId == null || armyId <= 0) {
            return;
        }
        com.yumo233.worldbox.sim.Army army = sim.army(armyId);
        if (army == null) {
            return;
        }
        plan.undoArmy.add(new UndoArmy(armyId, army.targetCityId));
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

    private static int cityIdFrom(String message) {
        if (message == null) {
            return 0;
        }
        Matcher m = CITY_TAG.matcher(message);
        if (!m.find()) {
            return 0;
        }
        try {
            return Integer.parseInt(m.group(1));
        } catch (NumberFormatException e) {
            return 0;
        }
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
        return "已叫停长线计划「" + plan.title + "」，还剩 "
                + Math.max(0, plan.steps.size() - plan.next) + " 步没做（已办成的不回退）。";
    }

    /** 撤销：取消计划，并把已经改过的城策逐座改回原样；建城等改世界的动作撤不回。 */
    public static String undo(SimControl sim, UUID playerId) {
        if (playerId == null) {
            return "没带玩家身份，撤不了长线计划。";
        }
        Plan plan = PLANS.remove(playerId);
        if (plan == null) {
            return "眼下没有在跑的长线计划。";
        }
        int restored = 0;
        int failed = 0;
        if (sim != null) {
            for (int i = plan.undo.size() - 1; i >= 0; i--) {
                Undo u = plan.undo.get(i);
                try {
                    sim.setCityPolicy(u.cityId, u.previous);
                    restored++;
                } catch (RuntimeException e) {
                    failed++;
                }
            }
        }
        // Item 538：调兵类的撤销 = 把军队原样调回军令前的目标城（真回退，不是装样子）。
        int recalled = 0;
        int recallFailed = 0;
        if (sim != null) {
            for (int i = plan.undoArmy.size() - 1; i >= 0; i--) {
                UndoArmy u = plan.undoArmy.get(i);
                try {
                    sim.orderArmy(u.armyId, u.previousTargetCityId);
                    recalled++;
                } catch (RuntimeException e) {
                    recallFailed++;
                }
            }
        }
        int left = Math.max(0, plan.steps.size() - plan.next);
        StringBuilder sb = new StringBuilder("已撤销长线计划「").append(plan.title).append("」：剩下的 ")
                .append(left).append(" 步不做了");
        if (restored > 0) {
            sb.append("，把 ").append(restored).append(" 座城的城策改回原样");
        }
        if (recalled > 0) {
            sb.append("，把 ").append(recalled).append(" 支在外面的军队调回原地");
        }
        if (failed > 0 || recallFailed > 0) {
            sb.append("，").append(failed + recallFailed).append(" 件没改回");
        }
        // 撤不回的步：建城/发信/改名这类改世界的动作（含调兵里已经解散的那几支），明说，不假装撤了。
        int irreversible = plan.next - restored - recalled - recallFailed;
        if (irreversible > 0) {
            sb.append("；已经办成的 ").append(irreversible).append(" 步（建城/发信/改名等）撤不回，保持现状");
        }
        sb.append("。");
        return sb.toString();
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
