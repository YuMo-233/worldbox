package com.yumo233.worldbox.advisor;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

import org.slf4j.Logger;

import com.mojang.logging.LogUtils;
import com.yumo233.worldbox.client.ui.DiplomacyClientState;
import com.yumo233.worldbox.client.ui.DiplomacyText;
import com.yumo233.worldbox.client.ui.SimClientState;
import com.yumo233.worldbox.net.AiActionPayload;
import com.yumo233.worldbox.net.AiActionResultInbox;
import com.yumo233.worldbox.net.AiActionResultPayload;
import com.yumo233.worldbox.net.DiplomacyViewPayload;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.net.SimSnapshot.ArmyInfo;
import com.yumo233.worldbox.net.SimSnapshot.CityInfo;
import com.yumo233.worldbox.net.SimSnapshot.EventInfo;
import com.yumo233.worldbox.net.SimSnapshot.PolityInfo;
import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.worldbox.sim.MailType;
import com.yumo233.yumoai.ChatTurn;
import com.yumo233.yumoai.ContextSource;
import com.yumo233.yumoai.YumoAi;
import com.yumo233.yumoai.api.ApiToolObserver;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * 客户端这头的「AI 参谋接线」（工单 §2 / §3 / §5）。
 *
 * <p>四件事，全在这一个类里：</p>
 * <ol>
 *   <li><b>上下文</b>：给 yumoai 注册 {@link ContextSource}，每轮说话前现拼一份自己的局势；</li>
 *   <li><b>工具</b>：手上有世界快照就注册八个工具，快照没了立刻注销（判据与注册循环见
 *       {@link AdvisorToolSync}）—— 沙盘也算有快照，所以沙盘里也能查、也能出计划卡；
 *       真落动作的三个写类工具由服务端 {@code AiActionService} 的 phase 校验挡（沙盘不是对局）；</li>
 *   <li><b>动作</b>：工具在 yumoai 的工作线程上跑，这里把请求排进队列，客户端 tick 再发包
 *       （别在网络线程之外直接碰连接），然后等工作线程等回执；</li>
 *   <li><b>计划确认</b>：宣战 / 背叛不直接发，先记成待确认动作，让模型走 {@code submit_plan} 弹卡片；
 *       玩家点「就这么干」后按记下的参数原样发出（见 {@link PlanConfirm}）。没记下动作时让参谋
 *       带着确认额度重走一遍工具；参谋正忙就明说「这次什么都没执行」，不许假装已经生效。</li>
 * </ol>
 *
 * <p>为什么不在确认回调里解析计划文本：{@code ApiPlan} 只有 summary / steps / risk 三个自由文本字段，
 * 解析中文步骤等于猜。改成「工具先记住要干什么，确认后原样执行」—— 简单、确定，
 * 代价是一次对话只能挂一个待确认动作（同时宣战两国得分两次问）。</p>
 */
public final class AdvisorClient {

    private static final Logger LOGGER = LogUtils.getLogger();

    /** 动作等回执最多等多久（模型那边的工具超时是 15 秒，这里留足余量）。 */
    public static final int ACTION_TIMEOUT_MILLIS = 4000;

    /** {@code query_world} 的详细摘要最多多少字（普通工具回执是 200，这个是例外，见报告）。 */
    public static final int MAX_DETAIL_CHARS = 600;

    /** 详细摘要里最多列几条事件。 */
    public static final int MAX_DETAIL_EVENTS = 20;

    private static final AtomicInteger NEXT_ACTION_ID = new AtomicInteger(1);

    /** 已经发出、还在等回执的动作。 */
    private static final Map<Integer, CompletableFuture<AiActionResultPayload>> WAITING = new ConcurrentHashMap<>();
    /** 确认后补发的动作（没人等回执），actionId → 给人看的名字，回执到了弹一句系统消息。 */
    private static final Map<Integer, String> DETACHED = new ConcurrentHashMap<>();
    /** 待发包，客户端 tick 统一发。 */
    private static final Queue<AiActionPayload> OUTBOUND = new ConcurrentLinkedQueue<>();
    /** 等玩家确认的大动作（同一时间只有一个）。 */

