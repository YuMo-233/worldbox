package com.yumo233.worldbox.order;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import com.yumo233.worldbox.advisor.AdvisorContext;
import com.yumo233.worldbox.advisor.AdvisorMailKind;
import com.yumo233.worldbox.advisor.AdvisorTools;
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
 * 皇帝一句话 → 底下真办成事的纯 Java 编排层（Phase 1）。
 *
 * <p>五段管线：① 意图解析（{@link LlmPort}）→ ② 目标定位（aim &gt; 选中 &gt; 文字；只取快照里真实 id，
 * 不确定就反问）→ ③ 行动规划（兵够立刻打、兵不够先切城策征兵 + 挂条件待办、大动作先走计划卡）→
 * ④ 执行（{@link EmperorCommand} 走既有 {@link AdvisorTools.Backend}，条件进 PendingOrders）→
 * ⑤ 回报（如实措辞；模型只负责润色）。</p>
 *
 * <p>铁律：不 import 模型库（模型库 只经 {@link LlmPort} 反转依赖）、不碰 Minecraft 类、不改任何 sim 数值；
 * 单测塞假 LlmPort + 假 Backend 就能跑。</p>
 */
public final class OrderInterpreter {

    /** 攻一座城要多少兵：城里驻军 + 每级墙再加这么多。编排层的估算，不是 sim 规则。 */
    public static final int TROOPS_PER_WALL = 10;

    /** 一次最多改多少座城的城策（与 set_city_policy 工具上限一致）。 */
    public static final int MAX_CITIES = 64;

    /** 反问时最多列几个候选。 */
    public static final int MAX_CHOICES = 3;

    /** 八个方位，长词在前（「东南」不能被认成「东」）。 */
    private static final String[] DIRECTIONS = {"东南", "东北", "西南", "西北", "东", "西", "南", "北"};

    private static final List<String> IT_WORDS = List.of(
            "它", "它家", "它们", "那座城", "这座城", "那个城", "这个城", "那座", "这座", "那个", "这个", "那边", "这边", "那儿", "这里");

    private static final List<String> ALL_WORDS = List.of(
            "所有城", "全部城", "所有城市", "全部城市", "全国", "全城", "都改", "所有", "全部");

    private final LlmPort llm;
    private final AdvisorTools.Backend backend;
    private final PlanGate plans;

    public OrderInterpreter(LlmPort llm, AdvisorTools.Backend backend) {
        this(llm, backend, PlanGate.NONE);
    }

    public OrderInterpreter(LlmPort llm, AdvisorTools.Backend backend, PlanGate plans) {
        this.llm = llm == null ? LlmPort.NONE : llm;
        this.backend = backend;
        this.plans = plans == null ? PlanGate.NONE : plans;
    }

    // ------------------------------------------------------------------ 入口

    /**
     * 五段管线入口：玩家一句话 + 快照 + 自己国家 id + 拍照/圈框（没拍给 {@link Aim#none()}）。
     */
    public OrderOutcome handle(SimSnapshot snapshot, int selfPolityId, String text, Aim aim) {
        if (snapshot == null) {
            return new OrderOutcome(OrderOutcome.Status.UNPARSED, "还没进对局，没法下令。", null, null, null, null);
        }
        Aim theAim = aim == null ? Aim.none() : aim;
        String input = text == null ? "" : text.trim();
        Intent intent;
        try {
            intent = llm.parseOrder(input, context(snapshot, selfPolityId, theAim));
        } catch (RuntimeException e) {
            intent = null;
        }
        if (intent == null) {
            return say(new OrderOutcome(OrderOutcome.Status.UNPARSED,
                    "臣暂时接不上话，这句臣按规则办不了。可以说：打某座城、让军队驻守、改城策（征兵/扩张/守城）、查家底、查某个国家，或者给别国发信。",
                    null, List.of(), List.of(), List.of(), degrade(llm)));
        }
        if (intent.unclear()) {
            return say(new OrderOutcome(OrderOutcome.Status.UNPARSED,
                    "没听懂你想干什么。可以说：打某座城、让军队驻守、改城策（征兵/扩张/守城）、查家底、查某个国家，或者给别国发信。",
                    null, List.of(), List.of(), List.of(), degrade(llm)));
        }
        OrderOutcome outcome;
        try {
            outcome = dispatch(snapshot, selfPolityId, intent, theAim);
        } catch (RuntimeException e) {
            outcome = new OrderOutcome(OrderOutcome.Status.FAILED,
                    "办这事的时候出了岔子：" + e.getMessage(), null, List.of(), List.of(), List.of());
        }
        return say(outcome);
    }

    private OrderOutcome dispatch(SimSnapshot snapshot, int selfPolityId, Intent intent, Aim aim) {
        return switch (intent.action()) {
            case ATTACK -> attack(snapshot, selfPolityId, intent, aim);
            case HOLD -> hold(snapshot, selfPolityId, intent, aim);
            case MUSTER -> cityPolicy(snapshot, selfPolityId, intent, aim, CityPolicy.MUSTER);
            case EXPAND -> cityPolicy(snapshot, selfPolityId, intent, aim, CityPolicy.EXPAND);
            case DEFEND -> cityPolicy(snapshot, selfPolityId, intent, aim, CityPolicy.DEFEND);
            case DECLARE_WAR, BETRAY -> bigMail(snapshot, selfPolityId, intent, aim);
            case MAKE_PEACE, ALLY, THREAT -> mail(snapshot, selfPolityId, intent, aim);
            case SCOUT -> scout(snapshot, selfPolityId, intent, aim);
            case DEVELOP -> develop(snapshot, selfPolityId, intent, aim);
            case RENAME_CITY -> renameCity(snapshot, selfPolityId, intent, aim);
            case RENAME_POLITY -> renamePolity(snapshot, selfPolityId, intent);
            case SET_CAPITAL -> setCapital(snapshot, selfPolityId, intent, aim);
            case ABANDON_CITY -> abandonCity(snapshot, selfPolityId, intent, aim);
            case WORLD_OVERVIEW -> overview();
            case LIST_ALLIANCES -> alliances();
            default -> new OrderOutcome(OrderOutcome.Status.UNPARSED, "这句我没把握，没动手。", null, List.of(), List.of(), List.of());
        };
    }

    /** 把一片地发展起来：圈框/拍格 → 挑 1–2 个落点 → 记一条 2–4 步长线计划（先建城、再设扩张）。 */
    private OrderOutcome develop(SimSnapshot snapshot, int selfPolityId, Intent intent, Aim aim) {
        int[] area;
        if (aim instanceof Aim.Box box) {
            area = new int[]{box.x0(), box.z0(), box.x1(), box.z1()};
        } else if (aim instanceof Aim.Point point) {
            area = new int[]{point.x(), point.z(), point.x(), point.z()};
        } else {
            return new OrderOutcome(OrderOutcome.Status.REFUSED,
                    "还没圈定范围：先在沙盘上圈一片地（或 /worldbox area <x0> <z0> <x1> <z1>），再说「把这片地发展起来」。",
                    null, List.of(), List.of(), List.of());
        }
        List<int[]> spots = pickDevelopSpots(snapshot, area);
        if (spots.isEmpty()) {
            return new OrderOutcome(OrderOutcome.Status.REFUSED, "这片地里挑不出能落子的格，换一片大点的地再试。",
                    null, List.of(), List.of(), List.of());
        }
        List<Plans.Step> steps = new ArrayList<>();
        for (int[] spot : spots) {
            steps.add(new Plans.Step(AdvisorTools.SETTLE,
                    List.of(Integer.toString(spot[0]), Integer.toString(spot[1]), "新移民城"),
                    "在 (" + spot[0] + "," + spot[1] + ") 建城"));
            steps.add(new Plans.Step(AdvisorTools.SET_CITY_POLICY,
                    List.of("expand", "$city"), "给新城设扩张"));
        }
        String title = "把这片地发展起来";
        AdvisorTools.Result result;
        try {
            result = backend.startPlan(title, steps);
        } catch (RuntimeException e) {
            result = AdvisorTools.Result.fail("计划没记上：" + e.getMessage());
        }
        if (result == null || !result.ok()) {
            return new OrderOutcome(OrderOutcome.Status.FAILED,
                    result == null ? "长线计划没记上（后端没回话）。" : result.message(),
                    null, List.of(), List.of(), List.of());
        }
        List<EmperorCommand> commands = List.of(
                new EmperorCommand("plan", List.of(Integer.toString(steps.size()))));
        return new OrderOutcome(OrderOutcome.Status.PENDING,
                "这片地我拆成了 " + steps.size() + " 步慢慢办：" + result.message(),
                null, List.of(), commands, List.of());
    }

