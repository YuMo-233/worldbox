package com.yumo233.worldbox.client.ui;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.yumo233.yumoai.ui.TextWrap;

import org.slf4j.Logger;

import com.mojang.logging.LogUtils;
import com.sighs.apricityui.init.Document;
import com.sighs.apricityui.init.Element;
import com.sighs.apricityui.layout.Box;
import com.sighs.apricityui.layout.ScrollLayout;
import com.sighs.apricityui.layout.Size;
import com.sighs.apricityui.event.Event;
import com.sighs.apricityui.screen.ApricityScreen;
import com.yumo233.worldbox.advisor.MailDigest;
import com.yumo233.worldbox.advisor.MailLabeler;
import com.yumo233.worldbox.client.DiplomacyKeys;
import com.yumo233.worldbox.client.setup.PlacementInjectHook;
import com.yumo233.worldbox.net.DiplomacyActionPayload;
import com.yumo233.worldbox.net.DiplomacyViewPayload;
import com.yumo233.worldbox.sim.AllianceBonuses;
import com.yumo233.worldbox.sim.MailStatus;
import com.yumo233.worldbox.sim.MailType;
import com.yumo233.worldbox.sim.SimRules;

import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * 外交面板：左栏「别人对我做的事」，右栏「我对别人做的事」+ 联盟 / 停战 + 写信区。
 *
 * <p>和 {@link GameSetupScreen} 同一套写法：真 {@link ApricityScreen}（打开时鼠标不被 grab，
 * AUI 的 click 分发能命中元素），页面 {@code worldbox/pages/hud/diplomacy.html}。
 * 界面只干两件事：把 {@link DiplomacyClientState} 的最新一份视图画到 DOM；把点击翻译成
 * {@link DiplomacyActionPayload} 发出去。</p>
 *
 * <p><b>所有校验都在服务端</b>（阶段、身份、是不是寄给你的信、规则区间），界面上的置灰只是提前告诉人
 * 「这封已经结案了」「对方编号还没填」。所以这里传什么都不算数。</p>
 *
 * <p><b>宣战与背叛必须二次确认</b>：点第一次只是把按钮变红并提示再点一次（5 秒内），
 * 第二下才真发出去。写死在界面这一层，服务端没有这一层。</p>
 */
public class DiplomacyScreen extends ApricityScreen {

    private static final Logger LOGGER = LogUtils.getLogger();

    /** 模板路径（和 {@link HudResources} 的解压目录对齐）。 */
    public static final String PATH = "worldbox/hud/diplomacy.html";

    /** 每边固定几行：沿用本仓的行池做法，不动态建 DOM（item 216 起联盟/停战放宽到 8 行）。 */
    private static final int ROWS = 8;
    private static final int ALLIANCE_ROWS = 8;
    private static final int TRUCE_ROWS = 8;
    /** 附庸区块的行池：这块是 item 208（#98）做的，行数跟着它 3 行。 */
    private static final int VASSAL_ROWS = 3;

    /** 二次确认的窗口：5 秒（20 tick/秒）。 */
    private static final long CONFIRM_WINDOW_TICKS = 100L;

    private Document document;

    /** 上一次画到 DOM 上的状态指纹，避免每 tick 白写一遍 DOM。 */
    private String painted = "";

    /** 各栏当前行数（空栏占位与 [diplo-col] 诊断行共用）。 */
    private int diagInbox;
    private int diagOutbox;
    private int diagAlliances;
    private int diagTruces;
    private int diagTargets;

    /** 上一次打出去的诊断行，没变就不重复打。 */
    private String diagDump = "";
    private String labelDump = "";
    private String emptyDump = "";
    private String hintDump = "";

    /** 诊断行里的附庸名串与宗主记号（都语言无关：宗主是名字或 {@code -}）。 */
    private String diagVassals = "-";
    private String diagSuzerain = "-";

    /**
     * 面板里所有「栏位标签」的 id：诊断行逐个量「渲染宽 vs 允许宽」，判据断言全都不许截断。
     * 附庸块的标题也算一个（{@code label-vassals}）。
     */
    private static final String[] LABEL_IDS = {
            "label-title", "label-vassals", "label-inbox", "label-outbox",
            "label-alliances", "label-truces", "label-targets", "label-compose",
            "label-target", "label-kind", "label-note",
    };

    /** 五栏的空栏占位元素 id，与 {@link #EMPTY_NAMES} 同序。 */
    private static final String[] EMPTY_IDS = {
            "inbox-empty", "outbox-empty", "alliance-empty", "truce-empty", "targets-empty",
    };

    private static final String[] EMPTY_NAMES = {"inbox", "outbox", "alliance", "truce", "targets"};

    /** 和外交页的栏位及提示字号保持一致，宽度也用于裁剪及换行判定。 */
    private static final int LABEL_FONT_PX = 13;
    private static final int HINT_FONT_PX = 13;

    /**
     * 提示行的类名（hud.css 的 {@code .wb-hint}）。
     *
     * <p>诊断扫的是 <b>DOM 里所有 {@code .wb-hint}</b>（{@code getElementsByClassName}），
     * 这样连没有 id 的那两条（附庸提示、写信区提示）也覆盖到，不用为了诊断去给别人的节点起 id。</p>
     */
    private static final String HINT_CLASS = "wb-hint";

    /**
     * 给 {@link TextWrap} 的尺子：{@link SetupPresets#textWidth} 返回 double，这里裁成 int。
     * 提示行按 {@link #HINT_FONT_PX} 测量。
     */
    private static final TextWrap.Measurer hintMeasure =
            s -> (int) Math.ceil(SetupPresets.textWidth(s, HINT_FONT_PX));

    /** 已经下发给 DOM 的标签列宽（按 id 记），没变就不再写内联样式。 */
    private final Map<String, Integer> labelWidths = new HashMap<>();

    /** 写信区当前选的事项（列表里点中的那一格，下标进 {@link MailType}）。 */
    private int typeIndex = 0;

    /** 宣战 / 背叛第一次点下时的时间戳；没在等确认是 {@code Long.MIN_VALUE}。 */
    private long confirmSince = Long.MIN_VALUE;

    /** 每一行当前对应的信 id（0 = 这一行是空的，按钮全置灰）。 */
    private final long[] inboxIds = new long[ROWS];
    private final long[] outboxIds = new long[ROWS];
    /** 写信对象那几行对应的王国 id（点一下填进输入框）。 */
    private final int[] targetIds = new int[ROWS];


    /** 玩家在目标列表里点中的那一个（0 = 还没选）；写信只认它，不认手打的数字。 */
    private int pickedTargetId = 0;
    private static final List<String> SECTIONS = List.of("mail", "compose", "court");
    private String section = "mail";

    /** 这一帧真的画上去的写信对象（诊断逐行报字段用；比重新取一次视图可靠）。 */
    private final DiplomacyViewPayload.TargetView[] targetRows =
            new DiplomacyViewPayload.TargetView[ROWS];

    /** 上一次吐出去的写信对象读数，避免每 tick 刷屏。 */
    private String targetDump = "";

    /** 上一次吐出去的目标可选行读数，避免每 tick 刷屏。 */
    private String targetPickDump = "";
    /** 上一次吐出去的事项选信读数，避免每 tick 刷屏。 */
    private String kindDump = "";

    private String inboxKeyDump = "";
    private String outboxKeyDump = "";

    /**
     * 「联盟栏够得着」自测的阶段：0 = 还没开始，1 = 已下发滚动、等缓动走，2 = 测完不再跑。
     */
    private int scrollProbeStage = 0;
    private int scrollProbeTicks = 0;
    private double scrollLimit = 0;
    private double scrollBefore = 0;
    private double scrollRowYBefore = 0;
    private double scrollRowBotBefore = 0;
    private double scrollLiveLimit = 0;
    /** 缓动走完、落到 AUI 立即通路（等价于把滚动条拖到底）之后读回的最终位置。 */
    private double scrollFinal = 0;
    private String scrollIdBefore = "-";
    private String scrollTextBefore = "-";
    /** 附庸区块每行对应的附庸王国 id（0 = 这一行是空的）。 */
    private final int[] vassalIds = new int[VASSAL_ROWS];
    /** 我自己的宗主 id（0 = 我不是附庸），点「请求解除」用。 */
    private int overlordId;

    /** mcadb 输入桥的注册句柄；没装那个调试 mod 时一直是 null。 */
    private Object bridge;

    /** 上一次打进日志的命中区快照，指纹没变就不重复打。 */
    private String hitDump = "";
    private List<SetupHitTest.Box> lastDebugBoxes = List.of();

    /** 上一次下发给 DOM 的视口预算（去抖键 = 视口宽x高），没变就不重写内联样式。 */
    private String budgetApplied = "";

    public DiplomacyScreen() {
        super(PATH);
        setPauseGame(false);
        setShowDefaultBackground(false);
    }

    @Override
    public void init() {
        // 同 GameSetupScreen：玩家在外面按键时页面可能还没解压，这里补一次。
        HudResources.ensureExtracted();
        super.init();
        Document linked = getLinkedDocument();
        if (linked != null && linked != document) {
            document = linked;
            bind(linked);
        }
        painted = "";
        confirmSince = Long.MIN_VALUE;
        registerBridge();
        // 打开就要一份最新数据，别等下一次服务端的 20 tick 推送。
        send(DiplomacyActionPayload.ofList());
        applyViewportBudget();
        paint();
        layoutHeader();
    }

    @Override
    public void tick() {
        super.tick();
        // 网络线程只往 inbox 塞，这里每 tick 捞一次（AdvisorClient 也捞，谁先拿到是谁的，
        // 双方读同一份 snapshot，不会各存各的）。
        DiplomacyClientState.frame();
        if (document == null) {
            Document linked = getLinkedDocument();
            if (linked != null) {
                document = linked;
                bind(linked);
            }
        }
        applyViewportBudget();
        applyLabelWidths();
        paint();
        layoutHeader();
        wrapHintText();
        logPanelDiagnostic();
        logLabelFit();
        logHintFit();
        logEmptyColumns();
        logTargetRows();
        logKindPick();
        logInboxKeys();
        logOutboxKeys();
        probeAllianceScroll();
        dumpHitBoxes();
    }

    @Override
    public void removed() {
        unregisterBridge();
        // 同 GameSetupScreen.removed()：脚手架输入槽是单例，交还放置确认那条钩子。
        PlacementInjectHook.install();
        super.removed();
    }