    /** 新信主动汇报：只在信箱待答复数变多时报一句，还有冷却。 */
    private static final MailWatch MAIL_WATCH = new MailWatch();

    /** 主动汇报那句话的外壳语言键（参数是 {@link MailDigest#headline} 给的一句）。 */
    private static final String KEY_REPORT = "worldbox.diplomacy.report";

    private static volatile int selfPolityId;

    /** 工具挂没挂、什么时候挂：判据和注册循环都在这个纯类里（单测能直接驱动）。 */
    private static final AdvisorToolSync TOOLS = new AdvisorToolSync();

    /** 参谋局势来源的注册 id。 */
    public static final String ADVISOR_SOURCE_ID = "worldbox.advisor";

    /**
     * 参谋的局势上下文来源。
     *
     * <p>id 跟 {@code worldbox.world} 并列：两个来源各管一摊，谁也不拼对方的活——
     * 这里只有「局势」（天数速度、各国、我的城/军队、最近事件、参谋信箱），
     * 光标坐标 / 视角 / 取景在 {@code client/chat/WorldInfoSource}。两段文本由 yumoai
     * 按注册顺序用空行拼进系统提示词，不会出现「同一段拼两遍」。</p>
     */
    private static final ContextSource ADVISOR_CONTEXT = new ContextSource() {
        @Override
        public String id() {
            return ADVISOR_SOURCE_ID;
        }

        @Override
        public String textFor(ChatTurn turn) {
            return contextText();
        }
    };

    private AdvisorClient() {}

    /** 客户端初始化时调一次：注册上下文、计划回调、工具观察者（工具本身进对局才注册）。 */
    public static void install() {
        // Item 191：上下文改走 ContextSource（1.1.9 起旧的「上下文提供者」接口已废弃）。
        // 这里只管「局势」（天数速度、各国、我的城/军队、最近事件、参谋信箱）；
        // 光标坐标、视角这些「看世界」的读数归 client/chat/WorldInfoSource，别在这儿再拼一遍。
        YumoAi.registerContextSource(ADVISOR_CONTEXT);
        // submit_plan 只有在 planListener 非空时才进模型工具表；卡片 UI 由 yumoai 自己弹
        YumoAi.setPlanListener(plan -> LOGGER.info("[worldbox] 参谋交了一份计划：{}", plan.summary));
        YumoAi.setPlanConfirmHandler(AdvisorClient::onPlanConfirmed);
        YumoAi.setToolObserver(new ApiToolObserver() {
            @Override
            public void onToolStart(String name, String label) {
                LOGGER.info("[worldbox] 参谋调用工具 {}（{}）", name, label);
            }

            @Override
            public void onToolResult(String name, boolean ok, String brief) {
                LOGGER.info("[worldbox] 工具 {} 结束：{}（{}）", name, ok ? "成功" : "失败", brief);
            }
        });
        LOGGER.info("[worldbox] 参谋已接上电（进对局后注册工具）");
    }

    // ---------------------------------------------------------------- 每 tick