    /** 在圈选范围内按网格挑离已有城最远、彼此隔开的 1–2 个落点（纯快照启发式，不含地形高度）。 */
    private static List<int[]> pickDevelopSpots(SimSnapshot snapshot, int[] area) {
        int x0 = Math.min(area[0], area[2]);
        int x1 = Math.max(area[0], area[2]);
        int z0 = Math.min(area[1], area[3]);
        int z1 = Math.max(area[1], area[3]);
        List<CityInfo> cities = snapshot.cities();
        int minGap = 100;
        int grid = 5;
        List<int[]> candidates = new ArrayList<>();
        for (int ix = 0; ix < grid; ix++) {
            for (int iz = 0; iz < grid; iz++) {
                int x = x0 + (x1 - x0) * ix / (grid - 1);
                int z = z0 + (z1 - z0) * iz / (grid - 1);
                candidates.add(new int[]{x, z});
            }
        }
        List<int[]> picked = new ArrayList<>();
        while (picked.size() < 2 && !candidates.isEmpty()) {
            int[] best = null;
            long bestScore = Long.MIN_VALUE;
            for (int[] c : candidates) {
                long cityDist = 1_000_000L;
                for (CityInfo city : cities) {
                    long dx = city.x() - c[0];
                    long dz = city.z() - c[1];
                    cityDist = Math.min(cityDist, dx * dx + dz * dz);
                }
                if (cityDist < 32L * 32L) {
                    continue;
                }
                long pickDist = 1_000_000L;
                for (int[] p : picked) {
                    long dx = p[0] - c[0];
                    long dz = p[1] - c[1];
                    pickDist = Math.min(pickDist, dx * dx + dz * dz);
                }
                if (pickDist < (long) minGap * minGap) {
                    continue;
                }
                long score = Math.min(cityDist, pickDist * 4);
                if (score > bestScore) {
                    bestScore = score;
                    best = c;
                }
            }
            if (best == null) {
                break;
            }
            candidates.remove(best);
            picked.add(best);
        }
        if (picked.isEmpty()) {
            picked.add(new int[]{(x0 + x1) / 2, (z0 + z1) / 2});
        }
        return picked;
    }

    // ------------------------------------------------------------------ ③④ 各动作

    /** 攻占：兵够→出兵；兵不够→先征兵（切城策）+ 挂条件待办；没军→只征兵并如实说。 */
    private OrderOutcome attack(SimSnapshot snapshot, int selfPolityId, Intent intent, Aim aim) {
        Located loc = locateCity(snapshot, selfPolityId, intent, aim, false, false);
        OrderOutcome early = early(snapshot, loc);
        if (early != null) {
            return early;
        }
        Target.City tc = (Target.City) loc.targets.get(0);
        CityInfo target = snapshot.city(tc.cityId());
        if (target == null) {
            return refused("快照里没有这座城，我没动手。", tc);
        }
        String otherName = polityName(snapshot, target.polityId());
        StanceInfo truce = truceWith(snapshot, selfPolityId, target.polityId());
        if (truce != null) {
            return refused("现在打不了「" + target.name() + "」：跟「" + otherName + "」的停战还剩 "
                    + truce.daysLeft() + " 天，到期前不能动兵。", tc);
        }
        int needed = requiredTroops(target);
        List<ArmyInfo> mine = ownArmies(snapshot, selfPolityId);
        int total = sumStrength(mine);
        int whenDay = intent.whenDay();
        int whenTroops = intent.whenTroops();
        if (!mine.isEmpty() && total >= needed) {
            List<ArmyInfo> picked = pickArmies(mine, needed);
            List<EmperorCommand> commands = new ArrayList<>();
            List<Order> orders = new ArrayList<>();
            List<String> ids = new ArrayList<>();
            for (ArmyInfo a : picked) {
                commands.add(EmperorCommand.orderArmy(a.id(), target.id(), whenDay, whenTroops));
                orders.add(new Order(Order.Action.ORDER_ARMY, tc, whenDay, whenTroops));
                ids.add(String.valueOf(a.id()));
            }
            OrderOutcome bad = runAll(commands, orders, tc);
            if (bad != null) {
                return bad;
            }
            String brief = "目标是「" + target.name() + "」（兵 " + target.troops() + "、墙 " + target.walls()
                    + " 级，要 " + needed + " 兵才稳）。";
            String summary = "攻打「" + target.name() + "」，出动第 " + String.join("、", ids) + " 军";
            String say = brief + "这是要你点头的大动作：已经把命令记下来了，还没真的动兵；"
                    + "你在计划卡上点「就这么干」才算数。";
            if (whenDay > 0 || whenTroops > 0) {
                return confirmGated(summary + "（带条件）", "动用军队，开打后收不回",
                        List.of("给第 " + String.join("、", ids) + " 军下令攻打「" + target.name() + "」",
                                "第 " + whenDay + " 天以后、老家兵到 " + whenTroops + " 才动（最多等 60 天）"),
                        commands, orders, tc,
                                say + "命令条件：第 " + whenDay + " 天以后、老家兵到 " + whenTroops
                                        + "（条件都满足才动，最多等 60 天）。");
            }
            return confirmGated(summary, "动用军队，开打后收不回",
                        List.of("给第 " + String.join("、", ids) + " 军下令攻打「" + target.name() + "」"),
                        commands, orders, tc, say);
        }
        if (mine.isEmpty()) {
            CityInfo home = strongestOwnCity(snapshot, selfPolityId);
            if (home == null) {
                return refused("你还没有自己的城，征不了兵。", tc);
            }
            EmperorCommand cmd = EmperorCommand.setCityPolicy(List.of(home.id()), CityPolicy.MUSTER, 0, 0);
            List<Order> orders = List.of(new Order(Order.Action.SET_CITY_POLICY, new Target.City(home.id()), 0, 0));
            List<EmperorCommand> commands = List.of(cmd);
            OrderOutcome bad = runAll(commands, orders, tc);
            if (bad != null) {
                return bad;
            }
            return confirmGated("把「" + home.name() + "」改成征兵",
                    "改城策是国策大动作，确认后不是立刻能反悔的",
                    List.of("把「" + home.name() + "」的城策改成征兵（兵会慢慢涨，不是立刻多出兵）"),
                    commands, orders, tc,
                    "改城策是要你点头的大动作：已经记下把「" + home.name() + "」改成征兵，还没真的改 —— "
                            + "改的是城策，兵会慢慢涨，不是立刻多出多少兵；等兵出来了再打「" + target.name() + "」。");
        }
        ArmyInfo lead = mine.get(0);
        CityInfo home = snapshot.city(lead.homeCityId());
        if (home == null || home.polityId() != selfPolityId) {
            home = strongestOwnCity(snapshot, selfPolityId);
        }
        if (home == null) {
            return refused("找不到这支军队的老家城，征不了兵。", tc);
        }
        int targetTroops = Math.max(needed, whenTroops);
        EmperorCommand muster = EmperorCommand.setCityPolicy(List.of(home.id()), CityPolicy.MUSTER, 0, 0);
        EmperorCommand march = EmperorCommand.orderArmy(lead.id(), target.id(), whenDay, targetTroops);
        List<EmperorCommand> commands = List.of(muster, march);
        List<Order> orders = List.of(
                new Order(Order.Action.SET_CITY_POLICY, new Target.City(home.id()), 0, 0),
                new Order(Order.Action.ORDER_ARMY, tc, whenDay, targetTroops));
        OrderOutcome bad = runAll(commands, orders, tc);
        if (bad != null) {
            return bad;
        }
        return confirmGated("征兵后调第 " + lead.id() + " 军打「" + target.name() + "」",
                "动用军队，开打后收不回",
                List.of("把「" + home.name() + "」的城策改成征兵（兵会慢慢涨，不是立刻多出兵）",
                        "兵攒到 " + targetTroops + " 就让第 " + lead.id() + " 军去打「" + target.name() + ""),
                commands, orders, tc,
                "「" + target.name() + "」兵 " + target.troops() + "、墙 " + target.walls() + " 级，要 " + needed
                        + " 兵才稳；咱的兵一共 " + total + "，还差 " + (needed - total) + "。"
                        + "改城策和调兵都是要你点头的大动作，还没真的动兵：已经记下把「" + home.name()
                        + "」改成征兵（改的是城策，兵会慢慢涨，不是立刻多出 " + (needed - total) + " 兵），"
                        + "也挂好待办：「" + home.name() + "」的兵攒到 " + targetTroops + " 就让第 " + lead.id()
                        + " 军去打「" + target.name() + "」（60 天没等到就作废）；在计划卡上点「就这么干」才算数。");
    }