    /**
     * 按文档视口把「顶部间距 + 最大高度」算成裸 px 写进文档根元素
     * （{@code --wb-diplo-top} / {@code --wb-diplo-h}），由 hud.css 的 var() 吃。
     *
     * <p>为什么高度必须 Java 下发、不能写在 CSS 里：AUI 1.3.2 的 {@code max-height} 只认裸长度，
     * {@code calc()} / {@code min()} 的 {@code numberValue()} 是 null，夹紧会被静默跳过
     * （{@code Size.java:578 clampContentExtent}），矮视口下面板就长到屏幕外面去
     * （item 177：云端 240 高的视口里 top 8 + 320 = 328，底部键位提示被切）。
     * 宽度不用下发：{@code width} 走 {@code widthLength().resolveOr()}，CSS 里的
     * {@code min(460px, calc(100vw - 16px))} 能算出来。</p>
     *
     * <p>只在视口尺寸变了才写：写内联样式会作废样式缓存、下一个 tick 重排。</p>
     */
    private void applyViewportBudget() {
        if (document == null || document.isDisposed()) {
            return;
        }
        var window = minecraft.getWindow();
        document.setViewportZoom(com.yumo233.yumoai.ui.AuiGuiScale.hudZoom(
                (int) Math.round(window.getGuiScale()), window.getScreenHeight()));
        Size size = document.getViewportSize();
        int vw = (int) Math.round(size.width());
        int vh = (int) Math.round(size.height());
        if (vw <= 0 || vh <= 0) {
            return;
        }
        String key = vw + "x" + vh;
        if (key.equals(budgetApplied)) {
            return;
        }
        budgetApplied = key;
        DiplomacyPanelBudget.Budget budget = DiplomacyPanelBudget.vertical(vh);
        int top = budget.top();
        int maxHeight = budget.maxHeight();
        Element root = document.documentElement;
        if (root != null) {
            root.setInlineStyleProperty("--wb-diplo-top", top + "px");
            root.setInlineStyleProperty("--wb-diplo-h", maxHeight + "px");
        }
        LOGGER.info("[worldbox] 外交面板预算 vw={} vh={} top={} max-h={}", vw, vh, top, maxHeight);
    }

    private void bind(Document doc) {
        budgetApplied = "";
        labelWidths.clear();
        if (doc.body == null) {
            LOGGER.warn("[worldbox] 外交面板没有 body，模板有问题：{}", PATH);
            return;
        }
        doc.body.addEventListener("click", this::onClick);
    }

    // ------------------------------------------------------------------ 点击 → 动作包

    private void onClick(Event event) {
        if (document == null || event == null || !"click".equals(event.type)) {
            return;
        }
        if (!(event.target instanceof Element target)) {
            return;
        }
        String id = clickId(target);
        if (id != null) {
            activate(id);
        }
    }

    /**
     * 从被点的元素往上认出是哪一块：先认收件箱三动作，再认对象行，最后认写信区。
     * 返回的元素 id 交给 {@link #activate}；不是我们管的元素返回 {@code null}。
     */
    private String clickId(Element target) {
        if (target.closest("#letter-change") != null) return "letter-change";
        for (String name : SECTIONS) {
            if (target.closest("#letter-tab-" + name) != null) return "letter-tab-" + name;
        }
        for (int i = 0; i < ROWS; i++) {
            if (inboxIds[i] <= 0) {
                continue;
            }
            if (target.closest("#inbox-accept-" + i) != null) {
                return "inbox-accept-" + i;
            }
            if (target.closest("#inbox-reject-" + i) != null) {
                return "inbox-reject-" + i;
            }
            if (target.closest("#inbox-counter-" + i) != null) {
                return "inbox-counter-" + i;
            }
        }
        for (int i = 0; i < ROWS; i++) {
            if (targetIds[i] > 0 && target.closest("#target-line-" + i) != null) {
                return "target-line-" + i;
            }
        }
        for (int i = 0; i < MailType.values().length; i++) {
            if (target.closest("#type-row-" + i) != null) {
                return "type-row-" + i;
            }
        }
        if (target.closest("#ui-send") != null) {
            return "ui-send";
        }
        if (target.closest("#vassal-request") != null && overlordId > 0) {
            return "vassal-request";
        }
        for (int i = 0; i < VASSAL_ROWS; i++) {
            if (vassalIds[i] > 0 && target.closest("#vassal-free-" + i) != null) {
                return "vassal-free-" + i;
            }
        }
        return null;
    }

    /**
     * id → 动作。人和脚本走同一条路：真鼠标经 {@link #onClick}，注入的 tap 经
     * {@link #handleClick}，不会出现「脚本点得动、手点不动」。
     *
     * @return 命中并处理了返回 {@code true}，交回 AUI 走正常点击逻辑返回 {@code false}
     */
    private boolean activate(String id) {
        if (id == null) {
            return false;
        }
        for (String name : SECTIONS) {
            if (id.equals("letter-tab-" + name)) {
                section = name;
                confirmSince = Long.MIN_VALUE;
                painted = "";
                paint();
                return true;
            }
        }
        if (id.equals("letter-change")) {
            fillTarget(0);
            return true;
        }
        int row = rowOf(id);
        if (id.startsWith("inbox-accept-")) {
            respond(inboxIds[row], DiplomacyActionPayload.OPTION_ACCEPT, null, "");
            return true;
        }
        if (id.startsWith("inbox-reject-")) {
            respond(inboxIds[row], DiplomacyActionPayload.OPTION_REJECT, null, "");
            return true;
        }
        if (id.startsWith("inbox-counter-")) {
            // 反提 = 用「当前选的事项 + 当前写的附言」回一封信给对方（item 259：以前跟着收到的那封走）。
            respond(inboxIds[row], DiplomacyActionPayload.OPTION_COUNTER,
                    selectedType(), noteText());
            return true;
        }
        if (id.startsWith("target-line-")) {
            fillTarget(targetIds[row]);
            return true;
        }
        if (id.startsWith("vassal-free-")) {
            onVassalClicked(vassalIds[row]);
            return true;
        }
        switch (id) {
            case "vassal-request":
                onVassalClicked(overlordId);
                return true;
            case "type-row-0":
            case "type-row-1":
            case "type-row-2":
            case "type-row-3":
            case "type-row-4":
            case "type-row-5":
            case "type-row-6":
            case "type-row-7": {
                int picked = Integer.parseInt(id.substring("type-row-".length()));
                if (picked >= 0 && picked < MailType.values().length) {
                    typeIndex = picked;
                    confirmSince = Long.MIN_VALUE;
                    painted = "";
                    logKindPick();
                }
                return true;
            }
            case "ui-send":
                onSendClicked();
                return true;
            default:
                return false;
        }
    }

    /** 从 `inbox-accept-3` 这类 id 里抠出行号；抠不出来返回 {@code -1}。 */
    private static int rowOf(String id) {
        int dash = id.lastIndexOf('-');
        if (dash < 0 || dash + 1 >= id.length()) {
            return -1;
        }
        try {
            return Integer.parseInt(id.substring(dash + 1));
        } catch (NumberFormatException ignored) {
            return -1;
        }
    }

    // ------------------------------------------------------------------ 云端 tap 用命中日志与点击桥

    /** 可点区域的屏幕矩形：只算收件箱里真有信的行、对象行、写信区。 */
    private List<SetupHitTest.Box> hitBoxes() {
        List<SetupHitTest.Box> boxes = new ArrayList<>();
        if (document == null) {
            return boxes;
        }
        for (String name : SECTIONS) addBox(boxes, "letter-tab-" + name);
        addBox(boxes, "letter-change");
        addBox(boxes, "ui-send");
        for (int i = 0; i < MailType.values().length; i++) {
            addBox(boxes, "type-row-" + i);
        }
        addBox(boxes, "vassal-request");
        for (int i = 0; i < VASSAL_ROWS; i++) {
            addBox(boxes, "vassal-free-" + i);
        }
        for (int i = 0; i < ROWS; i++) {
            addBox(boxes, "target-line-" + i);
            addBox(boxes, "inbox-accept-" + i);
            addBox(boxes, "inbox-reject-" + i);
            addBox(boxes, "inbox-counter-" + i);
        }
        return boxes;
    }

    private void addBox(List<SetupHitTest.Box> boxes, String id) {
        Element element = document.getElementById(id);
        if (element == null || element.isDisabled()) {
            return;
        }
        Element.DOMRect rect = element.getBoundingClientRect();
        if (rect == null) {
            return;
        }
        Element panel = document.getElementById("diplomacy");
        if (panel == null || !element.isVisible) return;
        var port = panel.getBoundingClientRect();
        if (port == null) return;
        var visible = new SetupHitTest.Box(id, rect.x, rect.y, rect.width, rect.height)
                .clippedTo(port.x, port.y, port.width, port.height);
        if (visible != null) boxes.add(visible.toGui(document.getViewport().renderScale()));
    }

    /**
     * 命中区一变就打一遍日志（每行一个按钮，带中心点）——云端拍图要喂
     * {@code /api/input/tap}，坐标照这行读，别靠看图猜。空行 / 置灰的没有宽高，会被跳过。
     */
    private void dumpHitBoxes() {
        // 先比较坐标，只有变化时才为每个按钮格式化六个小数。
        List<SetupHitTest.Box> currentBoxes = hitBoxes();
        if (!hitDump.isEmpty() && currentBoxes.equals(lastDebugBoxes)) return;
        lastDebugBoxes = currentBoxes;
        String dump = SetupHitTest.describe("diplo-hitbox", currentBoxes);
        if (dump.equals(hitDump)) {
            return;
        }
        hitDump = dump;
        if (dump.isEmpty()) {
            return;
        }
        for (String line : dump.split("\n")) {
            LOGGER.info(line);
        }
    }

    /** 命中就处理并吃掉这次点击；没命中返回 {@code false}，交回 AUI（输入框等还要用）。 */
    private boolean handleClick(double guiX, double guiY, int button) {
        if (button != 0) {
            return false;
        }
        String id = SetupHitTest.hit(hitBoxes(), guiX, guiY);
        return id != null && activate(id);
    }

    /**
     * 装有 mcadb（只是 run/mods 里的调试 mod）时挂一条点击桥，脚本的 tap 直接进
     * {@link #handleClick}；没装、或者版本对不上，就只打一条日志——界面照常能用。
     */
    private void registerBridge() {
        if (bridge != null) {
            return;
        }
        bridge = AiscaffoldBridge.install("外交面板", this::handleClick);
    }

    private void unregisterBridge() {
        AiscaffoldBridge.uninstall(bridge);
        bridge = null;
    }

    /** 点一下对象行就把选中编号记下来（输入框只负责把编号显示出来，不再让人手打）。 */
    private void fillTarget(int polityId) {
        if (pickedTargetId != polityId) confirmSince = Long.MIN_VALUE;
        pickedTargetId = polityId;
        painted = "";
        Element box = document.getElementById("diplomacy");
        if (box != null) box.setScrollTop(0);
        paint();
        // 点选读数（item 259 G280）：判据要断言「点第 N 行 → 真正会寄出去的编号就是第 N 行的编号」，
        // 所以当场把「刚点到的编号」和「targetPolity() 现在返回的」成对报一次，两个数相同才算点中。
        Element address = document.getElementById("input-target");
        probeLog("[diplo-pick] 编号=" + polityId + " 当前=" + targetPolity()
                + " 输入=" + blankAsDash(address == null ? null : address.getValue()));
    }


    /**
     * 反提：把「这条附言 + 玩家选的事务类型」回一封信给对方。
     *
     * <p>附言跟信走（不是记在面板里），所以附言从 {@link #noteText()} 现取。</p>
     */
    private void respond(long mailId, String option, MailType counterType, String note) {
        send(DiplomacyActionPayload.ofRespond(mailId, option, counterType, note));
    }

    /**
     * 寄信。宣战 / 背叛先过二次确认：第一下只是把按钮变红并提示，5 秒内再点才算。
     */
    private void onSendClicked() {
        int targetId = targetPolity();
        if (targetId <= 0) {
            flash(text("worldbox.diplomacy.need_target"));
            return;
        }
        MailType type = selectedType();
        if (type == null) {
            flash(text("worldbox.diplomacy.need_kind"));
            return;
        }
        if (isDangerous(type)) {
            long now = gameTime();
            if (confirmSince == Long.MIN_VALUE || now - confirmSince > CONFIRM_WINDOW_TICKS) {
                confirmSince = now;
                painted = "";
                LOGGER.info("[worldbox] 外交「{}」第一下只进入确认，{} 秒内再点一次才真发出",
                        DiplomacyText.kind(type), CONFIRM_WINDOW_TICKS / 20);
                return;
            }
            confirmSince = Long.MIN_VALUE;
        }
        send(DiplomacyActionPayload.ofSend(targetId, type, noteText()));
        painted = "";
    }

