package com.yumo233.worldbox.advisor;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import org.slf4j.Logger;

import com.mojang.logging.LogUtils;
import com.yumo233.worldbox.client.ui.CouncilPanel;
import com.yumo233.worldbox.client.ui.DiplomacyClientState;
import com.yumo233.worldbox.client.ui.DiplomacyText;
import com.yumo233.worldbox.client.ui.GameUiClientState;
import com.yumo233.worldbox.client.ui.SimClientState;
import com.yumo233.worldbox.net.AiActionPayload;
import com.yumo233.worldbox.net.AiActionResultInbox;
import com.yumo233.worldbox.net.AiActionResultPayload;
import com.yumo233.worldbox.net.DiplomacyViewPayload;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.order.ArmyOrderMode;
import com.yumo233.worldbox.order.FieldOrders;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.net.SimSnapshot.ArmyInfo;
import com.yumo233.worldbox.net.SimSnapshot.CityInfo;
import com.yumo233.worldbox.net.SimSnapshot.EventInfo;
import com.yumo233.worldbox.net.SimSnapshot.PolityInfo;
import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.worldbox.sim.WoodlandSite;
import com.yumo233.worldbox.sim.MailType;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.Stance;
import com.yumo233.yumoai.ChatTurn;
import com.yumo233.yumoai.ContextSource;
import com.yumo233.yumoai.YumoAi;
import com.yumo233.yumoai.api.ApiPlan;
import com.yumo233.yumoai.api.ApiToolObserver;
import com.yumo233.yumoai.core.YumoAiHistory;
import com.yumo233.yumoai.core.YumoAiSession;
import com.yumo233.yumoai.ui.YumoAiUi;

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
 *   <li>需要玩家确认的写类工具先准备动作。计划交出后，这张卡只绑定本轮唯一明确准备的动作，
 *       玩家在卡片上能核对目标和条件。服务端回执到达后再报告结果。</li>
 * </ol>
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
    /** 玩家确认后提交的动作，按编号等待服务端回执。 */
    private static final Map<Integer, Submission> SUBMISSIONS = new HashMap<>();
    private static final long RECEIPT_TIMEOUT_NANOS = TimeUnit.SECONDS.toNanos(30);

    private record Submission(String label, PlanBinding.Scope scope, long deadlineNanos, ApiPlan plan, String orderText,
                              PlanReceipts receipts, Object modelTicket) {}
    /** 待发包，客户端 tick 统一发。 */
    private static final Queue<AiActionPayload> OUTBOUND = new ConcurrentLinkedQueue<>();
    private static final PlanBinding PLANS = new PlanBinding();
    private static final Set<Thread> PLAN_REQUEST_THREADS = new HashSet<>();
    private static ChatTurn activePlanTurn;
    private static volatile AdvisorTurn toolTurn;
    private static ArmyTurn activeArmyTurn;
    private record ArmyTurn(SimSnapshot snapshot, int selectedArmyId, CouncilSite site, int selectedCity) {}
    private static RealmAlert.Tracker warningTracker;
    private static SimSnapshot trackedWorld;
    private static int trackedPolity;
    private static volatile List<RealmAlert.Alert> alerts = List.of();

    public static List<RealmAlert.Alert> alerts() { return alerts; }
    private static ApiPlan displayedPlan;
    private static PlanBinding.Scope statusScope;
    private static String latestPlanStatus = "";
    private static final String QUEUED = "已确认，等待提交服务端。";
    private static final String CONFIRMATION_STEP = "确认后提交的动作";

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
            observePlanTurn(turn);
            return contextText(turn == null ? "" : turn.userMessage());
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
        YumoAi.setStrictToolResults(true);
        com.yumo233.yumoai.core.YumoAiTools.setReceiptPolicy(Set.of(AdvisorTools.LOCAL_WORK, AdvisorTools.CITY_TREND, AdvisorTools.PREVIEW_COLONY, AdvisorTools.SET_CITY_POLICY,
                AdvisorTools.SETTLE_AT_POSITION, AdvisorTools.SETTLE_NEAR_WOODLAND,
                AdvisorTools.SCHEDULE_CITY_POLICY, AdvisorTools.SCHEDULE_ARMY, AdvisorTools.ORDER_ARMY, AdvisorTools.POLITY_ATTACK, AdvisorTools.SEND_MAIL),
                (question, text) -> selfPolityId > 0 ? TurnBrief.verifyReply(question, text) : text);
        YumoAi.setPlanListener(AdvisorClient::onPlanSubmitted);
        YumoAi.setPlanConfirmHandler(AdvisorClient::onPlanConfirmed);
        YumoAi.setPlanCancelHandler(AdvisorClient::onPlanCancelled);
        YumoAiUi.setImmediateTextHandler(words -> civicOrder(words, List.of()));
        YumoAiUi.setCheckingRevision(() -> TrialCouncil.running(SimClientState.snapshot()) && TRIAL.input.checkingTurn());
        YumoAiUi.setRevisionHandler(words -> {
            if (!TrialCouncil.running(SimClientState.snapshot())) return null;
            TRIAL.consent.clear();
            if (TrialConsent.shortAnswer(words) || AdvisorDispatch.control(words) == AdvisorDispatch.Control.CONFIRM) {
                return "请描述要改的安排。要确认原计划，可以在详情里点“执行计划”。";
            }
            var reply = TRIAL.input.submit(words, List.of());
            return reply == null ? "当前不能核对新安排，旧计划仍待确认。" : reply;
        });
        YumoAiUi.setImmediatePhotoHandler(AdvisorClient::civicOrder);
        YumoAiUi.setLocalTextHandler(AdvisorClient::localOrder);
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
        TRIAL.tick();
        invalidateTrialPlan(planScope());
        if (displayedPlan != null && TICKETS.holds(displayedPlan) && !YumoAiUi.pendingPlan(displayedPlan)) {
            TICKETS.cancel();
        }
        switch (TOOLS.sync(AdvisorToolSync.shouldMount(snapshot) && !TrialCouncil.running(snapshot),
                () -> AdvisorTools.all(new SnapshotBackend()), AdvisorToolSync.yumoAiSink())) {
            case MOUNTED -> {
                com.yumo233.yumoai.core.YumoAiTools.setHistoryFilter(CouncilHistory::discussion);
                com.yumo233.yumoai.core.YumoAiTools.setSingleTurnTool(words -> selfPolityId > 0
                        && PlayerGoals.usesModel(words) ? AdvisorTools.LOCAL_WORK : null);
                com.yumo233.yumoai.core.YumoAiTools.setRecoveryQueries(Set.of(AdvisorTools.QUERY_WORLD,
                        AdvisorTools.QUERY_POLITY, AdvisorTools.READ_MAIL, AdvisorTools.LIST_ALLIANCES,
                        AdvisorTools.PREVIEW_COLONY, AdvisorTools.CITY_TREND));
                LOGGER.info("[worldbox] 参谋工具已注册");
            }
            case UNMOUNTED -> {
                com.yumo233.yumoai.core.YumoAiTools.setHistoryFilter(null);
                com.yumo233.yumoai.core.YumoAiTools.setSingleTurnTool(null);
                com.yumo233.yumoai.core.YumoAiTools.setRecoveryQueries(Set.of());
                PLANS.clear();
                activePlanTurn = null;
                toolTurn = null;
                activeArmyTurn = null;
                resetPlanStatus(null);
                MAIL_WATCH.reset();
                LOGGER.info("[worldbox] 参谋工具已注销");
            }
            case NONE -> { }
        }
        // 信箱是另一条下行通道：这里也收一份，面板没开时参谋照样读得到、也照样能主动汇报。
        DiplomacyClientState.frame();
        flushOutbound();
        drainResults();
        expireSubmissions();
        reportNewMail();
        trackThreats(snapshot, selfPolityId);
        CounselDesk.tick(snapshot, planScope());
        ReliefBriefs.tick(planScope());
        CivicCounsel.tick();
    }

    private static ReliefWatch relief = new ReliefWatch();
    private static int trackedRound;

    public static ReliefWatch.Report reliefReport() { return relief.report(); }

    private static void trackThreats(SimSnapshot snapshot, int self) {
        int round = currentRound();
        if (snapshot == trackedWorld && self == trackedPolity && round == trackedRound) return;
        boolean reset = snapshot == null || trackedWorld == null || self != trackedPolity || round != trackedRound
                || snapshot.day() < trackedWorld.day() || snapshot.phase() != trackedWorld.phase();
        trackedRound = round;
        trackedWorld = snapshot;
        trackedPolity = self;
        if (reset) {
            relief = new ReliefWatch();
            warningTracker = snapshot == null || self <= 0 ? null : new RealmAlert.Tracker(self);
            alerts = List.of();
        }
        if (warningTracker == null) return;
        var update = warningTracker.observe(snapshot);
        alerts = update.active();
        relief.observe(snapshot, self, round, alerts);
        if (!update.newlyRaised().isEmpty()) {
            var urgent = update.newlyRaised().getFirst();
            int more = update.newlyRaised().size() - 1;
            showMessage("【急报】" + urgent.message() + " " + urgent.advice()
                    + (more > 0 ? " 另有 " + more + " 条，按 V 查看防务。" : " （V · 防务）"));
        }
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
            int actionId = payload.actionId();
            Submission submission = SUBMISSIONS.get(actionId);
            if (submission == null && !WAITING.containsKey(actionId)) {
                continue;
            }
            if (submission != null && !submission.scope().equals(planScope())) {
                discardQueuedTicket(submission.scope(), payload);
                if (submission.scope().connection() == Minecraft.getInstance().getConnection()) {
                    reportSubmission(submission, "未提交 #" + actionId + "「" + submission.label() + "」：王国或会话已变更。");
                }
                SUBMISSIONS.remove(actionId);
                continue;
            }
            if (submission != null && !TICKETS.modelValid(submission.modelTicket())) {
                SUBMISSIONS.remove(actionId);
                discardQueuedTicket(submission.scope(), payload);
                reportSubmission(submission, TrialTickets.MODEL_CHANGED);
                continue;
            }
            try {
                PacketDistributor.sendToServer(payload);
                if (submission != null && submission.plan() != null) {
                    updateCard(submission);
                }
            } catch (RuntimeException e) {
                LOGGER.warn("[worldbox] 动作 #{} 发送失败", actionId, e);
                if (submission != null) {
                    SUBMISSIONS.remove(actionId);
                    discardQueuedTicket(submission.scope(), payload);
                    reportSubmission(submission, "未提交 #" + actionId + "「" + submission.label() + "」：发送失败。");
                } else {
                    receiveResult(new AiActionResultPayload(actionId, false, "发送失败，请检查当前连接。"));
                }
            }
        }
    }

    private static void drainResults() {
        AiActionResultPayload result;
        while ((result = AiActionResultInbox.poll()) != null) {
            receiveResult(result);
        }
    }

    private static void receiveResult(AiActionResultPayload result) {
        int actionId = result.actionId();
        CompletableFuture<AiActionResultPayload> future = WAITING.remove(actionId);
        if (future != null) {
            future.complete(result);
            return;
        }
        Submission submission = SUBMISSIONS.remove(actionId);
        if (submission == null) {
            LOGGER.warn("[worldbox] 收到一条对不上号的动作回执 #{}：{}", actionId, result.message());
            return;
        }
        if (submission.scope().equals(planScope())) {
            reportSubmission(submission, result.ok() ? PlanReceipts.Outcome.ACCEPTED : PlanReceipts.Outcome.FAILED,
                    submission.plan() == null ? result.message()
                    : (result.ok() ? "回执 #" : "未执行 #") + actionId + " · " + result.message(),
                    result.ok() ? PolicyReceipt.parse(result.message()) : null);
        }
    }

    private static void expireSubmissions() {
        long now = System.nanoTime();
        Object connection = Minecraft.getInstance().getConnection();
        SUBMISSIONS.entrySet().removeIf(entry -> {
            Submission submission = entry.getValue();
            if (submission.scope().connection() != connection) {
                return true;
            }
            if (now - submission.deadlineNanos() < 0L) {
                return false;
            }
            reportSubmission(submission, PlanReceipts.Outcome.UNKNOWN, "动作 #" + entry.getKey() + "「" + submission.label()
                    + "」尚未收到回执，结果未知。");
            return true;
        });
    }

    // ---------------------------------------------------------------- 上下文

    /**
     * 每轮对话的参谋世界读数（yumoai 在模型请求前调）。
     *
     * <p>Item 191：这段文本由 id 为 {@code worldbox.advisor} 的 {@link ContextSource} 送进系统提示词，
     * 与 worldbox 的「沙盘世界信息」一节并列；照片/取景坐标不在这里面，两边不重复拼。</p>
     */
    public static String contextText() {
        return contextText("");
    }

    private static String contextText(String question) {
        SimSnapshot snapshot = SimClientState.snapshot();
        int self = resolveSelfPolity(snapshot);
        String scenario = TurnBrief.scenario(question);
        if (!scenario.isEmpty()) return scenario;
        String world = AdvisorContext.build(snapshot, self, AdvisorClient::eventText);
        if (snapshot != null && self > 0 && PlayerGoals.usesModel(question)) {
            return world + "\n你是玩家的军师。本轮只看玩家最新一句，必须调用 local_work。独立选择 job，并在 reply 用一句话直接回应玩家的打算。"
                    + "城名、人数、坐标由游戏按原话核验。要求对方称臣选择要求附庸，问猎人回来没有选查猎获，询问建城地点选查选址。"
                    + "建议、否定和条件未满足只问计，不把提问当命令。不要宣称已完成，不许捏造条件，实际结果由游戏追加。";
        }
        if (snapshot != null) {
            String brief = TurnBrief.describe(snapshot, self, question, SimClientState.selectedKind(), SimClientState.selectedId());
            world += "\n本轮实况（以此为准）" + brief
                    + " 历史讨论保留目标和约束，旧读数已过期。只报本轮实况或刚查询的数字。存粮是数量，不是天数。未见来军时不要声称来袭。"
                    + "缺少事实请用查询工具核实。下令以服务端回执为准。";
            CouncilSite site = SimClientState.markedSite();
            if (site != null) world += "\n" + site.context();
            if (!alerts.isEmpty()) world += "\n急报：" + alerts.getFirst().message() + alerts.getFirst().advice();
            world += "当前游戏日为第" + snapshot.day() + "天，when_day 填绝对游戏日。查人口、粮食或驻军变化用 city_trend，不能用旧聊天推算。";
            world += "\n本轮模式：" + AdvisorTurn.mode(question)
                    + "。ASK 只查询。PLAN 按玩家要求拟定可执行计划，调用动作工具生成卡片后停止。"
                    + "ACT 直接办理单次建城、单城即时城策，批量、延迟、军事和外交由工具自动出卡。"
                    + "只传玩家明确要求的参数。只核算本国开拓成本用 preview_colony（直接返回账单，不会派兵），查林地用 query_world(scope=woodland)。找林地建城用 settle_near_woodland，不填坐标。"
                    + "普通工具返回结果后继续完成任务。明确受阻后继续核查别的办法，不重试原操作。兵不足就查出发城的开拓预算和征兵代价，缺粮查收支。玩家问该不该走只勘察。"
                    + "明确要求立即实行某城策时必须调用 set_city_policy，绝不以文字代替下令。未调动作工具不能报成功。"
                    + "‘留在城里，把城守住’或‘留在家里把城守好’是守城指令。只在本国确实只有一座城时，未点名的这类守城指令可直接指向该城。"
                    + "‘从扩张改成守城’的目标城策是守城。多城时须核对目标，咨询、否定和附带条件仍按原话处理。"
                    + "延迟改城策用 schedule_city_policy，宣战或背叛用 send_mail 准备，回信先用 draft_mail。"
                    + "有明确坐标或标记用 settle_at_position，不编坐标。仅玩家指定日期或兵力条件才用 schedule_city_policy 或 schedule_army，不从规则自行添加等待条件。王国出征用 order_polity_attack，点明军号才用 order_army（即时）或 schedule_army（有条件）。"
                    + "单独说发展科技或人口会由游戏直接调整发展方向。没说城市就作用于本国现有城市。"
                    + "这和征兵、扩张、守城是两回事。在聊天里遇到一般问策时只给简短建议；语义含糊时只核对必要信息。"
                    + "伐木、清树、打猎、种田和占矿用 local_work。不得为此派开拓队或改变城策。"
                    + "不向玩家说工具名、调用步骤和参数。移民从母城扣除，建城不会立刻增加全国人口。"
                    + "结果以服务端回执为准。回话先说成没成和实际结果，只在玩家追问时展开。";
        }
        // 信箱只放「没答复的 + 近 3 天新到的」简报（见 MailDigest），全文留给 read_mail 工具
        String mail = MailDigest.digest(DiplomacyClientState.snapshot(), DiplomacyText.labeler());
        return mail.isEmpty() ? world : world + "\n" + mail;
    }

    /** 当前玩家自己的政体 id；不在对局 / 还没定政体时是 0。 */
    public static int selfPolityId() {
        return selfPolityId;
    }

    /**
     * 一句话下令自行收集整批确认计划，后端复用查询和校验，但不写入当前聊天轮的草稿。
     */
    public static AdvisorTools.Backend orderBackend() {
        return new SnapshotBackend(false);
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

    /** 请求线程先排入聊天轮边界，之后工具和计划回调才会进入客户端队列。 */
    private static synchronized void observePlanTurn(ChatTurn turn) {
        PLAN_REQUEST_THREADS.removeIf(previous -> !previous.isAlive());
        // 1.2.0 为每个请求新建线程，在这个线程上反复生成同一 ChatTurn 的系统提示。
        if (!PLAN_REQUEST_THREADS.add(Thread.currentThread())) {
            return;
        }
        boolean isolated = PLAN_REQUEST_THREADS.size() == 1;
        var armyTurn = new ArmyTurn(SimClientState.snapshot(), SimClientState.selectedKind() == SimSnapshot.SELECT_ARMY
                ? SimClientState.selectedId() : 0, SimClientState.markedSite(),
                SimClientState.selectedKind() == SimSnapshot.SELECT_CITY ? SimClientState.selectedId() : 0);
        long generation = YumoAiSession.generation();
        int round = currentRound();
        Minecraft minecraft = Minecraft.getInstance();
        Object connection = minecraft.getConnection();
        minecraft.execute(() -> {
            PlanBinding.Scope scope = planScope();
            if (scope.generation() == generation && scope.connection() == connection && scope.round() == round) {
                if (displayedPlan != null && PLANS.pending(displayedPlan, scope)) {
                    displayedPlan.blockConfirmation("已有新话题，旧计划未执行。");
                }
                resetPlanStatus(null);
                activePlanTurn = turn;
                toolTurn = isolated && turn != null ? new AdvisorTurn(scope, turn.userMessage()) : null;
                activeArmyTurn = armyTurn;
                PLANS.beginTurn(scope, isolated);
            }
        });
    }

    private static int currentRound() {
        var game = GameUiClientState.snapshot();
        return game == null ? 0 : game.round();
    }

    static PlanBinding.Scope planScope() {
        return new PlanBinding.Scope(YumoAiSession.generation(), Minecraft.getInstance().getConnection(),
                resolveSelfPolity(SimClientState.snapshot()), currentRound());
    }

    /** 当前卡最近一次确认或提交结果，供客户端面板读取。 */
    public static String planStatus() {
        return !latestPlanStatus.isEmpty() && planScope().equals(statusScope) ? latestPlanStatus : "";
    }

    private static void resetPlanStatus(ApiPlan plan) {
        displayedPlan = plan;
        statusScope = null;
        latestPlanStatus = "";
    }

    static void missionStatus(ApiPlan plan, PlanBinding.Scope scope, TrialReceipts.State outcome, String status) {
        if (scope.equals(planScope()) && TrialCouncil.running(SimClientState.snapshot())) TRIAL.changed(plan, outcome, status, true);
        if (plan == displayedPlan && scope.equals(planScope())) setPlanStatus(scope, status);
    }

    private static void onPlanCancelled(ApiPlan plan) {
        if (!TrialCouncil.running(SimClientState.snapshot()) || plan != displayedPlan
                || !PLANS.pending(plan, planScope())) return;
        TRIAL.input.cancel();
        if (TICKETS.holds(plan)) TICKETS.cancel();
        PLANS.take(plan, planScope());
        setPlanStatus(planScope(), "已撤回，未执行。");
        TRIAL.changed(plan, TrialReceipts.State.WITHDRAWN, "", true);
    }

    static void clearPendingOrder() { clearPendingOrder(false); }

    static void clearPendingOrder(boolean playerCancelled) {
        if (displayedPlan != null && PLANS.pending(displayedPlan, planScope()) && TrialCouncil.running(SimClientState.snapshot()))
            TRIAL.changed(displayedPlan, TrialReceipts.State.WITHDRAWN,
                    playerCancelled ? "" : "旧计划已被替换。", playerCancelled);
        TICKETS.cancel();
        if (TrialCouncil.running(SimClientState.snapshot())) withdrawQueued(planScope());
        YumoAiUi.discardPendingPlan(displayedPlan);
        toolTurn = null;
        PLANS.clear();
        resetPlanStatus(null);
    }

    /** 玩家已确认但尚未交给网络层的安排仍可撤回。已经发出的继续保留回执。 */
    private static void withdrawQueued(PlanBinding.Scope scope) {
        for (var payload : List.copyOf(OUTBOUND)) {
            var submission = SUBMISSIONS.get(payload.actionId());
            if (submission == null || !scope.equals(submission.scope()) || !OUTBOUND.remove(payload)) continue;
            SUBMISSIONS.remove(payload.actionId());
            discardQueuedTicket(scope, payload);
            reportSubmission(submission, PlanReceipts.Outcome.WITHDRAWN, "已撤回尚未发送的安排。");
        }
    }

    private static void discardQueuedTicket(PlanBinding.Scope scope, AiActionPayload payload) {
        if (AiActionService.CONFIRM_ORDER.equals(payload.kind())) {
            exchange(scope, AiActionService.CANCEL_ORDER, payload.args());
        }
    }

    private static void setPlanStatus(PlanBinding.Scope scope, String status) {
        statusScope = scope;
        latestPlanStatus = status;
    }

    /** 文字确认会在按钮的等待提示上再写入排队状态。出队或发送失败时只清这张卡的提示。 */
    private static void updateCard(Submission submission) {
        if (submission.plan() == displayedPlan && submission.scope().equals(statusScope) && QUEUED.equals(latestPlanStatus)) {
            YumoAiUi.clearLocalStatus(QUEUED);
            setPlanStatus(submission.scope(), submission.receipts().status());
        }
        YumoAiUi.updatePlanProgress(submission.plan(), submission.receipts().status());
    }

    private static void reportSubmission(Submission submission, String status) {
        reportSubmission(submission, PlanReceipts.Outcome.FAILED, status);
    }

    private static void reportSubmission(Submission submission, PlanReceipts.Outcome outcome, String status) {
        reportSubmission(submission, outcome, status, null);
    }

    private static void reportSubmission(Submission submission, PlanReceipts.Outcome outcome, String status,
                                         PolicyReceipt policy) {
        if (!planScope().equals(submission.scope())) return;
        if (submission.plan() != null) {
            var batch = submission.receipts();
            batch.record(outcome, status);
            updateCard(submission);
            if (!batch.done()) return;
            String summary = batch.summary(submission.label());
            if (displayedPlan == submission.plan()) setPlanStatus(submission.scope(), summary);
            if (TrialCouncil.running(SimClientState.snapshot())
                    && TRIAL.changed(submission.plan(), batch.result(), summary, true, policy)) return;
            YumoAiSession.history().addAssistant(summary);
            YumoAiUi.refreshChat();
            return;
        }
        if (submission.orderText() != null && planScope().equals(submission.scope())) {
            YumoAiSession.history().addUser(submission.orderText());
            YumoAiSession.history().addAssistant(status);
            YumoAiUi.clearLocalStatus("发展指示已提交。");
            YumoAiUi.clearLocalStatus("已下令，等待回执。");
            YumoAiUi.refreshChat();
        }
        showMessage(status);
    }

    private static void onPlanSubmitted(ApiPlan plan) {
        resetPlanStatus(plan);
        ChatTurn turn = activePlanTurn;
        int historySize = YumoAiSession.history().size();
        PlanBinding.Draft draft = PLANS.bindDraft(plan, planScope(), () -> recordedTurn(turn, historySize));
        if (draft.action() != null) {
            showBoundAction(plan, draft.action(), draft.action().label());
        }
        LOGGER.info("[worldbox] 参谋交了一份计划：{}（{}）", plan.summary,
                draft.action() == null ? plan.confirmationProblem() : "已准备动作，等待确认");
    }

    /** YumoAI 会先展示卡片，再给当前会话写历史。过期请求的完成回调不会写入历史。 */
    private static boolean recordedTurn(ChatTurn turn, int historySize) {
        List<YumoAiHistory.Entry> entries = YumoAiSession.history().snapshot();
        if (turn == null || entries.size() <= historySize) {
            return false;
        }
        YumoAiHistory.Entry entry = entries.get(historySize);
        if (!entry.user) {
            return false;
        }
        if (!turn.isPhoto()) {
            return entry.imagePath == null && turn.userMessage().equals(entry.text);
        }
        String expected = turn.userMessage().isEmpty() && entry.imagePath == null
                ? YumoAiHistory.PHOTO_PLACEHOLDER : turn.userMessage();
        return expected.equals(entry.text);
    }

    private static void showBoundAction(ApiPlan plan, PlanConfirm.Stashed action, String detail) {
        List<ApiPlan.Step> steps = new ArrayList<>();
        if (action instanceof PlanConfirm.OrderArmy army && activeArmyTurn != null) {
            detail += "。" + army.situation(activeArmyTurn.snapshot());
        }
        steps.add(new ApiPlan.Step(CONFIRMATION_STEP, detail));
        if (plan.steps != null) {
            plan.steps.stream().filter(step -> !CONFIRMATION_STEP.equals(step.title)).forEach(steps::add);
        }
        plan.steps = steps;
    }

    public static boolean hasReliefPlan() { return PLANS.boundRelief() != null; }

    public static void keepAttack(ReliefWatch.Route route) {
        if (route != null && route == PLANS.boundRelief()) {
            PLANS.clear();
            resetPlanStatus(null);
            YumoAiUi.cancelCurrentPlan();
        }
    }

    /** 防务页只准备明确的改派。点定位、关窗、查问或保留原令都不会调用这条路径。 */
    public static void prepareRelief(ReliefWatch.Route route) {
        var s = SimClientState.snapshot();
        int self = resolveSelfPolity(s);
        if (route.round() != currentRound() || !route.canReturn(s, self) || relief.report() == null
                || route != relief.report().route() || YumoAiUi.isBusy()) {
            showMessage("未下令，请重看防务。");
            return;
        }
        var order = route.prepare(s, self);
        ApiPlan plan = new ApiPlan();
        plan.summary = "第" + route.unit() + "军回援" + FieldBrief.cityName(s.city(route.city()));
        plan.steps.add(new ApiPlan.Step("改派", order.army().situation(s)));
        plan.risk = "将中断对" + FieldBrief.cityName(s.city(route.front())) + "的进攻。途中可能遭拦截，三天后须重新核对。";
        if (TrialCouncil.running(s)) {
            bindTrialPlan(planScope(), plan, order);
            return;
        }
        if (!PLANS.bind(plan, planScope(), order)) return;
        PLANS.closeDraft();
        resetPlanStatus(plan);
        YumoAiUi.showPlan(plan);
        CouncilPanel.showOrders();
    }

    private static final TrialCouncil TRIAL = new TrialCouncil();
    private static final TrialTickets TICKETS = new TrialTickets(AdvisorClient::exchange, TrialModel::ticket);
    private static final TrialScheduledCancellation SCHEDULED_CANCELLATION = new TrialScheduledCancellation(
            AdvisorClient::exchange, AdvisorClient::planScope, AdvisorClient::showMessage);

    private static String civicOrder(String words, List<com.yumo233.yumoai.PhotoAttachment> photos) {
        String reply = TRIAL.input.submit(words, photos);
        return reply != null || !photos.isEmpty() ? reply : reliefOrder(words);
    }

    static String cancelScheduled(PlanBinding.Scope scope) {
        return SCHEDULED_CANCELLATION.request(scope);
    }

    static boolean hasTrialPlan(PlanBinding.Scope scope) {
        return displayedPlan != null && pendingAction(displayedPlan, scope) != null;
    }

    static PlanConfirm.Stashed pendingAction(ApiPlan card, PlanBinding.Scope scope) {
        invalidateTrialPlan(planScope());
        return card == displayedPlan && YumoAiUi.pendingPlan(card) && TICKETS.holds(card)
                ? PLANS.pendingAction(card, scope) : null;
    }

    private static void invalidateTrialPlan(PlanBinding.Scope scope) {
        var invalidated = TICKETS.invalidateObsolete(scope);
        if (invalidated == null) return;
        var card = invalidated.card();
        card.blockConfirmation(invalidated.problem());
        if (card != displayedPlan) return;
        PLANS.take(card, scope);
        setPlanStatus(scope, invalidated.problem());
        TRIAL.changed(card, TrialReceipts.State.FAILED, invalidated.problem(), false);
    }

    static String confirmPending(AdvisorDispatch.Turn turn, boolean shortAnswer) {
        var card = displayedPlan;
        var action = pendingAction(card, turn.scope());
        boolean adjacent = shortAnswer && TRIAL.consent.take(turn, card, action, YumoAiSession.history().snapshot());
        if (TRIAL.input.checkingTurn()) return "正在核对新说法，暂时不能确认旧计划。";
        if (card != null && TrialTickets.MODEL_CHANGED.equals(card.confirmationProblem())) return TrialTickets.MODEL_CHANGED;
        if (action == null) return shortAnswer ? "" : "当前没有待确认的命令。";
        if (TrialConsent.needsWarButton(action)) return "请在计划详情里点“执行计划”确认开战。";
        if (!TrialConsent.permits(action, turn.words(), adjacent))
            return "还没下令。请核对计划后说“确认执行”，或在详情里点“执行计划”。";
        YumoAiUi.confirmCurrentPlan();
        return planStatus().isBlank() ? "没有提交动作，请重新核对。" : planStatus();
    }

    /** 仅在主线程发送，所有完成回调也回到主线程，以免过期响应触碰下一局。 */
    static CompletableFuture<AiActionResultPayload> exchange(PlanBinding.Scope scope, String kind, List<String> args) {
        int id = NEXT_ACTION_ID.getAndIncrement();
        var current = planScope();
        boolean withdrawing = AiActionService.CANCEL_ORDER.equals(kind) && scope.connection() == current.connection()
                && scope.round() == current.round() && scope.polityId() == current.polityId();
        if ((!withdrawing && !scope.equals(current)) || !TrialCouncil.running(SimClientState.snapshot()))
            return CompletableFuture.completedFuture(new AiActionResultPayload(id, false, "当前对局或王国已变化。"));
        var pending = new CompletableFuture<AiActionResultPayload>();
        WAITING.put(id, pending);
        var result = new CompletableFuture<AiActionResultPayload>();
        boolean preparing = AiActionService.PREPARE_ORDER.equals(kind);
        // 给界面的超时不销毁真实接收器。准备请求的迟到成功结果仍需退回服务端。
        if (preparing) CompletableFuture.delayedExecutor(15, TimeUnit.SECONDS).execute(() ->
                Minecraft.getInstance().execute(() -> result.completeExceptionally(new TimeoutException())));
        pending.orTimeout(preparing ? 300 : 15, TimeUnit.SECONDS).whenComplete((value, failure) -> Minecraft.getInstance().execute(() -> {
            WAITING.remove(id, pending);
            if (preparing && value != null && value.ok() && (result.isDone() || !scope.equals(planScope()))) {
                exchange(scope, AiActionService.CANCEL_ORDER, List.of(value.message()));
            }
            if (failure != null) result.completeExceptionally(failure);
            else if (!scope.equals(planScope())) result.complete(new AiActionResultPayload(id, false, "对局已变化。"));
            else result.complete(value);
        }));
        try { PacketDistributor.sendToServer(new AiActionPayload(id, kind, args)); }
        catch (RuntimeException failed) { pending.complete(new AiActionResultPayload(id, false, "请求发送失败。")); }
        return result;
    }

    static CompletableFuture<AdvisorDispatch.Receipt> offerTrialPlan(PlanBinding.Scope scope, PlanConfirm.Stashed action) {
        return offerTrialPlan(scope, action, () -> true);
    }

    static CompletableFuture<AdvisorDispatch.Receipt> offerTrialPlan(PlanBinding.Scope scope, PlanConfirm.Stashed action,
                                                                    BooleanSupplier valid) {
        return offerTrialPlan(scope, action, SimClientState.snapshot(), valid);
    }

    static CompletableFuture<AdvisorDispatch.Receipt> offerTrialPlan(PlanBinding.Scope scope, PlanConfirm.Stashed action,
            BooleanSupplier valid, Object modelTicket) {
        return offerTrialPlan(scope, action, SimClientState.snapshot(), valid, modelTicket);
    }

    static CompletableFuture<AdvisorDispatch.Receipt> offerTrialPlan(PlanBinding.Scope scope, PlanConfirm.Stashed action,
            SimSnapshot snapshot, BooleanSupplier valid) {
        Object modelTicket = TrialModel.ticket();
        if (modelTicket == null) {
            String problem = TrialModel.unavailable();
            return CompletableFuture.completedFuture(new AdvisorDispatch.Receipt(AdvisorDispatch.Result.BLOCKED,
                    problem.isBlank() ? TrialTickets.MODEL_CHANGED : problem));
        }
        return offerTrialPlan(scope, action, snapshot, valid, modelTicket);
    }

    static CompletableFuture<AdvisorDispatch.Receipt> offerTrialPlan(PlanBinding.Scope scope, PlanConfirm.Stashed action,
            SimSnapshot snapshot, BooleanSupplier valid, Object modelTicket) {
        if (!valid.getAsBoolean()) return CompletableFuture.completedFuture(
                new AdvisorDispatch.Receipt(AdvisorDispatch.Result.BLOCKED, "本轮已结束，未下令。"));
        ApiPlan plan = new ApiPlan();
        String detail = trialPlanSummary(snapshot, action);
        plan.summary = TrialOffice.cardTitle(action, detail);
        plan.risk = "请核对对象、成本和生效条件。确认后才会下令。";
        if (TrialConsent.immediate(action) && action instanceof PlanConfirm.SetCityPolicy policy) {
            var city = snapshot.city(policy.cityIds().getFirst());
            if (city != null) plan.risk = PolicyAdvice.effect(AdvisorContext.policyOf(city), policy.policy()) + "。";
        } else if (TrialConsent.dangerous(action)) {
            plan.risk = "可能引发战斗。请说“确认执行”，或点“执行计划”。";
        }
        showBoundAction(plan, action, detail);
        return bindTrialPlan(scope, plan, action, valid, modelTicket, detail);
    }

    static String trialPlanSummary(SimSnapshot snapshot, PlanConfirm.Stashed action) {
        String label = action.label();
        if (snapshot == null || !(action instanceof PlanConfirm.SetCityPolicy policy) || policy.cityIds().isEmpty()) {
            return label;
        }
        // 只替换确认文字里的目标清单，继续使用原有城策名称与条件文案。
        int afterTargets = label.indexOf(" 的城策改成");
        if (afterTargets < 0) return label;
        List<String> targets = policy.cityIds().stream().map(id -> trialPolicyTarget(snapshot, id)).toList();
        return "把" + String.join("、", targets) + label.substring(afterTargets + 1);
    }

    private static String trialPolicyTarget(SimSnapshot snapshot, int cityId) {
        CityInfo city = snapshot.city(cityId);
        if (city == null) return "城市（#" + cityId + "）";
        var polity = snapshot.polity(city.polityId());
        int capitalId = polity == null ? 0 : polity.capitalCityId();
        String role = capitalId == cityId ? "首都" : capitalId > 0 ? "分城" : "城市";
        String name = city.name();
        String target = (name == null || name.isBlank() ? "城市" : "「" + name + "」")
                + "（" + role + " #" + cityId;
        CityInfo capital = capitalId > 0 && cityId != capitalId ? snapshot.city(capitalId) : null;
        var direction = capital == null ? null : Direction.of(city.x() - capital.x(), city.z() - capital.z());
        return target + (direction == null ? "" : "，首都" + direction.label() + "侧") + "）";
    }

    private static CompletableFuture<AdvisorDispatch.Receipt> bindTrialPlan(PlanBinding.Scope scope, ApiPlan plan,
                                                                          PlanConfirm.Stashed action) {
        return bindTrialPlan(scope, plan, action, () -> true, null, plan.summary);
    }

    private static CompletableFuture<AdvisorDispatch.Receipt> bindTrialPlan(PlanBinding.Scope scope, ApiPlan plan,
            PlanConfirm.Stashed action, BooleanSupplier valid, Object modelTicket, String detail) {
        var result = new CompletableFuture<AdvisorDispatch.Receipt>();
        TICKETS.prepare(plan, scope, PlanConfirm.commands(action), modelTicket, problem -> {
            if (!problem.isBlank() || !scope.equals(planScope()) || !valid.getAsBoolean() || !PLANS.bind(plan, scope, action)) {
                if (problem.isBlank() && TICKETS.holds(plan)) TICKETS.cancel();
                result.complete(new AdvisorDispatch.Receipt(AdvisorDispatch.Result.BLOCKED,
                        problem.isBlank() ? "计划已失效，未下令。" : problem));
                return;
            }
            PLANS.closeDraft();
            resetPlanStatus(plan);
            YumoAiUi.showPlan(plan);
            CouncilPanel.showOrders();
            TRIAL.offered(plan, detail, action);
            result.complete(new AdvisorDispatch.Receipt(AdvisorDispatch.Result.CONFIRMATION,
                    "待确认，尚未下令。" + detail + (detail.endsWith("。") ? "" : "。")
                            + "发送“确认执行”或展开计划点“执行计划”。"));
        });
        return result;
    }

    /** 先把原话交给服务端。模型只看事后回执，无法提交第二遍。 */
    private static String reliefOrder(String words) {
        var level = Minecraft.getInstance().level;
        if (level == null || !SandboxDimension.isSandbox(level) || !ReliefOrders.accepts(words)) return null;
        var scope = planScope();
        if (!scope.canIssueOrders()) return null;
        int city = SimClientState.selectedKind() == SimSnapshot.SELECT_CITY ? SimClientState.selectedId() : 0;
        CounselDesk.cancelSurvey();
        clearPendingOrder();
        long sent = System.nanoTime();
        int id = NEXT_ACTION_ID.getAndIncrement();
        var args = List.of(Integer.toString(scope.round()), Integer.toString(scope.polityId()), Integer.toString(city), words);
        var receipt = new CompletableFuture<AiActionResultPayload>();
        WAITING.put(id, receipt);
        YumoAiSession.history().addUser(words);
        ReliefBriefs.started(scope, id);
        receipt.orTimeout(ACTION_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS).whenComplete((result, error) ->
                Minecraft.getInstance().execute(() -> {
                    WAITING.remove(id);
                    if (!scope.equals(planScope())) return;
                    String outcome = error != null ? "未收到回执，结果未知。" : result.message();
                    long ms = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - sent);
                    LOGGER.info("[worldbox] 内政回执 #{} 往返 {} ms：{}", id, ms, outcome);
                    YumoAiSession.history().addAssistant("【实况】" + outcome);
                    ReliefBriefs.received(scope, id, outcome);
                    YumoAiUi.clearLocalStatus("正在核对安排…");
                    YumoAiUi.refreshChat();
                }));
        try {
            PacketDistributor.sendToServer(new AiActionPayload(id, ReliefOrders.KIND, args));
        } catch (RuntimeException failure) {
            receipt.complete(new AiActionResultPayload(id, false, "未发送成功，请检查连接。"));
        }
        return "正在核对安排…";
    }

    /** 识别玩家原话中的发展指示和可直接展示确认卡的命令。 */
    private static String localOrder(String words) {
        var level = Minecraft.getInstance().level;
        if (level == null || !SandboxDimension.isSandbox(level)) return null;
        SimSnapshot snapshot = SimClientState.snapshot();
        int city = SimClientState.selectedKind() == SimSnapshot.SELECT_CITY ? SimClientState.selectedId() : 0;
        int self = resolveSelfPolity(snapshot);
        CounselDesk.cancelSurvey();
        if (snapshot != null && self > 0 && PlayerGoals.usesModel(words)) {
            // 只清掉旧计划，原话始终送给真实模型，不在这里代选动作或伪造回复。
            clearPendingOrder();
            return null;
        }
        if (toolTurn != null && toolTurn.colonyBlocked && toolTurn.scope.equals(planScope())
                && words.matches(".*(?:咋办|怎么办|咋整|怎么解决|还有什么办法|那该怎么|那我们怎么).*")) {
            var view = com.yumo233.worldbox.net.MissionClient.view();
            return CounselDesk.explain(words, ColonyAdvice.next(snapshot, self, toolTurn.sourceCity,
                    view == null ? null : view.missions()));
        }
        if (snapshot != null && self > 0 && ColonyAdvice.wildlifeQuestion(words)) {
            clearPendingOrder();
            var scope = planScope();
            var inquiry = new AdvisorTurn(scope, words);
            inquiry.colonyBlocked = true;
            toolTurn = inquiry;
            return CounselDesk.handle(words, snapshot, scope, city);
        }
        boolean accept = AdvisorTurn.accept(words) || CounselOrders.confirms(words);
        if (!accept && snapshot != null && self > 0) {
            String reply = CounselDesk.handle(words, snapshot, planScope(), city);
            if (reply != null) return reply;
        }
        if (accept) {
            var scope = planScope();
            if (PLANS.pending(displayedPlan, scope)) {
                if (TrialConsent.needsWarButton(PLANS.pendingAction(displayedPlan, scope))) {
                    return "请在计划详情里点“执行计划”确认开战。";
                }
                toolTurn = null;
                YumoAiSession.history().addUser(words);
                YumoAiUi.confirmCurrentPlan();
                return planStatus().isEmpty() ? "计划已取消或失效，未重复下令。" : planStatus();
            }
            if (!planStatus().isEmpty()) return planStatus();
            var previous = toolTurn;
            if (previous != null && previous.submitted()) return "这条命令已提交，未重复下令。";
            if (previous != null && previous.woodland != null && previous.claimSurvey(planScope())) {
                return executeLocal(words, woodlandOrder(previous.woodland));
            }
            return "没有待执行的命令，未重复派遣。";
        }
        if (words.strip().matches("(?:取消|取消计划|算了|先别执行)[。！!]*")) {
            toolTurn = null;
            PLANS.clear();
            resetPlanStatus(null);
            YumoAiUi.cancelCurrentPlan();
            return "已取消待办。";
        }
        toolTurn = null;
        if (AdvisorTurn.mode(words) != AdvisorTurn.Mode.ACT) return null;
        if (RealmDirective.hasTiming(words)) return null;
        var development = RealmDevelopment.parse(words);
        if (development != null) {
            try {
                var scope = planScope();
                var args = development.args(snapshot, self, city, scope.round());
                if (!scope.canIssueOrders() || scope.polityId() != self) return "王国有变，请重新下令。";
                toolTurn = null;
                PLANS.clear();
                resetPlanStatus(null);
                submit(new PlanConfirm.Command(AiActionService.KIND_DEVELOP_REALM, args,
                        "调整发展方向为" + development.focus().displayName()), scope, null, words);
                return "发展指示已提交。";
            } catch (IllegalArgumentException e) {
                return e.getMessage();
            }
        }
        try {
            // 自主选址交给模型调用勘察工具。已有明确坐标的短命令也能离线完成。
            if (RealmDirective.woodlandRequest(words)) return null;
            var orders = RealmDirective.local(snapshot, self, words, SimClientState.markedSite(), city);
            if (orders == null) return null;
            if (new AdvisorTurn(planScope(), words).direct(orders)) return executeLocal(words, orders);
            var spec = orders.orders().getFirst();
            ApiPlan plan = new ApiPlan();
            switch (spec.kind()) {
                case AiActionService.KIND_PLAN -> {
                    plan.summary = orders.label();
                    plan.risk = "母城调出移民、口粮和护卫。开拓队途中可能被拦截。";
                    for (var step : Plans.decodePayload(spec.args()).steps()) {
                        plan.steps.add(new ApiPlan.Step(step.label(), ""));
                    }
                }
                case AiActionService.KIND_POLITY_ATTACK -> {
                    var enemy = snapshot.polity(Integer.parseInt(spec.args().getFirst()));
                    var town = snapshot.city(Integer.parseInt(spec.args().getLast()));
                    plan.summary = "出兵攻打" + (town == null ? enemy.name() : town.name() + " #" + town.id());
                    var relation = AdvisorContext.stanceBetween(snapshot, self, enemy.id());
                    plan.risk = relation != null && relation.stanceEnum() == Stance.WAR
                            ? "双方已开战。出兵会减少城内守军。"
                            : "主动宣战需 " + SimRules.WAR_RENOWN_MIN + " 声望，备战后复核兵力。";
                }
                default -> {
                    plan.summary = orders.label();
                    plan.risk = "城策会影响驻军、粮耗和扩张。";
                }
            }
            if (plan.steps.isEmpty()) plan.steps.add(new ApiPlan.Step("确认后", orders.label()));
            boolean shown = showOrderPlan(plan, orders);
            CouncilPanel.showOrders();
            return shown ? "请点开计划核对，尚未下令。" : "王国有变，请重新下令。";
        } catch (IllegalArgumentException e) {
            PLANS.clear();
            resetPlanStatus(null);
            YumoAiUi.cancelCurrentPlan();
            CouncilPanel.showOrders();
            return CounselDesk.explain(words, "未下令。" + e.getMessage());
        }
    }

    static String executeLocal(String words, PlanConfirm.Orders orders) {
        var scope = planScope();
        if (!scope.canIssueOrders()) return "请先建立自己的王国。";
        toolTurn = null;
        PLANS.clear();
        resetPlanStatus(null);
        submit(PlanConfirm.commands(orders).getFirst(), scope, null, words);
        return "已下令，等待回执。";
    }

    static PlanConfirm.Orders woodlandOrder(WoodlandSite site) {
        return new PlanConfirm.Orders(List.of(new PlanConfirm.Orders.Spec(AiActionService.KIND_SETTLE,
                List.of(Integer.toString(site.x()), Integer.toString(site.z())))), "派开拓队前往" + site.description());
    }

    /** 供已解析的批令使用。必须在客户端线程传入要展示的计划实例和明确动作。 */
    public static boolean showOrderPlan(ApiPlan plan, PlanConfirm.Orders orders) {
        // 普通批令没有试玩模型票据，不能借用手动入口。
        if (!Minecraft.getInstance().isSameThread()) return false;
        var snapshot = SimClientState.snapshot();
        if (snapshot == null || snapshot.trialTime() >= 0) return false;
        if (orders == null || orders.orders().isEmpty()
                || !PLANS.bind(plan, planScope(), orders)) {
            return false;
        }
        toolTurn = null;
        PLANS.closeDraft();
        resetPlanStatus(plan);
        YumoAiUi.showPlan(plan);
        return true;
    }

    /** 只执行这张卡绑定的动作。YumoAI 在玩家点击确认时传回原计划实例。 */
    static void onPlanConfirmed(ApiPlan plan) {
        if (!Minecraft.getInstance().isSameThread()) {
            throw new IllegalStateException("确认计划需要在客户端线程执行。");
        }
        PlanBinding.Scope scope = planScope();
        invalidateTrialPlan(scope);
        Object modelTicket = TICKETS.modelTicket(plan);
        List<PlanConfirm.Command> commands = PLANS.confirm(plan, scope, action -> action instanceof PlanConfirm.Relief r
                && (relief.report() == null || relief.report().route() != r.route())
                ? "未下令，原防务情报已失效。"
                : PlanConfirm.confirmationProblem(action, SimClientState.snapshot(), scope.polityId()));
        if (!plan.confirmationProblem().isEmpty()) {
            if (TICKETS.holds(plan)) TICKETS.cancel();
            if (displayedPlan == plan) {
                setPlanStatus(scope, plan.confirmationProblem());
                TRIAL.changed(plan, TrialReceipts.State.FAILED, plan.confirmationProblem(), true);
            }
            showMessage(plan.confirmationProblem());
            return;
        }
        if (TICKETS.holds(plan) || TrialCouncil.running(SimClientState.snapshot())
                && commands.stream().anyMatch(command -> AiActionService.requiresTicket(command.kind()))) {
            commands = TICKETS.consume(plan, scope, commands);
            if (commands.isEmpty()) {
                plan.blockConfirmation("待办已失效，请重新下令。");
                TRIAL.changed(plan, TrialReceipts.State.FAILED, plan.confirmationProblem(), true);
                setPlanStatus(scope, plan.confirmationProblem());
                return;
            }
        }
        setPlanStatus(scope, QUEUED);
        if (TrialCouncil.running(SimClientState.snapshot())) TRIAL.changed(plan, TrialReceipts.State.WAITING, "", false);
        if (commands.size() == 1 && CounselDesk.isMission(commands.getFirst().kind())) {
            String status = CounselDesk.send(commands.getFirst(), plan, scope);
            if (!plan.confirmationProblem().isEmpty()) TRIAL.changed(plan, TrialReceipts.State.FAILED, status, true);
            setPlanStatus(scope, status);
            return;
        }
        var receipts = new PlanReceipts(commands.size());
        for (PlanConfirm.Command command : commands) {
            submit(command, scope, plan, null, receipts, modelTicket);
        }
    }

    private static AdvisorTools.Result prepare(PlanConfirm.Stashed action) {
        Minecraft minecraft = Minecraft.getInstance();
        long generation = YumoAiSession.generation();
        Object connection = minecraft.getConnection();
        AdvisorTurn turn = toolTurn;
        CompletableFuture<AdvisorTools.Result> ready = new CompletableFuture<>();
        minecraft.execute(() -> {
            if (ready.isDone()) {
                return;
            }
            PlanBinding.Scope scope = planScope();
            if (!scope.canIssueOrders()) {
                ready.complete(AdvisorTools.Result.fail("你还没有自己的王国，未准备这条动作。"));
            } else if (scope.generation() != generation || scope.connection() != connection) {
                ready.complete(AdvisorTools.Result.fail("会话已变更，未准备这条动作。"));
            } else if (activePlanTurn == null || turn == null || turn != toolTurn || !turn.scope.equals(scope)
                    || turn.mode == AdvisorTurn.Mode.ASK
                    || RealmDevelopment.isDevelopmentRequest(activePlanTurn.userMessage())) {
                ready.complete(AdvisorTools.Result.fail("本轮没有单独下达这条命令。"));
            } else {
                String timing = AdvisorTurn.timingProblem(activePlanTurn.userMessage(), action,
                        activeArmyTurn == null ? -1 : activeArmyTurn.snapshot().day());
                if (timing != null) {
                    ready.complete(AdvisorTools.Result.fail(timing));
                    return;
                }
                PlanConfirm.Stashed preparedAction = action;
                if (action instanceof PlanConfirm.OrderArmy army) {
                    try {
                        preparedAction = prepareArmyForTurn(army, scope.polityId());
                    } catch (IllegalArgumentException e) {
                        ready.complete(AdvisorTools.Result.fail(e.getMessage()));
                        return;
                    }
                }
                if (action instanceof PlanConfirm.Orders o && o.orders().size() == 1) {
                    var spec = o.orders().getFirst();
                    if (PlayerGoals.ACTION.equals(spec.kind())) {
                        var context = activeArmyTurn;
                        String words = activePlanTurn.userMessage();
                        String job = spec.args().getFirst();
                        var goal = PlayerGoals.parse(words);
                        if (context == null || goal == null || !job.equals(goal.allowedJob(words))) {
                            ready.complete(AdvisorTools.Result.fail("这项安排和你的原话没有对上，还没派人或发信。"));
                            return;
                        }
                        var work = new PlanConfirm.Orders.Spec(PlayerGoals.ACTION, List.of(Integer.toString(scope.round()),
                                Integer.toString(scope.polityId()), Integer.toString(context.selectedCity()), words));
                        String label = job + " · " + words.strip();
                        preparedAction = new PlanConfirm.Orders(List.of(work), label);
                        if (turn.mode != AdvisorTurn.Mode.PLAN && !PlayerDiplomacy.needsConfirmation(words)) {
                            if (!turn.claim(scope)) {
                                ready.complete(AdvisorTools.Result.fail("本轮已经提交，未重复下令。"));
                                return;
                            }
                            PLANS.clear();
                            resetPlanStatus(null);
                            sendDirect(PlanConfirm.commands(preparedAction).getFirst(), ready);
                            return;
                        }
                    }
                    if (AiActionService.KIND_SETTLE.equals(spec.kind()) || AiActionService.KIND_POLITY_ATTACK.equals(spec.kind())) {
                        try {
                            if (activePlanTurn == null || activeArmyTurn == null) throw new IllegalArgumentException("请重新下令");
                            int first = Integer.parseInt(spec.args().getFirst());
                            int second = Integer.parseInt(spec.args().getLast());
                            WoodlandSite survey = turn.woodland;
                            if (AiActionService.KIND_SETTLE.equals(spec.kind()) && survey != null
                                    && survey.x() == first && survey.z() == second
                                    && RealmDirective.woodlandOrder(activePlanTurn.userMessage())) {
                                preparedAction = woodlandOrder(survey);
                            } else {
                                preparedAction = RealmDirective.prepare(activeArmyTurn.snapshot(), scope.polityId(),
                                        activePlanTurn.userMessage(), activeArmyTurn.site(), activeArmyTurn.selectedCity(),
                                        spec.kind(), first, second);
                            }
                        } catch (IllegalArgumentException e) {
                            ready.complete(AdvisorTools.Result.fail(e.getMessage()));
                            return;
                        }
                    }
                }
                if (turn.direct(preparedAction)) {
                    if (preparedAction instanceof PlanConfirm.SetCityPolicy policy) {
                        try {
                            if (activeArmyTurn == null) throw new IllegalArgumentException("请重新下令");
                            RealmDirective.validateImmediatePolicy(activeArmyTurn.snapshot(), scope.polityId(),
                                    activePlanTurn.userMessage(), activeArmyTurn.selectedCity(), policy);
                        } catch (IllegalArgumentException e) {
                            ready.complete(AdvisorTools.Result.fail(e.getMessage()));
                            return;
                        }
                    }
                    if (!turn.claim(scope)) {
                        ready.complete(AdvisorTools.Result.fail("本轮已经下令，不能重复提交。"));
                        return;
                    }
                    PLANS.clear();
                    resetPlanStatus(null);
                    var command = PlanConfirm.commands(preparedAction).getFirst();
                    sendDirect(command, ready);
                    return;
                }
                AdvisorTools.Result result = switch (PLANS.prepare(scope, preparedAction)) {
                    case READY -> {
                        PLANS.notePrepared(scope);
                        ApiPlan plan = new ApiPlan();
                        plan.summary = AdvisorTools.shorten(preparedAction.label(), 80);
                        plan.steps.add(new ApiPlan.Step(CONFIRMATION_STEP, preparedAction.label()));
                        plan.risk = "确认后提交，结果以服务端回执为准。";
                        yield AdvisorTools.Result.confirmationRequired(plan);
                    }
                    case AMBIGUOUS -> AdvisorTools.Result.fail("这一轮准备了多条动作，无法确认这一批。请分开下令，每轮只准备一条动作。");
                    case UNAVAILABLE -> AdvisorTools.Result.fail("当前聊天轮无法绑定动作。请重新发起一轮，单独下这条令。");
                };
                ready.complete(result);
            }
        });
        try {
            return ready.get(ACTION_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return AdvisorTools.Result.fail("等待被打断，请先查实况，避免重复提交。");
        } catch (TimeoutException | ExecutionException e) {
            return AdvisorTools.Result.fail(turn != null && turn.submitted()
                    ? "服务端回执超时，执行结果未知。请先查实况，不要重复提交。" : "客户端未就绪，未准备动作。");
        } finally {
            ready.cancel(false);
        }
    }


    private static PlanConfirm.OrderArmy prepareArmyForTurn(PlanConfirm.OrderArmy proposed, int polityId) {
        if (activePlanTurn == null || activeArmyTurn == null) {
            throw new IllegalArgumentException("当前聊天轮无法核对军令，请重新下令。");
        }
        SimSnapshot initial = activeArmyTurn.snapshot();
        var immediate = new PlanConfirm.OrderArmy(proposed.armyId(), proposed.targetCityId(), 0, 0,
                proposed.mode(), proposed.expectedTargetPolityId());
        String problem = FieldOrders.toolOrderProblem(initial, polityId,
                proposed.whenDay() > 0 || proposed.whenTroops() > 0
                        ? AdvisorTurn.withoutTiming(activePlanTurn.userMessage(), initial.day()) : activePlanTurn.userMessage(),
                activeArmyTurn.selectedArmyId(), immediate);
        if (problem != null) throw new IllegalArgumentException(problem);
        var order = PlanConfirm.OrderArmy.prepare(initial, polityId, proposed.armyId(), proposed.targetCityId(),
                proposed.whenDay(), proposed.whenTroops(), proposed.mode(), proposed.expectedTargetPolityId());
        problem = PlanConfirm.confirmationProblem(order, SimClientState.snapshot(), polityId);
        if (problem != null) throw new IllegalArgumentException(problem);
        return order;
    }

    // ---------------------------------------------------------------- 工具后端

    /** 工具的客户端实现：读本地快照 / 把动作排进队列等回执。 */
    static final class SnapshotBackend implements AdvisorTools.Backend {
        private final boolean chatDrafts;

        SnapshotBackend() {
            this(true);
        }

        private SnapshotBackend(boolean chatDrafts) {
            this.chatDrafts = chatDrafts;
        }

        private AdvisorTools.Result draft(PlanConfirm.Stashed action) {
            return chatDrafts ? prepare(action) : AdvisorTools.Result.ok(action.label());
        }

        @Override
        public String fieldBrief(String topic, int cityId) {
            SimSnapshot snapshot = SimClientState.snapshot();
            return FieldBrief.describe(snapshot, resolveSelfPolity(snapshot), topic, cityId);
        }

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
            return draft(new PlanConfirm.SetCityPolicy(cityIds, policy, whenDay, whenTroops));
        }

        @Override
        public AdvisorTools.Result orderArmy(int armyId, int targetCityId, int whenDay, int whenTroops,
                boolean confirmed) {
            return orderArmy(armyId, targetCityId, whenDay, whenTroops, confirmed,
                    targetCityId == 0 ? ArmyOrderMode.HOLD : ArmyOrderMode.ATTACK, 0);
        }

        @Override
        public AdvisorTools.Result orderArmy(int armyId, int targetCityId, int whenDay, int whenTroops,
                boolean confirmed, ArmyOrderMode mode, int expectedTargetPolityId) {
            SimSnapshot snapshot = SimClientState.snapshot();
            try {
                return draft(PlanConfirm.OrderArmy.prepare(snapshot, resolveSelfPolity(snapshot),
                        armyId, targetCityId, whenDay, whenTroops, mode, expectedTargetPolityId));
            } catch (IllegalArgumentException invalid) {
                return AdvisorTools.Result.fail(invalid.getMessage());
            }
        }

        @Override
        public AdvisorTools.Result sendMail(int toPolityId, AdvisorMailKind kind, String text, boolean confirmed) {
            SimSnapshot snapshot = SimClientState.snapshot();
            if (snapshot == null || snapshot.polity(toPolityId) == null || toPolityId == resolveSelfPolity(snapshot)) {
                return AdvisorTools.Result.fail("请指定实际存在的其他王国。");
            }
            var turn = activePlanTurn;
            if (chatDrafts && turn != null && PlayerDiplomacy.requestsSubmission(turn.userMessage())
                    && kind != AdvisorMailKind.VASSAL) {
                return AdvisorTools.Result.blocked("称臣需要正式的附庸要求，未代发结盟信或威胁信。");
            }
            return draft(new PlanConfirm.SendMail(toPolityId, kind, text));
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
            return prepare(new PlanConfirm.ReplyMail(mailId, option, kind, text == null ? "" : text));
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
        public AdvisorTools.Result cityTrend(int cityId, int days) {
            var turn = toolTurn;
            if (turn == null || !turn.scope.canIssueOrders()) return AdvisorTools.Result.fail("请先加入本局王国。");
            try {
                var result = com.yumo233.worldbox.net.CityTrendClient.request(cityId, days)
                        .get(ACTION_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS);
                if (result.polityId() == 0) return AdvisorTools.Result.fail(result.describe());
                if (turn != toolTurn || result.polityId() != turn.scope.polityId())
                    return AdvisorTools.Result.fail("本局身份已变化，请重新查询。");
                return AdvisorTools.Result.ok(TrendQuestion.report(result.describe()));
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return AdvisorTools.Result.fail("查询已中断。");
            } catch (ExecutionException | TimeoutException ex) {
                return AdvisorTools.Result.fail("没有收到本局统计，请稍后重查。");
            }
        }

        @Override
        public AdvisorTools.Result previewColony(int cityId) {
            var turn = toolTurn;
            if (turn == null) return AdvisorTools.Result.fail("请在本局问策中核算开拓成本。");
            var result = new CompletableFuture<AdvisorTools.Result>();
            Minecraft.getInstance().execute(() -> {
                if (turn != toolTurn || !turn.scope.equals(planScope())) {
                    result.complete(AdvisorTools.Result.fail("对局已变化，请重新查询。"));
                    return;
                }
                try {
                    var snapshot = SimClientState.snapshot();
                    var city = snapshot == null ? null : snapshot.city(cityId);
                    if (city == null || city.polityId() != turn.scope.polityId() || !turn.scope.canIssueOrders()) {
                        result.complete(AdvisorTools.Result.fail("请选择本国现有城市作为预览对象。"));
                        return;
                    }
                    var view = com.yumo233.worldbox.net.MissionClient.view();
                    if (turn.colonyBlocked) turn.sourceCity = cityId;
                    result.complete(AdvisorTools.Result.ok(turn.colonyBlocked
                            ? "林地勘察受阻，未派队。" + ColonyAdvice.describe(snapshot, turn.scope.polityId(), cityId, view == null ? null : view.missions())
                            : ColonyPreview.describe(snapshot,
                            turn.scope.polityId(), cityId, view == null ? null : view.missions())));
                } catch (IllegalArgumentException ex) {
                    result.complete(AdvisorTools.Result.fail(ex.getMessage()));
                }
            });
            try {
                return result.get(ACTION_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return AdvisorTools.Result.fail("核算已中断，未派队。");
            } catch (TimeoutException | ExecutionException ex) {
                return AdvisorTools.Result.fail("没收到核算结果，未派队。");
            }
        }

        @Override
        public AdvisorTools.Result localWork(String job, String say) {
            if (!chatDrafts || !PlayerGoals.jobs.contains(job)) return AdvisorTools.Result.blocked("请指定一件事。");
            LOGGER.info("[worldbox] 模型选择目标 {}，回复长度 {}", job, say.length());
            String text = say.equals(AdvisorTurn.verifyUnconfirmed(say)) && !say.contains("local_work")
                    ? AdvisorTools.shorten(say, 100) : "";
            var outcome = prepare(new PlanConfirm.Orders(List.of(new PlanConfirm.Orders.Spec(
                    PlayerGoals.ACTION, List.of(job, text))), job));
            if (outcome.confirmationPlan() != null) {
                outcome.confirmationPlan().risk = text + " 确认后才提交，可能引发战争。";
                return outcome;
            }
            if (!outcome.ok()) return outcome;
            return AdvisorTools.Result.ok((text.isBlank() ? "" : text + "\n") + "实况：" + outcome.message());
        }

        @Override
        public AdvisorTools.Result woodland(boolean dispatch) {
            AdvisorTurn turn = toolTurn;
            if (!chatDrafts || turn == null) return AdvisorTools.Result.fail("当前没有可用的问策会话。");
            if (turn.colonyBlocked) return AdvisorTools.Result.blocked("已核过林地，请改查出发城开拓预算。");
            if (turn.mode == AdvisorTurn.Mode.ASK) dispatch = false;
            WoodlandSite site = turn.woodland;
            if (site == null) {
                var result = send(AiActionService.QUERY_WOODLAND, List.of());
                if (!result.ok()) {
                    if (result.blocked()) {
                        turn.colonyBlocked = true;
                        return AdvisorTools.Result.blocked("林地勘察受阻，未派队。" + result.message()
                                + " 可以先在本城种田、狩猎或伐木，无需派开拓队。");
                    }
                    return result;
                }
                site = WoodlandSite.decode(result.message());
            }
            if (turn != toolTurn) return AdvisorTools.Result.fail("会话已切换，原选址失效。");
            turn.remember(site, dispatch);
            return dispatch ? prepare(woodlandOrder(site))
                    : AdvisorTools.Result.ok(site.description() + "，仅勘察，尚未派队。");
        }

        @Override
        public AdvisorTools.Result settle(int x, int z, String name) {
            return propose(AiActionService.KIND_SETTLE, x, z);
        }

        @Override
        public AdvisorTools.Result attackPolity(int polityId, int cityId) {
            return propose(AiActionService.KIND_POLITY_ATTACK, polityId, cityId);
        }

        private AdvisorTools.Result propose(String kind, int first, int second) {
            var spec = new PlanConfirm.Orders.Spec(kind, List.of(Integer.toString(first), Integer.toString(second)));
            return prepare(new PlanConfirm.Orders(List.of(spec), ""));
        }
    }

    // ---------------------------------------------------------------- 动作收发

    /** 已在客户端线程核过本轮身份，立即发出，工具线程等到真实回执再继续。 */
    private static void sendDirect(PlanConfirm.Command command, CompletableFuture<AdvisorTools.Result> ready) {
        int id = NEXT_ACTION_ID.getAndIncrement();
        var receipt = new CompletableFuture<AiActionResultPayload>();
        WAITING.put(id, receipt);
        ready.whenComplete((result, error) -> WAITING.remove(id));
        receipt.thenAccept(result -> ready.complete(new AdvisorTools.Result(result.ok(), result.message())));
        try {
            PacketDistributor.sendToServer(new AiActionPayload(id, command.kind(), command.args()));
        } catch (RuntimeException failure) {
            ready.complete(AdvisorTools.Result.fail("发送失败，请检查当前连接。"));
        }
    }

    private static AdvisorTools.Result send(String kind, List<String> args) {
        int actionId = NEXT_ACTION_ID.getAndIncrement();
        CompletableFuture<AiActionResultPayload> future = new CompletableFuture<>();
        WAITING.put(actionId, future);
        OUTBOUND.add(new AiActionPayload(actionId, kind, args));
        try {
            AiActionResultPayload result = future.get(ACTION_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS);
            if (!result.ok() && AiActionService.QUERY_WOODLAND.equals(kind))
                return AdvisorTools.Result.blocked(result.message());
            return new AdvisorTools.Result(result.ok(), result.message());
        } catch (TimeoutException e) {
            return AdvisorTools.Result.fail("服务端 " + (ACTION_TIMEOUT_MILLIS / 1000)
                    + " 秒没回执，动作 #" + actionId + " 的结果未知。");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return AdvisorTools.Result.fail("等待服务端回话被打断");
        } catch (Exception e) {
            return AdvisorTools.Result.fail("动作发不出去：" + e);
        } finally {
            WAITING.remove(actionId);
        }
    }

    /** 确认回调不在客户端线程上等待服务端。 */
    private static void submit(PlanConfirm.Command command, PlanBinding.Scope scope, ApiPlan plan, String orderText) {
        submit(command, scope, plan, orderText, null, null);
    }

    private static void submit(PlanConfirm.Command command, PlanBinding.Scope scope, ApiPlan plan, String orderText,
                               PlanReceipts receipts, Object modelTicket) {
        int actionId = NEXT_ACTION_ID.getAndIncrement();
        SUBMISSIONS.put(actionId, new Submission(command.label(), scope, System.nanoTime() + RECEIPT_TIMEOUT_NANOS,
                plan, orderText, receipts, modelTicket));
        OUTBOUND.add(new AiActionPayload(actionId, command.kind(), command.args()));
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
                    + city.population() + " 粮 " + AdvisorContext.foodAmount(city.food()) + " 兵 " + city.troops()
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
            total += Math.max(0, city.food());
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
