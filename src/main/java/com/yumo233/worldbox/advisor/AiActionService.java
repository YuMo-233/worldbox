package com.yumo233.worldbox.advisor;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import com.yumo233.worldbox.game.GamePhase;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.game.GameState;
import com.yumo233.worldbox.game.RealmCommandAccess;
import com.yumo233.worldbox.god.SettleService;
import com.yumo233.worldbox.net.AiActionPayload;
import com.yumo233.worldbox.net.AiActionResultPayload;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sim.AttackOrderResult;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.worldbox.sim.ColonySurvey;
import com.yumo233.worldbox.sim.DevelopmentFocus;
import com.yumo233.worldbox.sim.FieldOrder;
import com.yumo233.worldbox.sim.MailStatus;
import com.yumo233.worldbox.sim.MailType;
import com.yumo233.worldbox.sim.Polity;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.sim.SimView;
import com.yumo233.worldbox.sim.internal.WarCounsel;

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
 * <p>试玩中的确认操作由服务端暂存。确认包只带一次性票号，执行参数取自暂存时的原始命令。
 * 普通沙盘及内部的计划回调继续使用已有的命令参数格式。</p>
 */
public final class AiActionService {

    public static final String KIND_SET_CITY_POLICY = "set_city_policy";
    public static final String KIND_DEVELOP_REALM = "develop_realm";
    public static final String KIND_ORDER_ARMY = "order_army";
    public static final String KIND_POLITY_ATTACK = "order_polity_attack";
    public static final String KIND_SEND_MAIL = "send_mail";
    /** 回一封信（接受 / 拒绝 / 反提）—— 只能回自己信箱里的。 */
    public static final String KIND_RESPOND_MAIL = "respond_mail";
    /** 从自己的王国派出护送移民的开拓队。 */
    public static final String KIND_SETTLE = "settle";
    public static final String QUERY_WOODLAND = "query_woodland";
    public static final String KIND_FIELD_DISPATCH = "field_dispatch";
    public static final String KIND_FIELD_RECALL = "field_recall";
    public static final String KIND_FIELD_REPORT = "field_report";
    public static final String KIND_BUILD_MINE = "build_mine";
    public static final String KIND_OPEN_FIELD = "open_field";
    public static final String QUERY_TRIAL = "query_trial";
    public static final String KIND_WAIT_HUNT = "wait_hunt";
    public static final String KIND_MANUAL_CIVIC = "manual_civic";
    public static final String KIND_FOLLOW_CIVIC = "follow_civic";
    /** 一句长线多步计划（2–4 步）。 */
    public static final String KIND_PLAN = "plan";

    /** 计划已确认的标记（宣战 / 背叛、调兵、改城策都要）。 */
    public static final String CONFIRMED = "confirmed";

    /** 同一 tick 最多处理几批动作（防刷）；超出的直接回「太频繁」让模型下一轮再来。 */
    public static final int MAX_PER_TICK = 8;

    /** 上一批处理发生在哪个 tick（同一 tick 内累加计数）。 */
    private static long countingTick = Long.MIN_VALUE;
    private static int countThisTick;

    private AiActionService() {}

    public static final String PREPARE_ORDER = "prepare_order_v1";
    public static final String CONFIRM_ORDER = "confirm_order_v1";
    public static final String CANCEL_ORDER = "cancel_order_v1";
    static final String CANCEL_SCHEDULED = "cancel_scheduled_v1";
    public static final String DIRECT_ORDER = "direct_order_v1";

    private static final int BOUND_SETTLEMENT_ARGS = 5;
    private static final int MAX_ORDER_ARGS = 66;
    private static final Map<Object, GuardScope> ORDER_SCOPES = new WeakHashMap<>();

    private record GuardScope(GameState game, SimControl sim, int round, int owner, OrderGuard guard,
            HuntProposal huntProposal) {}

    static final class HuntProposal {
        private static final long LIFETIME = TimeUnit.MINUTES.toNanos(2);

        private record Offer(String token, City city, int x, int z, long issuedAt) {}

        private Offer offer;

        void clear() {
            offer = null;
        }

        String issue(City city, long now) {
            String token = UUID.randomUUID().toString();
            offer = new Offer(token, city, city.x, city.z, now);
            return token;
        }

        boolean consume(String token, City city, long now) {
            var current = offer;
            if (current == null || !current.token().equals(token)) return false;
            clear();
            return now - current.issuedAt() < LIFETIME && current.city() == city
                    && current.x() == city.x && current.z() == city.z;
        }
    }

    /** 试玩中这些写入必须用服务端票据。 */
    public static boolean requiresTicket(String kind) {
        return switch (kind) {
            case KIND_SET_CITY_POLICY, KIND_DEVELOP_REALM, KIND_ORDER_ARMY, KIND_POLITY_ATTACK,
                    KIND_SEND_MAIL, KIND_RESPOND_MAIL, KIND_SETTLE, KIND_FIELD_DISPATCH, KIND_FIELD_RECALL,
                    KIND_PLAN, KIND_BUILD_MINE, KIND_OPEN_FIELD, PlayerGoals.ACTION -> true;
            default -> false;
        };
    }