    private boolean isDangerous(MailType type) {
        return type == MailType.DECLARE_WAR || type == MailType.BETRAY;
    }

    /**
     * 附庸区块的两个按钮都发同一封信 {@link MailType#RELEASE_VASSAL}：
     * 我是附庸 → 「请求解除」（发给宗主），我有附庸 → 「解放」（发给那个附庸）。
     *
     * <p>这是<b>请求信</b>，不是当场生效：对方接受才散伙，不打仗也不掉声望（item 208）。
     * 造反那条路留在写信区，照旧二次确认 + 扣声望。</p>
     */
    private void onVassalClicked(int otherPolityId) {
        if (otherPolityId <= 0) {
            return;
        }
        send(DiplomacyActionPayload.ofSend(otherPolityId, MailType.RELEASE_VASSAL, ""));
        painted = "";
    }

    private static void send(DiplomacyActionPayload payload) {
        PacketDistributor.sendToServer(payload);
    }

    // ------------------------------------------------------------------ 状态 → DOM

    private void paint() {
        if (document == null) {
            return;
        }
        DiplomacyViewPayload view = DiplomacyClientState.snapshot();
        MailLabeler labels = DiplomacyText.labeler();

        String[] inboxLines = new String[ROWS];
        String[] outboxLines = new String[ROWS];
        String[] targetLines = new String[ROWS];
        String[] allianceLines = new String[ALLIANCE_ROWS];
        String[] truceLines = new String[TRUCE_ROWS];
        Arrays.fill(inboxLines, "");
        Arrays.fill(outboxLines, "");
        Arrays.fill(targetLines, "");
        Arrays.fill(allianceLines, "");
        Arrays.fill(truceLines, "");
        Arrays.fill(inboxIds, 0L);
        Arrays.fill(outboxIds, 0L);
        Arrays.fill(targetIds, 0);
        Arrays.fill(targetRows, null);
        boolean[] inboxButtons = new boolean[ROWS];
        boolean pendingAlliance = false;

        /** 收件箱这一行要不要摆「接受 / 拒绝」：威胁类不摆。 */
        boolean[] inboxReplies = new boolean[ROWS];

        String dayText;
        String pendingText;
        String roleText;
        String messageText;
        boolean confirming = false;
        String confirmText = "";
        String[] vassalLines = new String[VASSAL_ROWS];
        int[] allianceLevels = new int[ALLIANCE_ROWS];
        Arrays.fill(vassalLines, "");
        Arrays.fill(vassalIds, 0);
        overlordId = 0;
        String vassalSelfLine = "";

        if (view == null || view.polityId() <= 0) {
            dayText = text(view == null ? "worldbox.diplomacy.no_view" : "worldbox.diplomacy.no_game");
            pendingText = "";
            roleText = "";
            messageText = view == null ? text("worldbox.diplomacy.no_view") : view.message();
            diagVassals = "-";
            diagSuzerain = "-";
        } else {
            dayText = text("worldbox.diplomacy.day", view.day());
            pendingText = view.pendingInbox() == 0 ? text("worldbox.diplomacy.pending_none")
                    : text("worldbox.diplomacy.pending_some", view.pendingInbox());
            roleText = view.canControl()
                    ? text("worldbox.diplomacy.role_host")
                    : text("worldbox.diplomacy.role_player");
            messageText = view.message() == null || view.message().isBlank() ? "-" : view.message();

            List<DiplomacyViewPayload.MailView> inbox = view.inbox();
            for (int i = 0; i < Math.min(inbox.size(), ROWS); i++) {
                DiplomacyViewPayload.MailView mail = inbox.get(i);
                inboxIds[i] = mail.id();
                inboxLines[i] = MailDigest.line(mail, labels);
                inboxButtons[i] = mail.statusOrdinal() == MailStatus.PENDING.ordinal();
                pendingAlliance |= inboxButtons[i] && mail.typeOrdinal() == MailType.ALLIANCE.ordinal();
                // 威胁 = 对方拿条件来压你：摆出「接受」等于替玩家认了对方的条件，
                // 所以只留反提（用玩家自己选的事项回一封信）。
                inboxReplies[i] = inboxButtons[i]
                        && mail.typeOrdinal() != MailType.THREAT.ordinal();
            }
            List<DiplomacyViewPayload.MailView> outbox = view.outbox();
            for (int i = 0; i < Math.min(outbox.size(), ROWS); i++) {
                DiplomacyViewPayload.MailView mail = outbox.get(i);
                outboxIds[i] = mail.id();
                outboxLines[i] = MailDigest.outline(mail, labels);
            }
            List<DiplomacyViewPayload.AllianceView> alliances = view.alliances();
            for (int i = 0; i < Math.min(alliances.size(), ALLIANCE_ROWS); i++) {
                DiplomacyViewPayload.AllianceView alliance = alliances.get(i);
                allianceLevels[i] = alliance.level();
                allianceLines[i] = text("worldbox.diplomacy.alliance.row", alliance.name(),
                        alliance.level(), String.join("、", alliance.members()));
            }
            List<String> truces = view.truces();
            for (int i = 0; i < Math.min(truces.size(), TRUCE_ROWS); i++) {
                truceLines[i] = truces.get(i);
            }
            List<DiplomacyViewPayload.TargetView> targets = view.targets();
            for (int i = 0; i < Math.min(targets.size(), ROWS); i++) {
                targetIds[i] = targets.get(i).polityId();
                targetRows[i] = targets.get(i);
                targetLines[i] = targetLine(targets.get(i));
            }
            DiplomacyViewPayload.VassalView overlord = view.overlord();
            overlordId = overlord.present() ? overlord.polityId() : 0;
            vassalSelfLine = overlord.present()
                    ? text("worldbox.diplomacy.vassal.self", overlord.name(),
                            overlord.troops(), tributeDaysText(overlord.daysUntilTribute()),
                            overlord.tributeTroops())
                    : text("worldbox.diplomacy.vassal.none");
            for (int i = 0; i < Math.min(view.vassals().size(), VASSAL_ROWS); i++) {
                DiplomacyViewPayload.VassalView vassal = view.vassals().get(i);
                vassalIds[i] = vassal.polityId();
                vassalLines[i] = text("worldbox.diplomacy.vassal.row", vassal.name(),
                        vassal.troops(), vassal.cities(), tributeDaysText(vassal.daysUntilTribute()),
                        vassal.tributeTroops());
            }
            // 诊断行只报名字（语言无关），别把整句描述塞进日志。
            diagVassals = view.vassals().isEmpty() ? "-"
                    : String.join(",", view.vassals().stream()
                            .limit(VASSAL_ROWS)
                            .map(DiplomacyViewPayload.VassalView::name)
                            .toList());
            diagSuzerain = overlord.present() ? overlord.name() : "-";

            MailType type = selectedType();
            if (pickedTargetId > 0 && Arrays.stream(targetIds).noneMatch(id -> id == pickedTargetId)) {
                pickedTargetId = 0;
                confirmSince = Long.MIN_VALUE;
            }
            if (isDangerous(type) && isConfirming()) {
                confirming = true;
                confirmText = text("worldbox.diplomacy.confirm_again", DiplomacyText.kind(type));
            }
        }

        String signature = signature(dayText, pendingText, roleText, messageText, inboxLines,
                outboxLines, targetLines, allianceLines, truceLines, confirming, confirmText, view,
                vassalSelfLine, vassalLines);
        if (signature.equals(painted)) {
            return;
        }
        painted = signature;

        setText("ui-day", dayText);
        setText("ui-pending", pendingText);
        setText("ui-role", roleText);
        boolean joined = view != null && view.polityId() > 0;
        setRow("ui-pending", joined, "inline");
        setRow("ui-role", joined, "inline");
        setRow("diplomacy-guide", !joined && view != null, "block");
        setRow("diplomacy-body", joined);
        if (!joined) {
            pickedTargetId = 0;
            confirmSince = Long.MIN_VALUE;
        }
        for (String name : SECTIONS) {
            boolean active = section.equals(name);
            setRow("letter-sheet-" + name, active);
            setButtonClass("letter-tab-" + name, text("worldbox.diplomacy.tab." + name),
                    active ? "wb-btn wb-btn-on" : "wb-btn", joined);
        }
        boolean drafting = pickedTargetId > 0;
        setRow("letter-recipients", !drafting);
        setRow("letter-draft", drafting);
        if (drafting) {
            for (var target : targetRows) {
                if (target != null && target.polityId() == pickedTargetId) {
                    setText("letter-name", target.name());
                    break;
                }
            }
        }
        Element address = document.getElementById("input-target");
        if (address != null) {
            address.setDisabled(true);
            address.setValue(pickedTargetId > 0 ? String.valueOf(pickedTargetId) : "");
        }
        setText("ui-msg", messageText);
        setRow("ui-msg", messageText != null && !messageText.isBlank() && !"-".equals(messageText), "block");
        setText("ui-type", selectedType() == null ? "-" : DiplomacyText.kind(selectedType()));

        for (int i = 0; i < ROWS; i++) {
            boolean inboxRow = inboxLines[i] != null && !inboxLines[i].isEmpty();
            setRow("inbox-row-" + i, inboxRow);
            setText("inbox-line-" + i, inboxLines[i]);
            setButton("inbox-accept-" + i, inboxReplies[i]);
            setButton("inbox-reject-" + i, inboxReplies[i]);
            setButton("inbox-counter-" + i, inboxButtons[i]);

            boolean outboxRow = !outboxLines[i].isEmpty();
            setRow("outbox-row-" + i, outboxRow);
            setText("outbox-line-" + i, outboxLines[i]);
        }
        for (int i = 0; i < ALLIANCE_ROWS; i++) {
            String line = allianceLines[i];
            // 「这一级的加成没做」不是「同盟整体没做」：5 级以下只有兵力上限/塔上限这两项
            // 还没实现（见 AllianceBonuses#hasImplementedEffect），行尾那句必须读成「本级加成」。
            if (!line.isEmpty() && allianceLevels[i] > 0
                    && !AllianceBonuses.forLevel(allianceLevels[i]).hasImplementedEffect()) {
                line = line + " · " + text("worldbox.diplomacy.alliance.na");
            }
            setText("alliance-line-" + i, line);
            // 显隐切整行（行 = 行首握手图标 + 文字）：只切文字那一半会把孤零零的图标留在面板上。
            setRow("alliance-row-" + i, !line.isEmpty(), "flex");
        }
        for (int i = 0; i < TRUCE_ROWS; i++) {
            setText("truce-line-" + i, truceLines[i]);
            setRow("truce-line-" + i, !truceLines[i].isEmpty(), "block");
        }
        for (int i = 0; i < ROWS; i++) {
            Element choice = document.getElementById("target-line-" + i);
            if (choice != null) {
                String classes = targetIds[i] > 0 && targetIds[i] == pickedTargetId
                        ? "wb-hint wb-letter-choice wb-picked" : "wb-hint wb-letter-choice";
                if (!classes.equals(choice.getClassName())) choice.setClassName(classes);
            }
            setText("target-line-" + i, targetLines[i]);
            setRow("target-line-" + i, !targetLines[i].isEmpty(), "block");
        }

        MailType[] kinds = MailType.values();
        MailType current = selectedType();
        String allianceTerms = text("worldbox.diplomacy.alliance.war_terms", SimRules.ALLY_WAR_FOLLOW_MIN_LEVEL);
        setText("inbox-alliance-terms", allianceTerms);
        setRow("inbox-alliance-terms", pendingAlliance
                || current == MailType.ALLIANCE && joined && view.pendingInbox() > 0, "block");
        setText("compose-alliance-terms", allianceTerms);
        setRow("compose-alliance-terms", current == MailType.ALLIANCE, "block");
        for (int i = 0; i < kinds.length; i++) {
            // 选中态靠 baseClass 传进去：setButtonClass 是拿整串类名比对的，事后追加不生效。
            setButtonClass("type-row-" + i, DiplomacyText.kind(kinds[i]),
                    kinds[i] == current ? "wb-btn wb-btn-mini wb-btn-on" : "wb-btn wb-btn-mini", true);
        }

        // 各栏行数：空栏占位与诊断行共用（item 216 打回：空栏不许留一片空白）。
        diagInbox = (int) Arrays.stream(inboxLines).filter(line -> line != null && !line.isEmpty()).count();
        diagOutbox = (int) Arrays.stream(outboxLines).filter(line -> !line.isEmpty()).count();
        diagAlliances = (int) Arrays.stream(allianceLines).filter(line -> !line.isEmpty()).count();
        diagTruces = (int) Arrays.stream(truceLines).filter(line -> !line.isEmpty()).count();
        diagTargets = (int) Arrays.stream(targetLines).filter(line -> !line.isEmpty()).count();
        setRow("inbox-empty", diagInbox == 0, "flex");
        setRow("outbox-empty", diagOutbox == 0, "flex");
        Element mail = document.getElementById("letter-sheet-mail");
        if (mail != null) {
            if (diagInbox == 0 && diagOutbox == 0) mail.getClassList().add("wb-empty-mail");
            else mail.getClassList().remove("wb-empty-mail");
        }
        setRow("alliance-empty", diagAlliances == 0, "block");
        setRow("truce-empty", diagTruces == 0, "block");
        setRow("targets-empty", diagTargets == 0, "block");

        // 附庸区块：我是谁的附庸（宗主行 + 请求解除按钮）、我名下的附庸（每行 + 解放按钮）
        setText("vassal-self", vassalSelfLine);
        setRow("vassal-request", overlordId > 0);
        setRow("vassal-hint", overlordId > 0 || (joined && !view.vassals().isEmpty()), "block");
        setButton("vassal-request", overlordId > 0);
        for (int i = 0; i < VASSAL_ROWS; i++) {
            boolean rowVisible = vassalLines[i] != null && !vassalLines[i].isEmpty();
            setRow("vassal-row-" + i, rowVisible);
            setText("vassal-line-" + i, vassalLines[i]);
            setButton("vassal-free-" + i, rowVisible);
        }

        // 两个输入框的内容归玩家：这里不回写，免得把正在打的字冲掉。
        if (confirming) {
            setButtonClass("ui-send", confirmText, "wb-btn wb-btn-bad", true);
        } else {
            setButtonClass("ui-send", text("worldbox.diplomacy.send"), "wb-btn wb-btn-ok", true);
        }
    }

