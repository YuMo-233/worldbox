package com.yumo233.worldbox.client.ui;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;

import com.mojang.logging.LogUtils;
import com.sighs.apricityui.init.Document;
import com.sighs.apricityui.init.Element;
import com.sighs.apricityui.event.Event;
import com.sighs.apricityui.event.KeyEvent;
import com.sighs.apricityui.layout.Size;
import com.sighs.apricityui.screen.ApricityScreen;
import com.yumo233.worldbox.client.setup.PlacementInjectHook;
import com.yumo233.worldbox.net.GameSetupActionPayload;
import com.yumo233.worldbox.net.GameUiStatePayload;
import com.yumo233.worldbox.net.TrialAction;
import com.yumo233.worldbox.net.TrialClient;

import net.minecraft.client.Minecraft;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * 对局设置界面：一个真 {@link ApricityScreen}，页面是 {@code worldbox/pages/hud/setup.html}。
 *
 * <p>默认是「简单档」：六张预设卡（世界大小 / 开局人口 / 这局打多久 / 游戏速度 / 野外部落 /
 * 上帝工具），点一下直接发规则包，不让人填数字。原来的十项规则收在「高级设置」折叠区，
 * 点开才显示输入框；折叠状态不跨界面保存，每次打开都是简单档。</p>
 *
 * <p>为什么用真 Screen 而不是平面 HUD 文档：真 Screen 打开时鼠标没被 grab，AUI 自带的
 * click 分发能命中页面里的元素（平面文档在 grab 时收不到鼠标，只能自己算包围盒）。
 * 选点输入 {@code PlacementInput} 只在 {@code minecraft.screen == null} 时接管，所以开这个界面
 * 不会误投落点。</p>
 *
 * <p>界面只做两件事：把 {@link GameUiClientState} 的最新一份状态画到 DOM 上；
 * 把点击翻译成 {@link GameSetupActionPayload} 发给服务端。所有校验（房主、阶段、规则区间）
 * 都在服务端 {@code GameSetupService}，界面上的置灰只是提前告诉人「这个按钮现在按不动」。</p>
 */
public class GameSetupScreen extends ApricityScreen {

    private static final Logger LOGGER = LogUtils.getLogger();

    /** 模板路径（相对 {@code apricity/}，和 {@code HudResources} 的解压目录对齐）。 */
    public static final String PATH = "worldbox/hud/setup.html";

    /** 地图项：开局后服务端拒收，界面同步置灰。 */
    private static final List<String> MAP_LOCKED_FIELDS = List.of("worldSize", "worldSeed");

    /** 全部可点 id：页面里每个带 id 的按钮都在这，命中框与点击分发共用同一份。 */
    private static final List<String> CLICKABLE_IDS = SetupButtons.clickableIds();

    @Nullable
    private Document document;

    /** 上一次画到 DOM 上的状态指纹，避免每 tick 白写一遍 DOM。 */
    private String painted = "";

    /**
     * 「清空重来」的二次确认（Item 328）。
     *
     * <p>状态留在界面这一层，和 {@code DiplomacyScreen} 的宣战确认同一做法：点一次只把按钮变红，
     * 第二次点击才发带确认串的包。真正的闸门在服务端（{@link com.yumo233.worldbox.game.GameSetupService#reset}），
     * 这里只负责别让人手滑。</p>
     */
    private final SetupResetConfirm resetConfirm = new SetupResetConfirm();

    /** 上一次记到日志里的命中区指纹，布局没变就不重复刷屏。 */
    private String hitDump = "";
    private List<SetupHitTest.Box> lastDebugBoxes = List.of();
    private String lastDebugLayout = "";

    /** 「高级设置」是否展开。默认折叠；不跨界面保存。 */
    private boolean advancedOpen;
    private String editedField;
    private long submitAfter;

    /** mcadb 输入桥的注册句柄；没装那个调试 mod 时一直是 null。 */
    @Nullable
    private Object bridge;

    public GameSetupScreen() {
        super(PATH);
        setPauseGame(false);
        setShowDefaultBackground(false);
    }

    /** 点击分发与命中框共用的可点 id 清单；单测拿它核对页面与 {@link SetupHitTest}。 */
    public static List<String> clickableIds() {
        return CLICKABLE_IDS;
    }

    @Override
    public void init() {
        // 玩家在沙盘外面按键时，AuiHud 的 bootstrap 还没跑过、页面没解压。这里补一次，
        // 否则 ApricityScreen 会因为模板文件缺失开出一个空白页。
        HudResources.ensureExtracted();
        super.init();
        Document linked = getLinkedDocument();
        if (linked != null) sizePanel(linked);
        if (linked != null && linked != document) {
            document = linked;
            bind(linked);
        }
        registerBridge();
        painted = "";
        paint();
    }