    /** 驻守：把在外军队目标城市设 0。 */
    private OrderOutcome hold(SimSnapshot snapshot, int selfPolityId, Intent intent, Aim aim) {
        List<ArmyInfo> mine = ownArmies(snapshot, selfPolityId);
        if (mine.isEmpty()) {
            return refused("现在没有在外军队可以驻守。", null);
        }
        ArmyInfo selected = selectedArmy(snapshot);
        List<ArmyInfo> picked = new ArrayList<>();
        if (selected != null && selected.polityId() == selfPolityId) {
            picked.add(selected);
        } else {
            picked.addAll(mine);
        }
        int whenDay = intent.whenDay();
        int whenTroops = intent.whenTroops();
        List<EmperorCommand> commands = new ArrayList<>();
        List<Order> orders = new ArrayList<>();
        List<String> ids = new ArrayList<>();
        for (ArmyInfo a : picked) {
            commands.add(EmperorCommand.orderArmy(a.id(), 0, whenDay, whenTroops));
            orders.add(new Order(Order.Action.ORDER_ARMY, new Target.Army(a.id()), whenDay, whenTroops));
            ids.add(String.valueOf(a.id()));
        }
        OrderOutcome bad = runAll(commands, orders, null);
        if (bad != null) {
            return bad;
        }
        String summary = "让第 " + String.join("、", ids) + " 军原地驻守";
        String say = "驻守是要你点头的大动作：已经记下让第 " + String.join("、", ids) + " 军原地驻守，还没真的执行；"
                + "你在计划卡上点「就这么干」才算数。";
        if (whenDay > 0 || whenTroops > 0) {
            say += "命令条件：第 " + whenDay + " 天以后、老家兵到 " + whenTroops + "（条件都满足才动，最多等 60 天）。";
        }
        return confirmGated(summary, "调兵改战局，驻守之后不是立刻能反悔的",
                List.of("给第 " + String.join("、", ids) + " 军下令原地驻守"),
                commands, orders, picked.size() == 1 ? new Target.Army(picked.get(0).id()) : null, say);
    }

    /** 改城策（征兵 / 扩张 / 守城）：只动自己的城；没指城就落到自己所有城。 */
    private OrderOutcome cityPolicy(SimSnapshot snapshot, int selfPolityId, Intent intent, Aim aim, CityPolicy policy) {
        Located loc = locateCity(snapshot, selfPolityId, intent, aim, true, true);
        OrderOutcome early = early(snapshot, loc);
        if (early != null) {
            return early;
        }
        List<Target> cities = new ArrayList<>(loc.targets);
        if (cities.size() > MAX_CITIES) {
            return refused("一次最多改 " + MAX_CITIES + " 座城的城策，得分开说。", null);
        }
        cities.sort(Comparator.comparingInt(t -> ((Target.City) t).cityId()));
        List<Integer> ids = new ArrayList<>();
        List<String> names = new ArrayList<>();
        List<Order> orders = new ArrayList<>();
        int whenDay = intent.whenDay();
        int whenTroops = intent.whenTroops();
        for (Target t : cities) {
            ids.add(((Target.City) t).cityId());
            names.add(t.label(snapshot));
            orders.add(new Order(Order.Action.SET_CITY_POLICY, t, whenDay, whenTroops));
        }
        EmperorCommand cmd = EmperorCommand.setCityPolicy(ids, policy, whenDay, whenTroops);
        List<EmperorCommand> commands = List.of(cmd);
        Target single = cities.size() == 1 ? cities.get(0) : null;
        OrderOutcome bad = runAll(commands, orders, single);
        if (bad != null) {
            return bad;
        }
        String what = policy.displayName();
        String tail = policy == CityPolicy.MUSTER ? "（改的是城策，兵会慢慢涨，不是立刻多出多少兵）" : "";
        String head;
        if (names.size() == 1) {
            head = "「" + names.get(0) + "」改成" + what;
        } else {
            head = names.size() + " 座城改成" + what + "：" + String.join("、", names);
        }
        String say = "改城策是要你点头的大动作：已经记下把 " + head + "，还没真的改；"
                + "你在计划卡上点「就这么干」才算数。" + tail;
        if (whenDay > 0 || whenTroops > 0) {
            say += "命令条件：不早于第 " + whenDay + " 天、城里兵至少 " + whenTroops + "（条件都满足才动，最多等 60 天）。";
        }
        return confirmGated("改城策：" + head, "改城策是国策大动作，确认后不是立刻能反悔的",
                List.of("把 " + head + "的城策改成" + what), commands, orders, single, say);
    }

    /** 宣战 / 背叛：大动作，先经 Backend 暂存（confirmed=false）+ 计划卡，等玩家点头。 */
    private OrderOutcome bigMail(SimSnapshot snapshot, int selfPolityId, Intent intent, Aim aim) {
        Located loc = locatePolity(snapshot, selfPolityId, intent, aim);
        OrderOutcome early = early(snapshot, loc);
        if (early != null) {
            return early;
        }
        Target.Polity tp = (Target.Polity) loc.targets.get(0);
        PolityInfo p = snapshot.polity(tp.polityId());
        if (p == null) {
            return refused("快照里没有这个国家，我没动手。", tp);
        }
        AdvisorMailKind kind = intent.action() == Intent.Action.DECLARE_WAR ? AdvisorMailKind.DECLARE_WAR : AdvisorMailKind.BETRAY;
        if (intent.action() == Intent.Action.BETRAY) {
            PolityInfo me = snapshot.polity(selfPolityId);
            if (me == null || !me.allyPolityIds().contains(p.id())) {
                return refused("咱跟「" + p.name() + "」没结盟，谈不上背叛。", tp);
            }
        } else {
            if (snapshot.atWar(selfPolityId, p.id())) {
                return refused("已经跟「" + p.name() + "」在打仗了，不用再宣战。", tp);
            }
            StanceInfo truce = truceWith(snapshot, selfPolityId, p.id());
            if (truce != null) {
                return refused("跟「" + p.name() + "」的停战还剩 " + truce.daysLeft() + " 天，到期前不能宣战。", tp);
            }
        }
        String text = intent.text().isEmpty() ? defaultMailText(kind) : intent.text();
        EmperorCommand cmd = EmperorCommand.sendMail(p.id(), kind, text);
        List<Order> orders = List.of(new Order(Order.Action.SEND_MAIL, tp, 0, 0));
        List<EmperorCommand> commands = List.of(cmd);
        OrderOutcome bad = runAll(commands, orders, tp);
        if (bad != null) {
            return bad;
        }
        String what = kind.displayName();
        plans.submit(new PlanGate.PlanRequest(
                what + "「" + p.name() + "」",
                List.of("对「" + p.name() + "」（#" + p.id() + "）发出「" + what + "」信",
                        "你点确认后，系统照刚记下的参数直接发出"),
                "会改变两国关系，发出去就收不回"));
        return new OrderOutcome(OrderOutcome.Status.NEED_CONFIRM,
                what + "是大事，得你点头：已经把「对「" + p.name() + "」" + what
                        + "」记下来了，还没真的发出去；你在计划卡上点「就这么干」才算数。",
                tp, orders, commands, List.of());
    }