    /** 客户端 tick：进/出对局时换工具表、发排队动作、收服务端回执。 */
    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        SimSnapshot snapshot = SimClientState.snapshot();
        selfPolityId = resolveSelfPolity(snapshot);
        // 判据只有「手上有没有快照」：沙盘（phase=IDLE）也有快照，所以沙盘里照样能查、能出计划卡。
        // 真落外交 / 军事动作由服务端 AiActionService 的 phase 校验挡（沙盘不是对局）。
        switch (TOOLS.sync(AdvisorToolSync.shouldMount(snapshot),
                () -> AdvisorTools.all(new SnapshotBackend()), AdvisorToolSync.yumoAiSink())) {
            case MOUNTED -> LOGGER.info("[worldbox] 参谋工具已注册（9 个）");
            case UNMOUNTED -> {
                PlanConfirm.stash(null);
                PlanConfirm.clearCredit();
                MAIL_WATCH.reset();
                LOGGER.info("[worldbox] 参谋工具已注销");
            }
            case NONE -> { }
        }
        // 信箱是另一条下行通道：这里也收一份，面板没开时参谋照样读得到、也照样能主动汇报。
        DiplomacyClientState.frame();
        flushOutbound();
        drainResults();
        reportNewMail();
    }

    /** 有新信就主动说一句（每封只报一次 + 冷却，见 {@link MailWatch}）。 */
    private static void reportNewMail() {
        Minecraft minecraft = Minecraft.getInstance();
        long tick = minecraft.level == null ? 0L : minecraft.level.getGameTime();
        String headline = MAIL_WATCH.onView(DiplomacyClientState.snapshot(), tick, DiplomacyText.labeler());
        if (headline != null) {
            showMessage(Component.translatable(KEY_REPORT, headline).getString());
            LOGGER.info("[worldbox] 参谋主动汇报新信：{}", headline);
        }
    }

    private static void flushOutbound() {
        AiActionPayload payload;
        while ((payload = OUTBOUND.poll()) != null) {
            PacketDistributor.sendToServer(payload);
        }
    }

    private static void drainResults() {
        AiActionResultPayload result;
        while ((result = AiActionResultInbox.poll()) != null) {
            CompletableFuture<AiActionResultPayload> future = WAITING.remove(result.actionId());
            if (future != null) {
                future.complete(result);
                continue;
            }
            String label = DETACHED.remove(result.actionId());
            if (label != null) {
                showMessage(label + "：" + result.message());
                LOGGER.info("[worldbox] 确认后补发的「{}」回执：{} {}", label,
                        result.ok() ? "成功" : "失败", result.message());
            } else {
                LOGGER.warn("[worldbox] 收到一条对不上号的动作回执 #{}：{}", result.actionId(), result.message());
            }
        }
    }

    // ---------------------------------------------------------------- 上下文

    /**
     * 每轮对话的参谋世界读数（yumoai 在模型请求前调）。
     *
     * <p>Item 191：这段文本由 id 为 {@code worldbox.advisor} 的 {@link ContextSource} 送进系统提示词，
     * 与 worldbox 的「沙盘世界信息」一节并列；照片/取景坐标不在这里面，两边不重复拼。</p>
     */
    public static String contextText() {
        SimSnapshot snapshot = SimClientState.snapshot();
        String world = AdvisorContext.build(snapshot, selfPolityId, AdvisorClient::eventText);
        // 信箱只放「没答复的 + 近 3 天新到的」简报（见 MailDigest），全文留给 read_mail 工具
        String mail = MailDigest.digest(DiplomacyClientState.snapshot(), DiplomacyText.labeler());
        return mail.isEmpty() ? world : world + "\n" + mail;
    }

    /** 当前玩家自己的政体 id；不在对局 / 还没定政体时是 0。 */
    public static int selfPolityId() {
        return selfPolityId;
    }

    /**
     * 一句话下令（{@code order} 包的编排层）用的后端：跟参谋工具同一个 {@code SnapshotBackend}，
     * 走同一条「客户端发包 → 服务端 {@code AiActionService} → 回执」通道，不另开一条。
     */
    public static AdvisorTools.Backend orderBackend() {
        return new SnapshotBackend();
    }

    /** 事件文案：走语言文件，跟左侧日志面板同一套模板。 */
    private static String eventText(EventInfo event) {
        try {
            return Component.translatable(event.messageKey(),
                    com.yumo233.worldbox.net.EventText.params(event.params())).getString();
        } catch (RuntimeException e) {
            return event.messageKey();
        }
    }

    /** 自己是谁：快照里 playerUuid 对得上自己 UUID 的那个王国。 */
    static int resolveSelfPolity(SimSnapshot snapshot) {
        if (snapshot == null) {
            return 0;
        }
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null) {
            return 0;
        }
        UUID me = player.getUUID();
        for (PolityInfo polity : snapshot.polities()) {
            if (polity.playerUuid().equals(me.toString())) {
                return polity.id();
            }
        }
        return 0;
    }

    // ---------------------------------------------------------------- 计划确认

    /**
     * 玩家在计划卡片上点了「就这么干」（yumoai 在客户端线程回调）。三条路见 {@link PlanConfirm}：
     * 有暂存的动作 → 原样发出去（带 confirmed）；没有 → 让参谋带着确认额度重走一遍工具；
     * 参谋正忙 → 什么都不做，并且明说这次没执行。
     */
    static void onPlanConfirmed(com.yumo233.yumoai.api.ApiPlan plan) {
        PlanConfirm.Stashed stashed = PlanConfirm.takeStash();
        PlanConfirm.Outcome outcome = PlanConfirm.decide(stashed, plan, YumoAi.isBusy());
        switch (outcome.step()) {
            case EXECUTE -> {
                PlanConfirm.Stashed action = outcome.action();
                switch (action) {
                    case PlanConfirm.SendMail send -> submit(AiActionService.KIND_SEND_MAIL,
                            List.of(Integer.toString(send.toPolityId()), send.kind().kind(), send.text(),
                                    AiActionService.CONFIRMED), outcome.label());
                    case PlanConfirm.ReplyMail reply -> submit(AiActionService.KIND_RESPOND_MAIL,
                            replyArgs(reply), outcome.label());
                    case PlanConfirm.SetCityPolicy policy -> submit(AiActionService.KIND_SET_CITY_POLICY,
                            confirmedArgs(policyArgs(policy)), outcome.label());
                    case PlanConfirm.OrderArmy army -> submit(AiActionService.KIND_ORDER_ARMY,
                            confirmedArgs(armyArgs(army)), outcome.label());
                    case PlanConfirm.Orders orders -> {
                        for (PlanConfirm.Orders.Spec spec : orders.orders()) {
                            submit(spec.kind(), confirmedArgs(spec.args()), orders.label());
                        }
                    }
                }
                LOGGER.info("[worldbox] 计划已确认，按暂存的参数发出：{}", outcome.label());
            }
            case ASK_MODEL -> {
                PlanConfirm.grantCredit(System.currentTimeMillis());
                showMessage(outcome.label());
                LOGGER.info("[worldbox] 计划已确认，但没有暂存的动作，让参谋带 confirmed 重走一遍：{}",
                        plan == null ? "" : plan.summary);
                YumoAi.chat(outcome.prompt(), null);
            }
            case NOTHING -> {
                showMessage(outcome.label());
                LOGGER.info("[worldbox] 计划已确认，但没有可执行的动作：{}", outcome.label());
            }
        }
    }

    /** 确认后的答复动作参数：{@code [信件编号, accept|reject|counter, 反提要回哪种信]}。 */
    private static List<String> replyArgs(PlanConfirm.ReplyMail reply) {
        return List.of(
                Long.toString(reply.mailId()),
                reply.option(),
                reply.counterKind() == null ? "" : reply.counterKind().kind());
    }

    /** 改城策的重放参数：{@code [城策, 城1, 城2..., 条件?]}，条件尾巴在最后。 */
    private static List<String> policyArgs(PlanConfirm.SetCityPolicy stash) {
        List<String> args = new ArrayList<>(stash.cityIds().size() + 2);
        args.add(stash.policy().id());
        for (Integer id : stash.cityIds()) {
            args.add(Integer.toString(id));
        }
        String condition = PendingOrders.encodeCondition(stash.whenDay(), stash.whenTroops());
        if (!condition.isEmpty()) {
            args.add(condition);
        }
        return args;
    }

    /** 调兵的重放参数：{@code [军队 id, 目标城 id, 条件?]}，条件尾巴在最后。 */
    private static List<String> armyArgs(PlanConfirm.OrderArmy stash) {
        List<String> args = new ArrayList<>(3);
        args.add(Integer.toString(stash.armyId()));
        args.add(Integer.toString(Math.max(0, stash.targetCityId())));
        String condition = PendingOrders.encodeCondition(stash.whenDay(), stash.whenTroops());
        if (!condition.isEmpty()) {
            args.add(condition);
        }
        return args;
    }

    /** 确认后的动作参数：原样参数末尾补 {@code confirmed}（在条件尾巴之后，服务端才能照常解析条件）。 */
    private static List<String> confirmedArgs(List<String> args) {
        List<String> out = new ArrayList<>(args);
        out.add(AiActionService.CONFIRMED);
        return out;
    }


    // ---------------------------------------------------------------- 工具后端

    /** 工具的客户端实现：读本地快照 / 把动作排进队列等回执。 */
    static final class SnapshotBackend implements AdvisorTools.Backend {

        @Override
        public String worldSummary() {
            SimSnapshot snapshot = SimClientState.snapshot();
            if (snapshot == null) {
                return AdvisorContext.NOT_IN_GAME;
            }
            if (selfPolityId <= 0) {
                // 还没建国：不能回「不在对局中」（人明明在世界里），也不该编家底。
                // 给一句人话顺带指个路，看全局用 query_world(scope=world)。
                return AdvisorContext.noPolitySummary(snapshot);
            }
            return AdvisorToolArgs.shorten(detailText(snapshot, selfPolityId), MAX_DETAIL_CHARS);
        }

        @Override
        public String worldOverview() {
            SimSnapshot snapshot = SimClientState.snapshot();
            if (snapshot == null) {
                return AdvisorContext.NOT_IN_GAME;
            }
            // 截断在工具层做（世界总览用宽上限），这里给全文；
            // 没有自己的王国时 AdvisorContext 会出「世界共 N 座城」那一版（Item 190）。
            return AdvisorContext.worldOverview(snapshot, selfPolityId);
        }

        @Override
        public String politySummary(int polityId) {
            SimSnapshot snapshot = SimClientState.snapshot();
            if (snapshot == null) {
                return AdvisorContext.NOT_IN_GAME;
            }
            return AdvisorTools.shorten(polityText(snapshot, selfPolityId, polityId));
        }

        @Override
        public AdvisorTools.Result setCityPolicy(List<Integer> cityIds, CityPolicy policy, int whenDay,
                int whenTroops, boolean confirmed) {
            List<String> args = new ArrayList<>(cityIds.size() + 2);
            args.add(policy.id());
            for (Integer id : cityIds) {
                args.add(Integer.toString(id));
            }
            String condition = PendingOrders.encodeCondition(whenDay, whenTroops);
            if (!condition.isEmpty()) {
                args.add(condition);
            }
            return confirmedAction(AiActionService.KIND_SET_CITY_POLICY, args, confirmed,
                    new PlanConfirm.SetCityPolicy(cityIds, policy, whenDay, whenTroops));
        }

        @Override
        public AdvisorTools.Result orderArmy(int armyId, int targetCityId, int whenDay, int whenTroops,
                boolean confirmed) {
            List<String> args = new ArrayList<>(3);
            args.add(Integer.toString(armyId));
            args.add(Integer.toString(Math.max(0, targetCityId)));
            String condition = PendingOrders.encodeCondition(whenDay, whenTroops);
            if (!condition.isEmpty()) {
                args.add(condition);
            }
            return confirmedAction(AiActionService.KIND_ORDER_ARMY, args, confirmed,
                    new PlanConfirm.OrderArmy(armyId, targetCityId, whenDay, whenTroops));
        }

        /**
         * 调兵 / 改城策的确认闸门（Item 495）：和宣战 / 背叛同一套 ——
         * 玩家刚确认过、这一轮照计划执行才带 confirmed 发；否则只记预览、不动世界，让模型交计划。
         */
        private AdvisorTools.Result confirmedAction(String kind, List<String> args, boolean confirmed,
                PlanConfirm.Stashed stashed) {
            if (confirmed && PlanConfirm.consumeCredit(System.currentTimeMillis())) {
                PlanConfirm.stash(null);
                return send(kind, confirmedArgs(args));
            }
            PlanConfirm.stash(stashed);
            String recorded = "「" + stashed.label() + "」";
            if (confirmed) {
                return AdvisorTools.Result.ok("没核对到玩家刚才的确认记录（可能已经过期，或者已经用掉一次），这条没动。"
                        + "已经重新记下 " + recorded + "，等玩家在计划卡上再点一次「就这么干」。");
            }
            return AdvisorTools.Result.ok("这是要玩家点头的大动作：已经记住 " + recorded
                    + "。现在用 submit_plan 交一份计划（summary 一句话说清要干什么，steps 写 3 到 6 条），"
                    + "玩家点确认后才会真的执行；在确认之前别说已经动了。");
        }

        @Override
        public AdvisorTools.Result sendMail(int toPolityId, AdvisorMailKind kind, String text, boolean confirmed) {
            if (!kind.needsPlan()) {
                return send(AiActionService.KIND_SEND_MAIL,
                        List.of(Integer.toString(toPolityId), kind.kind(), text));
            }
            // 玩家刚确认过、这一轮就是照计划执行：额度一次性，用完就没了
            if (confirmed && PlanConfirm.consumeCredit(System.currentTimeMillis())) {
                PlanConfirm.stash(null);
                return send(AiActionService.KIND_SEND_MAIL,
                        List.of(Integer.toString(toPolityId), kind.kind(), text, AiActionService.CONFIRMED));
            }
            PlanConfirm.stash(new PlanConfirm.SendMail(toPolityId, kind, text));
            String recorded = "「对 #" + toPolityId + " " + kind.displayName() + "」";
            if (confirmed) {
                return AdvisorTools.Result.ok("没核对到玩家刚才的确认记录（可能已经过期，或者已经用掉一次），这条没发。"
                        + "已经重新记下 " + recorded + "，等玩家在计划卡上再点一次「就这么干」。");
            }
            return AdvisorTools.Result.ok("这是要玩家点头的大动作：已经记住 " + recorded
                    + "。现在用 submit_plan 交一份计划（summary 一句话说清要干什么，steps 写 3 到 6 条），"
                    + "玩家点确认后才会真的发出；在确认之前别说已经宣战。");
        }

        @Override
        public String mailboxText() {
            return MailDigest.full(DiplomacyClientState.snapshot(), DiplomacyText.labeler());
        }

        @Override
        public String allianceText() {
            return MailDigest.alliances(DiplomacyClientState.snapshot(), DiplomacyText.labeler());
        }

        @Override
        public AdvisorTools.Result draftMail(long mailId, String option, AdvisorMailKind counterKind, String text) {
            AdvisorMailKind kind = counterKind;
            if ("counter".equals(option) && kind == null) {
                // 反提默认回同一类信：从信箱里找出那封，沿用它的类型
                kind = AdvisorMailKind.fromMailType(incomingType(mailId));
                if (kind == null) {
                    return AdvisorTools.Result.fail("第 " + mailId + " 号信反提时得说明回哪种信："
                            + "threat（威胁）/ negotiate（谈判结盟）/ peace（求和）");
                }
            }
            PlanConfirm.ReplyMail stashed = new PlanConfirm.ReplyMail(mailId, option, kind, text == null ? "" : text);
            PlanConfirm.stash(stashed);
            String body = stashed.text().isEmpty() ? "" : "，正文是「" + stashed.text() + "」";
            return AdvisorTools.Result.ok("回信已经拟好（" + stashed.label() + "）" + body
                    + "。现在用 submit_plan 交一份计划（summary 一句话，steps 写 2 到 4 条），"
                    + "玩家在计划卡上点「就这么干」之后才真的答复；在那之前别说已经答复了。");
        }

        /** 收到的某封信是哪一类（反提时沿用）；找不到返回 {@code null}。 */
        private MailType incomingType(long mailId) {
            DiplomacyViewPayload view = DiplomacyClientState.snapshot();
            if (view == null) {
                return null;
            }
            for (DiplomacyViewPayload.MailView mail : view.inbox()) {
                if (mail.id() == mailId) {
                    MailType[] all = MailType.values();
                    int ordinal = mail.typeOrdinal();
                    return ordinal >= 0 && ordinal < all.length ? all[ordinal] : null;
                }
            }
            return null;
        }

        @Override
        public AdvisorTools.Result settle(int x, int z, String name) {
            List<String> args = new ArrayList<>(3);
            args.add(Integer.toString(x));
            args.add(Integer.toString(z));
            if (name != null && !name.isBlank()) {
                args.add(name);
            }
            return send(AiActionService.KIND_SETTLE, args);
        }

        @Override
        public AdvisorTools.Result renameCity(int cityId, String name) {
            return send(AiActionService.KIND_RENAME_CITY,
                    List.of(Integer.toString(cityId), name == null ? "" : name));
        }

        @Override
        public AdvisorTools.Result renamePolity(String name) {
            return send(AiActionService.KIND_RENAME_POLITY, List.of(name == null ? "" : name));
        }

        @Override
        public AdvisorTools.Result setCapital(int cityId) {
            return send(AiActionService.KIND_SET_CAPITAL, List.of(Integer.toString(cityId)));
        }

        @Override
        public AdvisorTools.Result abandonCity(int cityId) {
            return send(AiActionService.KIND_ABANDON_CITY, List.of(Integer.toString(cityId)));
        }

        @Override
        public AdvisorTools.Result startPlan(String title, List<Plans.Step> steps) {
            return send(AiActionService.KIND_PLAN, Plans.encodePayload(title, steps));
        }
    }

    // ---------------------------------------------------------------- 动作收发

    private static AdvisorTools.Result send(String kind, List<String> args) {
        int actionId = NEXT_ACTION_ID.getAndIncrement();
        CompletableFuture<AiActionResultPayload> future = new CompletableFuture<>();
        WAITING.put(actionId, future);
        OUTBOUND.add(new AiActionPayload(actionId, kind, args));
        try {
            AiActionResultPayload result = future.get(ACTION_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS);
            return new AdvisorTools.Result(result.ok(), result.message());
        } catch (TimeoutException e) {
            return AdvisorTools.Result.fail("服务端 " + (ACTION_TIMEOUT_MILLIS / 1000)
                    + " 秒没回话，这次动作大概率没执行，别跟玩家说已经做完");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return AdvisorTools.Result.fail("等待服务端回话被打断");
        } catch (Exception e) {
            return AdvisorTools.Result.fail("动作发不出去：" + e);
        } finally {
            WAITING.remove(actionId);
        }
    }

    /** 确认后补发：不等回执，结果到了在聊天框里报一句。 */
    private static void submit(String kind, List<String> args, String label) {
        int actionId = NEXT_ACTION_ID.getAndIncrement();
        DETACHED.put(actionId, label);
        OUTBOUND.add(new AiActionPayload(actionId, kind, args));
        showMessage("已按计划执行：" + label);
    }

    private static void showMessage(String text) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player != null) {
            player.displayClientMessage(Component.literal(text), false);
        }
    }

    // ---------------------------------------------------------------- 文本组装

    /** {@code query_world} 的详细版：上下文那套 + 全量城列表 + 全部军队 + 全部外交 + 更多事件。 */
    static String detailText(SimSnapshot snapshot, int selfPolityId) {
        List<String> lines = new ArrayList<>();
        PolityInfo self = findPolity(snapshot, selfPolityId);
        if (self == null) {
            return AdvisorContext.NOT_IN_GAME;
        }
        lines.add("第 " + snapshot.day() + " 天，速度 x" + snapshot.speed()
                + "，阶段 " + SimSnapshot.phaseName(snapshot.phase()));
        List<CityInfo> cities = citiesOf(snapshot, selfPolityId);
        lines.add("我是「" + self.name() + "」(#" + self.id() + ")：" + cities.size() + " 城，总兵 "
                + self.totalTroops() + "，粮 " + sumFood(cities) + "，城策 "
                + policyMix(cities));
        lines.add("我的城（全量）：");
        for (CityInfo city : cities) {
            lines.add("#" + city.id() + " " + city.name() + " (" + city.x() + "," + city.z() + ") 人口 "
                    + city.population() + " 粮 " + city.food() + " 兵 " + city.troops()
                    + " 城策 " + AdvisorContext.policyOf(city).displayName()
                    + " 墙 " + city.walls() + " 幸福 " + city.happiness());
        }
        List<ArmyInfo> armies = armiesOf(snapshot, selfPolityId);
        if (armies.isEmpty()) {
            lines.add("在外军队：没有");
        } else {
            for (ArmyInfo army : armies) {
                lines.add("在外军队：#" + army.id() + " 兵力 " + army.strength() + " 在 (" + army.x() + ","
                        + army.z() + ") " + (army.targetCityId() > 0
                        ? "正前往 #" + army.targetCityId() + (army.marching() ? "" : "（已停下）")
                        : "驻守"));
            }
        }
        lines.add("各国：");
        for (PolityInfo other : snapshot.polities()) {
            if (other.id() == selfPolityId) {
                continue;
            }
            lines.add("#" + other.id() + " " + other.name() + "，城 " + other.cityCount() + " 兵 "
                    + other.totalTroops() + " 首都 #" + other.capitalCityId() + " "
                    + AdvisorContext.stanceText(snapshot, selfPolityId, other));
        }
        List<EventInfo> events = snapshot.events();
        if (events.isEmpty()) {
            lines.add("最近事件：没有");
        } else {
            int from = Math.max(0, events.size() - MAX_DETAIL_EVENTS);
            lines.add("最近事件：");
            for (int i = from; i < events.size(); i++) {
                EventInfo event = events.get(i);
                lines.add("[第" + event.day() + "天] " + eventText(event));
            }
        }
        return String.join("\n", lines);
    }

    /** {@code query_polity}：某个国家的城、兵、跟我什么关系。 */
    static String polityText(SimSnapshot snapshot, int selfPolityId, int polityId) {
        PolityInfo target = findPolity(snapshot, polityId);
        if (target == null) {
            return "没有 #" + polityId + " 这个国家";
        }
        List<String> lines = new ArrayList<>();
        lines.add("#" + target.id() + " " + target.name() + "：城 " + target.cityCount() + "，总兵 "
                + target.totalTroops() + "，首都 #" + target.capitalCityId()
                + (selfPolityId > 0 && selfPolityId != polityId
                ? "，跟我 " + AdvisorContext.stanceText(snapshot, selfPolityId, target)
                : ""));
        for (CityInfo city : citiesOf(snapshot, polityId)) {
            lines.add("城：#" + city.id() + " " + city.name() + " 人口 " + city.population() + " 兵 "
                    + city.troops() + " 城策 " + AdvisorContext.policyOf(city).displayName()
                    + " 墙 " + city.walls());
        }
        for (ArmyInfo army : armiesOf(snapshot, polityId)) {
            lines.add("军队：#" + army.id() + " 兵力 " + army.strength() + (army.targetCityId() > 0
                    ? " 正前往 #" + army.targetCityId() : " 驻守"));
        }
        for (PolityInfo other : snapshot.polities()) {
            if (other.id() == polityId) {
                continue;
            }
            lines.add("与 #" + other.id() + " " + other.name() + "："
                    + AdvisorContext.stanceText(snapshot, polityId, other));
        }
        return String.join("\n", lines);
    }

    private static String policyMix(List<CityInfo> cities) {
        int muster = 0;
        int expand = 0;
        int defend = 0;
        for (CityInfo city : cities) {
            switch (AdvisorContext.policyOf(city)) {
                case MUSTER -> muster++;
                case DEFEND -> defend++;
                default -> expand++;
            }
        }
        return "征兵 " + muster + " / 扩张 " + expand + " / 守城 " + defend;
    }

    private static int sumFood(List<CityInfo> cities) {
        int total = 0;
        for (CityInfo city : cities) {
            total += city.food();
        }
        return total;
    }

    private static PolityInfo findPolity(SimSnapshot snapshot, int id) {
        for (PolityInfo polity : snapshot.polities()) {
            if (polity.id() == id) {
                return polity;
            }
        }
        return null;
    }

    private static List<CityInfo> citiesOf(SimSnapshot snapshot, int polityId) {
        List<CityInfo> out = new ArrayList<>();
        for (CityInfo city : snapshot.cities()) {
            if (city.polityId() == polityId) {
                out.add(city);
            }
        }
        out.sort((a, b) -> Integer.compare(a.id(), b.id()));
        return out;
    }

    private static List<ArmyInfo> armiesOf(SimSnapshot snapshot, int polityId) {
        List<ArmyInfo> out = new ArrayList<>();
        for (ArmyInfo army : snapshot.armies()) {
            if (army.polityId() == polityId) {
                out.add(army);
            }
        }
        out.sort((a, b) -> Integer.compare(a.id(), b.id()));
        return out;
    }
}