    private boolean isConfirming() {
        return confirmSince != Long.MIN_VALUE
                && gameTime() - confirmSince <= CONFIRM_WINDOW_TICKS;
    }

    /** 距下次上缴的天数；负数是「还没排上 / 不再是附庸」，界面显示成破折号。 */
    private static String tributeDaysText(int days) {
        return days < 0 ? "-" : Integer.toString(days);
    }

    private String signature(String dayText, String pendingText, String roleText, String messageText,
                             String[] inboxLines, String[] outboxLines, String[] targetLines,
                             String[] allianceLines, String[] truceLines, boolean confirming,
                             String confirmText, DiplomacyViewPayload view,
                             String vassalSelfLine, String[] vassalLines) {
        StringBuilder out = new StringBuilder();
        out.append(dayText).append('|').append(pendingText).append('|').append(roleText)
                .append('|').append(messageText).append('|').append(typeIndex).append('|')
                .append(confirming).append('|').append(confirmText).append('|');
        if (view == null) {
            out.append("no-view");
            return out.toString();
        }
        out.append(view.polityId()).append('|').append(view.day()).append('|').append(view.pendingInbox())
                .append('|').append(view.canControl()).append('|');
        for (String line : inboxLines) {
            out.append(line).append(';');
        }
        for (String line : outboxLines) {
            out.append(line).append(';');
        }
        for (String line : targetLines) {
            out.append(line).append(';');
        }
        for (String line : allianceLines) {
            out.append(line).append(';');
        }
        for (String line : truceLines) {
            out.append(line).append(';');
        }
        out.append(vassalSelfLine).append('|').append(overlordId).append('|');
        for (String line : vassalLines) {
            out.append(line).append(';');
        }
        return out.toString();
    }

    // ------------------------------------------------------------------ DOM 小工具

    /** 界面文案一律走语言键（{@code assets/worldbox/lang/*.json}），页面里不写死中文。 */
    private static String text(String key, Object... args) {
        return Component.translatable(key, args).getString();
    }

    private void setText(String id, String text) {
        Element element = document == null ? null : document.getElementById(id);
        if (element == null) {
            return;
        }
        String next = text == null ? "" : text;
        if (!next.equals(element.getTextContent())) {
            element.setTextContent(next);
        }
    }

    /** 固定行池显隐：沿用 hud.css 的 .wb-diplo-row 布局，不用动态建 DOM。 */
    private void setRow(String id, boolean visible) {
        setRow(id, visible, "flex");
    }

    private void setRow(String id, boolean visible, String display) {
        Element element = document == null ? null : document.getElementById(id);
        if (element == null) {
            return;
        }
        element.setInlineStyleProperty("display", visible ? display : "none");
    }

    // ------------------------------------------------------------------ 云端判据的读数

    private Element.DOMRect rectOf(String id) {
        Element element = document == null ? null : document.getElementById(id);
        return element == null ? null : element.getBoundingClientRect();
    }

    /**
     * 打一行面板读数，给云端画面判据用（判据抓这行、断言名字与行数，不靠肉眼看图）：
     * {@code [diplo-panel] 附庸=名字1,名字2 宗主=- 目标行数=N 联盟行数=N 附庸行y= 附庸行高= 宗主行y= 宗主行高= 屏高=}。
     *
     * <p>{@code 宗主} 是<b>语言无关</b>的记号（独立国是 {@code -}，否则是宗主名字）：界面那句
     * 「独立 / Independent」跟着客户端语言走，判据拿它当断言值会在英文客户端上假红。</p>
     *
     * <p><b>为什么还要打坐标</b>：{@code 附庸=乙国,丙国} 只证明数据有，不证明玩家看得见 ——
     * 2026-12-11 云端就出现过「读数全对、那两栏被面板底边裁掉」的假绿。判据拿
     * {@code 行y + 行高 <= 屏高} 断言「真的落在屏幕内」，坐标与屏高都是 GUI 逻辑 px
     * （同 {@link #applyViewportBudget}）。</p>
     *
     * <p>附庸块是 item 208（#98）做的，这里的行 y 读的是它的节点 {@code vassal-line-0}
     * 与宗主行 {@code vassal-self}；item 216 原来那份顶部两栏已让位（见 PR #96）。</p>
     */
    private void logPanelDiagnostic() {
        if (document == null || document.isDisposed()) {
            return;
        }
        Size size = document.getViewportSize();
        int screenHeight = size == null ? 0 : (int) Math.round(size.height());
        int vassalY = rowY("vassal-line-0");
        int vassalH = rowHeight("vassal-line-0");
        int suzerainY = rowY("vassal-self");
        int suzerainH = rowHeight("vassal-self");
        String line = "[diplo-panel] 附庸=" + diagVassals + " 宗主=" + diagSuzerain
                + " 目标行数=" + diagTargets + " 联盟行数=" + diagAlliances
                + " 附庸行y=" + vassalY + " 附庸行高=" + vassalH
                + " 宗主行y=" + suzerainY + " 宗主行高=" + suzerainH
                + " 附庸文本=" + blankAsDash(textOf("vassal-line-0"))
                + " 附庸占位=" + (hasPlaceholderTrace(textOf("vassal-line-0")) ? "yes" : "no")
                + " 屏高=" + screenHeight;
        if (line.equals(diagDump)) {
            return;
        }
        diagDump = line;
        LOGGER.info(line);
    }

    private int rowY(String id) {
        Element.DOMRect rect = rectOf(id);
        return rect == null ? -1 : (int) Math.round(rect.y);
    }

    private int rowHeight(String id) {
        Element.DOMRect rect = rectOf(id);
        return rect == null ? 0 : (int) Math.round(rect.height);
    }

    private String textOf(String id) {
        Element element = document == null ? null : document.getElementById(id);
        return element == null || element.getTextContent() == null ? "" : element.getTextContent().trim();
    }

    private static String blankAsDash(String value) {
        return value == null || value.isBlank() ? "-" : value.replace(' ', '_');
    }

    /**
     * 附庸行文本里有没有「空参数痕迹」：未替换的 {@code %s} 占位符，或「距下次上缴 - 天」里的空日数。
     * 门禁据此断言附庸行不是空壳（真实兵/城/天数/已上缴兵都填上了）。
     */
    private static boolean hasPlaceholderTrace(String text) {
        if (text == null) {
            return false;
        }
        return text.contains("%s") || text.contains(" - ");
    }

    /**
     * 标签列宽按**实测字宽**内联下发，不吃 CSS 里写死的 40px。
     *
     * <p>hud.css 的 {@code .wb-key { width: 40px }} 是给短的「寄给 / 事项 / 附言」定的；英文标签
     * 比 40px 宽时会被省略号切掉（item 216 打回的第一处）。这里对每个 {@code .wb-key} 单独取
     * 「这句字实际要多宽」，四舍五入 +1 写进内联 {@code width}：标签永远完整，短标签也不会被无故拉宽。</p>
     *
     * <p>只在宽度变了才写：写内联样式会作废样式缓存、下一个 tick 重排。</p>
     */
    private void applyLabelWidths() {
        if (document == null || document.isDisposed()) {
            return;
        }
        for (String id : LABEL_IDS) {
            Element element = document.getElementById(id);
            if (element == null || !isKeyLabel(element)) {
                continue;
            }
            String content = labelText(element);
            int width = (int) Math.ceil(SetupPresets.textWidth(content, LABEL_FONT_PX)) + 1;
            Integer applied = labelWidths.get(id);
            if (applied != null && applied == width) {
                continue;
            }
            labelWidths.put(id, width);
            element.setInlineStyleProperty("width", width + "px");
        }
    }

    private void layoutHeader() {
        if (document == null || document.isDisposed()) return;
        Element title = document.getElementById("label-title");
        Element keys = document.getElementById("ui-keyhint");
        if (title == null || keys == null || title.parentElement == null) return;
        String label = text("worldbox.diplomacy.title");
        setText("label-title", label);
        setText("ui-keyhint", keyHint());
        var line = title.parentElement.getBoundingClientRect();
        if (line == null || line.width <= 0) return;
        var header = DiplomacyPanelBudget.header(line.width, label);
        setWidth(title, header.title());
        setWidth(keys, header.keys());
    }