    /** 求和 / 结盟 / 威胁：小动作，直接发信。 */
    private OrderOutcome mail(SimSnapshot snapshot, int selfPolityId, Intent intent, Aim aim) {
        if (intent.whenDay() > 0 || intent.whenTroops() > 0) {
            return refused("发信不能等条件，得当场发。", null);
        }
        Located loc = locatePolity(snapshot, selfPolityId, intent, aim);
        OrderOutcome early = early(snapshot, loc);
        if (early != null) {
            return early;
        }
        Target.Polity tp = (Target.Polity) loc.targets.get(0);
        PolityInfo p = snapshot.polity(tp.polityId());
        if (p == null) {
            return refused("快照里没有这个国家，我没动手。", tp);
        }
        AdvisorMailKind kind = switch (intent.action()) {
            case MAKE_PEACE -> AdvisorMailKind.PEACE;
            case ALLY -> AdvisorMailKind.NEGOTIATE;
            default -> AdvisorMailKind.THREAT;
        };
        String text = intent.text().isEmpty() ? defaultMailText(kind) : intent.text();
        EmperorCommand cmd = EmperorCommand.sendMail(p.id(), kind, text);
        List<Order> orders = List.of(new Order(Order.Action.SEND_MAIL, tp, 0, 0));
        List<EmperorCommand> commands = List.of(cmd);
        OrderOutcome bad = runAll(commands, orders, tp);
        if (bad != null) {
            return bad;
        }
        return new OrderOutcome(OrderOutcome.Status.DONE,
                "已给「" + p.name() + "」发出「" + kind.displayName() + "」信：" + text,
                tp, orders, commands, List.of());
    }

    /** 侦察：查某个国家。 */
    private OrderOutcome scout(SimSnapshot snapshot, int selfPolityId, Intent intent, Aim aim) {
        Located loc = locatePolity(snapshot, selfPolityId, intent, aim);
        OrderOutcome early = early(snapshot, loc);
        if (early != null) {
            return early;
        }
        Target.Polity tp = (Target.Polity) loc.targets.get(0);
        String text;
        try {
            text = backend.politySummary(tp.polityId());
        } catch (RuntimeException e) {
            text = null;
        }
        if (text == null || text.isBlank()) {
            return new OrderOutcome(OrderOutcome.Status.FAILED,
                    "没查到「" + polityName(snapshot, tp.polityId()) + "」的情况。", tp,
                    List.of(new Order(Order.Action.QUERY_POLITY, tp, 0, 0)), List.of(), List.of());
        }
        return new OrderOutcome(OrderOutcome.Status.DONE, text, tp,
                List.of(new Order(Order.Action.QUERY_POLITY, tp, 0, 0)), List.of(), List.of());
    }

    // ------------------------------------------------------------------ Item 538：改名三件套 + 弃城

    /** 城改名：玩家说「把这座城改名叫 XX」，新名字在 {@code intent.text()}。 */
    private OrderOutcome renameCity(SimSnapshot snapshot, int selfPolityId, Intent intent, Aim aim) {
        String name = intent.text() == null ? "" : intent.text().trim();
        if (name.isEmpty()) {
            return refused("没说要改成什么名字，臣不敢自己编一个。可以说「把这座城改名叫 XX」。", null);
        }
        Located loc = locateCity(snapshot, selfPolityId, intent, aim, true, true);
        OrderOutcome early = early(snapshot, loc);
        if (early != null) {
            return early;
        }
        Target.City tc = (Target.City) loc.targets.get(0);
        CityInfo city = snapshot.city(tc.cityId());
        if (city == null) {
            return refused("快照里没有这座城，我没动手。", tc);
        }
        EmperorCommand cmd = EmperorCommand.renameCity(city.id(), name);
        List<Order> orders = List.of(new Order(Order.Action.RENAME_CITY, tc, 0, 0));
        OrderOutcome bad = runAll(List.of(cmd), orders, tc);
        if (bad != null) {
            return bad;
        }
        return new OrderOutcome(OrderOutcome.Status.DONE,
                "「" + city.name() + "」改名叫「" + name + "」了，名字当场就换，事件记录里也留了一条。",
                tc, orders, List.of(cmd), List.of());
    }

    /** 国号改名：新国号在 {@code intent.text()}。 */
    private OrderOutcome renamePolity(SimSnapshot snapshot, int selfPolityId, Intent intent) {
        String name = intent.text() == null ? "" : intent.text().trim();
        if (name.isEmpty()) {
            return refused("没说要改成什么国号，臣不敢自己编一个。可以说「我的国家叫 XX」。", null);
        }
        String before = polityName(snapshot, selfPolityId);
        Target.Polity tp = new Target.Polity(selfPolityId);
        EmperorCommand cmd = EmperorCommand.renamePolity(name);
        List<Order> orders = List.of(new Order(Order.Action.RENAME_POLITY, tp, 0, 0));
        OrderOutcome bad = runAll(List.of(cmd), orders, tp);
        if (bad != null) {
            return bad;
        }
        return new OrderOutcome(OrderOutcome.Status.DONE,
                "国号「" + before + "」改成「" + name + "」了，各国看到的都是新国号。",
                tp, orders, List.of(cmd), List.of());
    }

    /** 迁都：把都城挪到自己名下另一座城。 */
    private OrderOutcome setCapital(SimSnapshot snapshot, int selfPolityId, Intent intent, Aim aim) {
        Located loc = locateCity(snapshot, selfPolityId, intent, aim, true, true);
        OrderOutcome early = early(snapshot, loc);
        if (early != null) {
            return early;
        }
        Target.City tc = (Target.City) loc.targets.get(0);
        CityInfo city = snapshot.city(tc.cityId());
        if (city == null) {
            return refused("快照里没有这座城，我没动手。", tc);
        }
        EmperorCommand cmd = EmperorCommand.setCapital(city.id());
        List<Order> orders = List.of(new Order(Order.Action.SET_CAPITAL, tc, 0, 0));
        OrderOutcome bad = runAll(List.of(cmd), orders, tc);
        if (bad != null) {
            return bad;
        }
        return new OrderOutcome(OrderOutcome.Status.DONE,
                "都城迁到「" + city.name() + "」了，以后都城就是它。",
                tc, orders, List.of(cmd), List.of());
    }

    /** 弃城：整座城放弃掉。撤不回，所以回报里必须说清楚。 */
    private OrderOutcome abandonCity(SimSnapshot snapshot, int selfPolityId, Intent intent, Aim aim) {
        Located loc = locateCity(snapshot, selfPolityId, intent, aim, true, true);
        OrderOutcome early = early(snapshot, loc);
        if (early != null) {
            return early;
        }
        Target.City tc = (Target.City) loc.targets.get(0);
        CityInfo city = snapshot.city(tc.cityId());
        if (city == null) {
            return refused("快照里没有这座城，我没动手。", tc);
        }
        EmperorCommand cmd = EmperorCommand.abandonCity(city.id());
        List<Order> orders = List.of(new Order(Order.Action.ABANDON_CITY, tc, 0, 0));
        OrderOutcome bad = runAll(List.of(cmd), orders, tc);
        if (bad != null) {
            return bad;
        }
        return new OrderOutcome(OrderOutcome.Status.DONE,
                "「" + city.name() + "」已经放弃了，城没了、人口和驻军也一起没了 —— 这一步撤不回。",
                tc, orders, List.of(cmd), List.of());
    }

