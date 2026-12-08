package com.yumo233.worldbox.advisor;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import com.yumo233.worldbox.game.GamePhase;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.net.AiActionPayload;
import com.yumo233.worldbox.net.AiActionResultPayload;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.worldbox.sim.DiplomacyOffice;
import com.yumo233.worldbox.sim.MailStatus;
import com.yumo233.worldbox.sim.MailType;
import com.yumo233.worldbox.sim.Polity;
import com.yumo233.worldbox.sim.SandboxSim;
import com.yumo233.worldbox.sim.SimHost;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * AI 参谋的动作执行口（服务端，工单 §4）。
 *
 * <p>客户端只负责把模型的话翻成 {@link AiActionPayload}；<b>这里是唯一能改世界的地方</b>，
 * 权限判定跟玩家指令一模一样：对局得在跑、发送者 UUID 得绑着一个王国、只能动自己的城和军队。
 * 越权整批拒绝，不部分执行 —— 模型拿到一句明确回话才知道该怎么改口。</p>
 *
 * <p>全部走 {@link SandboxSim} 已有的方法，没有新增后门：改城策走
 * {@link SandboxSim#setCityPolicy(int, CityPolicy)}、调兵走
 * {@link SandboxSim#orderArmy(int, int)}、发信走 {@link DiplomacyOffice#send}。</p>
 *
 * <p><b>宣战 / 背叛</b>：即使客户端发过来也不执行，除非参数里带 {@value #CONFIRMED} 标记 ——
 * 那个标记只有计划卡片点了「就这么干」之后才由客户端补上。所以「确认前不生效」是服务端保证的，
 * 不是靠界面自觉。</p>
 */
public final class AiActionService {

    public static final String KIND_SET_CITY_POLICY = "set_city_policy";
    public static final String KIND_ORDER_ARMY = "order_army";
    public static final String KIND_SEND_MAIL = "send_mail";
    /** 回一封信（接受 / 拒绝 / 反提）—— 只能回自己信箱里的。 */
    public static final String KIND_RESPOND_MAIL = "respond_mail";

    /** 计划已确认的标记（只有宣战 / 背叛需要）。 */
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
            SandboxSim sim = SimHost.peek(server);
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
    public static AiActionResultPayload handle(MinecraftServer server, ServerPlayer player, SandboxSim sim,
            AiActionPayload payload) {
        int actionId = payload.actionId();
        try {
            if (GameService.state(server).phase() != GamePhase.RUNNING) {
                return fail(actionId, "对局不在进行中（现在是 "
                        + GameService.state(server).phase() + "），参谋不能动手");
            }
            int polityId = sim.playerPolityId(player.getUUID().toString());
            if (polityId <= 0 || sim.polity(polityId) == null) {
                return fail(actionId, "你还没有王国，参谋没法替你下令");
            }
            if (!withinRateLimit(server)) {
                return fail(actionId, "动作太频繁了（每 tick 最多 " + MAX_PER_TICK + " 批），下一轮再试");
            }
            return apply(sim, polityId, payload);
        } catch (IllegalArgumentException e) {
            return fail(actionId, e.getMessage());
        } catch (RuntimeException e) {
            return fail(actionId, "执行出错：" + e);
        }
    }

    /**
     * 已经确认「沙盘在、对局在跑、这个人有自己的王国」之后，真正按 kind 分发。
     *
     * <p>单独拆出来是给 GameTest 用的：那边拿一个本地 {@code SandboxSim} 直接测越权 / 城策 / 宣战确认，
     * 不用为了测三行校验去起一台完整服务器。</p>
     */
    public static AiActionResultPayload apply(SandboxSim sim, int selfPolityId, AiActionPayload payload) {
        int actionId = payload.actionId();
        return switch (payload.kind() == null ? "" : payload.kind()) {
            case KIND_SET_CITY_POLICY -> setCityPolicy(sim, selfPolityId, actionId, payload.args());
            case KIND_ORDER_ARMY -> orderArmy(sim, selfPolityId, actionId, payload.args());
            case KIND_SEND_MAIL -> sendMail(sim, selfPolityId, actionId, payload.args());
            case KIND_RESPOND_MAIL -> respondMail(sim, selfPolityId, actionId, payload.args());
            default -> fail(actionId, "不认识的动作：" + payload.kind());
        };
    }

    // ---------------------------------------------------------------- 三种动作

    private static AiActionResultPayload setCityPolicy(SandboxSim sim, int selfPolityId, int actionId,
            List<String> args) {
        if (args.isEmpty()) {
            return fail(actionId, "set_city_policy 至少要有 policy 和一座城");
        }
        CityPolicy policy = CityPolicy.fromId(args.get(0));
        if (policy == null) {
            return fail(actionId, "policy 只能是 muster / expand / defend，收到「" + args.get(0) + "」");
        }
        List<Integer> cityIds = new ArrayList<>();
        for (int i = 1; i < args.size(); i++) {
            Integer id = parseInt(args.get(i));
            if (id == null || id <= 0) {
                return fail(actionId, "城 id 不合法：" + args.get(i));
            }
            if (!cityIds.contains(id)) {
                cityIds.add(id);
            }
        }
        if (cityIds.isEmpty()) {
            return fail(actionId, "set_city_policy 没给城 id");
        }
        if (cityIds.size() > AdvisorToolArgs.MAX_CITY_IDS) {
            return fail(actionId, "一次最多改 " + AdvisorToolArgs.MAX_CITY_IDS + " 座城，收到 " + cityIds.size());
        }
        // 先整批校验再动手：越权一座就整批拒，别出现「改了一半」
        for (int cityId : cityIds) {
            City city = sim.city(cityId);
            if (city == null) {
                return fail(actionId, "城 #" + cityId + " 不存在");
            }
            if (city.polityId != selfPolityId) {
                return fail(actionId, "#" + cityId + " 不是你的城");
            }
        }
        for (int cityId : cityIds) {
            sim.setCityPolicy(cityId, policy);
        }
        return ok(actionId, "已把 " + cityIds.size() + " 座城改成" + policy.displayName()
                + "：" + idList(cityIds));
    }

    private static AiActionResultPayload orderArmy(SandboxSim sim, int selfPolityId, int actionId,
            List<String> args) {
        if (args.isEmpty()) {
            return fail(actionId, "order_army 缺少 armyId");
        }
        Integer armyId = parseInt(args.get(0));
        if (armyId == null || armyId <= 0) {
            return fail(actionId, "armyId 不合法：" + args.get(0));
        }
        int targetCityId = 0;
        if (args.size() > 1 && args.get(1) != null && !args.get(1).isBlank()) {
            Integer target = parseInt(args.get(1));
            if (target == null || target < 0) {
                return fail(actionId, "targetCityId 不合法：" + args.get(1));
            }
            targetCityId = target;
        }
        var army = sim.army(armyId);
        if (army == null) {
            return fail(actionId, "军队 #" + armyId + " 不存在");
        }
        if (army.polityId != selfPolityId) {
            return fail(actionId, "军队 #" + armyId + " 不是你的");
        }
        if (targetCityId != 0 && sim.city(targetCityId) == null) {
            return fail(actionId, "目标城 #" + targetCityId + " 不存在");
        }
        sim.orderArmy(armyId, targetCityId);
        return ok(actionId, targetCityId == 0
                ? "军队 #" + armyId + " 原地驻守"
                : "军队 #" + armyId + " 改去城 #" + targetCityId);
    }

    private static AiActionResultPayload sendMail(SandboxSim sim, int selfPolityId, int actionId,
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
        DiplomacyOffice.Result result = sim.diplomacy().send(sim, selfPolityId, toPolityId, mailType(kind), text);
        return new AiActionResultPayload(actionId, result.ok(), AdvisorToolArgs.shorten(result.message(),
                AiActionResultPayload.MAX_MESSAGE_CHARS));
    }

    /** 参谋里的信种 → 世界里的信种（映射写在 {@link AdvisorMailKind} 里，只有一处）。 */
    static MailType mailType(AdvisorMailKind kind) {
        return kind.mailType();
    }

    /**
     * 回信：参数是 {@code [mailId, accept|reject|counter, counterKind?]}。
     *
     * <p>「这封信是不是寄给我的」由 {@link DiplomacyOffice#respond} 判 —— 那里已经有
     * 「这封信不是寄给你的」的分支，服务端不信客户端说的任何身份。</p>
     */
    private static AiActionResultPayload respondMail(SandboxSim sim, int selfPolityId, int actionId,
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
        DiplomacyOffice.Result result = sim.diplomacy().respond(sim, rawId, selfPolityId, decision, counterType);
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
    public static int polityOf(SandboxSim sim, ServerPlayer player) {
        int id = sim.playerPolityId(player.getUUID().toString());
        Polity polity = id > 0 ? sim.polity(id) : null;
        return polity == null ? 0 : id;
    }
}