    private static void setWidth(Element element, int width) {
        String value = width + "px";
        if (!value.equals(element.getInlineStylePropertyValue("width"))) {
            element.setInlineStyleProperty("width", value);
        }
    }

    private static boolean isKeyLabel(Element element) {
        String className = element.getClassName();
        return className != null && className.contains("wb-key");
    }

    /**
     * 每个栏位标签一行几何读数，给云端判据断言「没被截断」：
     * {@code [diplo-label] 栏位=label-inbox 渲染宽=101.0 允许宽=192.5 截断=no 文本=What others did to me}。
     *
     * <p><b>为什么不拿「文本里出现过某标签」当判据</b>：文本一直在 DOM 里，被省略号切掉时它也照样
     * 「出现过」。这里量的是<b>这句字要多宽</b>（与 AUI 同一条尺子，见 {@link SetupPresets#textWidth}）
     * 与<b>布局实际给了多宽</b>（元素的 bounding rect），前者大于后者就是被裁，跟语言无关。</p>
     */
    private void logLabelFit() {
        if (document == null || document.isDisposed()) {
            return;
        }
        StringBuilder out = new StringBuilder();
        for (String id : LABEL_IDS) {
            Element element = document.getElementById(id);
            if (element == null) {
                out.append("[diplo-label] 栏位=").append(id)
                        .append(" 渲染宽=- 允许宽=- 截断=yes 文本=(元素缺失)").append('\n');
                continue;
            }
            Element.DOMRect rect = element.getBoundingClientRect();
            String content = labelText(element);
            double need = "label-title".equals(id) ? SetupPresets.boldWidth(content, DiplomacyPanelBudget.TITLE_PX)
                    : labelNeedWidth(element, content);
            double box = rect == null ? 0 : rect.width;
            boolean clipped = rect == null || need > box + 0.5;
            out.append("[diplo-label] 栏位=").append(id)
                    .append(" 渲染宽=").append(oneDecimal(need))
                    .append(" 允许宽=").append(oneDecimal(box))
                    .append(" 截断=").append(clipped ? "yes" : "no")
                    .append(" 文本=").append(content)
                    .append('\n');
        }
        String dump = out.toString().stripTrailing();
        if (dump.equals(labelDump)) {
            return;
        }
        labelDump = dump;
        for (String line : dump.split("\n")) {
            LOGGER.info(line);
        }
    }

    /**
     * 把面板里的提示行 / 联盟行按各自的**可用宽**预先折好，用 {@code \n} 连起来下发。
     *
     * <p>为什么在 Java 里折：{@code .wb-hint} 的 {@code white-space} 已改成 {@code pre-wrap}，
     * AUI 会把 {@code \n} 当硬换行（{@code style/Text.java wrapUncached} 先 {@code splitLines}），
     * 所以下发几行它就画几行，不再靠省略号。</p>
     *
     * <p><b>折宽必须由一个稳定基准算出来</b>（{@link #stableWrapWidth}）：只读父容器的布局宽与
     * 本行的 padding / border，跟本行自己这一 tick 渲染成多宽无关。曾经拿「本行的盒宽」当折宽，
     * 而 {@code .wb-hint} 是 {@code flex:0 1 auto}（盒宽 = min(内容最宽行, 可用宽)），于是每 tick
     * 的折宽就等于上一 tick 的最宽行，正反馈收缩 172.2 → 163.2 → … → 125.1，最后一行只剩一个字。
     * 基准换成布局量之后这条环从根上断了，不靠任何兜底。</p>
     *
     * <p>折行用 {@link #wrapLines}：汉字串不可分，国家名不会被劈成两半。</p>
     *
     * <p>幂等：已经带 {@code \n} 的文本再折一遍，每段都装得下，结果不变。</p>
     */
    private void wrapHintText() {
        if (document == null || document.isDisposed()) {
            return;
        }
        // getElementsByClassName 可能是活列表，先拷一份再改文本。
        List<Element> hints = new ArrayList<>(document.getElementsByClassName(HINT_CLASS));
        for (Element element : hints) {
            if (element == null || !element.isVisible) {
                continue;
            }
            Element.DOMRect rect = element.getBoundingClientRect();
            if (rect == null || rect.width <= 0) {
                continue; // 还没布局 / 隐藏的空占位
            }
            String content = textOf(element);
            if (content == null || content.isEmpty()) {
                continue;
            }
            // 折宽只取布局决定的量：父容器内容右缘 − 本行内容左缘。别用本行盒宽 ——
            // .wb-hint 是 flex:0 1 auto，盒宽就是上一 tick 折出来的最宽行，拿它当折宽会逐 tick 收缩。
            int wrapWidth = stableWrapWidth(element, rect);
            if (wrapWidth <= 0) {
                continue; // 父容器还没布局、量不到基准：这一 tick 不折，也不退回盒宽（否则环又回来了）
            }
            List<String> lines = wrapLines(content, wrapWidth);
            if (lines.size() <= 1) {
                continue; // 一行装得下，不动
            }
            String next = String.join("\n", lines);
            if (!next.equals(content)) {
                element.setTextContent(next);
            }
        }
    }

    /**
     * 这一行提示的稳定折宽：{@code 父容器的内容右缘 − 本行的内容左缘}。
     *
     * <p>两项都是布局算出来的，跟本行自己这一 tick 渲染成多宽无关 —— 这就是「稳定基准」的全部含义。
     * {@code .wb-hint} 的盒宽是 {@code min(内容最宽行, 可用宽)}，把盒宽当折宽，折窄之后下个 tick
     * 的盒宽只会更窄，于是每 tick 正反馈一次。</p>
     *
     * <p>父容器还没布局盒时返回 0：调用方应当<b>跳过折行</b>，不要退回盒宽。</p>
     */
    private static int stableWrapWidth(Element element, Element.DOMRect rect) {
        Element parent = element == null ? null : element.parentElement;
        if (parent == null || rect == null || parent.getBoundingClientRect() == null) {
            return 0;
        }
        Element.DOMRect parentRect = parent.getBoundingClientRect();
        Box parentBox = Box.of(parent);
        Box selfBox = Box.of(element);
        double parentContentRight =
                parentRect.x + parentRect.width - parentBox.getBorderRight() - parentBox.getPaddingRight();
        double selfContentLeft = rect.x + selfBox.getBorderLeft() + selfBox.getPaddingLeft();
        return (int) Math.floor(parentContentRight - selfContentLeft);
    }