    private OrderOutcome overview() {
        String text;
        try {
            text = backend.worldOverview();
        } catch (RuntimeException e) {
            text = null;
        }
        if (text == null || text.isBlank()) {
            return new OrderOutcome(OrderOutcome.Status.FAILED, "世界总览一时拿不到。", null,
                    List.of(new Order(Order.Action.QUERY_WORLD, new Target.None(), 0, 0)), List.of(), List.of());
        }
        return new OrderOutcome(OrderOutcome.Status.DONE, text, null,
                List.of(new Order(Order.Action.QUERY_WORLD, new Target.None(), 0, 0)), List.of(), List.of());
    }

    private OrderOutcome alliances() {
        String text;
        try {
            text = backend.allianceText();
        } catch (RuntimeException e) {
            text = null;
        }
        if (text == null || text.isBlank()) {
            return new OrderOutcome(OrderOutcome.Status.FAILED, "联盟名册一时拿不到。", null,
                    List.of(new Order(Order.Action.LIST_ALLIANCES, new Target.None(), 0, 0)), List.of(), List.of());
        }
        return new OrderOutcome(OrderOutcome.Status.DONE, text, null,
                List.of(new Order(Order.Action.LIST_ALLIANCES, new Target.None(), 0, 0)), List.of(), List.of());
    }

    // ------------------------------------------------------------------ ② 定位

    /** 定位结果：解析出来的真实目标（可能多个＝自己的全部城）/ 反问候选 / 直接拒绝的理由。 */
    private static final class Located {
        final List<Target> targets;
        final List<Target> choices;
        final String problem;
        final String lead;

        private Located(List<Target> targets, List<Target> choices, String problem, String lead) {
            this.targets = targets;
            this.choices = choices;
            this.problem = problem;
            this.lead = lead;
        }

        static Located ok(Target target) {
            return new Located(List.of(target), List.of(), "", "");
        }

        static Located okAll(List<Target> targets) {
            return new Located(targets, List.of(), "", "");
        }

        static Located ask(String lead, List<Target> choices) {
            return new Located(List.of(), choices, "", lead == null ? "" : lead);
        }

        static Located refuse(String problem) {
            return new Located(List.of(), List.of(), problem, "");
        }

        boolean resolved() {
            return !targets.isEmpty();
        }
    }

    private static OrderOutcome early(SimSnapshot snapshot, Located loc) {
        if (loc.resolved()) {
            return null;
        }
        if (!loc.problem.isEmpty()) {
            return refused(loc.problem, null);
        }
        return new OrderOutcome(OrderOutcome.Status.NEED_CLARIFY, clarify(snapshot, loc.lead, loc.choices),
                null, List.of(), List.of(), loc.choices);
    }

    private static String clarify(SimSnapshot snapshot, String lead, List<Target> choices) {
        StringBuilder sb = new StringBuilder(lead == null ? "" : lead);
        sb.append("你是指");
        for (int i = 0; i < choices.size(); i++) {
            if (i > 0) {
                sb.append(i == choices.size() - 1 ? " 还是 " : "、");
            }
            sb.append("「").append(choices.get(i).label(snapshot)).append("」");
        }
        return sb.append("？").toString();
    }

    /**
     * 城目标定位。优先级写死：圈框 / 拍照 aim &gt; 当前选中 &gt; 文字（#id → 城名 → 方位）。
     * 所有 id 都从快照里取；不确定就给出候选反问，绝不造 id。
     *
     * @param own               true = 要自己的城（改城策 / 征兵），false = 要别人的城（打）
     * @param allOwnWhenUnpointed 没给任何指向且 ref 是「都 / 所有」或空时，落到自己所有城（改城策用）
     */
    private Located locateCity(SimSnapshot snapshot, int selfPolityId, Intent intent, Aim aim,
                              boolean own, boolean allOwnWhenUnpointed) {
        if (aim instanceof Aim.Point p) {
            CityInfo hit = whoAt(snapshot, p.x(), p.z());
            if (hit != null) {
                if (matchesSide(hit, selfPolityId, own)) {
                    return Located.ok(new Target.City(hit.id()));
                }
                return Located.refuse(own
                        ? "你拍的是「" + hit.name() + "」，那是别的国家的城，只能改咱自己的城策。"
                        : "你拍的是「" + hit.name() + "」，那是咱自己的城，不能打自己。");
            }
        } else if (aim instanceof Aim.Box b) {
            List<CityInfo> inside = new ArrayList<>();
            for (CityInfo c : snapshot.cities()) {
                if (b.contains(c.x(), c.z()) && matchesSide(c, selfPolityId, own)) {
                    inside.add(c);
                }
            }
            if (inside.size() == 1) {
                return Located.ok(new Target.City(inside.get(0).id()));
            }
            if (inside.size() > 1) {
                CityInfo sel = selectedCity(snapshot);
                if (sel != null) {
                    for (CityInfo c : inside) {
                        if (c.id() == sel.id()) {
                            return Located.ok(new Target.City(c.id()));
                        }
                    }
                }
                return Located.ask("你圈的地里有好几座城，", choices(inside, MAX_CHOICES));
            }
            CityInfo hit = whoAt(snapshot, (b.x0() + b.x1()) / 2, (b.z0() + b.z1()) / 2);
            if (hit != null) {
                if (matchesSide(hit, selfPolityId, own)) {
                    return Located.ok(new Target.City(hit.id()));
                }
                return Located.refuse(own
                        ? "你圈的这块主要是「" + hit.name() + "」，那是别的国家的城。"
                        : "你圈的这块主要是「" + hit.name() + "」，那是咱自己的城。");
            }
            // 圈框里没有城：这条证据作废，往下一条走
        }
        // 当前选中：只认符合这一侧的城市（选中自己的城多半是随手选的，不拿来挡攻打）
        CityInfo sel = selectedCity(snapshot);
        if (sel != null && matchesSide(sel, selfPolityId, own)) {
            return Located.ok(new Target.City(sel.id()));
        }
        // 文字：显式 #id
        String ref = intent.targetRef();
        if (ref.startsWith("#")) {
            Integer id = parseId(ref.substring(1));
            CityInfo c = id == null ? null : snapshot.city(id);
            if (c == null) {
                return Located.refuse("地图上没有 " + ref + " 这座城，我没动手。");
            }
            if (!matchesSide(c, selfPolityId, own)) {
                return Located.refuse(own
                        ? "「" + c.name() + "」是别的国家的城，只能改咱自己的城策。"
                        : "「" + c.name() + "」是咱自己的城，不能打自己。");
            }
            return Located.ok(new Target.City(c.id()));
        }
        // 文字：城名 / 都改
        if (!ref.isEmpty()) {
            if (allOwnWhenUnpointed && ALL_WORDS.contains(ref)) {
                return allOwn(snapshot, selfPolityId);
            }
            List<CityInfo> named = namedCities(snapshot, ref);
            if (!named.isEmpty()) {
                List<CityInfo> usable = new ArrayList<>();
                for (CityInfo c : named) {
                    if (matchesSide(c, selfPolityId, own)) {
                        usable.add(c);
                    }
                }
                if (usable.isEmpty()) {
                    return Located.refuse(own
                            ? "「" + ref + "」是别的国家的城，只能改咱自己的城策。"
                            : "「" + ref + "」是咱自己的城，不能打自己。");
                }
                if (usable.size() == 1) {
                    return Located.ok(new Target.City(usable.get(0).id()));
                }
                return Located.ask("叫「" + ref + "」的城有好几座，", choices(usable, MAX_CHOICES));
            }
        }
        // 文字：方位
        String dir = directionOf(intent);
        List<CityInfo> side = sideCities(snapshot, selfPolityId, own);
        if (!dir.isEmpty()) {
            List<CityInfo> hit = inDirectionCities(snapshot, selfPolityId, side, dir);
            if (hit.isEmpty()) {
                return Located.refuse(own
                        ? "咱这边" + dir + "方向没有自己的城。"
                        : "咱们" + dir + "方向没有可以打的城。");
            }
            return nearest(snapshot, selfPolityId, hit);
        }
        // 没方向也没找到名字
        if (side.isEmpty()) {
            return Located.refuse(own ? "你还没有自己的城。" : "地图上还没有别的国家的城。");
        }
        if (allOwnWhenUnpointed && (ref.isEmpty() || isItWord(ref))) {
            return allOwn(snapshot, selfPolityId);
        }
        List<Target> near = nearestChoices(snapshot, selfPolityId, side);
        if (near.size() == 1 && (ref.isEmpty() || isItWord(ref))) {
            return Located.ok(near.get(0));
        }
        String lead = ref.isEmpty() || isItWord(ref) ? "你没说清是哪座城，" : "没找到「" + ref + "」这座城，";
        return Located.ask(lead, near);
    }