    @Override
    public void tick() {
        super.tick();
        // 网络线程只往 inbox 塞，这里每 tick 捞一次（AuiHud 也捞，谁先拿到是谁的）。
        GameUiClientState.frame();
        Document linked = getLinkedDocument();
        if (linked == null || linked.isDisposed()) return;
        if (linked != document) {
            document = linked;
            sizePanel(linked);
            bind(linked);
            painted = "";
        }
        if (editedField != null && (net.minecraft.Util.getMillis() >= submitAfter
                || document.getActiveElement() != document.getElementById("input-" + editedField))) {
            flushEdit();
        }
        paint();
        dumpHitBoxes();
    }

    private void sizePanel(Document doc) {
        var window = minecraft.getWindow();
        doc.setViewportZoom(com.yumo233.yumoai.ui.AuiGuiScale.readingZoom(
                (int) Math.round(window.getGuiScale()), window.getScreenHeight()));
        Element panel = doc.getElementById("setup");
        if (panel == null) return;
        // AUI 对 calc() 形式的 max-height 支持不完整，直接下发布局像素。
        int height = (int) doc.getViewportSize().height();
        panel.setInlineStyleProperty("max-height", Math.max(1, height - 24) + "px");
    }

    private void bind(Document doc) {
        if (doc.body == null) {
            LOGGER.warn("[worldbox] 对局设置界面没有 body，模板有问题：{}", PATH);
            return;
        }
        doc.body.addEventListener("click", this::onClick);
        doc.body.addEventListener("input", event -> {
            if (!(event.target instanceof Element field) || field.isDisabled() || doc.getActiveElement() != field) return;
            String key = SetupEnter.fieldKeyForInput(field.id);
            if (key == null) return;
            if (!key.equals(editedField)) flushEdit();
            editedField = key;
            submitAfter = net.minecraft.Util.getMillis() + 700;
        });
        // 回车立刻提交焦点所在的输入框，与自动提交共用字段映射。
        doc.body.addEventListener("keydown", this::onKeyDown);
    }

    // ------------------------------------------------------------------ 点击 → 动作包

    private void flushEdit() {
        if (editedField == null) return;
        String key = editedField;
        editedField = null;
        if (document == null || document.isDisposed()) return;
        Element input = document.getElementById("input-" + key);
        if (input == null || input.isDisabled()) return;
        SetupEnter.submitFor(input.id, this::ruleValue).ifPresent(edit ->
                send(GameSetupActionPayload.ofRule(edit.fieldKey(), edit.value())));
    }

    private void onClick(Event event) {
        if (document == null || event == null || !"click".equals(event.type)) {
            return;
        }
        if (!(event.target instanceof Element target)) {
            return;
        }
        // 点到按钮里的文字节点也算（包括折叠箭头），统一往上找到带 id 的那层。
        for (String id : CLICKABLE_IDS) {
            Element action = target.closest("#" + id);
            if (action != null) {
                event.preventDefault();
                if (!action.isDisabled()) activate(id);
                return;
            }
        }
    }

    /**
     * 回车立刻提交焦点所在的输入框。
     *
     * <p>数值合不合法照旧交给服务端 {@code GameSetupService} 判，回执走 {@code #ui-msg} 那行；
     * 客户端不自己校验，免得两边口径不一致。</p>
     */
    private void onKeyDown(Event event) {
        if (document == null || event == null || !"keydown".equals(event.type) || !(event instanceof KeyEvent key)) {
            return;
        }
        if (!SetupEnter.isEnter(key.key) || !(event.target instanceof Element target) || target.isDisabled()) {
            return;
        }
        Optional<SetupEnter.Submission> submission = SetupEnter.submitFor(target.id, this::ruleValue);
        if (submission.isEmpty()) {
            return;
        }
        // 吃掉这次回车：原版会把回车当成「按下当前聚焦的按钮」，不拦就是一次回车发两遍动作包。
        key.preventDefault();
        SetupEnter.Submission sent = submission.get();
        if (sent.fieldKey().equals(editedField)) {
            editedField = null;
        } else {
            flushEdit();
        }
        send(GameSetupActionPayload.ofRule(sent.fieldKey(), sent.value()));
    }

    /**
     * 「清空重来」的一次点击（Item 328）。
     *
     * <p>第一次点：只把按钮切到「再点一次确认」，一个包都不发；第二次点在确认窗口内：
     * 才发带 {@link GameSetupActionPayload#RESET_TOKEN} 的包。窗口过期后再点算重新开始确认。</p>
     */
    private boolean clickReset() {
        boolean confirmed = resetConfirm.click(System.currentTimeMillis());
        if (confirmed) {
            resetConfirm.cancel();
            send(new GameSetupActionPayload(GameSetupActionPayload.ACTION_RESET, "", GameSetupActionPayload.RESET_TOKEN));
        }
        // 确认态变了，按钮文案/配色跟着变，必须让 paint 重画（签名里带了确认态）。
        painted = "";
        paint();
        return true;
    }