    /**
     * 按 {@code maxWidth} 折行，但**不把一个汉字词劈成两半**。
     *
     * <p>{@link TextWrap} 在任意两个汉字之间都允许断行（{@code isBreakAfter} 对汉字返回真），
     * 折窄了就会出现 {@code 乙} / {@code 国} 各占一行、{@code 、} 独占一行。这里先把段落切成
     * 不可分的**原子**（一串汉字、一个西文单词、挂在词尾的标点与空白），再按宽度贪心装行；
     * 单个原子比整行还宽时才退回 {@link TextWrap} 按字符硬断，保证不死循环、不丢字。</p>
     *
     * <p>只插入行边界、不删字符；幂等：已带 {@code \n} 的文本再折一遍结果不变。</p>
     */
    private static List<String> wrapLines(String text, int maxWidth) {
        List<String> lines = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            return lines;
        }
        int start = 0;
        while (true) {
            int newline = text.indexOf('\n', start);
            String paragraph = newline < 0 ? text.substring(start) : text.substring(start, newline);
            wrapParagraph(paragraph, maxWidth, lines);
            if (newline < 0) {
                return lines;
            }
            start = newline + 1;
        }
    }

    /** 折一个不含 {@code \n} 的段落：按原子贪心装行，装不下的原子再按字符硬断。 */
    private static void wrapParagraph(String paragraph, int maxWidth, List<String> lines) {
        if (paragraph.isEmpty()) {
            lines.add("");
            return;
        }
        StringBuilder line = new StringBuilder();
        for (String atom : wrapAtoms(paragraph)) {
            if (line.length() > 0 && SetupPresets.textWidth(line.toString() + atom, HINT_FONT_PX) <= maxWidth) {
                line.append(atom);
                continue;
            }
            if (line.length() > 0) {
                lines.add(line.toString());
                line.setLength(0);
            }
            if (SetupPresets.textWidth(atom, HINT_FONT_PX) <= maxWidth) {
                line.append(atom);
            } else {
                lines.addAll(TextWrap.wrap(atom, maxWidth, hintMeasure));
            }
        }
        if (line.length() > 0) {
            lines.add(line.toString());
        }
    }

    /**
     * 把一段不含 {@code \n} 的文字切成不可分原子。
     *
     * <p>一串汉字是一个原子，紧跟其后的中日韩标点挂在它尾巴上，行首才不会出现标点；一段非空白、
     * 非汉字的连续字（西文单词、数字、括号）是一个原子；空白挂在<b>前</b>一个原子尾巴上
     * （行末的空白看不见，行首的空白会缩进）。</p>
     */
    private static List<String> wrapAtoms(String paragraph) {
        List<String> atoms = new ArrayList<>();
        int length = paragraph.length();
        int index = 0;
        while (index < length) {
            int start = index;
            char first = paragraph.charAt(index);
            if (Character.isWhitespace(first)) {
                while (index < length && Character.isWhitespace(paragraph.charAt(index))) {
                    index++;
                }
            } else if (isHan(first)) {
                while (index < length && isHan(paragraph.charAt(index))) {
                    index++;
                }
                while (index < length && isHanPunct(paragraph.charAt(index))) {
                    index++;
                }
            } else {
                while (index < length) {
                    char current = paragraph.charAt(index);
                    if (Character.isWhitespace(current) || isHan(current)) {
                        break;
                    }
                    index++;
                }
            }
            String atom = paragraph.substring(start, index);
            if (Character.isWhitespace(first) && !atoms.isEmpty()) {
                int last = atoms.size() - 1;
                atoms.set(last, atoms.get(last) + atom);
            } else {
                atoms.add(atom);
            }
        }
        return atoms;
    }

    private static boolean isHan(char c) {
        return Character.UnicodeScript.of(c) == Character.UnicodeScript.HAN;
    }

    /** 中日韩标点（{@code 、} U+3001 / {@code 。} U+3002 / 全角标点）：跟前面的字一起走，不单独起行。 */
    private static boolean isHanPunct(char c) {
        return (c >= '\u3000' && c <= '\u303f') || (c >= '\uff00' && c <= '\uffef');
    }


    /**
     * 面板里的提示行 / 联盟行各一行读数，给云端判据断言两件事：
     * <ol>
     *   <li><b>提示右缘不越面板右缘</b>：{@code 提示右缘 <= 面板右缘}；</li>
     *   <li><b>联盟行不被省略号截断</b>：折行后最宽那一行 {@code <= 允许宽}。</li>
     * </ol>
     *
     * <p><b>为什么是这两条</b>：{@code .wb-hint} 原来是 {@code white-space:nowrap; overflow:hidden;
     * text-overflow:ellipsis; flex:0 0 auto}，{@code flex-shrink:0} 让盒子按内容宽撑开、横向就越过面板右缘，
     * 同时 {@code nowrap} 让联盟这种长句被省略号吃掉。这两件在日志里都看不见（文本一直在 DOM 里），
     * 只能量几何：右缘比值、以及「这句字要多宽 vs 布局给了多宽」。</p>
     *
     * <p>宽度尺子用 {@link SetupPresets#textWidth}（与 AUI 同一把）；
     * 「该折几行 / 折完最宽行」用通用工具 {@link TextWrap}（与放置确认框、yumoai 提示同一份实现）；
     * 「实际渲染几行」问 AUI 自己（{@link #renderedLines}）。两者对照才判得出截断：
     * 一行装不下（{@code 渲染宽 > 允许宽}）而 AUI 又只画了 1 行，才是被省略号吃了。</p>
     */
    private void logHintFit() {
        if (document == null || document.isDisposed()) {
            return;
        }
        Element.DOMRect panel = rectOf("diplomacy");
        double panelRight = panel == null ? 0 : panel.x + panel.width;
        double panelBottom = panel == null ? 0 : panel.y + panel.height;
        StringBuilder out = new StringBuilder();
        int index = 0;
        for (Element element : document.getElementsByClassName(HINT_CLASS)) {
            if (isAllianceNode(element)) {
                continue; // 联盟行另行用 [diplo-alliance] 报，避免同一行两份读数
            }
            out.append(hintFitLine(element, index++, panelRight, panelBottom));
        }
        for (int i = 0; i < ALLIANCE_ROWS; i++) {
            out.append(allianceFitLine("alliance-line-" + i, panelBottom));
        }
        String dump = out.toString().stripTrailing();
        if (dump.equals(hintDump)) {
            return;
        }
        hintDump = dump;
        for (String line : dump.split("\n")) {
            LOGGER.info(line);
        }
    }

    /** 联盟行池的节点（{@code alliance-line-N}）：它们那一族由 {@code [diplo-alliance]} 单独报。 */
    private static boolean isAllianceNode(Element element) {
        String id = element == null ? null : element.getAttribute("id");
        return id != null && id.startsWith("alliance-line-");
    }

    /**
     * 这一行 AUI 到底渲染成了几行。
     *
     * <p><b>为什么不用自己的尺子算</b>：{@link TextWrap} 只算「按宽度该折几行」，它不知道
     * {@code white-space}。而 {@code .wb-hint} 原来是 {@code nowrap}：内容再长也只画 1 行、
     * 多出来的用省略号吃掉 —— 这种情况在「该折几行」里看不出来，必须问 AUI 自己。
     * {@code Text.wrap(Element)} 就是渲染器用的那一个（{@code style/Text.java:1017}），
     * 它按 {@code white-space} 决定要不要软折行：{@code nowrap} 时 {@code allowsSoftWrap} 为假，
     * 直接一行返回。所以这里的读数是真的画出来的行数。</p>
     *
     * @return 渲染行数；元素还没进渲染树（没有 RenderElement）时返回 0，表示「量不到，不参与断言」
     */
    private static int renderedLines(Element element) {
        if (element == null || element.getRenderer() == null) {
            return 0;
        }
        List<String> lines = com.sighs.apricityui.style.Text.wrap(element).lines();
        return lines == null ? 0 : lines.size();
    }

    /** 一行提示：右缘是否越过面板右缘 + 折行后最宽行是否超允许宽 + 折宽 / 上下缘（诊断用）。 */
    private String hintFitLine(Element element, int index, double panelRight, double panelBottom) {
        Element.DOMRect rect = element.getBoundingClientRect();
        if (rect == null || rect.width <= 0 || !element.isVisible) {
            return ""; // 隐藏 / 零宽（display:none 的空占位）不参与断言
        }
        String id = element.getAttribute("id");
        String name = id == null || id.isEmpty() ? "#hint" + index : id;
        String content = textOf(element);
        double box = rect.width;
        double need = SetupPresets.textWidth(content, HINT_FONT_PX);
        double right = rect.x + rect.width;
        boolean over = right > panelRight + 0.5;
        int rendered = renderedLines(element);
        // 折宽与折行用同一个稳定基准（同一 tick 里 wrapHintText 用的就是它），
        // 这样「该折行数 / 最宽行」说的就是真下发给 DOM 的那个结果。
        int fold = stableWrapWidth(element, rect);
        int foldWidth = fold > 0 ? fold : (int) Math.floor(box);
        int wouldWrap = wrappedLineCount(content, foldWidth);
        double widest = widestWrappedLine(content, foldWidth);
        // 折完每一行都同一个左边 x，所以「最宽那一行的右缘」就是各行右缘的上界。
        double lineRight = rect.x + widest;
        boolean lineOver = lineRight > panelRight + 0.5;
        // 只有「一行装不下、AUI 又确实只画了一行」才是被省略号吃了（截断）。
        boolean clipped = need > box + 0.5 && rendered <= 1;
        return "[diplo-hint] 名=" + name
                + " 渲染宽=" + oneDecimal(need)
                + " 允许宽=" + oneDecimal(box)
                + " 折宽=" + fold
                + " 提示右缘=" + oneDecimal(right)
                + " 面板右缘=" + oneDecimal(panelRight)
                + " 越界=" + (over ? "yes" : "no")
                + " 行右缘=" + oneDecimal(lineRight)
                + " 行越界=" + (lineOver ? "yes" : "no")
                + " 行顶=" + oneDecimal(rect.y)
                + " 行底=" + oneDecimal(rect.y + rect.height)
                + " 面板底=" + oneDecimal(panelBottom)
                + " 行数=" + rendered
                + " 该折行数=" + wouldWrap
                + " 最宽行=" + oneDecimal(widest)
                + " 截断=" + (clipped ? "yes" : "no")
                + " 空白=" + wrapWhiteSpace(element)
                + " AUI折宽=" + oneDecimal(auiWrapWidth(element))
                + " 文本=" + content
                + '\n';
    }
    /** 元素计算出的 {@code white-space}；量不到时返回 {@code ?}（诊断用，不参与断言）。 */
    private static String wrapWhiteSpace(Element element) {
        if (element == null || element.getRenderer() == null) {
            return "?";
        }
        com.sighs.apricityui.style.Style style = element.getComputedStyle();
        return style == null || style.whiteSpace == null ? "?" : style.whiteSpace;
    }

    /**
     * AUI 实际拿到的折行宽（{@code WrappedText.width()}）：这是它自己算出来的数字，不是我们重算的。
     * 它跟「允许宽」（元素盒宽）不一致，就说明折行时用的还是未收紧的宽，文字会在画的时候被裁掉。
     */
    private static double auiWrapWidth(Element element) {
        if (element == null || element.getRenderer() == null) {
            return 0;
        }
        com.sighs.apricityui.style.Text.WrappedText wrapped = com.sighs.apricityui.style.Text.wrap(element);
        return wrapped == null ? 0 : wrapped.width();
    }

    /** 按提示字号把文字折成几行（与 {@link #wrapHintText} 同一个折行器）。 */
    private static int wrappedLineCount(String text, int maxWidth) {
        return wrapLines(text, maxWidth).size();
    }

    /** 折完后最宽那一行的渲染宽（像素）。 */
    private static double widestWrappedLine(String text, int maxWidth) {
        double widest = 0;
        for (String line : wrapLines(text, maxWidth)) {
            widest = Math.max(widest, SetupPresets.textWidth(line, HINT_FONT_PX));
        }
        return widest;
    }
    /** 一行联盟行：AUI 渲染了几行 vs 该折几行（只画 1 行且装不下 = 被省略号吃了）。 */
    private String allianceFitLine(String id, double panelBottom) {
        Element element = document.getElementById(id);
        if (element == null) {
            return "";
        }
        Element.DOMRect rect = element.getBoundingClientRect();
        if (rect == null || rect.width <= 0) {
            return ""; // 空行（display:none）不参与断言
        }
        String content = textOf(element);
        if (content.isEmpty()) {
            return "";
        }
        double box = rect.width;
        double need = SetupPresets.textWidth(content, HINT_FONT_PX);
        int rendered = renderedLines(element);
        // 折宽同 hintFitLine：稳定基准，跟这一行自己渲染成多宽无关。
        int fold = stableWrapWidth(element, rect);
        int foldWidth = fold > 0 ? fold : (int) Math.floor(box);
        int wouldWrap = wrappedLineCount(content, foldWidth);
        double widest = widestWrappedLine(content, foldWidth);
        boolean clipped = rendered > 0 && need > box + 0.5 && rendered <= 1;
        return "[diplo-alliance] 行=" + id
                + " 渲染宽=" + oneDecimal(need)
                + " 允许宽=" + oneDecimal(box)
                + " 折宽=" + fold
                + " 行顶=" + oneDecimal(rect.y)
                + " 行底=" + oneDecimal(rect.y + rect.height)
                + " 面板底=" + oneDecimal(panelBottom)
                + " 行数=" + rendered
                + " 该折行数=" + wouldWrap
                + " 最宽行=" + oneDecimal(widest)
                + " 截断=" + (clipped ? "yes" : "no")
                + " 空白=" + wrapWhiteSpace(element)
                + " AUI折宽=" + oneDecimal(auiWrapWidth(element))
                + " 文本=" + content
                + '\n';
    }

    /**
     * 元素的**显示文字**（同 {@link #labelText} 的道理：AUI 的 {@code <translation>} 在 DOM 里留语言键）。
     */
    private String textOf(Element element) {
        String raw = element == null ? null : element.getTextContent();
        if (raw == null) {
            return "";
        }
        String trimmed = raw.trim();
        return trimmed.startsWith("worldbox.") ? text(trimmed).trim() : trimmed;
    }

    /** 这句标签实际要多宽。粗体标题比正体宽，按正体量会低估，这里补 6%（宁可误判也不敢漏判）。 */
    private static double labelNeedWidth(Element element, String content) {
        double width = SetupPresets.textWidth(content, LABEL_FONT_PX);
        String className = element.getClassName();
        if (className != null && className.contains("wb-title")) {
            width *= 1.06;
        }
        return width;
    }

    /**
     * 标签的**显示文字**。AUI 的 {@code <translation>} 子元素在 DOM 里留下的是语言键，
     * 屏幕上画的是它翻出来的那句 —— {@code getTextContent()} 拿到的是
     * {@code worldbox.diplomacy.inbox}，不是 {@code What others did to me}。
     *
     * <p>量宽必须量屏幕上那句：拿语言键量会把二十几个字符当成标签宽度，算出来的「允许宽」
     * 一路虚高，断言等于在自说自话（云端 run 48765908554 就是这么回事）。
     * 以 {@code worldbox.} 开头就按语言键翻一次，否则就是已经翻好的字面文案，直接用。</p>
     */
    private String labelText(Element element) {
        String raw = element == null ? null : element.getTextContent();
        if (raw == null) {
            return "";
        }
        String trimmed = raw.trim();
        return trimmed.startsWith("worldbox.") ? text(trimmed) : raw;
    }

    /**
     * 每一栏一行读数，给云端判据断言「空栏有占位」：
     * {@code [diplo-col] 栏=inbox 行数=0 空栏=暂无 y=130 行高=14 屏高=240 盒=30,260,385,28}。
     *
     * <p>有内容的栏只报 {@code 行数}；空栏额外报「占位行在屏幕上的位置」与盒（**物理像素**，
     * 已乘 guiScale），判据拿 {@code y + 行高 <= 屏高} 断言占位行在屏幕内，再把盒从面板帧里裁出来
     * 断言那块**不是纯背景色**（占位字真的画出来了，不是只在日志里写了「暂无」）。</p>
     */
    private void logEmptyColumns() {
        if (document == null || document.isDisposed()) {
            return;
        }
        Size size = document.getViewportSize();
        int screenHeight = size == null ? 0 : (int) Math.round(size.height());
        double scale = guiScale();
        int[] rows = {diagInbox, diagOutbox, diagAlliances, diagTruces, diagTargets};
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < EMPTY_NAMES.length; i++) {
            out.append("[diplo-col] 栏=").append(EMPTY_NAMES[i]).append(" 行数=").append(rows[i]);
            if (rows[i] != 0) {
                out.append('\n');
                continue;
            }
            Element.DOMRect rect = rectOf(EMPTY_IDS[i]);
            if (rect == null) {
                out.append(" 空栏=缺失 盒=missing").append('\n');
                continue;
            }
            int boxX = (int) Math.round(rect.x * scale);
            int boxY = (int) Math.round(rect.y * scale);
            int boxW = (int) Math.round(rect.width * scale);
            int boxH = (int) Math.round(Math.max(1, rect.height) * scale);
            out.append(" 空栏=暂无")
                    .append(" y=").append((int) Math.round(rect.y))
                    .append(" 行高=").append((int) Math.round(rect.height))
                    .append(" 屏高=").append(screenHeight)
                    .append(" 盒=").append(boxX).append(',').append(boxY)
                    .append(',').append(boxW).append(',').append(boxH)
                    .append('\n');
        }
        String dump = out.toString().stripTrailing();
        if (dump.equals(emptyDump)) {
            return;
        }
        emptyDump = dump;
        for (String line : dump.split("\n")) {
            LOGGER.info(line);
        }
    }

    /**
     * 写信对象一行的文字：<b>国名 · 立场 · 兵力</b>，已经是别人的附庸再加一句「附属于…」。
     *
     * <p>一个字都不写死（打回原因就是这里只剩国名）：文案走语言文件
     * {@code worldbox.diplomacy.target_row} / {@code …target_blocked}，立场走
     * {@code worldbox.diplomacy.stance.*}（这八个键早就在语言文件里，一直没人引用）。
     * 判据认的是 {@link DiplomacyViewPayload.StanceView#key}，跟语言无关，{@code zh_cn} /
     * {@code en_us} 下同一条断言都认。</p>
     */
    private static String targetLine(DiplomacyViewPayload.TargetView target) {
        // 行里必须带编号：目标只能从列表点选，玩家得看得出点的是几号。
        String label = text("worldbox.diplomacy.target_name_id", target.name(), target.polityId());
        String line = text("worldbox.diplomacy.target_row", label,
                text(target.stance().langKey()), target.troops(), target.cities());
        return line + suzerainSuffix(target);
    }

    /** 「已经是别人的附庸」那句尾巴；不是别人的附庸就是空字串（文案在语言文件里）。 */
    private static String suzerainSuffix(DiplomacyViewPayload.TargetView target) {
        if (target.suzerainPolityId() <= 0 || target.suzerainName().isBlank()) {
            return "";
        }
        return text("worldbox.diplomacy.target_blocked", target.suzerainName());
    }

    /**
     * 写信对象逐行读数（一行一条），给云端判据断言「字段真有、取值也对」：
     * {@code [diplo-target] 第=1 行=target-line-0 编号=2 立场=my_vassal 兵力=95 城=3 藩属=- 立场文本=我是其宗主 藩属文本=- 文本=…}。
     *
     * <p><b>为什么不能只报「目标行数=5」</b>：行数只证明有五个壳子，立场和兵力填没填、
     * 填得对不对它一个字都说不出来（打回时就是五个壳子里只有国名）。所以一行一条、字段各报一份：
     * {@code 立场}报语言键后半截（跨语言可断言），{@code 立场文本}报屏幕上真画出来的那几个字
     * （两个对不上 = 翻译键没解析），{@code 文本} 是这一行 **从 DOM 里读回来的** 原文
     * （不是我们算的那一份，判据拿它验「兵力、城、附庸那几句真的画在行里」）。</p>
     */
    private void logTargetRows() {
        if (document == null || document.isDisposed()) {
            return;
        }
        StringBuilder out = new StringBuilder();
        StringBuilder picks = new StringBuilder();
        for (int i = 0; i < ROWS; i++) {
            DiplomacyViewPayload.TargetView target = targetRows[i];
            if (target == null) {
                continue;
            }
            out.append("[diplo-target] 第=").append(i + 1)
                    .append(" 行=target-line-").append(i)
                    .append(" 编号=").append(target.polityId())
                    .append(" 名字=").append(blankAsDash(target.name()))
                    .append(" 立场=").append(target.stance().key)
                    .append(" 兵力=").append(target.troops())
                    .append(" 城=").append(target.cities())
                    .append(" 藩属=").append(target.suzerainPolityId() > 0
                            ? String.valueOf(target.suzerainPolityId()) : "-")
                    .append(" 立场文本=").append(blankAsDash(text(target.stance().langKey())))
                    .append(" 藩属文本=").append(blankAsDash(suzerainSuffix(target)))
                    .append(" 文本=").append(blankAsDash(textOf("target-line-" + i)))
                    .append('\n');
            // 可点目标行一条一行：判据要「点第 N 条 → 寄给第 N 条的编号」，所以序号和编号成对出现。
            picks.append("[target-pick] 序号=").append(i + 1)
                    .append(" 编号=").append(target.polityId())
                    .append(" 名字=").append(blankAsDash(target.name()))
                    .append('\n');
        }

        logPicks(picks.toString());
        String dump = out.toString().stripTrailing();
        if (dump.isEmpty() || dump.equals(targetDump)) {
            return;
        }
        targetDump = dump;
        for (String line : dump.split("\n")) {
            LOGGER.info(line);
        }
    }


    /** 目标列表逐行读数（点选判据用，第一次画出来就吐一次）。 */
    private void logPicks(String dump) {
        String text = dump.stripTrailing();
        if (text.isEmpty() || text.equals(targetPickDump)) {
            return;
        }
        targetPickDump = text;
        for (String line : text.split("\n")) {
            probeLog(line);
        }
    }

    /** 事项选信逐行读数：八种都在、每行带编号，外加「现在选的是哪一个」。 */
    private void logKindPick() {
        if (document == null || document.isDisposed()) {
            return;
        }
        MailType[] all = MailType.values();
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < all.length; i++) {
            out.append("[diplo-kind] 序号=").append(i + 1)
                    .append(" 行=type-row-").append(i)
                    .append(" 名字=").append(DiplomacyText.kind(all[i]))
                    .append('\n');
        }
        out.append("[diplo-kind] 当前=").append(selectedType() == null ? "-" : DiplomacyText.kind(selectedType()))
                .append(" 当前行=type-row-").append(typeIndex)
                .append('\n');
        logKindText(out.toString());
    }

    private void logKindText(String dump) {
        String text = dump.stripTrailing();
        if (text.isEmpty() || text.equals(kindDump)) {
            return;
        }
        kindDump = text;
        for (String line : text.split("\n")) {
            probeLog(line);
        }
    }

    /** 收件箱每行的按键读数：判据靠它区分「威胁那封不摆接受/拒绝」和「普通那封摆着」。 */
    private void logInboxKeys() {
        if (document == null || document.isDisposed()) {
            return;
        }
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < ROWS; i++) {
            if (inboxIds[i] <= 0) {
                continue;
            }
            out.append("[diplo-inbox] 行=").append(i + 1)
                    .append(" 事项=").append(inboxKindKey(i))
                    .append(" 接受键=").append(isClickable("inbox-accept-" + i))
                    .append(" 拒绝键=").append(isClickable("inbox-reject-" + i))
                    .append(" 反提键=").append(isClickable("inbox-counter-" + i))
                    .append(" 编号=").append(inboxIds[i])
                    .append('\n');
        }
        String text = out.toString().stripTrailing();
        if (text.isEmpty() || text.equals(inboxKeyDump)) {
            return;
        }
        inboxKeyDump = text;
        for (String line : text.split("\n")) {
            probeLog(line);
        }
    }
    /** 发件箱每行的读数：场景靠它拿到玩家刚发出去那封信的编号。 */
    private void logOutboxKeys() {
        if (document == null || document.isDisposed()) {
            return;
        }
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < ROWS; i++) {
            if (outboxIds[i] <= 0) {
                continue;
            }
            out.append("[diplo-outbox] 行=").append(i + 1)
                    .append(" 编号=").append(outboxIds[i])
                    .append('\n');
        }
        String text = out.toString().stripTrailing();
        if (text.isEmpty() || text.equals(outboxKeyDump)) {
            return;
        }
        outboxKeyDump = text;
        for (String line : text.split("\n")) {
            probeLog(line);
        }
    }

    /** 这一行那封信的事项键名（跨语言可断言，不带中文）。 */
    private String inboxKindKey(int row) {
        DiplomacyViewPayload view = DiplomacyClientState.snapshot();
        if (view == null) {
            return "-";
        }
        List<DiplomacyViewPayload.MailView> inbox = view.inbox();
        if (row < 0 || row >= inbox.size()) {
            return "-";
        }
        int ordinal = inbox.get(row).typeOrdinal();
        MailType[] all = MailType.values();
        return ordinal >= 0 && ordinal < all.length ? all[ordinal].name().toLowerCase(Locale.ROOT) : "-";
    }

    /** 这个 id 的按键此刻是不是真的可点（在命中盒里 = 有框、且没被置灰）。 */
    private boolean isClickable(String id) {
        for (SetupHitTest.Box box : hitBoxes()) {
            if (box.id().equals(id)) {
                return true;
            }
        }
        return false;
    }

    private static void probeLog(String line) {
        LOGGER.info(line);
    }

    /**
     * 「联盟栏够得着」自测（打回现象：第二条联盟行被面板底边横着切一半）。
     *
     * <p><b>为什么不能只说「.wb-diplo 是滚动容器」</b>：{@code overflow-y:auto} 只是页面里写着的一句话，
     * 跟「玩家真的滚得到」是两件事：没溢出、溢出得不够、溢出被别的容器吃掉，写着 auto 一样够不着。
     * 所以这里做实事：读端口高/内容高 → 把 {@code scrollTop} 推到底 → 等 AUI 缓动停住 →
     * 读回滚了多少、顶行文字、第二条联盟行滚动前后的上下缘 → 最后滚回 0 让画面恢复原样。</p>
     *
     * <p><b>「停住」不拿滚动目标算</b>：{@code getTargetScrollTop()} 是下发那一刻按当时内容高度夹过
     * 的值，内容一涨一缩它就偏离真上限（云端实测停在 288.0、目标报 296.4）。真上限取
     * {@code scrollHeight - 视口高}，与 {@code ScrollModel} 自己用的一致。</p>
     *
     * <p><b>「停住」只认到底</b>：缓动逐渲染帧走（{@code stepRender}），tick 比帧快很多，云端实测
     * 每 3~4 个 tick 才走一帧、一帧正好 0.2（296.4 → 59.3），相邻两个 tick 常读到同一个值，
     * 拿「两帧不变」当停住会在第一帧就收工（实测只走了 59.3 = 296.4×0.2、等了 3 tick）。
     * 没到底就继续等，上限 60 tick（<= 场景拍交付图的 sleep 3 秒）；判据不要求正好等于限高，
     * 只要求真滚了九成且目标行进框。
     *
     * <p><b>为什么必须跨 tick</b>：{@code ScrollModel} 是按目标值每帧 0.2 系数逼近的（缓动），
     * 推完当场读 {@code scrollTop} 还是 0，必须等几帧才看得出真滚了。</p>
     *
     * <p><b>只在装了调试脚手架的锅里跑</b>：玩家开面板不该看到面板自己抖一下；
     * 云端拍图那套脚手架（mcadb）在，所以判据照样读得到这条读数。</p>
     */
    private void probeAllianceScroll() {
        if (document == null || document.isDisposed() || scrollProbeStage >= 2
                || !ModList.get().isLoaded("aiscaffold")) {
            return;
        }
        Element box = document.getElementById("diplomacy");
        Element.DOMRect boxRect = box == null ? null : box.getBoundingClientRect();
        if (boxRect == null || boxRect.height <= 0) {
            return;
        }
        ScrollLayout.Metrics metrics = ScrollLayout.metrics(box);
        if (metrics == null || metrics.port().height() <= 0) {
            return;
        }
        if (scrollProbeStage == 0) {
            double limit = metrics.content().height() - metrics.port().height();
            if (limit <= 0.5) {
                return; // 这一帧还没溢出（内容随视图重画会涨），下次再看
            }
            scrollLimit = limit;
            scrollBefore = box.getScrollTop();
            scrollRowYBefore = rowY("alliance-line-1");
            scrollRowBotBefore = rowBottom("alliance-line-1");
            Element top = topVisibleText(box, boxRect);
            scrollIdBefore = idOf(top);
            scrollTextBefore = blankAsDash(top == null ? "" : textOf(top));
            box.setScrollTop(limit);
            scrollProbeStage = 1;
            scrollProbeTicks = 0;
            return;
        }
        scrollProbeTicks++;
        double now = box.getScrollTop();
        double target = box.getTargetScrollTop();
        // 停没停不能拿「滚动后 ≈ 滚动目标」算：滚动目标是每次下发时按当时的内容高度夹住的，
        // 内容一涨一缩它就不等于真正的上限（云端实测 288.0 对 296.4，差 8.4 就是被夹掉的）。
        // 真正的上限和 ScrollModel 自己用的一致：scrollHeight - 视口高。
        ScrollLayout.Metrics live = ScrollLayout.metrics(box);
        scrollLiveLimit = Math.max(0, box.scrollHeight - live.port().height());
        // 缓动跑够 20 tick 就落底：场景在面板画出来后只 sleep 3 秒（≈60 tick）就拍交付图，
        // 探针拖长了会把滚动移位的画面拍进去。20 tick（云端实测缓动走到 175.0 / 296.4）
        // 足够证明「滚是真在动」，剩下的距离（包括渐近那段永远差一点的尾）交给下面的立即通路。
        double eased = now;
        boolean settled = now >= scrollLiveLimit - 1.0;
        if (!settled && scrollProbeTicks < 20) {
            // 每 tick 重新下发：内容高会随换行/行数变化涨，只推一次的话目标停在旧上限，
            // 玩家继续往下滚就白瞎了——这里相当于一直滚到「当下真的底」。
            box.setScrollTop(scrollLiveLimit);
            return;
        }
        // 缓动跑过一阵还是差一截（就是渐近那段尾），走立即通路把位置定死在真上限。
        // 这条路跟拖滚动条到底完全一样（ScrollModel.setScrollImmediate），不是脚本自己算出来的数：
        // 夹取用 AUI 的 getVerticalScrollLimit 同样的式子，平移也用 document.commitImmediateScroll 提交。
        scrollFinal = box.getScrollTop();
        if (!settled) {
            double beforeSnap = box.getScrollTop();
            double snapped = Math.max(0, Math.min(scrollLiveLimit, box.scrollHeight - live.port().height()));
            box.scrollTop = snapped;
            box.targetScrollTop = snapped;
            if (document != null) {
                document.commitImmediateScroll(box, 0, snapped - beforeSnap);
            }
            scrollFinal = box.getScrollTop();
        }
        // 下面的行位置 / 顶行文字都在落底之后量，所以 滚动后/滚了 也用落底值，前后是同一个状态。
        now = scrollFinal;
        Element.DOMRect portAfter = box.getBoundingClientRect();
        ScrollLayout.Metrics after = ScrollLayout.metrics(box);
        Element topAfter = topVisibleText(box, portAfter);
        double rowYAfter = rowY("alliance-line-1");
        LOGGER.info("[diplo-scroll]"
                + " 容器=diplomacy"
                + " 视口高=" + oneDecimal(after.port().height())
                + " 内容总高=" + oneDecimal(after.content().height())
                + " 超出=" + oneDecimal(scrollLimit)
                + " 可滚=" + (box.canScrollVertically() ? "yes" : "no")
                + " 滚动前=" + oneDecimal(scrollBefore)
                + " 滚动目标=" + oneDecimal(target)
                + " 限高=" + oneDecimal(scrollLiveLimit)
                + " 滚动后=" + oneDecimal(now)
                + " 滚了=" + oneDecimal(now - scrollBefore)
                + " 缓动走到=" + oneDecimal(eased)
                + " 稳定=" + ((scrollFinal >= scrollLiveLimit - 1.0) ? "yes" : "no")
                + " 等了=" + scrollProbeTicks
                + " 联盟行y前=" + oneDecimal(scrollRowYBefore)
                + " 联盟行底前=" + oneDecimal(scrollRowBotBefore)
                + " 联盟行y后=" + oneDecimal(rowYAfter)
                + " 联盟行位移=" + oneDecimal(rowYAfter - scrollRowYBefore)
                + " 联盟行底后=" + oneDecimal(rowBottom("alliance-line-1"))
                + " 面板顶=" + oneDecimal(portAfter == null ? 0 : portAfter.y)
                + " 面板底=" + oneDecimal(portAfter == null ? 0 : portAfter.y + portAfter.height)
                + " 顶行前=" + scrollIdBefore
                + " 顶行后=" + idOf(topAfter)
                + " 顶行文本前=" + scrollTextBefore
                + " 顶行文本后=" + blankAsDash(topAfter == null ? "" : textOf(topAfter)));
        // 回位必须是「立即生效」那条路：只改字段不算完，已经提交的滚动平移还在，
        // 得跟 ScrollModel.setScrollImmediate 一样补一下平移提交，否则交付图/像素判据拍到的还是移位后的画面。
        double back = -box.getScrollTop();
        box.scrollTop = 0;
        box.targetScrollTop = 0;
        if (document != null) {
            document.commitImmediateScroll(box, 0, back);
        }
        scrollProbeStage = 2;
    }

    private double rowBottom(String id) {
        Element.DOMRect rect = rectOf(id);
        return rect == null ? -1 : rect.y + rect.height;
    }

    private static String idOf(Element element) {
        if (element == null) {
            return "-";
        }
        String id = element.getAttribute("id");
        return id == null || id.isBlank() ? "#text" : id;
    }

    /**
     * 滚动容器里「露在视口顶端」的那一行文字：滚动的直接证据 —— 真滚了，它就换了个人。
     *
     * <p>只认叶子（子节点里没有带字的东西），否则容器自己也能选中 —— 它的 y 也是最小的。</p>
     */
    private Element topVisibleText(Element container, Element.DOMRect port) {
        if (container == null || port == null) {
            return null;
        }
        Element best = null;
        double bestY = Double.MAX_VALUE;
        double bestHeight = Double.MAX_VALUE;
        List<Element> stack = new ArrayList<>(container.getRenderChildren());
        while (!stack.isEmpty()) {
            Element element = stack.remove(stack.size() - 1);
            if (element == null) {
                continue;
            }
            stack.addAll(element.getRenderChildren());
            if (!element.isVisible) {
                continue;
            }
            Element.DOMRect rect = element.getBoundingClientRect();
            if (rect == null || rect.height <= 0 || rect.y < port.y - 0.5) {
                continue; // 压在视口上沿上面那半截不算「顶行」
            }
            boolean hasTextChild = false;
            for (Element child : element.getRenderChildren()) {
                if (child != null && !textOf(child).isBlank()) {
                    hasTextChild = true;
                    break;
                }
            }
            if (hasTextChild || textOf(element).isBlank()) {
                continue;
            }
            if (rect.y < bestY - 0.5 || (Math.abs(rect.y - bestY) <= 0.5 && rect.height < bestHeight)) {
                best = element;
                bestY = rect.y;
                bestHeight = rect.height;
            }
        }
        return best;
    }

    private static double guiScale() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null || minecraft.getWindow() == null) {
            return 1.0;
        }
        double scale = minecraft.getWindow().getGuiScale();
        return scale > 0 ? scale : 1.0;
    }

    private static String oneDecimal(double value) {
        return String.format(Locale.ROOT, "%.1f", value);
    }

    /** 行内小按钮：置灰就加 wb-btn-off。按钮上的字是页面里的语言键，这里不动。 */
    private void setButton(String id, boolean enabled) {
        Element element = document == null ? null : document.getElementById(id);
        if (element == null) {
            return;
        }
        element.setDisabled(!enabled);
        String className = enabled ? "wb-btn wb-btn-mini" : "wb-btn wb-btn-mini wb-btn-off";
        if (!className.equals(element.getClassName())) {
            element.setClassName(className);
        }
    }

    private void setButtonClass(String id, String text, String baseClass, boolean enabled) {
        Element element = document == null ? null : document.getElementById(id);
        if (element == null) {
            return;
        }
        setText(id, text);
        element.setDisabled(!enabled);
        String className = enabled ? baseClass : baseClass + " wb-btn-off";
        if (!className.equals(element.getClassName())) {
            element.setClassName(className);
        }
    }

    /**
     * 写信目标：只能是列表里点中的那一行。
     *
     * <p>item 259：以前这里是「读输入框里手打的数字」——玩家手边没有编号表，打错一个数字
     * 就把宣战信寄给了别人。现在编号一律来自点选（{@link #fillTarget}），
     * {@code #input-target} 只把选中的编号显示出来。</p>
     */
    private int targetPolity() {
        return pickedTargetId;
    }

    private String noteText() {
        Element input = document == null ? null : document.getElementById("input-note");
        if (input == null) {
            return "";
        }
        String value = input.getValue();
        return value == null ? "" : value.trim();
    }

    private MailType selectedType() {
        MailType[] all = MailType.values();
        return typeIndex >= 0 && typeIndex < all.length ? all[typeIndex] : null;
    }

    private void flash(String message) {
        if (document != null) {
            setText("ui-msg", message);
            setRow("ui-msg", true, "block");
        }
    }

    private static long gameTime() {
        Minecraft minecraft = Minecraft.getInstance();
        return minecraft.level == null ? 0L : minecraft.level.getGameTime();
    }

    /**
     * 键位提示：整条文案在语言文件（{@code worldbox.key.diplomacy.hint}），键名问
     * {@link DiplomacyKeys} 要（玩家改过键位就跟着变），这里不写死 L。
     */
    private static String keyHint() {
        String key = DiplomacyKeys.openDiplomacy == null
                ? "?"
                : DiplomacyKeys.openDiplomacy.getTranslatedKeyMessage().getString();
        return Component.translatable("worldbox.key.diplomacy.hint", key).getString();
    }
}