    /** 国家目标定位（宣战 / 背叛 / 发信 / 侦察）：同样的优先级 aim &gt; 选中 &gt; 文字。 */
    private Located locatePolity(SimSnapshot snapshot, int selfPolityId, Intent intent, Aim aim) {
        if (aim instanceof Aim.Point p) {
            CityInfo hit = whoAt(snapshot, p.x(), p.z());
            if (hit != null) {
                if (hit.polityId() == selfPolityId) {
                    return Located.refuse("你拍的是咱自己的城「" + hit.name() + "」。");
                }
                return Located.ok(new Target.Polity(hit.polityId()));
            }
        } else if (aim instanceof Aim.Box b) {
            List<PolityInfo> inside = new ArrayList<>();
            for (CityInfo c : snapshot.cities()) {
                if (b.contains(c.x(), c.z()) && c.polityId() != selfPolityId) {
                    addPolity(inside, snapshot.polity(c.polityId()));
                }
            }
            if (inside.size() == 1) {
                return Located.ok(new Target.Polity(inside.get(0).id()));
            }
            if (inside.size() > 1) {
                PolityInfo selP = selectedPolity(snapshot, selfPolityId);
                if (selP != null) {
                    for (PolityInfo p : inside) {
                        if (p.id() == selP.id()) {
                            return Located.ok(new Target.Polity(p.id()));
                        }
                    }
                }
                return Located.ask("你圈的这块里有几个国家，", polityChoices(inside));
            }
            CityInfo hit = whoAt(snapshot, (b.x0() + b.x1()) / 2, (b.z0() + b.z1()) / 2);
            if (hit != null) {
                if (hit.polityId() == selfPolityId) {
                    return Located.refuse("你圈的这块在咱自己国家的「" + hit.name() + "」。");
                }
                return Located.ok(new Target.Polity(hit.polityId()));
            }
        }
        PolityInfo selP = selectedPolity(snapshot, selfPolityId);
        if (selP != null) {
            return Located.ok(new Target.Polity(selP.id()));
        }
        String ref = intent.targetRef();
        if (ref.startsWith("#")) {
            Integer id = parseId(ref.substring(1));
            PolityInfo p = id == null ? null : snapshot.polity(id);
            if (p == null) {
                return Located.refuse("地图上没有 " + ref + " 这个国家，我没动手。");
            }
            if (p.id() == selfPolityId) {
                return Located.refuse("「" + p.name() + "」是咱自己。");
            }
            return Located.ok(new Target.Polity(p.id()));
        }
        if (!ref.isEmpty()) {
            List<PolityInfo> named = new ArrayList<>();
            for (PolityInfo p : snapshot.polities()) {
                if (p.name().equals(ref)) {
                    named.add(p);
                }
            }
            List<PolityInfo> foreign = new ArrayList<>();
            for (PolityInfo p : named) {
                if (p.id() != selfPolityId) {
                    foreign.add(p);
                }
            }
            if (!foreign.isEmpty()) {
                if (foreign.size() == 1) {
                    return Located.ok(new Target.Polity(foreign.get(0).id()));
                }
                return Located.ask("叫「" + ref + "」的国家有好几个，", polityChoices(foreign));
            }
            if (!named.isEmpty()) {
                return Located.refuse("「" + ref + "」是咱自己。");
            }
            List<CityInfo> hitCities = namedCities(snapshot, ref);
            if (!hitCities.isEmpty()) {
                List<PolityInfo> owners = new ArrayList<>();
                for (CityInfo c : hitCities) {
                    addPolity(owners, snapshot.polity(c.polityId()));
                }
                if (owners.size() == 1) {
                    PolityInfo p = owners.get(0);
                    if (p.id() == selfPolityId) {
                        return Located.refuse("「" + ref + "」是咱自己的城。");
                    }
                    return Located.ok(new Target.Polity(p.id()));
                }
                List<PolityInfo> foreignOwners = new ArrayList<>();
                for (PolityInfo p : owners) {
                    if (p.id() != selfPolityId) {
                        foreignOwners.add(p);
                    }
                }
                if (foreignOwners.size() == 1) {
                    return Located.ok(new Target.Polity(foreignOwners.get(0).id()));
                }
                if (!foreignOwners.isEmpty()) {
                    return Located.ask("「" + ref + "」牵涉好几个国家，", polityChoices(foreignOwners));
                }
                return Located.refuse("「" + ref + "」是咱自己的城。");
            }
        }
        List<PolityInfo> others = new ArrayList<>();
        for (PolityInfo p : snapshot.polities()) {
            if (p.id() != selfPolityId) {
                others.add(p);
            }
        }
        if (others.isEmpty()) {
            return Located.refuse("地图上还没有别的国家。");
        }
        String dir = directionOf(intent);
        if (!dir.isEmpty()) {
            int[] o = origin(snapshot, selfPolityId);
            List<PolityInfo> hit = new ArrayList<>();
            if (o != null) {
                for (PolityInfo p : others) {
                    CityInfo cap = p.capitalCityId() > 0 ? snapshot.city(p.capitalCityId()) : null;
                    if (cap != null && inDirection((long) cap.x() - o[0], (long) cap.z() - o[1], dir)) {
                        hit.add(p);
                    }
                }
            }
            if (hit.isEmpty()) {
                return Located.refuse("咱们" + dir + "方向没有别的国家。");
            }
            if (hit.size() == 1) {
                return Located.ok(new Target.Polity(hit.get(0).id()));
            }
            return Located.ask(dir + "边有几个国家，", polityChoices(hit));
        }
        if (others.size() == 1) {
            return Located.ok(new Target.Polity(others.get(0).id()));
        }
        String lead = ref.isEmpty() ? "你没说清是哪个国家，" : "没找到「" + ref + "」这个国家，";
        return Located.ask(lead, nearestPolityChoices(snapshot, selfPolityId, others));
    }

    /**
     * 纯函数：格子 (x, z) 落在哪座城的疆域里；不在任何城里返回 null（不拿 (0,0) 或最近城兜底）。
     * 多座城疆域重叠时取圆心更近的，等距取 id 小的。
     */
    public static CityInfo whoAt(SimSnapshot snapshot, int x, int z) {
        if (snapshot == null) {
            return null;
        }
        CityInfo best = null;
        long bestD = Long.MAX_VALUE;
        for (CityInfo c : snapshot.cities()) {
            long dx = (long) x - c.x();
            long dz = (long) z - c.z();
            long d = dx * dx + dz * dz;
            long r = Math.max(0, c.territoryRadius());
            if (d > r * r) {
                continue;
            }
            if (d < bestD || (d == bestD && best != null && c.id() < best.id())) {
                best = c;
                bestD = d;
            }
        }
        return best;
    }

    // ------------------------------------------------------------------ 工具函数

    private static CityInfo selectedCity(SimSnapshot snapshot) {
        if (snapshot.selectedKind() != SimSnapshot.SELECT_CITY) {
            return null;
        }
        return snapshot.city(snapshot.selectedId());
    }

    private static ArmyInfo selectedArmy(SimSnapshot snapshot) {
        if (snapshot.selectedKind() != SimSnapshot.SELECT_ARMY) {
            return null;
        }
        return snapshot.army(snapshot.selectedId());
    }