    /**
     * 按钮 id → 动作包。命中判定（DOM 事件 / 脚本点击桥）都从这里出去，
     * 保证两条路发的是同一种包、走同一套服务端校验。
     */
    private boolean activate(String id) {
        if (document == null || id == null) {
            return false;
        }
        flushEdit();
        if (SetupButtons.ADVANCED_TOGGLE.equals(id)) {
            advancedOpen = !advancedOpen;
            Element panel = document.getElementById("setup");
            if (panel != null) panel.setScrollTop(0);
            painted = "";
            paint();
            return true;
        }
        if (SetupButtons.START_TRIAL.equals(id)) {
            if (canStartTrial(GameUiClientState.snapshot())) {
                if (!TrialClient.send(TrialAction.start())) {
                    setHintText("ui-msg", HudText.tr("worldbox.hud.setup.trial_unavailable"));
                }
            }
            return true;
        }
        if (SetupButtons.RESET.equals(id)) {
            return clickReset();
        }
        // 开局实验预设（Item 322）：一个按钮 = 一整组开局参数，逐条下发同一种规则包。
        SetupStartPresets.Scene scene = SetupStartPresets.byId(id);
        if (scene != null) {
            resetConfirm.cancel();
            applyScene(scene);
            return true;
        }
        SetupPresets.Preset preset = SetupPresets.byId(id);
        if (preset != null) {
            resetConfirm.cancel();
            send(GameSetupActionPayload.ofRule(preset.fieldKey(), preset.value()));
            return true;
        }
        // 点了任何别的按钮都放弃待确认状态：不能让「刚才点过清空」一直挂着等下一次点击。
        resetConfirm.cancel();
        // AI 宣战卡（item 303）：两个开关按钮直接下发同一条规则字段。
        if ("aiWar-on".equals(id)) {
            send(GameSetupActionPayload.ofRule("aiCanDeclareWarOnPlayer", "true"));
            return true;
        }
        if ("aiWar-off".equals(id)) {
            send(GameSetupActionPayload.ofRule("aiCanDeclareWarOnPlayer", "false"));
            return true;
        }
        // 默认游戏模式卡（item 364）：两个按钮直接下发同一条规则字段；游玩中玩家自己切模式不拦。
        if ("gameMode-spectator".equals(id)) {
            send(GameSetupActionPayload.ofRule("defaultGameMode", "spectator"));
            return true;
        }
        if ("gameMode-creative".equals(id)) {
            send(GameSetupActionPayload.ofRule("defaultGameMode", "creative"));
            return true;
        }
        if (SetupButtons.AUTO_DISASTER_IDS.contains(id)) {
            send(GameSetupActionPayload.ofRule("autoDisasters", Boolean.toString("autoDisasters-on".equals(id))));
            return true;
        }
        for (String action : SetupButtons.ACTION_IDS) {
            if (action.equals(id)) {
                String actionType = switch (action) {
                    case "ui-start" -> GameSetupActionPayload.ACTION_START;
                    case "ui-next" -> GameSetupActionPayload.ACTION_NEXT;
                    case "ui-end" -> GameSetupActionPayload.ACTION_END;
                    case "ui-pause" -> GameSetupActionPayload.ACTION_PAUSE;
                    default -> GameSetupActionPayload.ACTION_RESUME;
                };
                var sim = SimClientState.snapshot();
                var state = GameUiClientState.snapshot();
                boolean trialClock = sim != null && sim.trialTime() >= 0
                        && (GameSetupActionPayload.ACTION_PAUSE.equals(actionType)
                            || GameSetupActionPayload.ACTION_RESUME.equals(actionType));
                if (trialClock && state != null) {
                    send(new GameSetupActionPayload(actionType, "round", Integer.toString(state.round())));
                } else if (!trialClock) {
                    send(new GameSetupActionPayload(actionType, "", ""));
                }
                return true;
            }
        }
        if (SetupButtons.GOD_TOOLS_TOGGLE.equals(id)) {
            var state = GameUiClientState.snapshot();
            String field = SetupButtons.GOD_TOOLS_FIELD;
            boolean enabled = state != null && Boolean.parseBoolean(fieldValue(state.fields(), field));
            send(GameSetupActionPayload.ofRule(field, Boolean.toString(!enabled)));
            return true;
        }
        return false;
    }