    private static Object connectionKey(ServerPlayer player) {
        // The listener survives respawn but is unique to this connection. The fallback covers detached tests.
        return player.connection == null ? player : player.connection;
    }

    private static synchronized void invalidateGuard(ServerPlayer player) {
        ORDER_SCOPES.remove(connectionKey(player));
    }

    private static synchronized GuardScope guard(ServerPlayer player, GameState game, SimControl sim, int round, int owner) {
        Object connection = connectionKey(player);
        GuardScope current = ORDER_SCOPES.get(connection);
        if (current == null || current.game() != game || current.sim() != sim
                || current.round() != round || current.owner() != owner) {
            current = new GuardScope(game, sim, round, owner, new OrderGuard(), new HuntProposal());
            ORDER_SCOPES.put(connection, current);
        }
        return current;
    }

    /**
     * 执行一批动作。永远返回一条结果（不抛异常），由调用方发回给玩家。
     */
    public static AiActionResultPayload handle(MinecraftServer server, ServerPlayer player, AiActionPayload payload) {
        int actionId = payload.actionId();
        try {
            SimControl sim = SimHost.peek(server);
            if (sim == null) {
                invalidateGuard(player);
                return fail(actionId, "沙盘还没起来");
            }
            if (GameService.isTrial(server) && server.getPlayerList().getPlayer(player.getUUID()) != player) {
                invalidateGuard(player);
                return fail(actionId, "玩家连接已变化，请重新下令。");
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
    public static AiActionResultPayload handle(MinecraftServer server, ServerPlayer player, SimControl sim,
            AiActionPayload payload) {
        int actionId = payload.actionId();
        try {
            GameState game = GameService.state(server);
            if (game.phase() != GamePhase.RUNNING) {
                invalidateGuard(player);
                return fail(actionId, "对局不在进行中（现在是 " + game.phase() + "），臣不能动手");
            }
            boolean trial = GameService.isTrial(server);
            if (trial && !GameService.trialCommander(player)) {
                invalidateGuard(player);
                return fail(actionId, "只有本局参战者可以下令");
            }
            if (trial && !isReadOnlyRequest(payload) && !RealmCommandAccess.canIssue(player)) {
                invalidateGuard(player);
                return fail(actionId, "请在沙盘内退出旁观后再下令。");
            }
            int owner = polityOf(sim, player);
            if (owner <= 0) {
                invalidateGuard(player);
                return fail(actionId, "陛下还没有王国，臣没法替陛下下令");
            }
            int round = game.round();
            UUID playerId = player.getUUID();
            if (trial && sim.ending() != null) {
                invalidateGuard(player);
                return fail(actionId, "本局已结束，请重新下令。");
            }
            if (!trial && (isOrderEnvelope(payload.kind()) || CivicOrders.KIND.equals(payload.kind())
                    || CivicOrders.STRUCTURED_KIND.equals(payload.kind()) || TrialServices.handles(payload.kind()))) {
                return fail(actionId, "这类安排仅用于试玩对局。");
            }
            if (trial) {
                GuardScope scope = guard(player, game, sim, round, owner);
                return scope.guard().once(payload, () -> guardedAction(server, playerId, scope, payload));
            }
            if (!withinRateLimit(server)) return rateLimited(actionId);
            return execute(server, sim, playerId, owner, round, payload);
        } catch (IllegalArgumentException e) {
            return fail(actionId, e.getMessage());
        } catch (RuntimeException e) {
            return fail(actionId, "执行出错：" + e);
        }
    }

    private static AiActionResultPayload guardedAction(MinecraftServer server, UUID playerId,
            GuardScope scope, AiActionPayload request) {
        SimControl sim = scope.sim();
        int owner = scope.owner();
        int round = scope.round();
        OrderGuard guard = scope.guard();
        int id = request.actionId();
        var args = request.args();
        var kind = request.kind();
        long tick = server.getTickCount();
        try {
            if (CANCEL_ORDER.equals(kind) || CONFIRM_ORDER.equals(kind)) {
                if (args.size() != 1) return fail(id, "缺少确认单编号。");
                String token = args.getFirst();
                if (CANCEL_ORDER.equals(kind)) return guard.cancel(id, token, tick);
                if (!withinRateLimit(server)) return rateLimited(id);
                return guard.confirm(id, token, tick, order -> {
                    if (TrialServices.handles(order.kind())) {
                        return executeTrialService(server, sim, owner, round, order);
                    }
                    if (KIND_SEND_MAIL.equals(order.kind())) {
                        return sendMail(sim, owner, id, order.args(), true);
                    }
                    if (KIND_RESPOND_MAIL.equals(order.kind())) {
                        return respondMail(sim, owner, id, order.args(), true);
                    }
                    return execute(server, sim, playerId, owner, round, withServerConfirmation(order));
                });
            }
            if (!withinRateLimit(server)) return rateLimited(id);
            if (CANCEL_SCHEDULED.equals(kind)) {
                if (!args.equals(List.of(Integer.toString(round), Integer.toString(owner)))) {
                    return fail(id, "本局或王国已变化，未撤回定时命令。");
                }
                var result = PendingOrders.cancelLatest(sim, playerId, owner);
                return new AiActionResultPayload(id, result.ok(), result.message());
            }
            if (PREPARE_ORDER.equals(kind) || DIRECT_ORDER.equals(kind)) {
                if (args.size() < 3 || args.size() > MAX_ORDER_ARGS + 3
                        || !args.get(0).equals(Integer.toString(round))
                        || !args.get(1).equals(Integer.toString(owner))) {
                    return fail(id, "对局或王国已变化，请重新下令。");
                }
                var order = new AiActionPayload(id, args.get(2), args.subList(3, args.size()));
                if (PREPARE_ORDER.equals(kind)) {
                    if (!requiresTicket(order.kind())) return fail(id, "该指令无需确认单。");
                    return guard.prepare(order, tick, orderWitness(server, sim, owner, round, order));
                }
                if (requiresTicket(order.kind())) return fail(id, "请先生成确认单，再确认执行。");
                if (KIND_FOLLOW_CIVIC.equals(order.kind())) return followCivic(server, scope, order);
                if (suggestsHunt(order)) return suggestHunt(server, scope, order);
                if (!isCivic(order.kind()) && !isReadOnly(order.kind())) return fail(id, "不认识的动作。");
                return execute(server, sim, playerId, owner, round, order);
            }
            if (KIND_FOLLOW_CIVIC.equals(kind)) return fail(id, "请通过试玩军师提交这条安排。");
            if (suggestsHunt(request)) return suggestHunt(server, scope, request);
            if (requiresTicket(kind)) return fail(id, "请先生成确认单，再确认执行。");
            if (CivicOrders.KIND.equals(kind)) return fail(id, "旧版民生指令已停用，请重新下令。");
            return execute(server, sim, playerId, owner, round, request);
        } catch (IllegalArgumentException e) {
            return fail(id, e.getMessage());
        } catch (RuntimeException e) {
            return fail(id, "执行出错：" + e);
        }
    }

    private record PlanPart(String kind, List<String> args) {}

    private static BooleanSupplier orderWitness(MinecraftServer server, SimControl sim, int owner, int round,
            AiActionPayload order) {
        if (TrialServices.handles(order.kind())) {
            return TrialServices.constructionWitness(server.getLevel(SandboxDimension.KEY), sim, owner, round, order);
        }
        return orderWitness(sim, owner, round, order);
    }

    static BooleanSupplier orderWitness(SimControl sim, int owner, int round, AiActionPayload order) {
        var args = order.args();
        if (KIND_SETTLE.equals(order.kind())) return settlementWitness(sim, owner, args);
        if (KIND_SET_CITY_POLICY.equals(order.kind())) {
            return policyWitness(sim, owner, Plans.withoutConfirmation(args));
        }
        if (KIND_PLAN.equals(order.kind())) {
            Plans.Start plan = Plans.decodePayload(args);
            var seen = new HashSet<PlanPart>();
            for (var step : plan.steps()) {
                if (!seen.add(new PlanPart(step.kind(), Plans.withoutConfirmation(step.args())))) {
                    throw new IllegalArgumentException("计划中有重复的子指令，请整理后重新下令。");
                }
            }
        }
        if (!KIND_ORDER_ARMY.equals(order.kind())) return () -> true;
        if (PendingOrders.peekCondition(args) != null) args = PendingOrders.argsWithoutCondition(args);
        var directive = ArmyDirective.parse(sim, owner, ReliefWatch.verify(args, sim, owner, round));
        var army = sim.army(directive.armyId());
        int home = army.homeCityId;
        int target = army.targetCityId;
        boolean marching = army.marching;
        return () -> {
            var current = sim.army(directive.armyId());
            return current != null && current.homeCityId == home && current.targetCityId == target
                    && current.marching == marching && directive.problem(sim, owner) == null;
        };
    }

    private static BooleanSupplier policyWitness(SimControl sim, int owner, List<String> args) {
        var condition = PendingOrders.peekCondition(args);
        if (condition != null) {
            if (!condition.none()) return () -> true;
            args = PendingOrders.argsWithoutCondition(args);
        }
        if (args.size() != 2) return () -> true;

        int cityId = parsePolicyCommand(sim, owner, args).cityIds().getFirst();
        City city = sim.city(cityId);
        int x = city.x;
        int z = city.z;
        CityPolicy policy = city.policy;
        return () -> sim.city(cityId) == city && city.polityId == owner
                && city.x == x && city.z == z && city.policy == policy;
    }

    private static boolean isOrderEnvelope(String kind) {
        return PREPARE_ORDER.equals(kind) || CONFIRM_ORDER.equals(kind) || CANCEL_ORDER.equals(kind)
                || DIRECT_ORDER.equals(kind) || CANCEL_SCHEDULED.equals(kind);
    }

    private static boolean isCivic(String kind) {
        return CivicOrders.STRUCTURED_KIND.equals(kind) || ReliefOrders.KIND.equals(kind)
                || KIND_WAIT_HUNT.equals(kind) || KIND_MANUAL_CIVIC.equals(kind);
    }

    private static boolean isReadOnly(String kind) {
        return QUERY_WOODLAND.equals(kind) || KIND_FIELD_REPORT.equals(kind) || QUERY_TRIAL.equals(kind);
    }

    private static boolean isReadOnlyRequest(AiActionPayload request) {
        if (DIRECT_ORDER.equals(request.kind())) {
            return request.args().size() >= 3 && isReadOnly(request.args().get(2));
        }
        return isReadOnly(request.kind());
    }

    private static boolean suggestsHunt(AiActionPayload order) {
        var args = order.args();
        return QUERY_TRIAL.equals(order.kind()) && args.size() >= 6 && TrialServices.SUGGEST_HUNT.equals(args.get(5));
    }

    private static AiActionResultPayload suggestHunt(MinecraftServer server, GuardScope scope, AiActionPayload order) {
        scope.huntProposal().clear();
        var city = TrialServices.validate(scope.sim(), scope.owner(), scope.round(), order).city();
        var level = server.getLevel(SandboxDimension.KEY);
        var result = TrialServices.run(level, scope.sim(), scope.owner(), scope.round(), order);
        if (!result.accepted()) return trialReceipt(order.actionId(), false, result.message());
        String token = scope.huntProposal().issue(city, System.nanoTime());
        return trialReceipt(order.actionId(), true, token + "\n" + result.message());
    }

    private static AiActionResultPayload followCivic(MinecraftServer server, GuardScope scope, AiActionPayload order) {
        var city = TrialServices.validate(scope.sim(), scope.owner(), scope.round(), order).city();
        var args = order.args();
        if (!scope.huntProposal().consume(args.get(6), city, System.nanoTime())) {
            return fail(order.actionId(), "出猎提议已过期、已使用或城市已变化，请重新询问。");
        }
        if (!TrialProposal.explicitProceed(args.get(7))) {
            return fail(order.actionId(), "原话没有明确催办上一项提议，请重新说明想办的事。");
        }
        return executeTrialService(server, scope.sim(), scope.owner(), scope.round(), order);
    }

    private static AiActionPayload withServerConfirmation(AiActionPayload order) {
        if (KIND_DEVELOP_REALM.equals(order.kind())) return order;
        var args = order.args();
        if (KIND_SETTLE.equals(order.kind()) && args.size() == BOUND_SETTLEMENT_ARGS) args = args.subList(0, 3);
        var confirmed = new ArrayList<>(args);
        confirmed.add(CONFIRMED);
        return new AiActionPayload(order.actionId(), order.kind(), confirmed);
    }

    private static AiActionResultPayload execute(MinecraftServer server, SimControl sim, UUID playerId,
            int owner, int round, AiActionPayload payload) {
        String kind = payload.kind();
        if (KIND_FOLLOW_CIVIC.equals(kind) || suggestsHunt(payload)) {
            return fail(payload.actionId(), "请通过试玩军师提交这条安排。");
        }
        if (TrialServices.handles(kind)) {
            if (requiresTicket(kind)) return fail(payload.actionId(), "请先生成确认单，再确认执行。");
            return executeTrialService(server, sim, owner, round, payload);
        }
        if (isCivic(kind) || PlayerGoals.ACTION.equals(kind)) {
            var level = server.getLevel(com.yumo233.worldbox.sandbox.SandboxDimension.KEY);
            if (CivicOrders.STRUCTURED_KIND.equals(kind)) {
                var result = CivicOrders.runStructured(level, sim, owner, round, payload.args());
                return new AiActionResultPayload(payload.actionId(), result.accepted(), result.message());
            }
            String text = switch (kind) {
                case ReliefOrders.KIND -> ReliefOrders.run(level, sim, owner, round, payload.args());
                case PlayerGoals.ACTION -> PlayerGoals.run(level, sim, owner, round, payload.args());
                default -> throw new IllegalArgumentException("不认识的民生行动。");
            };
            return ok(payload.actionId(), text);
        }
        return apply(sim, owner, playerId, payload, round);
    }

    private static AiActionResultPayload executeTrialService(MinecraftServer server, SimControl sim,
            int owner, int round, AiActionPayload payload) {
        var level = server.getLevel(com.yumo233.worldbox.sandbox.SandboxDimension.KEY);
        var result = TrialServices.run(level, sim, owner, round, payload);
        return trialReceipt(payload.actionId(), result.accepted(), result.message());
    }

    static AiActionResultPayload trialReceipt(int actionId, boolean accepted, String message) {
        // The colony preview places its coordinates on the first line for the client to bind.
        int limit = AiActionResultPayload.MAX_MESSAGE_CHARS;
        String packetMessage = message.length() <= limit ? message : message.substring(0, limit - 1) + "…";
        return new AiActionResultPayload(actionId, accepted, packetMessage);
    }

    private static AiActionResultPayload rateLimited(int actionId) {
        return fail(actionId, "动作太频繁了（每 tick 最多 " + MAX_PER_TICK + " 批），下一轮再试");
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
        return apply(ctl, selfPolityId, playerId, payload, 0);
    }

    static AiActionResultPayload apply(SimControl ctl, int selfPolityId, UUID playerId,
            AiActionPayload payload, int round) {
        return apply(ctl, selfPolityId, playerId, payload, round, true);
    }

    private static AiActionResultPayload apply(SimControl ctl, int selfPolityId, UUID playerId,
            AiActionPayload payload, int round, boolean immediateReceipt) {
        SimControl sim = ctl;
        int actionId = payload.actionId();
        // 真实请求和延迟执行一律按当前玩家绑定核验，不继承 OP 权限。
        if (selfPolityId <= 0 || sim.polity(selfPolityId) == null
                || playerId != null && sim.playerPolityId(playerId.toString()) != selfPolityId) {
            return fail(actionId, "参谋只能管理你当前所属的王国。");
        }
        String kind = payload.kind() == null ? "" : payload.kind();
        List<String> args = payload.args() == null ? List.of() : payload.args();
        if (KIND_FIELD_DISPATCH.equals(kind) || KIND_FIELD_RECALL.equals(kind) || KIND_FIELD_REPORT.equals(kind)) {
            return applyField(sim, selfPolityId, actionId, kind, args);
        }
        if (QUERY_WOODLAND.equals(kind)) {
            try {
                return ok(actionId, sim.nearestWoodland(selfPolityId).encode());
            } catch (IllegalArgumentException unavailable) {
                return fail(actionId, unavailable.getMessage());
            }
        }
        if (KIND_PLAN.equals(kind)) {
            return planAction(sim, selfPolityId, playerId, actionId, args);
        }
        if (KIND_DEVELOP_REALM.equals(kind)) {
            return developRealm(sim, selfPolityId, playerId, actionId, args, round);
        }
        if (KIND_SEND_MAIL.equals(kind) || KIND_RESPOND_MAIL.equals(kind)) {
            boolean newMail = KIND_SEND_MAIL.equals(kind);
            int requiredArgs = newMail ? 4 : 5;
            if (args.size() != requiredArgs || !CONFIRMED.equals(args.getLast())) {
                return fail(actionId, "发送外交信需要先在确认卡上点头。");
            }
            List<String> mailArgs = args.subList(0, requiredArgs - 1);
            return newMail ? sendMail(sim, selfPolityId, actionId, mailArgs, false)
                    : respondMail(sim, selfPolityId, actionId, mailArgs, false);
        }
        boolean settlement = KIND_SETTLE.equals(kind);
        boolean confirmedAction = settlement || KIND_SET_CITY_POLICY.equals(kind) || KIND_ORDER_ARMY.equals(kind)
                || KIND_POLITY_ATTACK.equals(kind);
        if (confirmedAction && !args.contains(CONFIRMED)) {
            return fail(actionId, kind
                    + " 要玩家在计划卡片上确认后才执行：没有 confirmed 标记，什么都没动；"
                    + "在确认卡点「就这么干」之后系统按记下的参数执行。");
        }
        // 确认标记只是执行许可，不是动作参数：从参数里摘掉，免得条件尾巴被挤到中间解析不到。
        args = Plans.withoutConfirmation(args);
        PendingOrders.Condition condition = null;
        if (settlement || KIND_SET_CITY_POLICY.equals(kind) || KIND_ORDER_ARMY.equals(kind)) {
            try {
                condition = settlement ? PendingOrders.settlementCondition(args) : PendingOrders.peekCondition(args);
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
                return apply(sim, selfPolityId, playerId, new AiActionPayload(actionId, kind, immediate),
                        round, immediateReceipt);
            }
            if (playerId == null) {
                return fail(actionId, "带条件的命令要绑定玩家，这里没有玩家身份");
            }
            return switch (kind) {
                case KIND_SET_CITY_POLICY -> scheduleCityPolicy(sim, selfPolityId, playerId, actionId, plain,
                        condition);
                case KIND_ORDER_ARMY -> scheduleOrderArmy(sim, selfPolityId, playerId, actionId, plain, condition);
                case KIND_SETTLE -> scheduleSettlement(sim, selfPolityId, playerId, actionId, plain, condition);
                default -> fail(actionId, kind + " 不支持带条件，只能立刻执行");
            };
        }
        return switch (kind) {
            case KIND_SET_CITY_POLICY -> setCityPolicy(sim, selfPolityId, actionId, args, immediateReceipt);
            case KIND_ORDER_ARMY -> orderArmy(sim, selfPolityId, playerId, actionId, args, round);
            case KIND_POLITY_ATTACK -> orderPolityAttack(sim, selfPolityId, playerId, actionId, args);
            case KIND_SETTLE -> {
                Plans.Outcome outcome = settleAction(sim, selfPolityId, playerId, args);
                yield outcome.ok() ? ok(actionId, outcome.message()) : fail(actionId, outcome.message());
            }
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
        AiActionResultPayload result = apply(sim, order.polityId(), order.playerId(),
                new AiActionPayload(0, order.kind(), args), 0, false);
        return result.ok() ? PendingOrders.Outcome.ok(result.message()) : PendingOrders.Outcome.fail(result.message());
    }

    /** 长线计划到点的一步：照普通动作执行，结果转成 Plans.Outcome。 */
    public static Plans.Outcome executePlanStep(SimControl sim, UUID playerId, int polityId, Plans.Step step) {
        if (KIND_SETTLE.equals(step.kind())) {
            return settleAction(sim, polityId, playerId, Plans.withoutConfirmation(step.args()));
        }
        // 计划被玩家确认过，到点执行的那一步补上确认标记（Item 495）。
        List<String> args = new ArrayList<>(step.args() == null ? List.of() : step.args());
        args.add(CONFIRMED);
        AiActionResultPayload result = apply(sim, polityId, playerId,
                new AiActionPayload(0, step.kind(), args), 0, false);
        return result.ok() ? Plans.Outcome.ok(result.message()) : Plans.Outcome.fail(result.message());
    }

    private static AiActionResultPayload applyField(SimControl sim, int polityId, int actionId, String kind,
            List<String> args) {
        boolean dispatch = KIND_FIELD_DISPATCH.equals(kind);
        boolean readOnly = KIND_FIELD_REPORT.equals(kind);
        int size = dispatch ? 6 : readOnly ? 1 : 2;
        if (!readOnly && (args.isEmpty() || !CONFIRMED.equals(args.getLast()))) {
            return fail(actionId, "派遣或撤回小队前，请在确认卡上点头。");
        }
        if (args.size() != size) {
            return fail(actionId, dispatch ? "派遣需要出发城、任务、坐标和兵数。" : "请给出一个野外小队编号。");
        }
        try {
            int id = Integer.parseInt(args.getFirst());
            if (readOnly) {
                return ok(actionId, sim.fieldReport(polityId, id));
            }
            if (!dispatch) {
                return ok(actionId, sim.recallField(polityId, id).message());
            }
            FieldOrder.Mode mode;
            try {
                mode = FieldOrder.Mode.valueOf(args.get(1).toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException unknownMode) {
                return fail(actionId, "野外任务只能选择驻守、巡逻或侦察。");
            }
            int x = Integer.parseInt(args.get(2));
            int z = Integer.parseInt(args.get(3));
            int troops = Integer.parseInt(args.get(4));
            return ok(actionId, sim.dispatchField(polityId, id, mode, x, z, troops).message());
        } catch (NumberFormatException invalidNumber) {
            return fail(actionId, "城号、队号、坐标和兵数需要用整数填写。");
        } catch (IllegalArgumentException invalidOrder) {
            return fail(actionId, invalidOrder.getMessage());
        }
    }

    private record Settlement(int x, int z, String name) {}

    static BooleanSupplier settlementWitness(SimControl sim, int owner, List<String> args) {
        var condition = PendingOrders.settlementCondition(args);
        var plain = condition == null ? args : PendingOrders.argsWithoutCondition(args);
        boolean bound = plain.size() == BOUND_SETTLEMENT_ARGS;
        if (bound && condition != null) {
            throw new IllegalArgumentException("带开拓勘察预览的确认单只能立即派遣，请去掉定时条件。");
        }
        Settlement order = parseSettlement(bound ? plain.subList(0, 3) : plain);
        // Existing timed orders intentionally choose their mother city when the date arrives.
        if (condition != null && !condition.none()) return () -> true;
        var initial = settlementCandidate(sim, owner, order);
        if (initial == null) throw new IllegalArgumentException("指定坐标当前无法原址开拓，请重新勘察。");
        if (bound) {
            Integer cityId = parseInt(plain.get(3));
            City city = cityId != null && cityId > 0 ? sim.city(cityId) : null;
            if (city == null || city.polityId != owner || city.id != initial.cityId()
                    || !TrialFacts.query(null, sim, city, order.x(), order.z(), "auto").equals(plain.get(4))) {
                throw new IllegalArgumentException("开拓预览上的母城或派遣条件已变，请重新勘察。");
            }
        }
        return () -> initial.equals(settlementCandidate(sim, owner, order));
    }

    private static ColonySurvey.Candidate settlementCandidate(SimControl sim, int owner, Settlement order) {
        var survey = sim.surveyColonySite(owner, order.x(), order.z());
        if (survey.candidates().isEmpty()) return null;
        var candidate = survey.candidates().getFirst();
        return candidate.landing().x() == order.x() && candidate.landing().z() == order.z() ? candidate : null;
    }

    private static Settlement parseSettlement(List<String> args) {
        if (args.size() < 2 || args.size() > 3) {
            throw new IllegalArgumentException("建城要给 x、z 两个坐标，城名可省略");
        }
        Integer x = parseInt(args.get(0));
        Integer z = parseInt(args.get(1));
        if (x == null || z == null) {
            throw new IllegalArgumentException("建城坐标 x、z 得是整数");
        }
        return new Settlement(x, z, args.size() > 2 ? args.get(2) : "");
    }

    private static Plans.Outcome settleAction(SimControl sim, int selfPolityId, UUID playerId, List<String> args) {
        try {
            Settlement order = parseSettlement(args);
            SettleService.Outcome outcome = SettleService.settleSim(
                    sim, playerId, selfPolityId, order.x(), order.z(), order.name());
            return outcome.ok() ? Plans.Outcome.dispatched(outcome.message(), outcome.expedition())
                    : Plans.Outcome.fail(outcome.message());
        } catch (IllegalArgumentException e) {
            return Plans.Outcome.fail(e.getMessage());
        }
    }

    private static AiActionResultPayload planAction(SimControl sim, int selfPolityId, UUID playerId, int actionId,
            List<String> args) {
        if (playerId == null) {
            return fail(actionId, "长线计划要绑定玩家，这里没有玩家身份");
        }
        // 只剥掉确认时额外追加的末尾标记，保留命令参数中同名的城名。
        if (args.isEmpty() || !CONFIRMED.equals(args.getLast())) {
            return fail(actionId, "长线计划请先在计划卡片上确认。");
        }
        Plans.Start start;
        try {
            start = Plans.decodePayload(args.subList(0, args.size() - 1));
        } catch (IllegalArgumentException e) {
            return fail(actionId, e.getMessage());
        }
        Plans.Outcome outcome = Plans.start(sim, playerId, selfPolityId, start.title(), start.steps());
        return outcome.ok() ? ok(actionId, outcome.message()) : fail(actionId, outcome.message());
    }

    // ---------------------------------------------------------------- 条件命令

    private static AiActionResultPayload scheduleSettlement(SimControl sim, int selfPolityId, UUID playerId,
            int actionId, List<String> args, PendingOrders.Condition condition) {
        try {
            Settlement order = parseSettlement(args);
            String label = "尝试派开拓队前往 (" + order.x() + ", " + order.z() + ")，抵达后才建城";
            return ok(actionId, PendingOrders.schedule(sim, playerId, selfPolityId, KIND_SETTLE, args,
                    condition, label, false));
        } catch (IllegalArgumentException e) {
            return fail(actionId, e.getMessage());
        }
    }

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
        try {
            return ok(actionId, PendingOrders.schedule(sim, playerId, selfPolityId, KIND_ORDER_ARMY, args,
                    condition, null, false));
        } catch (IllegalArgumentException e) {
            return fail(actionId, e.getMessage());
        }
    }

    // ---------------------------------------------------------------- 三种动作

    private record PolicyCommand(CityPolicy policy, List<Integer> cityIds) {}

    private static AiActionResultPayload developRealm(SimControl sim, int self, UUID player, int actionId,
            List<String> args, int round) {
        if (args.size() != 4) return fail(actionId, "发展指示参数不完整。");
        Integer expectedRound = parseInt(args.get(0));
        Integer expectedOwner = parseInt(args.get(1));
        Integer cityId = parseInt(args.get(3));
        if (expectedRound == null || expectedRound != round || expectedOwner == null || expectedOwner != self
                || self <= 0 || player == null || sim.playerPolityId(player.toString()) != self || sim.polity(self) == null) {
            return fail(actionId, "王国或对局已变更，发展指示未执行。");
        }
        if (cityId == null || cityId < 0) return fail(actionId, "发展指示的城号无效。");
        DevelopmentFocus focus;
        try {
            focus = DevelopmentFocus.valueOf(args.get(2));
        } catch (IllegalArgumentException e) {
            return fail(actionId, "无法识别发展方向。");
        }
        if (cityId > 0) {
            City city = sim.city(cityId);
            if (city == null || city.polityId != self) return fail(actionId, "目标城已不属于你的王国。");
            sim.setDevelopmentFocus(city.id, focus);
            return ok(actionId, "已将「" + city.name + "」的发展方向设为" + focus.displayName() + "。" + focus.effect() + "。");
        }
        var cities = sim.cities().stream().filter(c -> c.polityId == self).toList();
        if (cities.isEmpty()) return fail(actionId, "你的王国目前没有城市。");
        for (City city : cities) sim.setDevelopmentFocus(city.id, focus);
        return ok(actionId, "已将本国 " + cities.size() + " 座城的发展方向设为" + focus.displayName()
                + "。" + focus.effect() + "。");
    }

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

    private static AiActionResultPayload setCityPolicy(SimControl sim, int selfPolityId, int actionId,
            List<String> args, boolean immediateReceipt) {
        PolicyCommand command;
        try {
            command = parsePolicyCommand(sim, selfPolityId, args);
        } catch (IllegalArgumentException e) {
            return fail(actionId, e.getMessage());
        }
        for (int cityId : command.cityIds()) {
            sim.setCityPolicy(cityId, command.policy());
        }
        if (immediateReceipt && args.size() == 2) {
            City city = sim.city(command.cityIds().getFirst());
            return ok(actionId, new PolicyReceipt(city.id, city.policy, city.troops).message());
        }
        return ok(actionId, "已把 " + command.cityIds().size() + " 座城改成" + command.policy().displayName()
                + "：" + idList(command.cityIds()));
    }

    private static AiActionResultPayload orderArmy(SimControl sim, int selfPolityId, UUID playerId, int actionId,
            List<String> args, int round) {
        try {
            ArmyDirective command = ArmyDirective.parse(sim, selfPolityId, ReliefWatch.verify(args, sim, selfPolityId, round));
            PendingOrders.Outcome result = command.execute(sim, selfPolityId, playerId);
            return result.ok() ? ok(actionId, result.message()) : fail(actionId, result.message());
        } catch (IllegalArgumentException e) {
            return fail(actionId, e.getMessage());
        }
    }

    private static AiActionResultPayload orderPolityAttack(SimControl sim, int selfPolityId, UUID playerId,
            int actionId, List<String> args) {
        if (playerId == null || selfPolityId <= 0 || sim.playerPolityId(playerId.toString()) != selfPolityId
                || sim.polity(selfPolityId) == null) {
            return fail(actionId, "请先入局选定自己的王国，再下进攻军令。");
        }
        if (args.size() != 2) {
            return fail(actionId, "进攻要给目标王国和目标城编号。城编号填 0 可自动择城。");
        }
        Integer targetPolityId = parseInt(args.get(0));
        Integer targetCityId = parseInt(args.get(1));
        if (targetPolityId == null || targetPolityId <= 0 || targetCityId == null || targetCityId < 0) {
            return fail(actionId, "目标王国编号须为正整数。目标城可填有效编号或 0。");
        }
        AttackOrderResult result = sim.orderPolityAttack(selfPolityId, targetPolityId, targetCityId);
        if (!result.success()) {
            return fail(actionId, "进攻军令未能执行：" + result.reason());
        }
        if (result.queued()) {
            String preparation = result.declaredWar() ? "已宣战，正在备战。" : "军令已排进备战日程。";
            return ok(actionId, preparation + "第 " + result.warStartDay() + " 天开战，当前拟攻打「"
                    + result.targetCityName() + "」。届时再核对目标和兵力，符合条件才出兵。");
        }
        return ok(actionId, "「" + result.sourceCityName() + "」已派军队 #" + result.armyId() + "，共 "
                + result.strength() + " 兵进攻「" + result.targetCityName() + "」，路程 " + result.distance() + " 格。");
    }

    private static AiActionResultPayload sendMail(SimControl sim, int selfPolityId, int actionId,
            List<String> args, boolean approvedOrder) {
        if (args.size() != 3) {
            return fail(actionId, "send_mail 缺少收信国家或信件类型");
        }
        Integer toPolityId = parseInt(args.get(0));
        if (toPolityId == null || toPolityId <= 0) {
            return fail(actionId, "toPolityId 不合法：" + args.get(0));
        }
        AdvisorMailKind kind = AdvisorMailKind.parse(args.get(1));
        if (kind == null) {
            return fail(actionId, "kind 只能是 威胁、结盟、要求称臣、求和、宣战或背叛，收到「"
                    + args.get(1) + "」");
        }
        String text = args.size() > 2 && args.get(2) != null ? args.get(2).trim() : "";
        if (toPolityId == selfPolityId) {
            return fail(actionId, "不能给自己发外交信");
        }
        if (sim.polity(toPolityId) == null) {
            return fail(actionId, "王国 #" + toPolityId + " 不存在");
        }
        MailType type = mailType(kind);
        SimControl.MailResult result = approvedOrder && WarCounsel.isHostileOrder(type)
                ? WarCounsel.executeApprovedOrder(sim, selfPolityId, toPolityId, type)
                : sim.sendMail(selfPolityId, toPolityId, type, text);
        return new AiActionResultPayload(actionId, result.ok(), AdvisorToolArgs.shorten(result.message(),
                AiActionResultPayload.MAX_MESSAGE_CHARS));
    }

    /** 参谋里的信种 → 世界里的信种（映射写在 {@link AdvisorMailKind} 里，只有一处）。 */
    static MailType mailType(AdvisorMailKind kind) {
        return kind.mailType();
    }

    /**
     * 回信：参数是 {@code [mailId, accept|reject|counter, counterKind, text]}。
     *
     * <p>「这封信是不是寄给我的」由 {@link SimControl#respondMail} 判 —— 那里已经有
     * 「这封信不是寄给你的」的分支，服务端不信客户端说的任何身份。</p>
     */
    private static AiActionResultPayload respondMail(SimControl sim, int selfPolityId, int actionId,
            List<String> args, boolean approvedOrder) {
        if (args.size() != 4) {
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
        SimControl.MailResult result = approvedOrder && WarCounsel.isHostileOrder(counterType)
                ? WarCounsel.executeApprovedCounter(sim, rawId, selfPolityId, counterType, args.get(3))
                : sim.respondMail(rawId, selfPolityId, decision, counterType, args.get(3));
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