    private static PolityInfo selectedPolity(SimSnapshot snapshot, int selfPolityId) {
        CityInfo c = selectedCity(snapshot);
        if (c != null && c.polityId() != selfPolityId) {
            return snapshot.polity(c.polityId());
        }
        ArmyInfo a = selectedArmy(snapshot);
        if (a != null && a.polityId() != selfPolityId) {
            return snapshot.polity(a.polityId());
        }
        return null;
    }

    private static boolean matchesSide(CityInfo c, int selfPolityId, boolean own) {
        return own ? c.polityId() == selfPolityId : c.polityId() != selfPolityId;
    }

    private static List<CityInfo> sideCities(SimSnapshot snapshot, int selfPolityId, boolean own) {
        List<CityInfo> out = new ArrayList<>();
        for (CityInfo c : snapshot.cities()) {
            if (matchesSide(c, selfPolityId, own)) {
                out.add(c);
            }
        }
        return out;
    }

    private static Located allOwn(SimSnapshot snapshot, int selfPolityId) {
        List<CityInfo> mine = sideCities(snapshot, selfPolityId, true);
        if (mine.isEmpty()) {
            return Located.refuse("你还没有自己的城。");
        }
        if (mine.size() > MAX_CITIES) {
            return Located.refuse("你名下 " + mine.size() + " 座城，一次最多改 " + MAX_CITIES + " 座，得分开说。");
        }
        mine.sort(Comparator.comparingInt(CityInfo::id));
        List<Target> targets = new ArrayList<>();
        for (CityInfo c : mine) {
            targets.add(new Target.City(c.id()));
        }
        return Located.okAll(targets);
    }

    /** 城名匹配：名字完全一样，或者带不带「城」都算。 */
    private static List<CityInfo> namedCities(SimSnapshot snapshot, String ref) {
        String bare = ref.endsWith("城") && ref.length() > 1 ? ref.substring(0, ref.length() - 1) : ref;
        List<CityInfo> out = new ArrayList<>();
        for (CityInfo c : snapshot.cities()) {
            String n = c.name();
            String nb = n.endsWith("城") && n.length() > 1 ? n.substring(0, n.length() - 1) : n;
            if (n.equals(ref) || nb.equals(bare)) {
                out.add(c);
            }
        }
        return out;
    }

    private static boolean isItWord(String ref) {
        return IT_WORDS.contains(ref);
    }

    private static String directionOf(Intent intent) {
        String d = intent.direction();
        if (d != null && !d.isBlank()) {
            return normalizeDirection(d);
        }
        return normalizeDirection(intent.targetRef());
    }

    private static String normalizeDirection(String raw) {
        if (raw == null) {
            return "";
        }
        for (String d : DIRECTIONS) {
            if (raw.contains(d)) {
                return d;
            }
        }
        return "";
    }

    private static boolean inDirection(long dx, long dz, String dir) {
        return switch (dir) {
            case "东北" -> dx > 0 && dz < 0;
            case "东南" -> dx > 0 && dz > 0;
            case "西北" -> dx < 0 && dz < 0;
            case "西南" -> dx < 0 && dz > 0;
            case "东" -> dx > 0 && dx >= Math.abs(dz);
            case "西" -> dx < 0 && -dx >= Math.abs(dz);
            case "南" -> dz > 0 && dz >= Math.abs(dx);
            case "北" -> dz < 0 && -dz >= Math.abs(dx);
            default -> true;
        };
    }

    /** 自己都城的坐标（都城城不存在时退回自己所有城的中心）。 */
    private static int[] origin(SimSnapshot snapshot, int selfPolityId) {
        PolityInfo me = snapshot.polity(selfPolityId);
        if (me != null && me.capitalCityId() > 0) {
            CityInfo cap = snapshot.city(me.capitalCityId());
            if (cap != null) {
                return new int[] {cap.x(), cap.z()};
            }
        }
        int n = 0;
        long sx = 0;
        long sz = 0;
        for (CityInfo c : snapshot.cities()) {
            if (c.polityId() == selfPolityId) {
                sx += c.x();
                sz += c.z();
                n++;
            }
        }
        return n == 0 ? null : new int[] {(int) (sx / n), (int) (sz / n)};
    }

    private static List<CityInfo> inDirectionCities(SimSnapshot snapshot, int selfPolityId,
                                                    List<CityInfo> pool, String dir) {
        int[] o = origin(snapshot, selfPolityId);
        List<CityInfo> out = new ArrayList<>();
        if (o == null) {
            return out;
        }
        for (CityInfo c : pool) {
            if (inDirection((long) c.x() - o[0], (long) c.z() - o[1], dir)) {
                out.add(c);
            }
        }
        return out;
    }

    private static long dist2(int[] o, int x, int z) {
        if (o == null) {
            return 0;
        }
        long dx = (long) x - o[0];
        long dz = (long) z - o[1];
        return dx * dx + dz * dz;
    }

    /** 方位筛出来的候选里要最近的那座；两座一样近就反问。 */
    private static Located nearest(SimSnapshot snapshot, int selfPolityId, List<CityInfo> pool) {
        int[] o = origin(snapshot, selfPolityId);
        long best = Long.MAX_VALUE;
        List<CityInfo> tied = new ArrayList<>();
        for (CityInfo c : pool) {
            long d = dist2(o, c.x(), c.z());
            if (d < best) {
                best = d;
                tied.clear();
                tied.add(c);
            } else if (d == best) {
                tied.add(c);
            }
        }
        if (tied.size() == 1) {
            return Located.ok(new Target.City(tied.get(0).id()));
        }
        return Located.ask("那边有两座城差不多一样近，", choices(tied, MAX_CHOICES));
    }

    private static List<Target> choices(List<CityInfo> cities, int max) {
        List<CityInfo> sorted = new ArrayList<>(cities);
        sorted.sort(Comparator.comparingInt(CityInfo::id));
        List<Target> out = new ArrayList<>();
        for (CityInfo c : sorted) {
            if (out.size() >= max) {
                break;
            }
            out.add(new Target.City(c.id()));
        }
        return out;
    }

    private static List<Target> nearestChoices(SimSnapshot snapshot, int selfPolityId, List<CityInfo> pool) {
        int[] o = origin(snapshot, selfPolityId);
        List<CityInfo> sorted = new ArrayList<>(pool);
        sorted.sort(Comparator.comparingLong((CityInfo c) -> dist2(o, c.x(), c.z()))
                .thenComparingInt(CityInfo::id));
        List<Target> out = new ArrayList<>();
        for (CityInfo c : sorted) {
            if (out.size() >= MAX_CHOICES) {
                break;
            }
            out.add(new Target.City(c.id()));
        }
        return out;
    }

    private static void addPolity(List<PolityInfo> list, PolityInfo p) {
        if (p == null) {
            return;
        }
        for (PolityInfo q : list) {
            if (q.id() == p.id()) {
                return;
            }
        }
        list.add(p);
    }

    private static List<Target> polityChoices(List<PolityInfo> polities) {
        List<PolityInfo> sorted = new ArrayList<>(polities);
        sorted.sort(Comparator.comparingInt(PolityInfo::id));
        List<Target> out = new ArrayList<>();
        for (PolityInfo p : sorted) {
            if (out.size() >= MAX_CHOICES) {
                break;
            }
            out.add(new Target.Polity(p.id()));
        }
        return out;
    }

    private static List<Target> nearestPolityChoices(SimSnapshot snapshot, int selfPolityId, List<PolityInfo> pool) {
        int[] o = origin(snapshot, selfPolityId);
        List<PolityInfo> sorted = new ArrayList<>(pool);
        sorted.sort(Comparator.comparingLong((PolityInfo p) -> {
            CityInfo cap = p.capitalCityId() > 0 ? snapshot.city(p.capitalCityId()) : null;
            return cap == null ? Long.MAX_VALUE : dist2(o, cap.x(), cap.z());
        }).thenComparingInt(PolityInfo::id));
        List<Target> out = new ArrayList<>();
        for (PolityInfo p : sorted) {
            if (out.size() >= MAX_CHOICES) {
                break;
            }
            out.add(new Target.Polity(p.id()));
        }
        return out;
    }