    /**
     * 套用一组开局参数（Item 322）：几条规则就发几个包，服务端逐条校验、逐条热生效。
     *
     * <p>为什么不合成一个「整组」包：每条规则的回执本来是独立的一句话，合成新协议要动
     * {@code GameSetupService} 与网络层，而工单把范围钉在「只改设置页 UI + 配置数据」。
     * 每条规则走的仍是高级档输入框那条路径，房主 / 阶段 / 区间校验一条都不会漏。</p>
     */
    private void applyScene(SetupStartPresets.Scene scene) {
        for (SetupStartPresets.Rule rule : scene.rules()) {
            send(GameSetupActionPayload.ofRule(rule.fieldKey(), rule.value()));
        }
        LOGGER.info("[worldbox] 开局实验预设 {} 已下发 {} 条规则", scene.id(), scene.rules().size());
    }

    // 真人输入只由页面在松开时派发 click。脚本没有页面事件，单独按 GUI 坐标命中。

    /** 命中就发动作包并吃掉这次点击；没命中返回 {@code false}，交回 AUI / 原版（输入框等还要用）。 */
    private boolean handleClick(double guiX, double guiY, int button) {
        if (document == null || button != 0) {
            return false;
        }
        List<SetupHitTest.Box> boxes = hitBoxes();
        String id = SetupHitTest.hit(boxes, guiX, guiY);
        // 云端拍图只能看日志判「这一下到底点没点到」，所以每次点击留一行（命中/没命中、发没发出去）。
        if (id == null) {
            LOGGER.info("[worldbox] 设置页点击 ({}, {}) 没命中，本帧可点区域 {} 个", fmt(guiX), fmt(guiY), boxes.size());
            return false;
        }
        boolean sent = activate(id);
        LOGGER.info("[worldbox] 设置页点击 ({}, {}) 命中 {} 已发={}", fmt(guiX), fmt(guiY), id, sent);
        return sent;
    }

    /** 本帧可点区域的屏幕矩形：全部可点按钮都用 {@code getBoundingClientRect()}，置灰/隐藏的不算。 */
    private List<SetupHitTest.Box> hitBoxes() {
        List<SetupHitTest.Box> boxes = new ArrayList<>();
        if (document == null) {
            return boxes;
        }
        for (String id : CLICKABLE_IDS) {
            addBox(boxes, id);
        }
        return boxes;
    }

    private void addBox(List<SetupHitTest.Box> boxes, String id) {
        Element element = document.getElementById(id);
        boolean queried = false;
        if (element == null) {
            // ApricityUI 的 id 索引是一张 HashMap，重挂子树时条目会被摘掉、又不保证放回来，
            // 于是「页面上明明看得见按钮，getElementById 却查不到」——命中框会当场塌成个位数，
            // 云端点击就全落在空处（run 48443813969 的两端开局卡死在这）。退回走树查询，
            // 元素只要还在树上就找得到。
            element = document.querySelector("#" + id);
            queried = true;
        }
        if (element == null || element.isDisabled()) {
            return;
        }
        Element.DOMRect rect = element.getBoundingClientRect();
        if (rect != null && queried) {
            LOGGER.info("[worldbox] 设置页命中框补查 id={} x={} y={} w={} h={}",
                    id, fmt(rect.x), fmt(rect.y), fmt(rect.width), fmt(rect.height));
        }
        if (rect == null) {
            return;
        }
        Element panel = document.getElementById("setup");
        if (panel == null) return;
        var bounds = panel.getBoundingClientRect();
        SetupHitTest.Box visible = new SetupHitTest.Box(id, rect.x, rect.y, rect.width, rect.height)
                .clippedTo(bounds.x, bounds.y, bounds.width, bounds.height);
        if (visible != null) boxes.add(visible.toGui(document.getViewport().renderScale()));
    }

    /**
     * 命中区一变就打一遍日志（每行一个按钮，带中心点）——云端拍图要喂
     * {@code /api/input/tap}，坐标就照这行读，别靠看图猜。顺带打面板与卡片区的包围盒，
     * 门禁用它判「所有卡牌在视口内、没有出屏」。
     */
    private void dumpHitBoxes() {
        // 先比较坐标，只有变化时才为每个按钮格式化六个小数。
        List<SetupHitTest.Box> currentBoxes = hitBoxes();
        String layout = layoutDump();
        if (!hitDump.isEmpty() && currentBoxes.equals(lastDebugBoxes) && layout.equals(lastDebugLayout)) return;
        lastDebugBoxes = currentBoxes;
        lastDebugLayout = layout;
        String dump = SetupHitTest.describe(currentBoxes) + "\n" + layout;
        if (dump.equals(hitDump)) {
            return;
        }
        hitDump = dump;
        for (String line : dump.split("\n")) {
            if (!line.isBlank()) {
                LOGGER.info("[worldbox] {}", line);
            }
        }
    }

