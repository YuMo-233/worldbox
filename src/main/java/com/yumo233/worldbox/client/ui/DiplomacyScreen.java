package com.yumo233.worldbox.client.ui;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.slf4j.Logger;

import com.mojang.logging.LogUtils;
import com.sighs.apricityui.init.Document;
import com.sighs.apricityui.init.Element;
import com.sighs.apricityui.layout.Size;
import com.sighs.apricityui.event.Event;
import com.sighs.apricityui.screen.ApricityScreen;
import com.yumo233.worldbox.advisor.MailDigest;
import com.yumo233.worldbox.advisor.MailLabeler;
import com.yumo233.worldbox.client.DiplomacyKeys;
import com.yumo233.worldbox.client.setup.PlacementInjectHook;
import com.yumo233.worldbox.net.DiplomacyActionPayload;
import com.yumo233.worldbox.net.DiplomacyViewPayload;
import com.yumo233.worldbox.sim.DiplomacyPanelModel;
import com.yumo233.worldbox.sim.MailStatus;
import com.yumo233.worldbox.sim.MailType;

import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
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

    /** 每边固定几行：沿用本仓的行池做法，不动态建 DOM（item 216 起附庸/联盟/停战各放宽到 8 行）。 */
    private static final int ROWS = 8;
    private static final int VASSAL_ROWS = 8;
    private static final int ALLIANCE_ROWS = 8;
    private static final int TRUCE_ROWS = 8;

    /** 二次确认的窗口：5 秒（20 tick/秒）。 */
    private static final long CONFIRM_WINDOW_TICKS = 100L;

    private Document document;

    /** 上一次画到 DOM 上的状态指纹，避免每 tick 白写一遍 DOM。 */
    private String painted = "";

    /** 写信区当前选的事项（在 {@link MailType} 里循环）。 */
    private int typeIndex = 0;

    /** 宣战 / 背叛第一次点下时的时间戳；没在等确认是 {@code Long.MIN_VALUE}。 */
    private long confirmSince = Long.MIN_VALUE;

    /** 每一行当前对应的信 id（0 = 这一行是空的，按钮全置灰）。 */
    private final long[] inboxIds = new long[ROWS];
    private final long[] outboxIds = new long[ROWS];
    /** 写信对象那几行对应的王国 id（点一下填进输入框）。 */
    private final int[] targetIds = new int[ROWS];

    /** aiscaffold 输入桥的注册句柄；没装那个调试 mod 时一直是 null。 */
    private Object bridge;

    /** 上一次打进日志的命中区快照，指纹没变就不重复打。 */
    private String hitDump = "";

    /** 面板读数（诊断行用）：上一帧画出来的附庸名字 / 宗主记号 / 目标行数 / 联盟行数。 */
    private String diagVassals = "-";
    private String diagSuzerain = "-";
    private int diagTargets = 0;
    private int diagAlliances = 0;
    /** 上一次打出去的那整行诊断（含几何），没变就不重复打。 */
    private String diagDump = "";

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
        paint();
        logPanelDiagnostic();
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
            root.getStyle().setProperty("--wb-diplo-top", top + "px");
            root.getStyle().setProperty("--wb-diplo-h", maxHeight + "px");
        }
        LOGGER.info("[worldbox] 外交面板预算 vw={} vh={} top={} max-h={}", vw, vh, top, maxHeight);
    }

    private void bind(Document doc) {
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
        if (target.closest("#type-prev") != null) {
            return "type-prev";
        }
        if (target.closest("#ui-send") != null) {
            return "ui-send";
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
        int row = rowOf(id);
        if (id.startsWith("inbox-accept-")) {
            respond(inboxIds[row], DiplomacyActionPayload.OPTION_ACCEPT, null);
            return true;
        }
        if (id.startsWith("inbox-reject-")) {
            respond(inboxIds[row], DiplomacyActionPayload.OPTION_REJECT, null);
            return true;
        }
        if (id.startsWith("inbox-counter-")) {
            // 反提 = 回一封同类型的信给对方（事项沿用收到的那封）。
            respond(inboxIds[row], DiplomacyActionPayload.OPTION_COUNTER,
                    DiplomacyActionPayload.typeAt(typeIndexOfRow(row)));
            return true;
        }
        if (id.startsWith("target-line-")) {
            fillTarget(targetIds[row]);
            return true;
        }
        switch (id) {
            case "type-prev":
                typeIndex = (typeIndex + 1) % MailType.values().length;
                confirmSince = Long.MIN_VALUE;
                painted = "";
                return true;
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
        addBox(boxes, "ui-send");
        addBox(boxes, "type-prev");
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
        boxes.add(new SetupHitTest.Box(id, rect.x, rect.y, rect.width, rect.height));
    }

    /**
     * 命中区一变就打一遍日志（每行一个按钮，带中心点）——云端拍图要喂
     * {@code /api/input/tap}，坐标照这行读，别靠看图猜。空行 / 置灰的没有宽高，会被跳过。
     */
    private void dumpHitBoxes() {
        String dump = SetupHitTest.describe("diplo-hitbox", hitBoxes());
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
     * 装有 aiscaffold（只是 run/mods 里的调试 mod）时挂一条点击桥，脚本的 tap 直接进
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

    /** 点一下对象行就把编号填进输入框：玩家不用背数字。 */
    private void fillTarget(int polityId) {
        Element input = document == null ? null : document.getElementById("input-target");
        if (input == null) {
            return;
        }
        input.setValue(String.valueOf(polityId));
        flash(text("worldbox.diplomacy.target_picked", polityId));
    }

    private int typeIndexOfRow(int row) {
        DiplomacyViewPayload view = DiplomacyClientState.snapshot();
        if (view == null) {
            return -1;
        }
        List<DiplomacyViewPayload.MailView> inbox = view.inbox();
        if (row < 0 || row >= inbox.size()) {
            return -1;
        }
        return inbox.get(row).typeOrdinal();
    }

    private void respond(long mailId, String option, MailType counterType) {
        send(DiplomacyActionPayload.ofRespond(mailId, option, counterType));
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
        String[] vassalLines = new String[VASSAL_ROWS];
        String[] allianceLines = new String[ALLIANCE_ROWS];
        String[] truceLines = new String[TRUCE_ROWS];
        Arrays.fill(inboxLines, "");
        Arrays.fill(outboxLines, "");
        Arrays.fill(targetLines, "");
        Arrays.fill(vassalLines, "");
        Arrays.fill(allianceLines, "");
        Arrays.fill(truceLines, "");
        Arrays.fill(inboxIds, 0L);
        Arrays.fill(outboxIds, 0L);
        Arrays.fill(targetIds, 0);
        boolean[] inboxButtons = new boolean[ROWS];

        String dayText;
        String pendingText;
        String roleText;
        String messageText;
        String suzerainText;
        // 诊断行用的宗主记号：语言无关（独立 = "-"，否则是宗主名字），判据读它而不是界面上那句译文。
        String suzerainToken;
        boolean confirming = false;
        String confirmText = "";

        if (view == null || view.polityId() <= 0) {
            dayText = text("worldbox.diplomacy.no_game");
            pendingText = "-";
            roleText = "-";
            suzerainText = text("worldbox.diplomacy.independent");
            suzerainToken = "-";
            messageText = view == null ? text("worldbox.diplomacy.no_view") : view.message();
        } else {
            dayText = text("worldbox.diplomacy.day", view.day());
            pendingText = view.pendingInbox() == 0 ? text("worldbox.diplomacy.pending_none")
                    : text("worldbox.diplomacy.pending_some", view.pendingInbox());
            roleText = view.canControl()
                    ? text("worldbox.diplomacy.role_host")
                    : text("worldbox.diplomacy.role_player");
            suzerainText = view.suzerain() == null
                    ? text("worldbox.diplomacy.independent")
                    : text("worldbox.diplomacy.suzerain_row", view.suzerain().name());
            suzerainToken = view.suzerain() == null ? "-" : firstSegment(view.suzerain().name());
            messageText = view.message() == null || view.message().isBlank() ? "-" : view.message();

            List<DiplomacyViewPayload.MailView> inbox = view.inbox();
            for (int i = 0; i < Math.min(inbox.size(), ROWS); i++) {
                DiplomacyViewPayload.MailView mail = inbox.get(i);
                inboxIds[i] = mail.id();
                inboxLines[i] = MailDigest.line(mail, labels);
                inboxButtons[i] = mail.statusOrdinal() == MailStatus.PENDING.ordinal();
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
                allianceLines[i] = text("worldbox.diplomacy.alliance.row", alliance.name(),
                        alliance.level(), String.join("、", alliance.members()));
            }
            List<String> truces = view.truces();
            for (int i = 0; i < Math.min(truces.size(), TRUCE_ROWS); i++) {
                truceLines[i] = truces.get(i);
            }
            List<DiplomacyViewPayload.VassalView> vassals = view.vassals();
            for (int i = 0; i < Math.min(vassals.size(), VASSAL_ROWS); i++) {
                DiplomacyViewPayload.VassalView vassal = vassals.get(i);
                vassalLines[i] = text("worldbox.diplomacy.vassal_row", vassal.name(), vassal.troops(),
                        vassal.cities());
            }
            List<DiplomacyViewPayload.TargetView> targets = view.targets();
            for (int i = 0; i < Math.min(targets.size(), ROWS); i++) {
                DiplomacyViewPayload.TargetView target = targets.get(i);
                targetIds[i] = target.polityId();
                targetLines[i] = targetLine(target);
            }

            MailType type = selectedType();
            if (isDangerous(type) && isConfirming()) {
                confirming = true;
                confirmText = text("worldbox.diplomacy.confirm_again", DiplomacyText.kind(type));
            }
        }
        // 附庸栏空的时候给一行「暂无」，不留一片空白（item 216 §1）。
        if (Arrays.stream(vassalLines).allMatch(String::isEmpty)) {
            vassalLines[0] = text("worldbox.diplomacy.vassals_none");
        }

        String signature = signature(dayText, pendingText, roleText, messageText, suzerainText,
                inboxLines, outboxLines, targetLines, vassalLines, allianceLines, truceLines,
                confirming, confirmText, view);
        if (signature.equals(painted)) {
            return;
        }
        painted = signature;

        setText("ui-day", dayText);
        setText("ui-pending", pendingText);
        setText("ui-role", roleText);
        setText("ui-msg", messageText);
        setText("ui-keyhint", keyHint());
        setText("ui-type", selectedType() == null ? "-" : DiplomacyText.kind(selectedType()));
        setText("ui-suzerain", suzerainText);

        for (int i = 0; i < ROWS; i++) {
            boolean inboxRow = inboxLines[i] != null && !inboxLines[i].isEmpty();
            setRow("inbox-row-" + i, inboxRow);
            setText("inbox-line-" + i, inboxLines[i]);
            setButton("inbox-accept-" + i, inboxButtons[i]);
            setButton("inbox-reject-" + i, inboxButtons[i]);
            setButton("inbox-counter-" + i, inboxButtons[i]);

            boolean outboxRow = !outboxLines[i].isEmpty();
            setRow("outbox-row-" + i, outboxRow);
            setText("outbox-line-" + i, outboxLines[i]);
        }
        for (int i = 0; i < VASSAL_ROWS; i++) {
            setText("vassal-line-" + i, vassalLines[i]);
            setRow("vassal-line-" + i, !vassalLines[i].isEmpty(), "block");
        }
        for (int i = 0; i < ALLIANCE_ROWS; i++) {
            setText("alliance-line-" + i, allianceLines[i]);
            setRow("alliance-line-" + i, !allianceLines[i].isEmpty(), "block");
        }
        for (int i = 0; i < TRUCE_ROWS; i++) {
            setText("truce-line-" + i, truceLines[i]);
            setRow("truce-line-" + i, !truceLines[i].isEmpty(), "block");
        }
        for (int i = 0; i < ROWS; i++) {
            setText("target-line-" + i, targetLines[i]);
            setRow("target-line-" + i, !targetLines[i].isEmpty(), "block");
        }

        // 云端画面判据靠这一行读数（不靠肉眼看图）：附庸名字、宗主、目标行数、联盟行数，
        // 外加「这两栏在屏幕上到底落在哪」的几何。几何在 tick() 里打 —— 刚写完 DOM 的同一 tick
        // 读矩形可能还是旧布局，下一 tick 才稳。
        diagVassals = vassalsForDiagnostic(vassalLines);
        diagSuzerain = suzerainToken;
        diagTargets = (int) Arrays.stream(targetLines).filter(line -> !line.isEmpty()).count();
        diagAlliances = (int) Arrays.stream(allianceLines).filter(line -> !line.isEmpty()).count();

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

    private String signature(String dayText, String pendingText, String roleText, String messageText,
                             String suzerainText, String[] inboxLines, String[] outboxLines,
                             String[] targetLines, String[] vassalLines, String[] allianceLines,
                             String[] truceLines, boolean confirming, String confirmText,
                             DiplomacyViewPayload view) {
        StringBuilder out = new StringBuilder();
        out.append(dayText).append('|').append(pendingText).append('|').append(roleText)
                .append('|').append(messageText).append('|').append(suzerainText).append('|')
                .append(typeIndex).append('|')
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
        for (String line : vassalLines) {
            out.append(line).append(';');
        }
        for (String line : allianceLines) {
            out.append(line).append(';');
        }
        for (String line : truceLines) {
            out.append(line).append(';');
        }
        return out.toString();
    }

    /**
     * 目标行的一句话：{@code 名字 · 立场 · 兵 N · 城 M}，已被别国附庸的再挂一句「已被 X 附庸」。
     *
     * <p>立场只翻成六档里的一个（见 {@code DiplomacyPanelModel.StanceLabel}），序号由服务端算好
     * 随包带过来，界面不再自己判断谁跟谁打没打仗。</p>
     */
    private String targetLine(DiplomacyViewPayload.TargetView target) {
        String base = text("worldbox.diplomacy.target_row", target.name(), stanceText(target.stanceOrdinal()),
                target.troops(), target.cities());
        if (target.blockedByPolityId() <= 0) {
            return base;
        }
        String blockedBy = target.blockedByName() == null || target.blockedByName().isBlank()
                ? target.blockedByPolityId() + " 号国"
                : target.blockedByName();
        return base + text("worldbox.diplomacy.target_blocked", blockedBy);
    }

    /** 立场序号 → 语言键；序号来自服务端，越界就当「中立」，不让一行坏数据把整块列表变空。 */
    private static String stanceText(int stanceOrdinal) {
        DiplomacyPanelModel.StanceLabel[] all = DiplomacyPanelModel.StanceLabel.values();
        DiplomacyPanelModel.StanceLabel label = stanceOrdinal >= 0 && stanceOrdinal < all.length
                ? all[stanceOrdinal]
                : DiplomacyPanelModel.StanceLabel.NEUTRAL;
        return text(switch (label) {
            case WAR -> "worldbox.diplomacy.stance.war";
            case TRUCE -> "worldbox.diplomacy.stance.truce";
            case ALLIANCE -> "worldbox.diplomacy.stance.alliance";
            case MY_VASSAL -> "worldbox.diplomacy.stance.my_vassal";
            case MY_SUZERAIN -> "worldbox.diplomacy.stance.my_suzerain";
            default -> "worldbox.diplomacy.stance.neutral";
        });
    }

    /**
     * 打一行面板读数，给云端画面判据用（判据抓这行、断言名字与行数，不靠肉眼看图）：
     * {@code [diplo-panel] 附庸=名字1,名字2 宗主=- 目标行数=N 联盟行数=N 附庸行y= 附庸行高= 宗主行y= 宗主行高= 屏高=}。
     *
     * <p>{@code suzerainToken} 是<b>语言无关</b>的记号（独立国是 {@code -}，否则是宗主名字）：
     * 界面那句「独立 / Independent」跟着客户端语言走，判据拿它当断言值会在英文客户端上假红
     * （实测 2026-12-11：en_us 下打出 {@code 宗主=Independent}）。</p>
     *
     * <p><b>为什么还要打坐标</b>：`附庸=乙国,丙国` 只证明数据有，不证明玩家看得见 ——
     * 2026-12-11 云端就出现过「读数全对、那两栏被面板底边裁掉」的假绿。判据拿
     * {@code 行y + 行高 <= 屏高} 断言「真的落在屏幕内」，坐标与屏高都是 GUI 逻辑 px，
     * 同一个坐标系（同 {@link #applyViewportBudget}）。</p>
     */
    private void logPanelDiagnostic() {
        if (document == null || document.isDisposed()) {
            return;
        }
        Element.DOMRect vassalRect = rectOf("vassal-line-0");
        Element.DOMRect suzerainRect = rectOf("ui-suzerain");
        Size size = document.getViewportSize();
        int screenHeight = size == null ? 0 : (int) Math.round(size.height());
        int vassalY = vassalRect == null ? -1 : (int) Math.round(vassalRect.y);
        int vassalH = vassalRect == null ? 0 : (int) Math.round(vassalRect.height);
        int suzerainY = suzerainRect == null ? -1 : (int) Math.round(suzerainRect.y);
        int suzerainH = suzerainRect == null ? 0 : (int) Math.round(suzerainRect.height);
        String line = "[diplo-panel] 附庸=" + diagVassals + " 宗主=" + diagSuzerain
                + " 目标行数=" + diagTargets + " 联盟行数=" + diagAlliances
                + " 附庸行y=" + vassalY + " 附庸行高=" + vassalH
                + " 宗主行y=" + suzerainY + " 宗主行高=" + suzerainH
                + " 屏高=" + screenHeight;
        if (line.equals(diagDump)) {
            return;
        }
        diagDump = line;
        LOGGER.info(line);
    }

    private Element.DOMRect rectOf(String id) {
        Element element = document == null ? null : document.getElementById(id);
        return element == null ? null : element.getBoundingClientRect();
    }

    /** 诊断行里的附庸名字串：「暂无」那一行不算附庸，只报真名字。 */
    private String vassalsForDiagnostic(String[] vassalLines) {
        return Arrays.stream(vassalLines)
                .filter(line -> !line.isEmpty() && !line.equals(text("worldbox.diplomacy.vassals_none")))
                .map(DiplomacyScreen::firstSegment)
                .reduce((left, right) -> left + "," + right)
                .orElse("-");
    }

    /** 「名字（N 号）…」→「名字」：诊断行只报名字，别把整句描述塞进日志。 */
    private static String firstSegment(String line) {
        int cut = line.indexOf('（');
        String name = cut > 0 ? line.substring(0, cut) : line;
        return name.trim();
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

    private int targetPolity() {
        Element input = document == null ? null : document.getElementById("input-target");
        if (input == null) {
            return 0;
        }
        String value = input.getValue();
        if (value == null || value.isBlank()) {
            return 0;
        }
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException exception) {
            return 0;
        }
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
