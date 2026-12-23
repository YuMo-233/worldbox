package com.yumo233.worldbox.advisor;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import com.yumo233.worldbox.game.GamePhase;
import com.yumo233.worldbox.god.GodActionKind;
import com.yumo233.worldbox.god.GodPermissions;
import com.yumo233.worldbox.god.SettleService;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.net.AiActionPayload;
import com.yumo233.worldbox.net.AiActionResultPayload;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.worldbox.sim.MailStatus;
import com.yumo233.worldbox.sim.MailType;
import com.yumo233.worldbox.sim.Polity;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.sim.SimView;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * AI 参谋的动作执行口（服务端，工单 §4）。
 *
 * <p>客户端只负责把模型的话翻成 {@link AiActionPayload}；<b>这里是唯一能改世界的地方</b>，
 * 权限判定跟玩家指令一模一样：对局得在跑、发送者 UUID 得绑着一个王国、只能动自己的城和军队。
 * 越权整批拒绝，不部分执行 —— 模型拿到一句明确回话才知道该怎么改口。</p>
 *
 * <p>全部走门面已有的方法，没有新增后门：改城策走
 * {@link SimControl#setCityPolicy(int, CityPolicy)}、调兵走
 * {@link SimControl#orderArmy(int, int)}、发信走
 * {@link SimControl#sendMail(int, int, MailType, String)}。</p>
 *
 * <p><b>宣战 / 背叛、调兵、改城策</b>：即使客户端发过来也不执行，除非参数里带 {@value #CONFIRMED} 标记 ——
 * 那个标记只有计划卡片点了「就这么干」之后才由客户端补上。所以「确认前不生效」是服务端保证的，
 * 不是靠界面自觉（Item 495 把调兵 / 改城策也纳入这套闸门）。</p>
 */
public final class AiActionService {

    public static final String KIND_SET_CITY_POLICY = "set_city_policy";
    public static final String KIND_ORDER_ARMY = "order_army";
    public static final String KIND_SEND_MAIL = "send_mail";
    /** 回一封信（接受 / 拒绝 / 反提）—— 只能回自己信箱里的。 */
    public static final String KIND_RESPOND_MAIL = "respond_mail";
    /** AI 参谋自己建城（要神权限）。 */
    public static final String KIND_SETTLE = "settle";
    /** 一句长线多步计划（2–4 步）。 */
    public static final String KIND_PLAN = "plan";

    /** Item 538：给一座自己的城改名。 */
    public static final String KIND_RENAME_CITY = "rename_city";
    /** Item 538：给自己的国家改国号。 */
    public static final String KIND_RENAME_POLITY = "rename_polity";
    /** Item 538：迁都。 */
    public static final String KIND_SET_CAPITAL = "set_capital";
    /** Item 538：弃城。 */
    public static final String KIND_ABANDON_CITY = "abandon_city";

    /** 计划已确认的标记（宣战 / 背叛、调兵、改城策都要）。 */
    public static final String CONFIRMED = "confirmed";

    /** 同一 tick 最多处理几批动作（防刷）；超出的直接回「太频繁」让模型下一轮再来。 */
    public static final int MAX_PER_TICK = 8;

    /** 上一批处理发生在哪个 tick（同一 tick 内累加计数）。 */
    private static long countingTick = Long.MIN_VALUE;
    private static int countThisTick;

    private AiActionService() {}

    /**
     * 执行一批动作。永远返回一条结果（不抛异常），由调用方发回给玩家。
     */
    public static AiActionResultPayload handle(MinecraftServer server, ServerPlayer player, AiActionPayload payload) {
        int actionId = payload.actionId();
        try {
            SimControl sim = SimHost.peek(server);
            if (sim == null) {
                return fail(actionId, "沙盘还没起来");
            }
            return handle(server, player, sim, payload);
        } catch (IllegalArgumentException e) {
            return fail(actionId, e.getMessage());
        } catch (RuntimeException e) {
            return fail(actionId, "执行出错：" + e);
        }
    }

    /**
     * 同上，但沙盘由调用方给 —— GameTest 用它拿一台不起服务器的 {@link MinecraftServer}
     * 验「对局没在跑就拒」，不用为了三行校验去把沙盘真起起来。
     */
    public static AiActionResultPayload handle(MinecraftServer server, ServerPlayer player, SimControl ctl,
            AiActionPayload payload) {
        SimControl sim = ctl;
        int actionId = payload.actionId();
        try {
            if (GameService.state(server).phase() != GamePhase.RUNNING) {
                return fail(actionId, "对局不在进行中（现在是 "
                        + GameService.state(server).phase() + "），臣不能动手");
            }
            int polityId = sim.playerPolityId(player.getUUID().toString());
            if (polityId <= 0 || sim.polity(polityId) == null) {
                return fail(actionId, "陛下还没有王国，臣没法替陛下下令");
            }
            if (!withinRateLimit(server)) {
                return fail(actionId, "动作太频繁了（每 tick 最多 " + MAX_PER_TICK + " 批），下一轮再试");
            }
            if (requiresGod(payload) && !GodPermissions.allowed(server, player, GodActionKind.SETTLE)) {
                return fail(actionId,
                        GodPermissions.denyMessage(player.createCommandSourceStack(), GodActionKind.SETTLE));
            }
            return apply(sim, polityId, player.getUUID(), payload);
        } catch (IllegalArgumentException e) {
            return fail(actionId, e.getMessage());
        } catch (RuntimeException e) {
            return fail(actionId, "执行出错：" + e);
        }
    }

    /**
     * 已经确认「沙盘在、对局在跑、这个人有自己的王国」之后，真正按 kind 分发。
     *
     * <p>单独拆出来是给 GameTest 用的：那边拿一个本地模拟核心直接测越权 / 城策 / 宣战确认，
     * 不用为了测三行校验去起一台完整服务器。</p>
     */
    public static AiActionResultPayload apply(SimControl ctl, int selfPolityId, AiActionPayload payload) {
        SimControl sim = ctl;
        return apply(sim, selfPolityId, null, payload);
    }

    /**
     * 同上，带玩家身份：带条件的命令要记在玩家名下，日结时才知道该通知谁、该查谁的城。
     *
     * <p>条件走参数尾巴（{@link PendingOrders#CONDITION_PREFIX}），不改 {@code ApiPlan} 也不加动作种类。</p>
     */
    public static AiActionResultPayload apply(SimControl ctl, int selfPolityId, UUID playerId,
            AiActionPayload payload) {
        SimControl sim = ctl;
        int actionId = payload.actionId();
        String kind = payload.kind() == null ? "" : payload.kind();
        List<String> args = payload.args() == null ? List.of() : payload.args();
        // 只有这两个动作认条件尾巴；别拿邮件正文的最后一个参数去猜，它可能正好以 when: 开头。
        boolean conditionCapable = KIND_SET_CITY_POLICY.equals(kind) || KIND_ORDER_ARMY.equals(kind);
        // Item 495：调兵 / 改城策会改世界状态，没有玩家确认标记一律不执行（同宣战 / 背叛）。
        if (conditionCapable && !args.contains(CONFIRMED)) {
            return fail(actionId, (KIND_ORDER_ARMY.equals(kind) ? "order_army" : "set_city_policy")
                    + " 要玩家在计划卡片上确认后才执行：没有 confirmed 标记，什么都没动；"
                    + "先让模型用 submit_plan 交一份计划，玩家点「就这么干」之后系统按记下的参数执行。");
        }
        // 确认标记只是执行许可，不是动作参数：从参数里摘掉，免得条件尾巴被挤到中间解析不到。
        boolean hadConfirmed = args.contains(CONFIRMED);
        args = stripConfirmed(args);
        PendingOrders.Condition condition = null;
        if (conditionCapable) {
            try {
                condition = PendingOrders.peekCondition(args);
            } catch (IllegalArgumentException e) {
                return fail(actionId, e.getMessage());
            }
        }
        if (condition != null) {
            List<String> plain = PendingOrders.argsWithoutCondition(args);
            if (condition.none()) {
                // when:0:0 等于没条件，照普通动作立刻办（把确认标记补回去，别被自己这道闸门拦住）
                List<String> immediate = new ArrayList<>(plain);
                immediate.add(CONFIRMED);
                return apply(sim, selfPolityId, playerId, new AiActionPayload(actionId, kind, immediate));
            }
            if (playerId == null) {
                return fail(actionId, "带条件的命令要绑定玩家，这里没有玩家身份");
            }
            return switch (kind) {
                case KIND_SET_CITY_POLICY -> scheduleCityPolicy(sim, selfPolityId, playerId, actionId, plain,
                        condition);
                case KIND_ORDER_ARMY -> scheduleOrderArmy(sim, selfPolityId, playerId, actionId, plain, condition);
                default -> fail(actionId, kind + " 不支持带条件，只能立刻执行");
            };
        }
        return switch (kind) {
            case KIND_SET_CITY_POLICY -> setCityPolicy(sim, selfPolityId, actionId, args);
            case KIND_ORDER_ARMY -> orderArmy(sim, selfPolityId, actionId, args);
            // send_mail 的 confirmed 按位置读（第四个参数），摘掉标记后要补回去，否则宣战闸门看不见玩家点过头。
            case KIND_SEND_MAIL -> sendMail(sim, selfPolityId, actionId,
                    hadConfirmed ? withConfirmedMark(args) : args);
            case KIND_RESPOND_MAIL -> respondMail(sim, selfPolityId, actionId, args);
            case KIND_SETTLE -> settleAction(sim, selfPolityId, actionId, args);
            case KIND_PLAN -> planAction(sim, selfPolityId, playerId, actionId, args);
            // Item 538：改名三件套 + 弃城。不碰世界大结构、不不可逆（弃城除外），故不纳入 Item 495 的确认闸门。
            case KIND_RENAME_CITY -> renameCity(sim, selfPolityId, actionId, args);
            case KIND_RENAME_POLITY -> renamePolity(sim, selfPolityId, actionId, args);
            case KIND_SET_CAPITAL -> setCapital(sim, selfPolityId, actionId, args);
            case KIND_ABANDON_CITY -> abandonCity(sim, selfPolityId, actionId, args);
            default -> fail(actionId, "不认识的动作：" + payload.kind());
        };
    }

    /**
     * 条件到了以后由 {@link PendingOrders#tickDay} 回调：身份和条件它已经核过，这里照普通动作再执行一遍
     * （参数还会再校验一次，多一道保险）。
     */
    public static PendingOrders.Outcome executePending(SimControl sim, PendingOrders.Order order) {
        // 下单那一刻玩家已经点过头，系统代执行时补上确认标记（Item 495）。
        List<String> args = new ArrayList<>(order.args());
        args.add(CONFIRMED);
        AiActionResultPayload result = apply(sim, order.polityId(),
                new AiActionPayload(0, order.kind(), args));
        return result.ok() ? PendingOrders.Outcome.ok(result.message()) : PendingOrders.Outcome.fail(result.message());
    }

    /** 长线计划到点的一步：照普通动作执行，结果转成 Plans.Outcome。 */
    public static Plans.Outcome executePlanStep(SimControl sim, UUID playerId, int polityId, Plans.Step step) {
        // 计划被玩家确认过，到点执行的那一步补上确认标记（Item 495）。
        List<String> args = new ArrayList<>(step.args() == null ? List.of() : step.args());
        args.add(CONFIRMED);
        AiActionResultPayload result = apply(sim, polityId, playerId,
                new AiActionPayload(0, step.kind(), args));
        return result.ok() ? Plans.Outcome.ok(result.message()) : Plans.Outcome.fail(result.message());
    }

    private static AiActionResultPayload settleAction(SimControl sim, int selfPolityId, int actionId,
            List<String> args) {
        if (args == null || args.size() < 2) {
            return fail(actionId, "建城要给 x 和 z 两个坐标");
        }
        Integer x = parseInt(args.get(0));
        Integer z = parseInt(args.get(1));
        if (x == null || z == null) {
            return fail(actionId, "建城坐标 x、z 得是整数");
        }
        String name = args.size() > 2 ? args.get(2) : "";
        SettleService.Outcome outcome = SettleService.settleSim(sim, selfPolityId, x, z, name);
        return outcome.ok() ? ok(actionId, outcome.message()) : fail(actionId, outcome.message());
    }

    private static AiActionResultPayload planAction(SimControl sim, int selfPolityId, UUID playerId, int actionId,
            List<String> args) {
        if (playerId == null) {
            return fail(actionId, "长线计划要绑定玩家，这里没有玩家身份");
        }
        Plans.Start start;
        try {
            start = Plans.decodePayload(args);
        } catch (IllegalArgumentException e) {
            return fail(actionId, e.getMessage());
        }
        Plans.Outcome outcome = Plans.start(sim, playerId, selfPolityId, start.title(), start.steps());
        return outcome.ok() ? ok(actionId, outcome.message()) : fail(actionId, outcome.message());
    }

    // ---------------------------------------------------- Item 538：改名三件套 + 弃城

    /** 城改名。名字非法（空 / 超长 / 控制字符）由 CityEdicts 明确拒绝，绝不静默。 */
    private static AiActionResultPayload renameCity(SimControl sim, int selfPolityId, int actionId,
            List<String> args) {
        if (args == null || args.size() < 2) {
            return fail(actionId, "rename_city 要 cityId 和新名字两个参数");
        }
        Integer cityId = parseInt(args.get(0));
        if (cityId == null || cityId <= 0) {
            return fail(actionId, "cityId 不合法：" + args.get(0));
        }
        City city = sim.city(cityId);
        if (city == null) {
            return fail(actionId, "城 #" + cityId + " 不存在");
        }
        if (city.polityId != selfPolityId) {
            return fail(actionId, "#" + cityId + " 不是你的城，改不了名");
        }
        SimControl.MailResult result = sim.renameCity(selfPolityId, cityId, args.get(1));
        return result.ok() ? ok(actionId, result.message()) : fail(actionId, result.message());
    }

    /** 国号改名。参数只有一个：新国号。 */
    private static AiActionResultPayload renamePolity(SimControl sim, int selfPolityId, int actionId,
            List<String> args) {
        if (args == null || args.isEmpty()) {
            return fail(actionId, "rename_polity 要给一个新国号");
        }
        SimControl.MailResult result = sim.renamePolity(selfPolityId, args.get(0));
        return result.ok() ? ok(actionId, result.message()) : fail(actionId, result.message());
    }

    /** 迁都：参数一个 cityId，且必须是自己的城。 */
    private static AiActionResultPayload setCapital(SimControl sim, int selfPolityId, int actionId,
            List<String> args) {
        if (args == null || args.isEmpty()) {
            return fail(actionId, "set_capital 要一个 cityId");
        }
        Integer cityId = parseInt(args.get(0));
        if (cityId == null || cityId <= 0) {
            return fail(actionId, "cityId 不合法：" + args.get(0));
        }
        City city = sim.city(cityId);
        if (city == null) {
            return fail(actionId, "城 #" + cityId + " 不存在，迁不了都");
        }
        if (city.polityId != selfPolityId) {
            return fail(actionId, "#" + cityId + " 不是你的城，帝都搬不过去");
        }
        SimControl.MailResult result = sim.setCapital(selfPolityId, cityId);
        return result.ok() ? ok(actionId, result.message()) : fail(actionId, result.message());
    }

    /** 弃城：整座城消失。只剩最后一座城时由 CityEdicts 明确拒绝。 */
    private static AiActionResultPayload abandonCity(SimControl sim, int selfPolityId, int actionId,
            List<String> args) {
        if (args == null || args.isEmpty()) {
            return fail(actionId, "abandon_city 要一个 cityId");
        }
        Integer cityId = parseInt(args.get(0));
        if (cityId == null || cityId <= 0) {
            return fail(actionId, "cityId 不合法：" + args.get(0));
        }
        City city = sim.city(cityId);
        if (city == null) {
            return fail(actionId, "城 #" + cityId + " 不存在，弃不了");
        }
        if (city.polityId != selfPolityId) {
            return fail(actionId, "#" + cityId + " 不是你的城，弃不了");
        }
        SimControl.MailResult result = sim.abandonCity(selfPolityId, cityId);
        return result.ok() ? ok(actionId, result.message()) : fail(actionId, result.message());
    }

    /** 建城本身、以及含建城步骤的长线计划，都要求神权限。 */
    private static boolean requiresGod(AiActionPayload payload) {
        if (payload == null) {
            return false;
        }
        if (KIND_SETTLE.equals(payload.kind())) {
            return true;
        }
        if (KIND_PLAN.equals(payload.kind())) {
            try {
                Plans.Start start = Plans.decodePayload(payload.args());
                for (Plans.Step step : start.steps()) {
                    if (KIND_SETTLE.equals(step.kind())) {
                        return true;
                    }
                }
            } catch (IllegalArgumentException e) {
                return false;
            }
        }
        return false;
    }

    // ---------------------------------------------------------------- 条件命令

    private static AiActionResultPayload scheduleCityPolicy(SimControl sim, int selfPolityId, UUID playerId,
            int actionId, List<String> args, PendingOrders.Condition condition) {
        PolicyCommand command;
        try {
            command = parsePolicyCommand(sim, selfPolityId, args);
        } catch (IllegalArgumentException e) {
            return fail(actionId, e.getMessage());
        }
        String label = "把 " + idList(command.cityIds())
                + (command.cityIds().size() > 1 ? " 这些城" : "") + " 改成" + command.policy().displayName();
        try {
            return ok(actionId, PendingOrders.schedule(sim, playerId, selfPolityId, KIND_SET_CITY_POLICY, args,
                    condition, label, true));
        } catch (IllegalArgumentException e) {
            return fail(actionId, e.getMessage());
        }
    }

    private static AiActionResultPayload scheduleOrderArmy(SimControl sim, int selfPolityId, UUID playerId,
            int actionId, List<String> args, PendingOrders.Condition condition) {
        ArmyCommand command;
        try {
            command = parseArmyCommand(sim, selfPolityId, args);
        } catch (IllegalArgumentException e) {
            return fail(actionId, e.getMessage());
        }
        String label = command.targetCityId() == 0
                ? "让军队 #" + command.armyId() + " 原地驻守"
                : "出兵打「" + sim.city(command.targetCityId()).name + "」";
        try {
            return ok(actionId, PendingOrders.schedule(sim, playerId, selfPolityId, KIND_ORDER_ARMY, args,
                    condition, label, false));
        } catch (IllegalArgumentException e) {
            return fail(actionId, e.getMessage());
        }
    }

    // ---------------------------------------------------------------- 三种动作

    private record PolicyCommand(CityPolicy policy, List<Integer> cityIds) {}

    private record ArmyCommand(int armyId, int targetCityId) {}

    /** 校验城策参数；不合规抛 {@link IllegalArgumentException}，条件命令和立即命令共用。 */
    private static PolicyCommand parsePolicyCommand(SimView sim, int selfPolityId, List<String> args) {
        if (args.isEmpty()) {
            throw new IllegalArgumentException("set_city_policy 至少要有 policy 和一座城");
        }
        CityPolicy policy = CityPolicy.fromId(args.get(0));
        if (policy == null) {
            throw new IllegalArgumentException("policy 只能是 muster / expand / defend，收到「" + args.get(0) + "」");
        }
        List<Integer> cityIds = new ArrayList<>();
        for (int i = 1; i < args.size(); i++) {
            Integer id = parseInt(args.get(i));
            if (id == null || id <= 0) {
                throw new IllegalArgumentException("城 id 不合法：" + args.get(i));
            }
            if (!cityIds.contains(id)) {
                cityIds.add(id);
            }
        }
        if (cityIds.isEmpty()) {
            throw new IllegalArgumentException("set_city_policy 没给城 id");
        }
        if (cityIds.size() > AdvisorToolArgs.MAX_CITY_IDS) {
            throw new IllegalArgumentException("一次最多改 " + AdvisorToolArgs.MAX_CITY_IDS
                    + " 座城，收到 " + cityIds.size());
        }
        // 先整批校验再动手：越权一座就整批拒，别出现「改了一半」
        for (int cityId : cityIds) {
            City city = sim.city(cityId);
            if (city == null) {
                throw new IllegalArgumentException("城 #" + cityId + " 不存在");
            }
            if (city.polityId != selfPolityId) {
                throw new IllegalArgumentException("#" + cityId + " 不是你的城");
            }
        }
        return new PolicyCommand(policy, List.copyOf(cityIds));
    }

    /** 校验调兵参数；不合规抛 {@link IllegalArgumentException}，条件命令和立即命令共用。 */
    private static ArmyCommand parseArmyCommand(SimView sim, int selfPolityId, List<String> args) {
        if (args.isEmpty()) {
            throw new IllegalArgumentException("order_army 缺少 armyId");
        }
        Integer armyId = parseInt(args.get(0));
        if (armyId == null || armyId <= 0) {
            throw new IllegalArgumentException("armyId 不合法：" + args.get(0));
        }
        int targetCityId = 0;
        if (args.size() > 1 && args.get(1) != null && !args.get(1).isBlank()) {
            Integer target = parseInt(args.get(1));
            if (target == null || target < 0) {
                throw new IllegalArgumentException("targetCityId 不合法：" + args.get(1));
            }
            targetCityId = target;
        }
        var army = sim.army(armyId);
        if (army == null) {
            throw new IllegalArgumentException("军队 #" + armyId + " 不存在");
        }
        if (army.polityId != selfPolityId) {
            throw new IllegalArgumentException("军队 #" + armyId + " 不是你的");
        }
        if (targetCityId != 0 && sim.city(targetCityId) == null) {
            throw new IllegalArgumentException("目标城 #" + targetCityId + " 不存在");
        }
        return new ArmyCommand(armyId, targetCityId);
    }

    private static AiActionResultPayload setCityPolicy(SimControl sim, int selfPolityId, int actionId,
            List<String> args) {
        PolicyCommand command;
        try {
            command = parsePolicyCommand(sim, selfPolityId, args);
        } catch (IllegalArgumentException e) {
            return fail(actionId, e.getMessage());
        }
        for (int cityId : command.cityIds()) {
            sim.setCityPolicy(cityId, command.policy());
        }
        return ok(actionId, "已把 " + command.cityIds().size() + " 座城改成" + command.policy().displayName()
                + "：" + idList(command.cityIds()));
    }

    private static AiActionResultPayload orderArmy(SimControl sim, int selfPolityId, int actionId,
            List<String> args) {
        ArmyCommand command;
        try {
            command = parseArmyCommand(sim, selfPolityId, args);
        } catch (IllegalArgumentException e) {
            return fail(actionId, e.getMessage());
        }
        sim.orderArmy(command.armyId(), command.targetCityId());
        return ok(actionId, command.targetCityId() == 0
                ? "军队 #" + command.armyId() + " 原地驻守"
                : "军队 #" + command.armyId() + " 改去城 #" + command.targetCityId());
    }

    private static AiActionResultPayload sendMail(SimControl sim, int selfPolityId, int actionId,
            List<String> args) {
        if (args.size() < 2) {
            return fail(actionId, "send_mail 缺少收信国家或信件类型");
        }
        Integer toPolityId = parseInt(args.get(0));
        if (toPolityId == null || toPolityId <= 0) {
            return fail(actionId, "toPolityId 不合法：" + args.get(0));
        }
        AdvisorMailKind kind = AdvisorMailKind.parse(args.get(1));
        if (kind == null) {
            return fail(actionId, "kind 只能是 threat / negotiate / peace / declare_war / betray，收到「"
                    + args.get(1) + "」");
        }
        String text = args.size() > 2 && args.get(2) != null ? args.get(2).trim() : "";
        boolean confirmed = args.size() > 3 && CONFIRMED.equalsIgnoreCase(args.get(3));
        if (kind.needsPlan() && !confirmed) {
            return fail(actionId, "宣战和背叛要玩家在计划卡片上确认，这里先不动");
        }
        if (toPolityId == selfPolityId) {
            return fail(actionId, "不能给自己发外交信");
        }
        if (sim.polity(toPolityId) == null) {
            return fail(actionId, "王国 #" + toPolityId + " 不存在");
        }
        SimControl.MailResult result = sim.sendMail(selfPolityId, toPolityId, mailType(kind), text);
        return new AiActionResultPayload(actionId, result.ok(), AdvisorToolArgs.shorten(result.message(),
                AiActionResultPayload.MAX_MESSAGE_CHARS));
    }

    /** 参谋里的信种 → 世界里的信种（映射写在 {@link AdvisorMailKind} 里，只有一处）。 */
    static MailType mailType(AdvisorMailKind kind) {
        return kind.mailType();
    }

    /** 把确认标记补回参数末尾（send_mail 这类按位置读 confirmed 的动作用）。 */
    private static List<String> withConfirmedMark(List<String> args) {
        List<String> out = new ArrayList<>(args);
        out.add(CONFIRMED);
        return out;
    }

    /** 摘掉参数里的确认标记（它只是执行许可，不是动作参数；没有就原样返回）。 */
    private static List<String> stripConfirmed(List<String> args) {
        if (!args.contains(CONFIRMED)) {
            return args;
        }
        List<String> out = new ArrayList<>(args);
        out.remove(CONFIRMED);
        return out;
    }

    /**
     * 回信：参数是 {@code [mailId, accept|reject|counter, counterKind?]}。
     *
     * <p>「这封信是不是寄给我的」由 {@link SimControl#respondMail} 判 —— 那里已经有
     * 「这封信不是寄给你的」的分支，服务端不信客户端说的任何身份。</p>
     */
    private static AiActionResultPayload respondMail(SimControl sim, int selfPolityId, int actionId,
            List<String> args) {
        if (args.size() < 2) {
            return fail(actionId, "respond_mail 缺信件编号或答复方式");
        }
        Long rawId = parseLong(args.get(0));
        if (rawId == null || rawId <= 0L) {
            return fail(actionId, "信件编号不合法：" + args.get(0));
        }
        String option = args.get(1) == null ? "" : args.get(1).trim().toLowerCase(Locale.ROOT);
        MailStatus decision = switch (option) {
            case "accept", "接受" -> MailStatus.ACCEPTED;
            case "reject", "拒绝" -> MailStatus.REJECTED;
            case "counter", "反提" -> MailStatus.COUNTERED;
            default -> null;
        };
        if (decision == null) {
            return fail(actionId, "答复只能是 accept / reject / counter，收到「" + args.get(1) + "」");
        }
        MailType counterType = null;
        if (decision == MailStatus.COUNTERED) {
            String raw = args.size() > 2 && args.get(2) != null ? args.get(2).trim() : "";
            AdvisorMailKind kind = AdvisorMailKind.parse(raw);
            if (kind == null) {
                return fail(actionId, "反提要说明回哪种信：threat / negotiate / peace，收到「" + raw + "」");
            }
            counterType = mailType(kind);
        }
        SimControl.MailResult result = sim.respondMail(rawId, selfPolityId, decision, counterType);
        return new AiActionResultPayload(actionId, result.ok(), AdvisorToolArgs.shorten(result.message(),
                AiActionResultPayload.MAX_MESSAGE_CHARS));
    }

    // ---------------------------------------------------------------- 小工具

    private static boolean withinRateLimit(MinecraftServer server) {
        long tick = server.getTickCount();
        if (tick != countingTick) {
            countingTick = tick;
            countThisTick = 0;
        }
        if (countThisTick >= MAX_PER_TICK) {
            return false;
        }
        countThisTick++;
        return true;
    }

    private static Long parseLong(String raw) {
        if (raw == null) {
            return null;
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException e) {
            return null;
        }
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

    private static String idList(List<Integer> ids) {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < ids.size() && i < 12; i++) {
            if (i > 0) {
                text.append(' ');
            }
            text.append('#').append(ids.get(i));
        }
        if (ids.size() > 12) {
            text.append(" 等 ").append(ids.size()).append(" 座");
        }
        return text.toString();
    }

    private static AiActionResultPayload ok(int actionId, String message) {
        return new AiActionResultPayload(actionId, true, AdvisorToolArgs.shorten(message,
                AiActionResultPayload.MAX_MESSAGE_CHARS));
    }

    private static AiActionResultPayload fail(int actionId, String message) {
        return new AiActionResultPayload(actionId, false, AdvisorToolArgs.shorten(message,
                AiActionResultPayload.MAX_MESSAGE_CHARS));
    }

    /** 只给测试用：把每 tick 计数清零。 */
    static void resetRateLimitForTesting() {
        countingTick = Long.MIN_VALUE;
        countThisTick = 0;
    }

    /** 玩家所属王国（0 = 没有）。给测试和调试读。 */
    public static int polityOf(SimControl sim, ServerPlayer player) {
        int id = sim.playerPolityId(player.getUUID().toString());
        Polity polity = id > 0 ? sim.polity(id) : null;
        return polity == null ? 0 : id;
    }
}