    /** 面板/卡片区与视口的读数，一行一个元素；隐藏的元素（宽高为 0）跳过。 */
    private String layoutDump() {
        StringBuilder builder = new StringBuilder();
        if (document == null) {
            return "";
        }
        Size viewport = document.getViewportSize();
        builder.append("setup-viewport vw=").append(Math.round(viewport.width()))
                .append(" vh=").append(Math.round(viewport.height()));
        appendLayoutLine(builder, "panel", "setup", viewport);
        // Item 322：开局实验预设那一排（云端判「有没有出屏」直接读这一行）
        appendLayoutLine(builder, "start-presets", "ui-start-presets", viewport);
        appendLayoutLine(builder, "cards", "ui-cards", viewport);
        // Item 298：两张读数卡单独记一行，云端判据读它们的框判「在不在面板里」。
        appendLayoutLine(builder, "card-duration", "card-duration", viewport);
        appendLayoutLine(builder, "card-aiwar", "card-aiWar", viewport);
        appendLayoutLine(builder, "card-gamemode", "card-gameMode", viewport);
        return builder.toString();
    }

    private void appendLayoutLine(StringBuilder builder, String name, String id, Size viewport) {
        Element element = document == null ? null : document.getElementById(id);
        if (element == null) {
            return;
        }
        Element.DOMRect rect = element.getBoundingClientRect();
        if (rect == null || rect.width <= 0 || rect.height <= 0) {
            return;
        }
        boolean inside = rect.x >= 0 && rect.y >= 0
                && rect.x + rect.width <= viewport.width() + 0.5
                && rect.y + rect.height <= viewport.height() + 0.5;
        builder.append('\n').append("setup-layout ").append(name)
                .append(" x=").append(fmt(rect.x))
                .append(" y=").append(fmt(rect.y))
                .append(" w=").append(fmt(rect.width))
                .append(" h=").append(fmt(rect.height))
                .append(" inside=").append(inside);
    }

    private static String fmt(double value) {
        return String.format(java.util.Locale.ROOT, "%.1f", value);
    }

    /**
     * 装有 mcadb（只是 run/mods 里的调试 mod）时挂一条点击桥，脚本的 tap 直接进
     * {@link #handleClick}；没装、或者版本对不上，就只打一条日志——界面照常能用。
     */
    private void registerBridge() {
        if (bridge != null) {
            return;
        }
        bridge = AiscaffoldBridge.install("设置页", this::handleClick);
    }

    private void unregisterBridge() {
        AiscaffoldBridge.uninstall(bridge);
        bridge = null;
    }

    @Override
    public void removed() {
        flushEdit();
        unregisterBridge();
        // 脚手架输入槽是单例（见 AiscaffoldBridge 类注释）：本页关掉只撤了自己那份，
        // 槽空着就没人接了。放置确认那条钩子（客户端初始化时装过一次）在这里交还回去，
        // 否则「设置页 → 开始 → 关页 → 点地面选点」的自动流程点地面完全无效。
        PlacementInjectHook.install();
        super.removed();
    }

    /** 读出输入框里待提交的值。 */
    private String ruleValue(String fieldKey) {
        Element input = document == null ? null : document.getElementById("input-" + fieldKey);
        String value = input == null ? "" : input.getValue();
        return value == null ? "" : value.trim();
    }

    private static void send(GameSetupActionPayload payload) {
        PacketDistributor.sendToServer(payload);
    }

    // ------------------------------------------------------------------ 状态 → DOM

    private void paint() {
        if (document == null) {
            return;
        }
        GameUiStatePayload state = GameUiClientState.snapshot();
        if (state == null) {
            if (painted.isEmpty()) {
                paintAdvanced();
                setEnabled(SetupButtons.START_TRIAL, false, "wb-btn");
                painted = "waiting";
            }
            return;
        }
        String signature = HudText.language() + "|" + state.phase() + "|" + state.round() + "|" + state.day()
                + "|" + state.speed()
                + "|" + state.participants() + "|" + state.placed() + "|" + state.survivors()
                + "|" + state.paused() + "|" + state.canControl() + "|" + state.message()
                + "|" + state.aiCanDeclareWarOnPlayer()
                + "|" + String.join(",", state.fields()) + "|" + advancedOpen
                + "|" + resetConfirm.armed(System.currentTimeMillis()) + "|" + canStartTrial(state);
        if (signature.equals(painted)) {
            return;
        }
        painted = signature;
        setText("ui-status", statusText(state));
        setHintText("ui-msg", messageText(state));

        paintCards(state);
        paintDurationCard(state);
        paintDisasterCard(state);
        paintRuleLines(state);
        paintStartPresets(state);
        paintInputs(state, state.canControl());
        paintButtons(state);
        paintAdvanced();
    }