    private static Integer parseId(String raw) {
        if (raw == null || raw.isEmpty()) {
            return null;
        }
        for (int i = 0; i < raw.length(); i++) {
            if (!Character.isDigit(raw.charAt(i))) {
                return null;
            }
        }
        try {
            int id = Integer.parseInt(raw);
            return id > 0 ? id : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String polityName(SimSnapshot snapshot, int polityId) {
        PolityInfo p = snapshot.polity(polityId);
        return p == null ? "#" + polityId : p.name();
    }

    private static StanceInfo truceWith(SimSnapshot snapshot, int a, int b) {
        int lo = Math.min(a, b);
        int hi = Math.max(a, b);
        for (StanceInfo s : snapshot.stances()) {
            int sa = Math.min(s.polityA(), s.polityB());
            int sb = Math.max(s.polityA(), s.polityB());
            if (sa == lo && sb == hi && s.daysLeft() > 0 && s.stanceEnum() == Stance.TRUCE) {
                return s;
            }
        }
        return null;
    }

    private static List<ArmyInfo> ownArmies(SimSnapshot snapshot, int selfPolityId) {
        List<ArmyInfo> out = new ArrayList<>();
        for (ArmyInfo a : snapshot.armies()) {
            if (a.polityId() == selfPolityId) {
                out.add(a);
            }
        }
        out.sort(Comparator.comparingInt((ArmyInfo a) -> -a.strength()).thenComparingInt(ArmyInfo::id));
        return out;
    }

    private static int sumStrength(List<ArmyInfo> armies) {
        int total = 0;
        for (ArmyInfo a : armies) {
            total += Math.max(0, a.strength());
        }
        return total;
    }

    /** 从强到弱凑够 needed 兵的那些军。 */
    private static List<ArmyInfo> pickArmies(List<ArmyInfo> sorted, int needed) {
        List<ArmyInfo> picked = new ArrayList<>();
        int sum = 0;
        for (ArmyInfo a : sorted) {
            picked.add(a);
            sum += Math.max(0, a.strength());
            if (sum >= needed) {
                break;
            }
        }
        return picked;
    }

    private static CityInfo strongestOwnCity(SimSnapshot snapshot, int selfPolityId) {
        CityInfo best = null;
        for (CityInfo c : snapshot.cities()) {
            if (c.polityId() != selfPolityId) {
                continue;
            }
            if (best == null || c.troops() > best.troops() || (c.troops() == best.troops() && c.id() < best.id())) {
                best = c;
            }
        }
        return best;
    }

    /** 攻下这座城要多少兵（编排层估算）。 */
    public static int requiredTroops(CityInfo target) {
        return Math.max(1, target.troops() + Math.max(0, target.walls()) * TROOPS_PER_WALL);
    }

    private static String defaultMailText(AdvisorMailKind kind) {
        return switch (kind) {
            case DECLARE_WAR -> "本王正式对贵国宣战。";
            case BETRAY -> "我撕毁盟约，从此刀兵相见。";
            case PEACE -> "我们停战吧，别再打了。";
            case NEGOTIATE -> "我们结盟如何？";
            case THREAT -> "别再惹我，否则后果自负。";
            default -> "……";
        };
    }

    private static OrderOutcome refused(String why, Target target) {
        return new OrderOutcome(OrderOutcome.Status.REFUSED, why, target, List.of(), List.of(), List.of());
    }

    /** 依次跑命令；有失败就把后端原话如实带回（状态 FAILED）。 */
    private OrderOutcome runAll(List<EmperorCommand> commands, List<Order> orders, Target target) {
        for (EmperorCommand cmd : commands) {
            AdvisorTools.Result r;
            try {
                r = cmd.run(backend);
            } catch (RuntimeException e) {
                r = AdvisorTools.Result.fail(String.valueOf(e.getMessage()));
            }
            if (r == null) {
                r = AdvisorTools.Result.fail("没有回音");
            }
            if (!r.ok()) {
                return new OrderOutcome(OrderOutcome.Status.FAILED, "没办成：" + r.message(),
                        target, orders, commands, List.of());
            }
        }
        return null;
    }

    /**
     * 大动作闸门（Item 495）：调兵 / 改城策的命令先照原样交给后端（生产后端只记预览、不执行），
     * 整批命令暂存、交一份计划卡，等玩家点头，之后系统才带 confirmed 按记下的参数原样重放。
     */
    private OrderOutcome confirmGated(String summary, String risk, List<String> steps,
            List<EmperorCommand> commands, List<Order> orders, Target target, String message) {
        List<PlanConfirm.Orders.Spec> specs = new ArrayList<>();
        for (EmperorCommand cmd : commands) {
            specs.add(new PlanConfirm.Orders.Spec(cmd.kind(), cmd.args()));
        }
        PlanConfirm.stash(new PlanConfirm.Orders(specs, summary));
        plans.submit(new PlanGate.PlanRequest(summary, numbered(steps), risk));
        return new OrderOutcome(OrderOutcome.Status.NEED_CONFIRM, message, target, orders, commands, List.of());
    }

    /**
     * Item 538 P0-b：计划卡的每一步都带「第 X/Y 步」的序号，
     * 玩家一眼看得到这张卡排到第几步、还剩几步，不用去猜步骤顺序。
     */
    private static List<String> numbered(List<String> steps) {
        List<String> raw = steps == null ? List.of() : steps;
        if (raw.isEmpty()) {
            return raw;
        }
        List<String> out = new ArrayList<>(raw.size());
        for (int i = 0; i < raw.size(); i++) {
            out.add("第 " + (i + 1) + "/" + raw.size() + " 步：" + raw.get(i));
        }
        return out;
    }

    // ------------------------------------------------------------------ ① 上下文 / ⑤ 回报

    private static String context(SimSnapshot snapshot, int selfPolityId, Aim aim) {
        String world;
        try {
            world = AdvisorContext.build(snapshot, selfPolityId);
        } catch (RuntimeException e) {
            world = "";
        }
        StringBuilder sb = new StringBuilder(world == null ? "" : world);
        if (aim instanceof Aim.Point p) {
            sb.append("\n玩家刚拍了格子 (").append(p.x()).append(", ").append(p.z()).append(")，");
            CityInfo hit = whoAt(snapshot, p.x(), p.z());
            sb.append(hit == null ? "不在任何城的疆域里" : "在「" + hit.name() + "」疆域里");
        } else if (aim instanceof Aim.Box b) {
            sb.append("\n玩家刚圈了框 (").append(b.x0()).append(",").append(b.z0())
                    .append(")-(").append(b.x1()).append(",").append(b.z1()).append(")");
        }
        CityInfo sel = selectedCity(snapshot);
        if (sel != null) {
            sb.append("\n玩家当前选中城 #").append(sel.id()).append(" ").append(sel.name());
        }
        ArmyInfo selA = selectedArmy(snapshot);
        if (selA != null) {
            sb.append("\n玩家当前选中军队 #").append(selA.id());
        }
        return sb.toString();
    }

    /** ⑤ 回报：模型只负责润色；润色失败 / 返回空就用原话。 */
    private OrderOutcome say(OrderOutcome outcome) {
        String draft = outcome.message();
        String polished;
        try {
            polished = llm.polish(draft);
        } catch (RuntimeException e) {
            polished = null;
        }
        if (polished == null || polished.isBlank()) {
            return outcome;
        }
        return new OrderOutcome(outcome.status(), polished, outcome.target(), outcome.orders(),
                outcome.commands(), outcome.choices(), outcome.degradation());
    }

    /**
     * 这次没解析出来，归到哪一种降级：引擎没开 / 不可用就是引擎问题，
     * 引擎在、只是这句没听懂或没生成，就是模型产出问题。两条路给玩家的提示不一样。
     */
    private static OrderOutcome.Degradation degrade(LlmPort llm) {
        return llm.availability() == LlmAvailability.UNAVAILABLE
                ? OrderOutcome.Degradation.ENGINE_UNAVAILABLE
                : OrderOutcome.Degradation.MODEL_UNANSWERED;
    }
}