    /** 顶部唯一一句状态；走翻译键，句子在语言文件里。 */
    private static String statusText(GameUiStatePayload state) {
        if (state.phase() == GameUiStatePayload.PHASE_RUNNING) {
            return HudText.tr(state.paused()
                    ? "worldbox.hud.setup.status.running_paused"
                    : "worldbox.hud.setup.status.running",
                    state.day(), state.survivors());
        }
        if (state.phase() == GameUiStatePayload.PHASE_ENDED) {
            return HudText.tr("worldbox.hud.setup.status.ended", state.day(), state.survivors());
        }
        return HudText.tr("worldbox.hud.setup.status.idle", state.day(), state.placed());
    }

    /** 服务端回执与「你不是房主」提示共用一行；没话可说就整行藏掉。 */
    private static String messageText(GameUiStatePayload state) {
        if (!state.message().isBlank()) {
            return state.message();
        }
        return state.canControl() ? "" : HudText.tr("worldbox.hud.setup.role_player_notice");
    }

    private static List<String> lockedFields(GameUiStatePayload state) {
        return switch (state.phase()) {
            case GameUiStatePayload.PHASE_IDLE -> List.of();
            case GameUiStatePayload.PHASE_ENDED -> List.of("worldSize");
            default -> MAP_LOCKED_FIELDS;
        };
    }

    private void paintCards(GameUiStatePayload state) {
        boolean can = state.canControl();
        List<String> locked = lockedFields(state);
        for (SetupPresets.Card card : SetupPresets.CARDS) {
            String raw = fieldValue(state.fields(), card.fieldKey());
            setDetailText(card.fieldKey(),
                    SetupPresets.cardDetail(card.fieldKey(), raw));
            boolean enabled = can && !locked.contains(card.fieldKey());
            for (SetupPresets.Preset preset : card.presets()) {
                setPresetStyle(preset.id(), enabled, preset.value().equalsIgnoreCase(raw));
            }
        }
    }

    /**
     * 开局实验预设那一排（Item 322）：当前规则正好等于某组参数时它高亮，说明「现在就是这套」。
     *
     * <p>可点性照地图项来：这组里带 {@code worldSize} / {@code worldSeed}（对局中锁定，结算后可改种子），
     * 所以开完局整组都点不动——服务端会逐条拒，不如提前置灰，别让人点了只收到一串失败回执。</p>
     */
    private void paintStartPresets(GameUiStatePayload state) {
        boolean can = state.canControl();
        List<String> locked = lockedFields(state);
        for (SetupStartPresets.Scene scene : SetupStartPresets.SCENES) {
            boolean allowed = can && !SetupStartPresets.hasMapLocked(scene, locked);
            boolean selected = SetupStartPresets.matches(scene, key -> fieldValue(state.fields(), key));
            setPresetStyle(scene.id(), allowed, selected);
        }
    }

    private void setDetailText(String fieldKey, String detail) {
        setText("detail-" + fieldKey, detail);
    }

    /**
     * 「本局时长」读数卡（Item 298 / 300）：整局能跑多少天 + 现在还剩多少。
     *
     * <p>服务端的规则字段就是天数（{@code maxGameDays}），速度只影响「换算成几分钟」，
     * 不影响天数本身；所以改速度时这一行的天数不动、旁注的现实分钟跟着变。一天都没走时
     * 「剩余」就等于总天数，跟上一行的年数对得上。0 天表示不限时，直接写「不限时长」。</p>
     */
    private String lastDurationTotal = "";
    private String lastDurationNow = "";

    private void paintDurationCard(GameUiStatePayload state) {
        int days = GameDuration.NO_LIMIT_DAYS;
        String raw = fieldValue(state.fields(), "maxGameDays");
        if (raw != null && !raw.isBlank()) {
            try {
                days = Integer.parseInt(raw.trim());
            } catch (NumberFormatException exception) {
                days = GameDuration.NO_LIMIT_DAYS;
            }
        }
        int speed = state.speed();
        String total;
        if (!GameDuration.limited(days)) {
            total = HudText.tr("worldbox.hud.setup.duration.unlimited");
        } else if (speed <= 0) {
            total = HudText.tr("worldbox.hud.setup.duration.paused");
        } else {
            total = HudText.tr("worldbox.hud.setup.duration.total",
                    Long.toString(GameDuration.years(days)), Long.toString(days),
                    Integer.toString(speed),
                    Long.toString(GameDuration.totalMinutes(days, speed)));
        }
        // 不限时（maxGameDays=0）没有「还剩多少」这回事：按天反算只会得到 0，写成「不限时」。
        String now;
        if (!GameDuration.limited(days)) {
            now = HudText.tr("worldbox.hud.setup.duration.unlimited");
        } else if (speed <= 0) {
            now = HudText.tr("worldbox.hud.setup.duration.paused");
        } else {
            now = HudText.tr("worldbox.hud.duration.left",
                    Long.toString(GameDuration.remainingDays(state.day(), days)),
                    Long.toString(GameDuration.remainingMinutes(state.day(), days, speed)));
        }
        setDetailText("duration", total);
        setText("duration-now", now);
        // AI 宣战卡（item 303）：明细显示当前开关，两个按钮按当前值高亮；可点性与别的卡一样看 canControl。
        // AUI 的 translation 节点取 DOM 文本拿到的是键名而不是译文，所以正文一律由客户端下发。
        boolean aiWarOn = state.aiCanDeclareWarOnPlayer();
        setDetailText("aiWar", HudText.tr(
                aiWarOn ? "worldbox.hud.setup.ai_war.state.on" : "worldbox.hud.setup.ai_war.state.off"));
        boolean can = state.canControl();
        setPresetStyle("aiWar-on", can, aiWarOn);
        setPresetStyle("aiWar-off", can, !aiWarOn);
        // 默认游戏模式卡（item 364）：明细显示当前选择，两个按钮按当前值高亮；旧存档没有字段时按旁观者。
        boolean creative = "creative".equalsIgnoreCase(fieldValue(state.fields(), "defaultGameMode"));
        setDetailText("gameMode", HudText.tr(creative
                ? "worldbox.hud.setup.game_mode.creative" : "worldbox.hud.setup.game_mode.spectator"));
        setPresetStyle("gameMode-spectator", can, !creative);
        setPresetStyle("gameMode-creative", can, creative);
        // 探针：云端判据读这一行（总时长 / 剩余），不靠 OCR 认图。
        if (!total.equals(lastDurationTotal) || !now.equals(lastDurationNow)) {
            lastDurationTotal = total;
            lastDurationNow = now;
            LOGGER.info("[worldbox] 时长卡 总={} 剩={}", total, now);
        }
    }

    private void paintRuleLines(GameUiStatePayload state) {
        // 十行文案在客户端拼：标签、注释、连接符全走语言文件。服务端 describeLines() 那十句写死中文，
        // 英文客户端展开高级档就是一整块中文。行序与页面 #rule-line-0..9 一致，恒定十行。
        List<String> lines = SetupRuleLines.render(state.fields(), HudText::tr);
        for (int i = 0; i < 10; i++) {
            setText("rule-line-" + i, i < lines.size() ? lines.get(i) : "");
        }
    }

    private void paintDisasterCard(GameUiStatePayload state) {
        boolean enabled = Boolean.parseBoolean(fieldValue(state.fields(), "autoDisasters"));
        setDetailText("autoDisasters", HudText.tr(enabled ? "worldbox.hud.on" : "worldbox.hud.off"));
        setPresetStyle("autoDisasters-off", state.canControl(), !enabled);
        setPresetStyle("autoDisasters-on", state.canControl(), enabled);
    }

    private void paintInputs(GameUiStatePayload state, boolean canControl) {
        List<String> locked = lockedFields(state);
        for (String fieldKey : SetupButtons.RULE_FIELDS) {
            String value = fieldValue(state.fields(), fieldKey);
            if (SetupButtons.GOD_TOOLS_FIELD.equals(fieldKey)) {
                setText("value-" + fieldKey, HudText.tr("true".equalsIgnoreCase(value)
                        ? "worldbox.hud.on" : "worldbox.hud.off"));
                continue;
            }
            writeInput(SetupEnter.INPUT_PREFIX + fieldKey, value, canControl && !locked.contains(fieldKey));
        }
    }

    /** 输入框只在「没被聚焦」时回写，否则人正在打字会被服务端的状态覆盖。 */
    private void writeInput(String id, String value, boolean enabled) {
        Element input = document == null ? null : document.getElementById(id);
        if (input == null) {
            return;
        }
        input.setDisabled(!enabled);
        if (document.getActiveElement() == input || id.equals("input-" + editedField)) {
            return;
        }
        if (value != null && !value.equals(input.getValue())) {
            input.setValue(value);
        }
    }

    private void paintButtons(GameUiStatePayload state) {
        boolean can = state.canControl();
        boolean idle = state.phase() == GameUiStatePayload.PHASE_IDLE;
        boolean ended = state.phase() == GameUiStatePayload.PHASE_ENDED;
        boolean placing = state.phase() == GameUiStatePayload.PHASE_PLACING;
        boolean running = state.phase() == GameUiStatePayload.PHASE_RUNNING;

        for (String id : SetupButtons.ACTION_IDS) {
            boolean enabled = switch (id) {
                // 服务端 start/next 都允许从 IDLE 或 ENDED 进；重复 start 由服务端兜（会回「已经在局中」）。
                case "ui-start", "ui-next" -> can && (idle || ended);
                case "ui-end" -> can && (placing || running);
                case "ui-pause" -> can && running && !state.paused();
                default -> can && running && state.paused();
            };
            setEnabled(id, enabled, id.equals("ui-start") ? "wb-btn wb-btn-ok" : "wb-btn");
        }
        setEnabled(SetupButtons.GOD_TOOLS_TOGGLE, can, "wb-btn wb-btn-mini");
        setEnabled(SetupButtons.START_TRIAL, canStartTrial(state), "wb-btn");
        paintResetButton(can);
    }

    private static boolean canStartTrial(GameUiStatePayload state) {
        Minecraft client = Minecraft.getInstance();
        return state != null && state.canControl() && client.level != null
                && client.level.dimension().equals(Level.OVERWORLD)
                && (state.phase() == GameUiStatePayload.PHASE_IDLE || state.phase() == GameUiStatePayload.PHASE_ENDED);
    }

    /**
     * 「清空重来」：能控制设置的人就能点。
     *
     * <p>可点性照着服务端语义来：{@code SetupService.reset} 只是重建空局 + 丢存档，
     * 没有相位前置条件，所以不按相位置灰——否则会出现「服务端明明能干、按钮却灰着」的错配。</p>
     */
    private void paintResetButton(boolean can) {
        boolean allowed = can;
        boolean armed = resetConfirm.armed(System.currentTimeMillis());
        // 按钮文案不动（它由页面的 <translation> 渲染，setText 会盖掉子节点），确认态靠
        // 「单独一行红字提示 + 按钮换成危险色」表达。确认态必须仍可点（还得点第二下），
        // 只有服务端不接受的（非房主 / 上帝）才置灰。
        setEnabled(SetupButtons.RESET, allowed, armed ? "wb-btn wb-btn-bad" : "wb-btn");
        Element hint = document == null ? null : document.getElementById("ui-reset-confirm");
        if (hint != null) {
            if (armed) {
                hint.getClassList().remove("wb-hidden");
            } else {
                hint.getClassList().add("wb-hidden");
            }
        }
    }

    /** 高级区展开/收起：展开时把简单卡藏起来，让十项输入一屏放得下。 */
    private void paintAdvanced() {
        Element advanced = document == null ? null : document.getElementById("ui-advanced");
        Element cards = document == null ? null : document.getElementById("ui-cards");
        if (advanced != null) {
            if (advancedOpen) {
                advanced.getClassList().remove("wb-hidden");
            } else {
                advanced.getClassList().add("wb-hidden");
            }
        }
        if (cards != null) {
            if (advancedOpen) {
                cards.getClassList().add("wb-hidden");
            } else {
                cards.getClassList().remove("wb-hidden");
            }
        }
        // 折叠按钮的两句话都在语言文件里：这里不许再写中文（工单 260 要修的就是「英文客户端高级档整块中文」）。
        HudResources.updateCaret(document == null ? null : document.getElementById("ui-advanced-caret"), advancedOpen);
        setText("ui-advanced-label",
                HudText.tr(advancedOpen ? "worldbox.hud.setup.advanced_collapse" : "worldbox.hud.setup.advanced"));
    }

    // ------------------------------------------------------------------ DOM 小工具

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

    /** 空文本就挂 {@code wb-hidden}，不让空行占位置。 */
    private void setHintText(String id, String text) {
        Element element = document == null ? null : document.getElementById(id);
        if (element == null) {
            return;
        }
        setText(id, text);
        if (text == null || text.isBlank()) {
            element.getClassList().add("wb-hidden");
        } else {
            element.getClassList().remove("wb-hidden");
        }
    }

    private void setEnabled(String id, boolean enabled, String baseClass) {
        Element element = document == null ? null : document.getElementById(id);
        if (element == null) {
            return;
        }
        element.setDisabled(!enabled);
        String className = enabled ? baseClass : baseClass + " wb-btn-off";
        if (!className.equals(element.getClassName())) {
            element.setClassName(className);
        }
    }

    private void setPresetStyle(String id, boolean enabled, boolean selected) {
        Element element = document == null ? null : document.getElementById(id);
        if (element == null) {
            return;
        }
        element.setDisabled(!enabled);
        String className = "wb-btn wb-preset"
                + (selected ? " wb-preset-on" : "")
                + (enabled ? "" : " wb-btn-off");
        if (!className.equals(element.getClassName())) {
            element.setClassName(className);
        }
    }

    private static String fieldValue(List<String> fields, String fieldKey) {
        for (String entry : fields) {
            int split = entry.indexOf('|');
            if (split > 0 && entry.substring(0, split).equals(fieldKey)) {
                return entry.substring(split + 1);
            }
        }
        return "";
    }
}
