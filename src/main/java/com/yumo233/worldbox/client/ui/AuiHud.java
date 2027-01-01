package com.yumo233.worldbox.client.ui;

import com.sighs.apricityui.ApricityUI;
import com.sighs.apricityui.init.Document;
import com.sighs.apricityui.init.Element;
import com.sighs.apricityui.layout.Size;
import com.sighs.apricityui.loader.ClientLoader;
import com.sighs.apricityui.style.Style;
import com.sighs.apricityui.event.Event;
import com.sighs.apricityui.event.KeyEvent;

import com.mojang.blaze3d.platform.Window;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.tree.CommandNode;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import net.minecraft.client.Minecraft;
import net.minecraft.Util;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.net.GameUiStatePayload;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.yumoai.api.AuiPaths;

/**
 * 沙盘 HUD 的 AUI 实现（工单 §2）：顶部状态条 + 左上角选中面板都由 HTML/CSS 排版，
 * 数值由 sim 快照驱动；图标是 Twemoji 风格的 PNG，不用 emoji 字符。
 *
 * <p>两份页面都是<b>非 persistent 平面文档</b>（{@link Document#create}）：AUI 只在
 * {@code Minecraft.screen == null} 时把它们画到游戏画面上，所以打开背包 / 暂停菜单时
 * HUD 自动隐起、也不挡鼠标（工单 §2 最后一条）。页面默认不拦鼠标事件
 * （不写 {@code aui-mouse-events} meta），世界里的左键点选照样能点到城。</p>
 */
public final class AuiHud {

    private static final String STATUS_PATH = "worldbox/hud/status.html";

    private static Document statusDoc;
    private static String statusKey = "";
    private static long statusGeneration = -1L;
    /** Item 372：顶栏当前挂的文明阶段（1..4），-1 = 尚未下发。 */
    private static int statusEra = -1;
    private static int retryCooldown;
    private static boolean bootstrapped;
    private static boolean warned;
    private static boolean announced;

    private AuiHud() {}

    /** 释放页面 / 图标 / 种族数据，并让 AUI 重扫资源。每个进程只干一次。 */
    public static void bootstrap() {
        if (bootstrapped) {
            return;
        }
        bootstrapped = true;
        if (HudResources.ensureExtracted()) {
            ClientLoader.reloadResources();
        }
        RaceProfiles.reload();
    }

    /** 页面文档可用（创建出来了并且还活着）。 */
    public static boolean available() {
        return statusDoc != null && statusDoc.isActive();
    }

    /** 每客户端 tick 调一次：没在沙盘或 HUD 关掉就把文档拆了。 */
    public static void tick() {
        bootstrap();
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || !SandboxDimension.isSandbox(minecraft.level)) {
            remove("不在沙盘维度");
            return;
        }
        // 对局界面状态（阶段 / 剩余国家 / 规则）跟快照各来一份，状态条要读它
        GameUiClientState.frame();
        SimSnapshot snapshot = SimClientState.snapshot();
        if (snapshot == null || !snapshot.hud()) {
            if (snapshot != null && !hudOffNotice) {
                // 光把界面收掉，玩家只会以为 HUD 坏了；给一行「怎么开回来」（item 262）。每次关掉只提示一次。
                hudOffNotice = true;
                WorldBoxMod.LOGGER.info("[worldbox] HUD 关掉 → 已提示怎么开回来");
                notifyPlayer("worldbox.hud.off.hint");
            }
            remove(snapshot == null ? "还没收到快照" : "HUD 被关掉了");
            return;
        }
        if (!ensureDocuments()) {
            return;
        }
        updateStatus(snapshot);
        // Item 242：地图图层常驻行（一行当前图层 + 联盟图例）—— 跟快照同源，每 tick 对账一次
        MapLayerHud.update(snapshot);
        // Item 373 Phase 2B：王座顶栏 + 加冕演出 + 战报演出 —— 同样只读快照
        RoyalHud.update(snapshot);
    }

    /** 拆掉文档（离开沙盘 / 关 HUD）。下次进沙盘会重新创建。 */
    public static void dispose() {
        remove("外部调用");
    }

    private static void remove(String reason) {
        // item 97/98 的两块浮层也一起拆（它们各管各的文档，但生命周期跟 HUD 绑死）
        EventLogPanel.detach();
        SelectionPanel.detach();
        // Item 200：上帝面板同样跟 HUD 绑死，离开沙盘 / hud 关掉时一起拆
        GodPanel.detach();

        // Item 242：地图图层行与图例的文档同样跟 HUD 绑死，关 HUD / 离开沙盘时一起拆
        MapLayerHud.detach();
        // Item 373 Phase 2B：王座栏 / 加冕 / 战报的文档跟 HUD 绑死
        RoyalHud.detach();
        // 命中框与注入桥都跟文档走：文档拆了就别把旧矩形留着，否则关掉 HUD 之后原位还能吃世界点击。
        CONTROL_BOXES.clear();
        speedMenuHit = SpeedMenuHitTest.CLOSED;
        AiscaffoldBridge.uninstall(controlBarBridge);
        controlBarBridge = null;
        ctlSpeedOpen = false;
        hintVisible = false;
        lastControlProbe = "";
        lastHintText = "";
        resetReveal();
        revealKeyBody = null;
        if (statusDoc == null) {
            return;
        }
        WorldBoxMod.LOGGER.info("worldbox AUI HUD 已拆掉：{}", reason);
        ApricityUI.removeDocument(STATUS_PATH);
        statusDoc = null;
        statusKey = "";
    }

    private static boolean ensureDocuments() {
        if (statusDoc != null && statusDoc.isActive()) {
            return true;
        }
        if (retryCooldown > 0) {
            retryCooldown--;
            return false;
        }
        if (statusDoc != null) {
            remove("文档已失效，重建");
        }
        statusDoc = Document.create(STATUS_PATH);
        if (statusDoc == null) {
            // 页面没释放出来（模板缺失）：退纯文字，过 5 秒再试一次
            retryCooldown = 100;
            if (!warned) {
                warned = true;
                WorldBoxMod.LOGGER.warn("worldbox HUD 页面没建出来（{}），退回纯文字版本", STATUS_PATH);
            }
            return false;
        }
        statusKey = "";
        statusGeneration = -1L;
        statusEra = -1;
        resetReveal();
        // 先按当前 GUI 档位把 zoom 拨到位，下面的「视口 WxH」和第一帧排版才用得上补偿后的视口（item 117）
        applyGuiScaleCompensation(statusDoc, STATUS_PATH);
        if (!announced) {
            announced = true;
            WorldBoxMod.LOGGER.info("worldbox AUI HUD 页面已就绪: {}（视口 {}x{}）", STATUS_PATH,
                    statusDoc.getViewportSize().width(), statusDoc.getViewportSize().height());
        }
        return true;
    }

    /**
     * 控制条上可点的元素 id，顺序与页面一致（Item 298）。
     *
     * <p>{@code chip-speed} 也吃进来：它是老的循环倍速芯片，点它照样轮下一档，
     * 跟控制条上的直选档并存，谁也没挡谁。</p>
     */
    private static final List<String> CONTROL_IDS = List.of(
            ControlBar.CHIP_SPEED, ControlBar.MENU_TOGGLE, ControlBar.YEAR);
    private static final String SPEED_MENU_ID = "ctl-speed-menu";
    private static final List<String> SPEED_IDS = List.of(
            "ctl-speed-0", "ctl-speed-1", "ctl-speed-2", "ctl-speed-4", "ctl-speed-8");

    /** 控制条与菜单在 AUI 布局坐标中各自测量。 */
    private static final List<SetupHitTest.Box> CONTROL_BOXES = new ArrayList<>();
    private static SpeedMenuHitTest speedMenuHit = SpeedMenuHitTest.CLOSED;
    /** Item 412：「速度 ▾」展开态（默认收起，5 档在 #ctl-speed-menu 里挂 wb-hidden）。 */
    private static volatile boolean ctlSpeedOpen;
    /** Item 412：说明行当前是否露出（idle 时不占位）。 */
    private static volatile boolean hintVisible;
    /** Item 412：上一次打控制条探针的状态串，只在变的时候打。 */
    private static String lastControlProbe = "";
    /** Item 412：云端悬停投递（Xvfb 里真鼠标是冻的）—— 把「指针在 GUI (x,y)」留给 {@link #updateControlHint}。 */
    private static final long HOVER_PROBE_TTL_MS = 120_000L;
    private static volatile boolean hoverProbeOn;
    private static volatile double hoverProbeX;
    private static volatile double hoverProbeY;
    private static volatile long hoverProbeUntil;
    /** 上一次写进 {@code #ctl-hint-text} 的悬停说明，只在变的时候写 DOM。 */
    private static String lastHintText = "";
    /** Item 408：可展开目标，H 键按这个顺序轮转焦点。 */
    private static final List<String> REVEAL_IDS = List.of("chip-cities", "chip-armies", "ctl-hint");
    private static final HudReveal CITIES_REVEAL = new HudReveal();
    private static final HudReveal ARMIES_REVEAL = new HudReveal();
    private static final HudReveal HINT_REVEAL = new HudReveal();
    /** 减少动效开关（{@code /worldbox ui motion off}）：关掉后展开/收回直达终态；
     *  同时给每份 HUD 文档的 body 挂 {@code wb-reduce-motion} 类，把 hud.css 的
     *  动效 token 归零（Item 415，见 hud.css「全局减少动效回退」段）。 */
    private static boolean hudMotion = true;
    private static String lastRevealFocus = "";
    private static Element revealKeyBody;
    /** HUD 的 mcadb 注入桥句柄：装过一次就不重装（单例槽，重复注册会顶掉别人）。 */
    private static Object controlBarBridge;
    /** 上一次打时长探针日志的整行文案，只在变的时候打。 */
    private static String lastDurationText = "";
    /** 上一次打探针日志的速度 / 倒计时文案，只在变的时候打。 */
    private static String lastSpeedText = "";
    private static String lastCountdownText = "";
    /** HUD 被关掉时只提示一次；HUD 回来（updateStatus 跑起来）就复位。 */
    private static boolean hudOffNotice;

    private static void updateStatus(SimSnapshot snapshot) {
        int cities = snapshot.cities().size();
        int armies = snapshot.armies().size();
        boolean paused = snapshot.speed() == 0;
        // 「1 倍」——芯片原来只写一个「x1」，没人看得懂是倍速还是秒数（2026-12-08 主人看图拍的板）。
        // 暂停时直接写「已暂停」，跟倒计时芯片的「--」一起看就明白时间停了。文案全在语言文件（item 175）。
        String speed = paused
                ? HudText.tr("worldbox.hud.status.paused")
                : HudText.tr("worldbox.hud.status.speed", snapshot.speed());
        // 倒计时芯片加单位，说明白是「还有多久换天」，不是速度。小数位由代码定（{@code %.1f}），模板只放 %s。
        String countdown = paused ? "--"
                : HudText.tr("worldbox.hud.status.countdown",
                        Long.toString(Math.max(0L, Math.round(SimClientState.countdownMillis() / 1000.0))));
        long generation = statusDoc.getRefreshGeneration();
        if (generation != statusGeneration) {
            // 文档被资源重载刷新过，DOM 是新的一张白纸
            statusGeneration = generation;
            statusKey = "";
            // 重载后的页面默认收起，提示行从空白重新渲染。
            hintVisible = false;
            // 新文档里的 #ctl-hint 是空的；缓存不清，鼠标原地不动就永远补不上这一行。
            lastHintText = "";
            tierAppliedKey.remove(statusDoc);
            resetReveal();
        }
        boolean compact = FieldLayout.measure((int) Math.round(statusDoc.getViewportSize().width()),
                (int) Math.round(statusDoc.getViewportSize().height())).compact();
        GameUiStatePayload game = GameUiClientState.snapshot();
        String phase = fieldPhase(snapshot, game);
        boolean ended = snapshot.phase() == SimSnapshot.PHASE_ENDED
                || (game != null && game.phase() == GameUiStatePayload.PHASE_ENDED);
        if (ended) ctlSpeedOpen = false;
        if (statusDoc.body != null) {
            styleFlag(statusDoc.body, "wb-time-stopped", paused);
            styleFlag(statusDoc.body, "wb-round-ended", ended);
        }
        if (compact) {
            speed = speedControlLabel(snapshot.speed());
            countdown = paused ? "–" : HudText.tr("worldbox.hud.field.seconds",
                    Math.max(0L, (SimClientState.countdownMillis() + 999L) / 1000L));
        }
        if (snapshot.trialTime() >= 0) {
            long units = snapshot.trialTime() + SimClientState.elapsedMillis() * snapshot.speed() / 50L;
            long hour = Math.min(23L, units / com.yumo233.worldbox.sim.SimControl.TRIAL_HOUR_TICKS);
            countdown = (hour < 10 ? "0" : "") + hour + ":00";
        }
        // 先同步展开态，再量当帧实际显示的浮层。
        applySpeedMenuState();
        refreshControlBoxes();
        ensureInputBridge();
        // 速度档点亮、剩余时长、悬停说明：三样都每帧对账，量不到就空着，不编数字。
        paintControlButtons(snapshot);
        String duration = durationText(snapshot);
        updateControlHint(snapshot);
        hudOffNotice = false;
        // Item 372：顶栏羊皮纸随文明阶段换色。阶段 = 场上最高城 tier，跟状态条文案无关，
        // 所以单独对账、不并进文本抖键；只在阶段变化时增删 body.wb-era-N，不逐帧重挂。
        applyStatusEra(snapshot);
        // 语言码掺进去抖键：换语言时数值没变，不加重画条件就会停在上一种语言（item 175）。
        // Item 412：「速度 ▾」按钮上的当前档文本跟着 speed 走（收起时也能一眼看到当前档）。
        String speedLabel = compact ? speedControlLabel(snapshot.speed())
                : HudText.tr("worldbox.hud.ctl.menu", speedControlLabel(snapshot.speed()));
        String key = HudText.language() + "|" + snapshot.day() + "|" + speed + "|" + cities + "|" + armies + "|"
                + countdown + "|" + phase + "|" + duration + "|" + speedLabel;
        if (!key.equals(statusKey)) {
            statusKey = key;
            setText(statusDoc, "phase", phase);
            setText(statusDoc, "day", Long.toString(snapshot.day()));
            setText(statusDoc, "speed", speed);
            setText(statusDoc, "ctl-speed-label", speedLabel);
            setText(statusDoc, "cities", compact ? Integer.toString(cities) : HudText.tr("worldbox.hud.status.cities", cities));
            setText(statusDoc, "armies", compact ? Integer.toString(armies) : HudText.tr("worldbox.hud.status.armies", armies));
            setText(statusDoc, "cities-label", HudText.tr("worldbox.hud.status.cities.label"));
            setText(statusDoc, "armies-label", HudText.tr("worldbox.hud.status.armies.label"));
            setText(statusDoc, "countdown", countdown);
            setText(statusDoc, "ctl-dur", duration);
            // 探针：云端判据读这一行的「剩=/约=/总=」三个数，不靠看图数（Item 298）。
            if (!duration.equals(lastDurationText)) {
                lastDurationText = duration;
                WorldBoxMod.LOGGER.info("[worldbox] 时长 剩={} 当前天={} 总天={} 速度={}",
                        duration, snapshot.day(), GameDuration.totalDays(maxGameDays()),
                        snapshot.speed());
            }
            // 探针：状态条这两格是 item 262 的判据来源（云端 grep 这两行就够，不靠看图）。
            if (!speed.equals(lastSpeedText) || !countdown.equals(lastCountdownText)) {
                lastSpeedText = speed;
                lastCountdownText = countdown;
                WorldBoxMod.LOGGER.info("[worldbox] 状态条 速度={} 倒计时={} 阶段={}", speed, countdown, phase);
            }
        }
        // Item 408：悬停/焦点展开逐帧推进，不并进文本抖键。
        updateReveal();
    }

    /**
     * Item 372：顶栏羊皮纸的文明阶段皮肤。
     *
     * <p>阶段 = 当前快照所有城市 tier 的最大值（1..4），无城市按 1 兜底。只在阶段变化时给
     * {@code statusDoc} 的 body 增删 {@code wb-era-N}，与状态条文本对账（{@link #updateStatus}）
     * 解耦：阶段换了但文案没变时也要换肤，文案变了而阶段没变时不重挂类。</p>
     */
    private static void applyStatusEra(SimSnapshot snapshot) {
        if (statusDoc == null || statusDoc.isDisposed()) {
            return;
        }
        int era = 1;
        for (SimSnapshot.CityInfo city : snapshot.cities()) {
            if (city.tier() > era) {
                era = city.tier();
            }
        }
        if (era == statusEra) {
            return;
        }
        statusEra = era;
        Element body = statusDoc.body;
        if (body != null) {
            // DOMTokenList 没有遍历接口，逐个摘掉上一轮的 wb-era-* 再挂新阶段。
            body.getClassList().remove("wb-era-1");
            body.getClassList().remove("wb-era-2");
            body.getClassList().remove("wb-era-3");
            body.getClassList().remove("wb-era-4");
            body.getClassList().add("wb-era-" + era);
        }
        WorldBoxMod.LOGGER.info("[worldbox] 顶栏文明阶段 era={}（最高城 tier，cities={}）",
                era, snapshot.cities().size());
    }

    /**
     * 状态条第一个 chip 的文案：阶段 + 剩余人数（选点阶段是「已选/总数」，之后是「还剩几国」）。
     *
     * <p>挤在一个 chip 里是为了不把状态条撑宽（5 个 chip 已经占满快捷栏那条高度）。</p>
     */
    private static void styleFlag(Element element, String name, boolean active) {
        if (active) element.getClassList().add(name);
        else element.getClassList().remove(name);
    }

    private static String fieldPhase(SimSnapshot sim, GameUiStatePayload ui) {
        // 直接用 setup 开局时还没有大厅快照，不能让正在运转的地图一直显示「等待」。
        if (sim.phase() == SimSnapshot.PHASE_RUNNING || (sim.day() > 0 && !sim.cities().isEmpty()
                && sim.phase() == SimSnapshot.PHASE_IDLE && (ui == null || ui.phase() == 0))) {
            int count = ui != null && ui.phase() == GameUiStatePayload.PHASE_RUNNING
                    ? ui.survivors() : sim.polities().size();
            return HudText.tr("worldbox.hud.field.realms", count);
        }
        return phaseChip(ui, sim.speed() == 0);
    }

    private static String phaseChip(GameUiStatePayload state, boolean paused) {
        if (state == null) {
            return HudText.tr("worldbox.hud.phase.waiting");
        }
        return switch (state.phase()) {
            case GameUiStatePayload.PHASE_PLACING ->
                    HudText.tr("worldbox.hud.phase.placing", state.placed(), state.participants());
            case GameUiStatePayload.PHASE_RUNNING -> HudText.tr(
                    paused ? "worldbox.hud.phase.paused" : "worldbox.hud.phase.running", state.survivors());
            case GameUiStatePayload.PHASE_ENDED ->
                    HudText.tr("worldbox.hud.phase.ended", state.survivors());
            default -> HudText.tr("worldbox.hud.phase.waiting");
        };
    }

    private static void setText(Document document, String id, String value) {
        Element element = document.getElementById(id);
        if (element == null) {
            return;
        }
        String text = value == null || value.isEmpty() ? HudText.dash() : value;
        if (!text.equals(element.getTextContent())) {
            element.setTextContent(text);
        }
    }

    // ------------------------------------------------------------------ 界面缩放（item 117）

    /** 事件日志 / 选中信息两块浮层的模板路径（它们由各自的 Panel 类建文档，这里只用来扫）。 */
    private static final String EVENTLOG_PATH = "worldbox/hud/eventlog.html";
    private static final String PANEL_PATH = "worldbox/hud/panel.html";

    /** 缩放补偿只应用于本 HUD 的页面。 */
    private static final List<String> HUD_PATHS = List.of(STATUS_PATH, EVENTLOG_PATH, PANEL_PATH,
            com.yumo233.worldbox.client.setup.PlacementConfirmHud.PATH,
            // Item 200：上帝面板也是我们的平面文档，zoom 必须跟着 GUI 档位补偿，
            // 否则面板会按未补偿的视口排版、按钮框和真实命中区对不上。
            GodPanel.PATH,
            // Item 242：图层行是常驻浮层，同样吃缩放补偿（色块是 GUI 像素，不补偿会偏）
            MapLayerHud.PATH,
            // Item 373 Phase 2B：王座顶栏 / 加冕 / 战报也是常驻浮层，缩放补偿要跟上
            RoyalHud.PATH, EndingPanel.PATH);

    /**
     * 只进探针、<b>不</b>进缩放补偿的文档：yumoai 的聊天 HUD（工单 place-confirm-fix C 条要读它的
     * 提示行矩形）。缩放补偿是我们自己的页面口径，别人的文档不能拿去改。
     */
    private static final List<String> PROBE_ONLY_PATHS = List.of(AuiPaths.HUD_PATH);

    /** 每个页面上次打日志时的「档位 + 视口尺寸」，用来避免每 tick 刷屏。 */
    private static final Map<String, String> zoomLoggedKey = new HashMap<>();

    /**
     * 每个文档上次写进内联样式的「形态 + 宽高」，用来去抖（没变就不写，省一次重排）。
     *
     * <p>键是 <b>文档实例</b> 而不是路径：{@link SelectionPanel} 在「无选中」时会整份
     * detach 文档、下次又新建一份，新建的那份内联样式是空的。若按路径去抖，键相同就会跳过，
     * 于是面板会一直缺尺寸（宽 0、看不见）。按实例键后，新文档自然拿到第一次写入。</p>
     */
    private static final Map<Document, String> overlayAppliedKey = new java.util.IdentityHashMap<>();

    /**
     * 每 tick 收尾（{@link EventPriority#LOWEST}）：把 4 个 HUD 文档的 zoom 对齐到当前 GUI 档位。
     *
     * <p>放在最后是因为事件日志 / 选中信息两块浮层是在 {@code SandboxHud} 的 tick 里才建文档的，
     * 早于它跑就会漏掉刚建出来的文档。文档没变化时 {@code setViewportZoom} 内部直接返回，
     * 不会触发重排，所以每 tick 调一次很便宜。</p>
     */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onClientTickLate(ClientTickEvent.Post event) {
        compensateHudDocuments();
        MapLayerHud.placeLegend();
    }

    /**
     * 文档建好 / 重载后立刻补偿一次，不等 tick（重载后视口可能还是旧的，先拨到位再排版）。
     */
    private static void applyGuiScaleCompensation(Document document, String path) {
        // 文档自身提供布局尺寸，鼠标和原版绘制则使用 GUI 单位。
        if (document == null || document.isDisposed()) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        Window window = minecraft == null ? null : minecraft.getWindow();
        if (window == null) {
            return;
        }
        int guiScale = (int) Math.round(window.getGuiScale());
        double zoom = com.yumo233.yumoai.ui.AuiGuiScale.hudZoom(guiScale, window.getScreenHeight());
        boolean relaid = document.setViewportZoom(zoom);
        Size size = document.getViewportSize();
        // 视口尺寸也会随窗口变化（同档位下改窗口大小不换档），所以日志键带上宽高：
        // 门禁 G180 读的就是这条「AUI 视口」日志里的 WxH。
        String key = guiScale + "|" + Math.round(size.width()) + "x" + Math.round(size.height());
        if (!relaid && key.equals(zoomLoggedKey.get(path))) {
            return;
        }
        zoomLoggedKey.put(path, key);
        WorldBoxMod.LOGGER.info("[worldbox] AUI 视口 doc={} guiScale={} zoom={} viewport={}x{}", path, guiScale,
                String.format(Locale.ROOT, "%.2f", zoom), Math.round(size.width()), Math.round(size.height()));
    }

    static double scale() {
        Window window = Minecraft.getInstance().getWindow();
        return AuiHudScale.renderScale((int) Math.round(window.getGuiScale()), window.getScreenHeight());
    }

    static double toLayout(double gui) {
        return gui / scale();
    }

    /** 扫一遍已打开的 HUD 文档，逐个对齐 zoom（按 {@link #HUD_PATHS} 白名单，别的文档不碰）。 */
    private static void compensateHudDocuments() {
        Minecraft minecraft = Minecraft.getInstance();
        Window window = minecraft == null ? null : minecraft.getWindow();
        if (window == null) {
            return;
        }
        int viewportWidth = (int) Math.round(toLayout(window.getGuiScaledWidth()));
        int viewportHeight = (int) Math.round(toLayout(window.getGuiScaledHeight()));
        int selectedKind = SimClientState.selectedKind();
        boolean hasSelection = selectedKind == SimSnapshot.SELECT_CITY
                || selectedKind == SimSnapshot.SELECT_ARMY
                || SelectionPanel.available();
        // 去抖表按文档实例键，拆掉的文档不会自己消失；顺手清掉已 dispose 的条目，别让表长。
        var appliedIterator = overlayAppliedKey.keySet().iterator();
        while (appliedIterator.hasNext()) {
            Document stale = appliedIterator.next();
            if (stale == null || stale.isDisposed()) {
                appliedIterator.remove();
            }
        }
        var layout = FieldLayout.measure(viewportWidth, viewportHeight);
        var tools = GodPanel.openDockFootprint();
        boolean tight = layout.singleRow(tools);
        tierAppliedKey.keySet().removeIf(stale -> stale == null || stale.isDisposed());
        for (Document document : Document.getAll()) {
            if (document == null || document.isDisposed()) {
                continue;
            }
            String path = document.getPath();
            if (path == null || !HUD_PATHS.contains(path)) {
                continue;
            }
            applyGuiScaleCompensation(document, path);
            if (EndingPanel.PATH.equals(path)) continue;
            applyOverlayBudget(document, path, viewportWidth, viewportHeight, hasSelection);
            applyViewportTier(document, path, layout, hasSelection, tools, tight);
        }
    }

    /**
     * 把预算算出来的裸 px 宽高写进文档根元素（{@code --wb-ov-w} / {@code --wb-ov-h}），
     * 并给 {@code <body>} 挂 {@code form-<形态>} 类。
     *
     * <p>两块浮层都接预算（Item 414 起左侧旧选择面板已退役）：左 {@code #eventlog}、
     * 右 {@code #selpanel} 都吃 {@code --wb-ov-w} / {@code --wb-ov-h}（见 hud.css 的
     * {@code .wb-log} / {@code .wb-sel}）。</p>
     *
     * <p>只在形态或尺寸变了才写：写内联样式会作废样式缓存、下一个 tick 重排，
     * 每 tick 都写就等于每 tick 重排。去抖键 = 形态 + 宽高。</p>
     *
     * <p>AUI 1.3.2 的 {@code max-height} / {@code max-width} 只认裸长度（{@code calc()} /
     * {@code min()} 的 {@code numberValue()} 是 null，会被静默跳过），所以下发的是
     * {@code 176px} 这种裸 px，由 CSS 用 {@code var()} 吃。</p>
     */
    private static void applyOverlayBudget(Document document, String path, int viewportWidth, int viewportHeight,
                                           boolean hasSelection) {
        AuiHudScale.OverlayPage page = switch (path) {
            case EVENTLOG_PATH -> AuiHudScale.OverlayPage.EVENTLOG;
            case PANEL_PATH -> AuiHudScale.OverlayPage.PANEL;
            default -> null;
        };
        if (page == null || document.isDisposed()) {
            return;
        }
        AuiHudScale.OverlaySlot slot = AuiHudScale.overlaySlot(page, viewportWidth, viewportHeight, hasSelection);
        String form = "form-" + slot.form();
        String key = form + "|" + slot.width() + "x" + slot.height();
        String applied = overlayAppliedKey.get(document);
        if (key.equals(applied)) {
            return;
        }
        overlayAppliedKey.put(document, key);
        Element root = document.documentElement;
        if (root != null) {
            root.setInlineStyleProperty("--wb-ov-w", slot.width() + "px");
            root.setInlineStyleProperty("--wb-ov-h", slot.height() + "px");
        }
        Element body = document.body;
        if (body != null) {
            // 换形态时把上一个 form 类摘掉。DOMTokenList 没有遍历接口（只有
            // getLength/contains/add/remove/toggle），所以从上一轮的键里取旧类名，
            // 不在 DOM 上另存属性（setAttribute 会多一条 mutation 记录）。
            if (applied != null && applied.indexOf('|') > 0) {
                String previousForm = applied.substring(0, applied.indexOf('|'));
                if (!previousForm.equals(form)) {
                    body.getClassList().remove(previousForm);
                }
            }
            body.getClassList().add(form);
        }
        WorldBoxMod.LOGGER.info("[worldbox] 覆盖层预算 doc={} page={} vw={} vh={} form={} size={}x{}",
                path, page, viewportWidth, viewportHeight, form, slot.width(), slot.height());
    }

    /**
     * 每份文档上次下发的「视口 + 字号档」指纹（没变就不写内联样式、不打日志）。
     * 按文档实例键，不按路径：拆了文档又新建一份时内联样式是空的，按路径去抖会跳过（同
     * {@link #overlayAppliedKey}）。
     */
    private static final Map<Document, String> tierAppliedKey = new java.util.IdentityHashMap<>();

    /** HUD 字号档（Item 295）：不跟 MC 的 GUI 档位走，只看真实 GUI 视口高。 */
    private static final int HUD_FONT = 13;
    /** 小视口折行时保留的行数（城 4 行 / 军 3 行），其余折进 +N 角标。 */
    private static final int FOLD_KEEP_CITY = 4;
    private static final int FOLD_KEEP_ARMY = 3;

    /**
     * 把「真实下发的 GUI 视口」落到页面上（Item 295）：字号独立档 + 小视口折行。
     *
     * <p>为什么不在 CSS 里用 {@code @media (max-height: 400px)}：那条写死的 400 与
     * {@link OverlayBudget#SMALL_VIEWPORT_HEIGHT}（300）不是同一个口径，640×360 明明不是小视口
     * 却把 8 行藏了、+N 角标还照写 +7/+1。这里一律按预算模块的常量 + 真实视口高判，
     * 并把 {@code --wb-hud-font} 与 {@code body.wb-small-view} 一起下发，CSS 只认这两个口子。</p>
     */
    private static void applyViewportTier(Document document, String path, FieldLayout layout,
                                          boolean hasSelection, GodPanelLayout.Box tools, boolean tight) {
        if (document.isDisposed()) {
            return;
        }
        int viewportWidth = layout.width();
        int viewportHeight = layout.height();
        boolean small = OverlayBudget.isSmallViewport(viewportWidth, viewportHeight);
        int font = HUD_FONT;
        // Item 411：选中面板的折叠还取决于会话内的展开记忆（点过「+N」），展开态一变就要重算。
        boolean panelDoc = PANEL_PATH.equals(path);
        boolean panelExpanded = panelDoc && SelectionPanel.isFoldExpanded();
        int limit = panelDoc ? layout.selectionLimit(panelExpanded, tools) : 0;
        // Item 415：动效开关也要进指纹，否则 motion off 时已挂过档的文档不会重挂 body 类。
        String key = viewportWidth + "x" + viewportHeight + "|" + font + "|m" + (hudMotion ? 1 : 0)
                + "|t" + tight + (panelDoc ? "|x" + panelExpanded + "|h" + limit : "")
                + (RoyalHud.PATH.equals(path) ? "|s" + hasSelection : "");
        if (key.equals(tierAppliedKey.get(document))) {
            return;
        }
        tierAppliedKey.put(document, key);
        Element root = document.documentElement;
        if (root != null) {
            root.setInlineStyleProperty("--wb-view-w", viewportWidth + "px");
            root.setInlineStyleProperty("--wb-view-h", viewportHeight + "px");
            root.setInlineStyleProperty("--wb-hud-font", font + "px");
        }
        // 缩放切换时，AUI 可能沿用上个视口的 CSS 变量。直接更新尺寸，保留玩家拖动的坐标。
        if (STATUS_PATH.equals(path)) {
            setInline(document.getElementById("status"), "width", layout.ledgerWidth() + "px");
        } else if (EVENTLOG_PATH.equals(path)) {
            setInline(document.getElementById("eventlog"), "width", layout.reportWidth() + "px");
        } else if (panelDoc) {
            Element panel = document.getElementById("selpanel");
            setInline(panel, "width", layout.selectionWidth() + "px");
            setInline(panel, "max-height", limit + "px");
            setInline(document.getElementById("sel-details"), "max-height", layout.detailLimit(limit) + "px");
        } else if (RoyalHud.PATH.equals(path)) {
            Element throne = document.getElementById("wb-throne");
            int right = tight ? (layout.stacked() ? layout.controlsWidth() + 12 : 6) : layout.throneRight(hasSelection);
            int top = tight ? layout.singleRowTop() : layout.throneTop(hasSelection);
            int width = tight ? viewportWidth - right - 6 : layout.throneWidth(hasSelection);
            setInline(throne, "right", right + "px");
            setInline(throne, "top", top + "px");
            setInline(throne, "max-width", width + "px");
            for (String id : List.of("wb-coronation", "wb-bulletin")) {
                Element notice = document.getElementById(id);
                setInline(notice, "left", layout.noticeLeft() + "px");
                setInline(notice, "width", layout.noticeWidth() + "px");
                setInline(notice, "top", layout.noticeTop() + "px");
            }
        }
        if (root != null) {
            root.setInlineStyleProperty("--wb-ledger", layout.ledgerWidth() + "px");
            root.setInlineStyleProperty("--wb-controls", layout.controlsWidth() + "px");
            root.setInlineStyleProperty("--wb-rail-top", layout.railTop() + "px");
            root.setInlineStyleProperty("--wb-rail-limit", layout.railLimit() + "px");
            root.setInlineStyleProperty("--wb-log-top", layout.reportTop() + "px");
            root.setInlineStyleProperty("--wb-log-width", layout.reportWidth() + "px");
            root.setInlineStyleProperty("--wb-sheet-width", layout.selectionWidth() + "px");
        }
        Element body = document.body;
        if (body != null) {
            styleFlag(body, "wb-compact", layout.compact());
            styleFlag(body, "wb-stacked", layout.stacked());
            styleFlag(body, "wb-inline-clock", layout.inlineClock());
            styleFlag(body, "wb-dock-tight", tight);
            if (panelDoc) styleFlag(body, "wb-sel-dense", layout.compactSelection(limit));
            if (small) {
                body.getClassList().add("wb-small-view");
            } else {
                body.getClassList().remove("wb-small-view");
            }
            // Item 415：减少动效开关落到 body 类，hud.css 里 body.wb-reduce-motion
            // 把 --wb-motion-fast / --wb-motion-base 归零（过渡降为 0ms）。
            if (hudMotion) {
                body.getClassList().remove("wb-reduce-motion");
            } else {
                body.getClassList().add("wb-reduce-motion");
            }
            if (panelDoc) {
                if (panelExpanded) {
                    body.getClassList().add("wb-sel-expanded");
                } else {
                    body.getClassList().remove("wb-sel-expanded");
                }
            }
        }
        if (STATUS_PATH.equals(path) && ctlSpeedOpen) refreshControlBoxes();
        boolean counted = PANEL_PATH.equals(path);
        int rowsCity = counted ? foldTotal(document, "wb-selcity") : 0;
        int rowsArmy = counted ? foldTotal(document, "wb-selarmy") : 0;
        int rowsExtra = counted ? foldTotal(document, "wb-selx") : 0;
        // 旧字段口径（只算小视口档的保留数溢出，item295 判据还读它），保持不变。
        int foldedCity = counted ? foldHidden(rowsCity, FOLD_KEEP_CITY, small) : 0;
        int foldedArmy = counted ? foldHidden(rowsArmy, FOLD_KEEP_ARMY, small) : 0;
        // Item 411：主次分层的折叠判定（常态默认收起核心 ≤5 行，点过「+N」展开后全留）。
        SelectionFold fold = SelectionFold.of(rowsCity, rowsArmy, rowsExtra, small, !panelExpanded);
        if (counted) {
            // 折哪些行由 SelectionFold 推出来（CSS 只认 Java 挂的 wb-folded），不写死行 id。
            // 折算三行（wb-selx）不分城 / 军，默认也折进「+N」。
            markFolded(document, "wb-selcity", fold.keepCity());
            markFolded(document, "wb-selarmy", fold.keepArmy());
            markFolded(document, "wb-selx", fold.keepExtra());
            // 按钮文案：收起写 +N（被折掉的行数），展开写「收起」（点一下能收回去）。
            setBadgeText(document, "sel-more-city", SelectionPanel.foldBadgeLabel(fold.badgeCity(), panelExpanded));
            setBadgeText(document, "sel-more-army", SelectionPanel.foldBadgeLabel(fold.badgeArmy(), panelExpanded));
        }
        WorldBoxMod.LOGGER.info(
                "[worldbox] HUD-FONT doc={} vw={} vh={} tier={} size={} small={} fold_threshold={} "
                        + "threshold_source=OverlayBudget.SMALL_VIEWPORT_HEIGHT rows_city={} rows_army={} "
                        + "folded_city={} folded_army={} hardcoded_400_would_fold={} "
                        + "collapsed={} hidden_city={} hidden_army={} hidden_extra={} visible_rows={}",
                path, viewportWidth, viewportHeight, small ? "small" : "normal", font, small ? 1 : 0,
                OverlayBudget.SMALL_VIEWPORT_HEIGHT, rowsCity, rowsArmy, foldedCity, foldedArmy,
                viewportHeight <= 400 ? 8 : 0,
                panelExpanded ? 0 : 1, fold.hiddenCity(), fold.hiddenArmy(), fold.hiddenExtra(),
                counted ? SelectionPanel.foldVisibleRows() : 0);
    }

    /** 数某一类行有多少条（+N 角标自己带同类 class，要跳过）。 */
    private static int foldTotal(Document document, String className) {
        int total = 0;
        for (Element element : document.getElementsByClassName(className)) {
            if (element.getClassList().contains("wb-sel-more")) {
                continue;
            }
            total++;
        }
        return total;
    }

    /** 按「保留前 keep 行」把组内其余行挂上 wb-folded，保留的前 keep 行摘掉（展开态 keep = 总数）。 */
    private static void markFolded(Document document, String className, int keep) {
        int index = 0;
        for (Element element : document.getElementsByClassName(className)) {
            if (element.getClassList().contains("wb-sel-more")) {
                continue;
            }
            if (index >= keep) {
                element.getClassList().add("wb-folded");
            } else {
                element.getClassList().remove("wb-folded");
            }
            index++;
        }
    }

    /** 折掉的行数 = 总数 − 保留数（不是小视口就是 0，一条都不折）。 */
    private static int foldHidden(int total, int keep, boolean small) {
        if (!small) {
            return 0;
        }
        return Math.max(0, total - keep);
    }

    /** Item 411：「+N」点了展开 / 收起后清掉去重指纹，下一个 tick 重算折叠（见 applyViewportTier）。 */
    public static void refreshFold() {
        tierAppliedKey.clear();
    }

    private static void setBadgeText(Document document, String id, String text) {
        Element badge = document.getElementById(id);
        if (badge != null && !text.equals(badge.getTextContent())) {
            badge.setTextContent(text);
        }
    }

    /**
     * {@code /worldbox ui rects}：只读探针，把每个 HUD 文档的视口尺寸和各浮层元素的
     * 包围盒一行一个打到日志（门禁 G176 / G177 靠它取数）。
     *
     * <p>照 {@code ViewCommands} 的挂法：挂到服务端已经建好的 {@code worldbox → ui} 上，
     * 别整棵 register 把同名根顶掉。命令在客户端线程之外被调用时切回渲染线程再取几何。</p>
     */
    @SubscribeEvent
    public static void onRegisterClientCommands(RegisterClientCommandsEvent event) {
        LiteralArgumentBuilder<CommandSourceStack> rects = Commands.literal("rects")
                .executes(context -> printRects(context.getSource()));
        // item 258：把选中面板滚到底并打印四行决策指标（标签 / 数值 / 行首图标加载结果）。
        LiteralArgumentBuilder<CommandSourceStack> panelscroll = Commands.literal("panelscroll")
                .executes(context -> printPanelScroll(context.getSource()));
        // Item 411：选中面板主次分层探针 —— 打 `[worldbox] panel fold collapsed=…` 一行；
        // click 子命令按按钮真实包围盒中心走 SelectionPanel.handleFoldClick（跟鼠标点击同一条路）。
        LiteralArgumentBuilder<CommandSourceStack> panelfold = Commands.literal("panelfold")
                .executes(context -> printPanelFold(context.getSource()))
                .then(Commands.literal("click").executes(context -> clickPanelFold(context.getSource())));
        // Item 408：hover / focus 展开的读数与减少动效开关。
        LiteralArgumentBuilder<CommandSourceStack> reveal = Commands.literal("reveal")
                .executes(context -> printReveal(context.getSource()));
        LiteralArgumentBuilder<CommandSourceStack> motion = Commands.literal("motion")
                .executes(context -> setHudMotion(context.getSource(), !hudMotion))
                .then(Commands.literal("on").executes(context -> setHudMotion(context.getSource(), true)))
                .then(Commands.literal("off").executes(context -> setHudMotion(context.getSource(), false)));
        // Item 415：视觉证据探针——把展开进度钉死在 mid(0.5)/full(1.0)，云端拍「展开中/收起中」
        // 中间帧用；off / 无参解除。只在动效开启时生效，减少动效下 update() 先走 snap，探针被忽略。
        LiteralArgumentBuilder<CommandSourceStack> motionhold = Commands.literal("motionhold")
                .executes(context -> setProbeHold(context.getSource(), -1.0d))
                .then(Commands.literal("mid").executes(context -> setProbeHold(context.getSource(), 0.5d)))
                .then(Commands.literal("full").executes(context -> setProbeHold(context.getSource(), 1.0d)))
                .then(Commands.literal("off").executes(context -> setProbeHold(context.getSource(), -1.0d)));
        // Item 200：上帝面板的显隐 / 分类 / 根矩形 / 回话一行（门禁读它判「有权限时在、没权限时不在」）。
        // **刻意不挂在 ui 下面**：ui 那一支带 opOrGod 门槛，而这条探针要在「玩家被 deop 之后」
        // 还能读到读数 —— 那正是证明「没权限就不显示」的那一段。所以挂到 worldbox 根下当独立一支。
        LiteralArgumentBuilder<CommandSourceStack> godPanel = Commands.literal("godpanel")
                .executes(context -> printGodPanel(context.getSource()));
        CommandNode<CommandSourceStack> worldbox = event.getDispatcher().getRoot().getChild("worldbox");
        if (worldbox == null) {
            // 客户端命令先于服务端命令树合并，这里可能还看不到 worldbox 根：
            // 照 ViewCommands 的做法先注册一棵，随后同名节点会合到一起。
            event.getDispatcher().register(Commands.literal("worldbox")
                    .then(Commands.literal("ui").then(rects).then(panelscroll).then(panelfold).then(reveal).then(motion).then(motionhold))
                    .then(godPanel));
            return;
        }
        CommandNode<CommandSourceStack> ui = worldbox.getChild("ui");
        if (ui == null) {
            worldbox.addChild(Commands.literal("ui").then(rects).then(panelscroll).then(panelfold).then(reveal).then(motion).then(motionhold).build());
        } else {
            if (ui.getChild("rects") == null) {
                ui.addChild(rects.build());
            }
            if (ui.getChild("panelscroll") == null) {
                ui.addChild(panelscroll.build());
            }
            if (ui.getChild("panelfold") == null) {
                ui.addChild(panelfold.build());
            }
            if (ui.getChild("reveal") == null) {
                ui.addChild(reveal.build());
            }
            if (ui.getChild("motion") == null) {
                ui.addChild(motion.build());
            }
            if (ui.getChild("motionhold") == null) {
                ui.addChild(motionhold.build());
            }
        }
        if (worldbox.getChild("godpanel") == null) {
            worldbox.addChild(godPanel.build());
        }
    }

    /** {@code /worldbox godpanel}：把面板的显隐 / 分类 / 根矩形 / 回话打到日志（门禁 G509 的读数）。 */
    private static int printGodPanel(CommandSourceStack source) {
        Minecraft minecraft = Minecraft.getInstance();
        minecraft.execute(() -> WorldBoxMod.LOGGER.info("[worldbox] {}", GodPanel.rectDebug()));
        source.sendSuccess(() -> Component.literal("上帝面板读数已写进日志（搜「上帝面板 来源=」）"), false);
        return 1;
    }

    /** {@code /worldbox ui panelscroll}：把选中面板滚到底并打印四行决策指标的读数（item 258）。 */
    private static int printPanelScroll(CommandSourceStack source) {
        Minecraft minecraft = Minecraft.getInstance();
        minecraft.execute(SelectionPanel::scrollToEndDebug);
        source.sendSuccess(() -> Component.literal("面板滚动读数已写进日志（搜 PANEL-）"), false);
        return 1;
    }

    /** {@code /worldbox ui panelfold}：打选中面板的折叠态与真实行数（Item 411 云端判据读）。 */
    private static int printPanelFold(CommandSourceStack source) {
        Minecraft minecraft = Minecraft.getInstance();
        minecraft.execute(SelectionPanel::probeFold);
        source.sendSuccess(() -> Component.literal("选中面板折叠读数已写进日志（搜「panel fold」）"), false);
        return 1;
    }

    /** {@code /worldbox ui panelfold click}：按按钮真实命中区点一下「+N」（展开 ↔ 收起）。 */
    private static int clickPanelFold(CommandSourceStack source) {
        Minecraft minecraft = Minecraft.getInstance();
        minecraft.execute(SelectionPanel::debugFoldClick);
        source.sendSuccess(() -> Component.literal("已按真实命中区点一下「+N」"), false);
        return 1;
    }

    private static int printRects(CommandSourceStack source) {
        Minecraft minecraft = Minecraft.getInstance();
        minecraft.execute(AuiHud::dumpRects);
        source.sendSuccess(() -> Component.literal("HUD 元素矩形已写进日志（搜 RECT-）"), false);
        return 1;
    }

    /** {@code /worldbox ui reveal}：把三个展开目标的几何 / 显示 / 计算色打到日志（Item 408 门禁读数）。 */
    private static int printReveal(CommandSourceStack source) {
        Minecraft minecraft = Minecraft.getInstance();
        minecraft.execute(() -> {
            WorldBoxMod.LOGGER.info("[worldbox] REVEAL-BEGIN lang={} motion={} focus={}",
                    HudText.language(), hudMotion ? "on" : "off", currentRevealFocus());
            logRevealChip("chip-cities", "cities-label", CITIES_REVEAL);
            logRevealChip("chip-armies", "armies-label", ARMIES_REVEAL);
            logRevealHint();
            WorldBoxMod.LOGGER.info("[worldbox] REVEAL-END");
        });
        source.sendSuccess(() -> Component.literal("HUD 展开读数已写进日志（搜 REVEAL-）"), false);
        return 1;
    }

    /** {@code /worldbox ui motion on|off}：减少动效回退；关掉后 hover/focus 直达展开终态，
     *  并同步摘挂各 HUD 文档 body 上的 {@code wb-reduce-motion}（Item 415，CSS token 归零）。 */
    private static int setHudMotion(CommandSourceStack source, boolean enabled) {
        hudMotion = enabled;
        applyMotionClassToOpenDocs();
        WorldBoxMod.LOGGER.info("[worldbox] HUD_MOTION state={} bodyClass={}", enabled ? "on" : "off",
                enabled ? "absent" : "present");
        source.sendSuccess(() -> Component.literal("HUD 展开动效：" + (enabled ? "开" : "关")), false);
        return 1;
    }

    /** Item 415：切换后立刻给所有已打开的 HUD 文档同步 {@code wb-reduce-motion} 类；
     *  后续每 tick 由 {@link #applyViewportTier} 兜底（文档重建 / 新开页面也不会漏）。 */
    private static void applyMotionClassToOpenDocs() {
        for (Document document : Document.getAll()) {
            if (document == null || document.isDisposed() || document.body == null) {
                continue;
            }
            String path = document.getPath();
            if (path == null || !HUD_PATHS.contains(path)) {
                continue;
            }
            if (hudMotion) {
                document.body.getClassList().remove("wb-reduce-motion");
            } else {
                document.body.getClassList().add("wb-reduce-motion");
            }
        }
    }

    /** {@code /worldbox ui motionhold mid|full|off}：Item 415 视觉证据探针，把展开进度钉死，
     *  方便云端拍「展开中/收起中」中间帧。只在动效开启时生效；减少动效下 update() 先走 snap，
     *  探针被忽略（正好证明 0ms 回退）。正常游玩没人调它，行为不变。 */
    private static int setProbeHold(CommandSourceStack source, double progress) {
        HudReveal.holdProbe(progress);
        WorldBoxMod.LOGGER.info("[worldbox] MOTIONHOLD progress={}", progress);
        source.sendSuccess(() -> Component.literal("展开进度探针：" + (progress < 0.0d ? "解除" : "钉在 " + progress)), false);
        return 1;
    }

    /** 逐文档打印视口 + body + 各浮层根 + 各行的包围盒；单行 ASCII，方便脚本 grep。 */
    private static void dumpRects() {
        Minecraft minecraft = Minecraft.getInstance();
        Window window = minecraft.getWindow();
        WorldBoxMod.LOGGER.info("[worldbox] RECT-BEGIN guiScale={} window={}x{} gui={}x{} lang={}",
                (int) Math.round(window.getGuiScale()),
                window.getWidth(), window.getHeight(), window.getGuiScaledWidth(), window.getGuiScaledHeight(),
                minecraft.getLanguageManager().getSelected());
        for (Document document : Document.getAll()) {
            if (document == null || document.isDisposed()) {
                continue;
            }
            String path = document.getPath();
            if (path == null || !(HUD_PATHS.contains(path) || PROBE_ONLY_PATHS.contains(path))) {
                continue;
            }
            Size size = document.getViewportSize();
            WorldBoxMod.LOGGER.info("[worldbox] RECT-VIEW doc={} vw={} vh={}", path, Math.round(size.width()),
                    Math.round(size.height()));
            logRect(path, "body", document.documentElement);
            for (String id : rootIds(path)) {
                logRect(path, "#" + id, document.getElementById(id));
            }
            for (String className : rowClasses(path)) {
                for (Element element : document.getElementsByClassName(className)) {
                    logRect(path, className + ':' + (element.id == null ? "-" : element.id), element);
                }
            }
        }
        // 工单 place-confirm-fix 门禁 G-PCF-04：确认框不许压住城市名牌。名牌矩形不在 AUI 文档里
        // （世界层每帧 publish 过来），单独一节打印，只打前 8 块省日志。
        List<NameplateTextLayout.Entry> plates = NameplateOverlay.published();
        WorldBoxMod.LOGGER.info("[worldbox] RECT-PLATES n={}", plates.size());
        for (int i = 0; i < plates.size() && i < 8; i++) {
            NameplateTextLayout.Entry plate = plates.get(i);
            WorldBoxMod.LOGGER.info("[worldbox] RECT-PLATE i={} kind={} name={} x={} y={} w={} h={}", i, plate.kind(),
                    plate.name() == null ? "-" : plate.name().trim().replace(' ', '_'),
                    oneDecimal(plate.left()), oneDecimal(plate.top()), oneDecimal(plate.width()),
                    oneDecimal(plate.height()));
        }
        WorldBoxMod.LOGGER.info("[worldbox] RECT-END");
    }

    private static void logRect(String path, String label, Element element) {
        if (element == null) {
            return;
        }
        // display:none 的元素（事件日志被收掉的行）不打印：包围盒查询可能拿到上一帧的
        // committed 几何，判据脚本会把它们当可见行算错行数/越界（item 175 阶段二）。
        if ("none".equals(element.getComputedStyle().display)) {
            return;
        }
        Element.DOMRect rect = element.getBoundingClientRect();
        WorldBoxMod.LOGGER.info("[worldbox] RECT doc={} el={} x={} y={} w={} h={}", path, label, oneDecimal(rect.x),
                oneDecimal(rect.y), oneDecimal(rect.width), oneDecimal(rect.height));
    }

    /**
     * 量控制条与倍速芯片的可点区域（Item 298）。
     *
     * <p>为什么不直接给页面加 {@code aui-mouse-events}：加了 AUI 就会把世界里的左键点击也吃掉，选城就废了
     * （见类头那条注释）。所以跟上帝面板一样自己算包围盒、自己在 {@code InputEvent.MouseButton.Pre} 里判命中，
     * 云端脚本点坐标与真人点鼠标走的是同一份判定。</p>
     */
    /**
     * HUD 控制条要接云端注入的 tap（{@code AiscaffoldBridge}，Item 298）。
     *
     * <p>没有界面开着的时候 {@code /api/input/tap} 直落世界点击，
     * {@code InputEvent.MouseButton.Pre} 根本不会发（脚手架的 HumanPathInjector 那条路只在没有
     * 原版界面时、且注册过回调时才走），控制条的命中判定就收不到任何注入坐标；
     * 挂上这条桥之后，注入坐标与真人鼠标走的是同一份 {@link #controlTapped}。
     * 桥上接不住的点（上帝面板那些 AUI 格子）交给装桥之前那份处理器（AUI 自己注册的）。</p>
     */
    private static void ensureInputBridge() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft != null && minecraft.screen != null) {
            // 有界面开着时注入槽归那个界面（设置页 / 外交面板自己会挂），别抢。
            return;
        }
        if (AiscaffoldBridge.isCurrent(controlBarBridge)) {
            return;
        }
        controlBarBridge = AiscaffoldBridge.install("HUD 控制条", (guiX, guiY, button) -> {
            // 有界面开着时注入槽该归那个界面：控制条不能抛开面板偷偷发指令（面板自己会挂桥）。
            if (Minecraft.getInstance().screen != null) {
                return false;
            }
            double layoutX = toLayout(guiX);
            double layoutY = toLayout(guiY);
            if (button != 0) {
                return coversSpeedMenu(layoutX, layoutY);
            }
            // 注入 tap 和真人按下都先问置顶的速度菜单。
            if (speedMenuTapped(layoutX, layoutY) || EventLogPanel.handleClick(layoutX, layoutY)) {
                return true;
            }
            return controlTapped(layoutX, layoutY);
        });
    }

    private static void refreshControlBoxes() {
        CONTROL_BOXES.clear();
        speedMenuHit = SpeedMenuHitTest.CLOSED;
        if (!available() || (statusDoc.body != null && statusDoc.body.getClassList().contains("wb-round-ended"))) {
            return;
        }
        collectControlBoxes(CONTROL_IDS, CONTROL_BOXES);
        if (ctlSpeedOpen) {
            SetupHitTest.Box bounds = controlBox(SPEED_MENU_ID);
            if (bounds != null) {
                List<SetupHitTest.Box> buttons = new ArrayList<>(SPEED_IDS.size());
                collectControlBoxes(SPEED_IDS, buttons);
                speedMenuHit = new SpeedMenuHitTest(bounds, buttons);
            }
        }
    }

    private static void collectControlBoxes(List<String> ids, List<SetupHitTest.Box> boxes) {
        for (String id : ids) {
            SetupHitTest.Box box = controlBox(id);
            if (box != null) boxes.add(box);
        }
    }

    private static SetupHitTest.Box controlBox(String id) {
        Element element = statusDoc.getElementById(id);
        if (element == null || element.getClassList().contains("wb-hidden")) {
            return null;
        }
        Element.DOMRect rect = element.getBoundingClientRect();
        if (rect == null || rect.width <= 0 || rect.height <= 0 || "none".equals(element.getComputedStyle().display)) {
            return null;
        }
        return new SetupHitTest.Box(id, rect.x, rect.y, rect.width, rect.height);
    }

    /** 控制条上当前速度那一档点亮，其余归零（每帧按快照对账，不在客户端另记一份状态）。 */
    private static void paintControlButtons(SimSnapshot snapshot) {
        if (statusDoc == null) {
            return;
        }
        int speed = snapshot.speed();
        for (String id : SPEED_IDS) {
            Element element = statusDoc.getElementById(id);
            if (element == null) {
                continue;
            }
            boolean on = ControlBar.speedOf(id) == speed;
            boolean marked = element.getClassList().contains("wb-ctl-on");
            if (on && !marked) {
                element.getClassList().add("wb-ctl-on");
            } else if (!on && marked) {
                element.getClassList().remove("wb-ctl-on");
            }
        }
    }



    /** 剩余时长那一格（Item 298 / 300）：{@code 剩 3600 天（约 30 分钟）}。 */
    private static String durationText(SimSnapshot snapshot) {
        int days = maxGameDays();
        if (snapshot.speed() <= 0) {
            return HudText.tr("worldbox.hud.duration.paused");
        }
        if (!GameDuration.limited(days)) {
            return HudText.tr("worldbox.hud.duration.unlimited");
        }
        return HudText.tr("worldbox.hud.duration.left",
                Long.toString(GameDuration.remainingDays(snapshot.day(), days)),
                Long.toString(snapshot.trialTime() >= 0
                        ? Math.ceilDiv(GameDuration.remainingDays(snapshot.day(), days) * 24L, 60L * snapshot.speed())
                        : GameDuration.remainingMinutes(snapshot.day(), days, snapshot.speed())));
    }

    /**
     * 规则里的单局时长（天，0 = 不限）。
     *
     * <p>没收到对局状态就按「不限」算：宁可写「不限时长」，也不自己编一个默认值 ——
     * 屏幕上这个数必须是服务端真在跑的那个。天数与速度无关，所以这里不看 {@code snapshot.speed()}。</p>
     */
    private static int maxGameDays() {
        GameUiStatePayload state = GameUiClientState.snapshot();
        if (state == null || state.fields() == null) {
            return GameDuration.NO_LIMIT_DAYS;
        }
        for (String entry : state.fields()) {
            if (entry == null) {
                continue;
            }
            int split = entry.indexOf('|');
            if (split <= 0 || !"maxGameDays".equals(entry.substring(0, split))) {
                continue;
            }
            try {
                return Integer.parseInt(entry.substring(split + 1).trim());
            } catch (NumberFormatException exception) {
                return GameDuration.NO_LIMIT_DAYS;
            }
        }
        return GameDuration.NO_LIMIT_DAYS;
    }

    /**
     * 悬停说明（Item 298 / 412）：鼠标压在哪一格上，就往 {@code #ctl-hint} 写一句这格是干什么的。
     *
     * <p>对着一排 {@code 1×/2×/4×/8×}，玩家猜不出「这一档一天走几秒」，更猜不出「+1 年」会推进多少；
     * 悬停给一句话就够，不弹窗、不占版面。Item 412 起指针不在任何一格上时整行挂 wb-hidden
     * （idle 不占位），压上去立刻出现（瞬时切换，没有过渡，不延迟信息出现，D5）。</p>
     */
    private static void updateControlHint(SimSnapshot snapshot) {
        if (statusDoc == null) {
            return;
        }
        boolean havePointer = false;
        double guiX = 0;
        double guiY = 0;
        if (hoverProbeActive()) {
            // 云端 Xvfb 里真鼠标是冻的：/worldbox view ctlhover 投进来的坐标优先。
            guiX = hoverProbeX;
            guiY = hoverProbeY;
            havePointer = true;
        } else {
            Minecraft minecraft = Minecraft.getInstance();
            if (minecraft != null && minecraft.mouseHandler != null && minecraft.getWindow() != null) {
                guiX = AuiHud.toLayout(CameraDragMath.windowToGui(minecraft.mouseHandler.xpos(),
                        minecraft.getWindow().getGuiScaledWidth(), minecraft.getWindow().getScreenWidth()));
                guiY = AuiHud.toLayout(CameraDragMath.windowToGui(minecraft.mouseHandler.ypos(),
                        minecraft.getWindow().getGuiScaledHeight(), minecraft.getWindow().getScreenHeight()));
                havePointer = true;
            }
        }
        String id = havePointer ? controlIdAt(guiX, guiY) : null;
        boolean hintHovered = havePointer && insideRect(statusDoc.getElementById("ctl-hint"), guiX, guiY);
        boolean hintFocused = "ctl-hint".equals(currentRevealFocus());
        setHintVisible(id != null || hintHovered || hintFocused);
        String hintKey = id != null ? controlHintKey(id) : "worldbox.hud.ctl.hint.idle";
        String text = HudText.tr(hintKey);
        if (!text.equals(lastHintText)) {
            lastHintText = text;
            // Item 408：#ctl-hint 外层是 24×24「?」stub（idle 时 412 挂 wb-hidden），说明文字只写内部文字条。
            setText(statusDoc, "ctl-hint-text", text);
        }
        logControlProbe(snapshot.speed());
    }

    /** 说明行露出 / 收起：idle 时挂 wb-hidden 整块不占位（Item 412）。 */
    private static void setHintVisible(boolean visible) {
        if (statusDoc == null || hintVisible == visible) {
            return;
        }

        Element hint = statusDoc.getElementById("ctl-hint");
        if (hint == null) {
            return;
        }
        if (visible) {
            hint.getClassList().remove("wb-hidden");
        } else {
            hint.getClassList().add("wb-hidden");
        }
        hintVisible = visible;
    }

    /** 5 档速度菜单的展开态落到 DOM：收起时 #ctl-speed-menu 挂 wb-hidden（Item 412）。 */
    private static void applySpeedMenuState() {
        if (statusDoc == null) {
            return;
        }
        // ApricityUI 用文档根的 translateZ 排跨文档顺序，菜单自身的 z-index 只对状态页内部生效。
        if (statusDoc.documentElement != null) {
            styleFlag(statusDoc.documentElement, "wb-speed-menu-open", ctlSpeedOpen);
        }
        HudResources.updateCaret(statusDoc.getElementById("ctl-speed-caret"), ctlSpeedOpen);
        Element menu = statusDoc.getElementById(SPEED_MENU_ID);
        if (menu != null) {
            styleFlag(menu, "wb-hidden", !ctlSpeedOpen);
        }
    }

    /** 控制条探针：collapsed / expanded / hint / speed 四样读数，云端门禁读这一行（Item 412）。 */
    private static void logControlProbe(int speed) {
        String line = "collapsed=" + (!ctlSpeedOpen) + " expanded=" + ctlSpeedOpen
                + " hint=" + (hintVisible ? "visible" : "idle") + " speed=" + speed;
        if (line.equals(lastControlProbe)) {
            return;
        }
        lastControlProbe = line;
        WorldBoxMod.LOGGER.info("[worldbox] 控制条 {}", line);
    }

    /** 「速度 ▾」按钮上的当前档短名：跟 5 档按钮同一套文案（暂停 / 1× / 2× / 4× / 8×）。 */
    private static String speedControlLabel(int speed) {
        return switch (speed) {
            case 0 -> HudText.tr("worldbox.hud.ctl.speed0");
            case 1 -> HudText.tr("worldbox.hud.ctl.speed1");
            case 2 -> HudText.tr("worldbox.hud.ctl.speed2");
            case 4 -> HudText.tr("worldbox.hud.ctl.speed4");
            case 8 -> HudText.tr("worldbox.hud.ctl.speed8");
            default -> HudText.tr("worldbox.hud.status.speed", speed);
        };
    }

    /** 云端悬停投递：把「指针在 GUI (x,y)」投给控制条 / 芯片的悬停判定（走同一条 SetupHitTest.hit）。 */
    public static boolean probeHover(double guiX, double guiY) {
        hoverProbeX = toLayout(guiX);
        hoverProbeY = toLayout(guiY);
        hoverProbeUntil = System.currentTimeMillis() + HOVER_PROBE_TTL_MS;
        hoverProbeOn = true;
        return statusDoc != null;
    }

    /** 收掉悬停靶子（回到真鼠标）。 */
    public static void clearHoverProbe() {
        hoverProbeOn = false;
    }

    private static boolean hoverProbeActive() {
        return hoverProbeOn && System.currentTimeMillis() < hoverProbeUntil;
    }

    private static String controlHintKey(String id) {
        return switch (id) {
            case "chip-speed" -> "worldbox.hud.ctl.hint.chip";
            case ControlBar.MENU_TOGGLE -> "worldbox.hud.ctl.hint.menu";
            case "ctl-speed-0" -> "worldbox.hud.ctl.hint.speed0";
            case "ctl-speed-1" -> "worldbox.hud.ctl.hint.speed1";
            case "ctl-speed-2" -> "worldbox.hud.ctl.hint.speed2";
            case "ctl-speed-4" -> "worldbox.hud.ctl.hint.speed4";
            case "ctl-speed-8" -> "worldbox.hud.ctl.hint.speed8";
            case "ctl-year" -> "worldbox.hud.ctl.hint.year";
            default -> "worldbox.hud.ctl.hint.idle";
        };
    }

    // ------------------------------------------------------------------ Item 408：hover / focus 展开

    /** 拆文档或重载刷新后把三个展开动画归零，下次按真实 hover/focus 重新起。 */
    private static void resetReveal() {
        CITIES_REVEAL.snap(false);
        ARMIES_REVEAL.snap(false);
        HINT_REVEAL.snap(false);
        lastRevealFocus = "";
    }

    private static void bindRevealKeyListener() {
        if (statusDoc == null) {
            return;
        }
        Element body = statusDoc.body;
        if (body == null || body == revealKeyBody) {
            return;
        }
        revealKeyBody = body;
        body.addEventListener("keydown", AuiHud::onRevealKeyDown);
    }

    /**
     * H 键在三个可展开目标之间轮转键盘焦点（默认无 → 城市 → 军队 → 提示 → 无），Esc 之外的键都不占。
     *
     * <p>AUI 会把一次 keydown 广播给每个文档，别的浮层（对局设置、AI 输入框）正拿着焦点时不能抢。</p>
     */
    private static void onRevealKeyDown(Event event) {
        if (statusDoc == null || !(event instanceof KeyEvent key)) {
            return;
        }
        String pressed = key.key;
        if (pressed == null || !"h".equalsIgnoreCase(pressed) || key.repeat
                || key.controlKey || key.altKey || key.metaKey) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft != null && minecraft.screen != null) {
            return;
        }
        for (Document other : Document.getAll()) {
            if (other != null && other != statusDoc && other.getFocusedElement() != null) {
                return;
            }
        }
        Element focused = statusDoc.getFocusedElement();
        String current = focused == null || focused.id == null ? "" : focused.id;
        int next = REVEAL_IDS.indexOf(current) + 1;
        if (next >= REVEAL_IDS.size()) {
            statusDoc.clearFocus();
        } else {
            Element target = statusDoc.getElementById(REVEAL_IDS.get(next));
            if (target == null) {
                return;
            }
            if ("ctl-hint".equals(REVEAL_IDS.get(next))) {
                // Item 412 让提示条 idle 时 display:none；先露出外层再 focus，否则隐藏元素拿不到焦点。
                setHintVisible(true);
            }
            target.focus();
        }
        key.preventDefault();
    }

    private static boolean insideRect(Element element, double x, double y) {
        if (element == null || "none".equals(element.getComputedStyle().display)) {
            return false;
        }
        Element.DOMRect rect = element.getBoundingClientRect();
        return rect != null && rect.width > 0.0d && rect.height > 0.0d
                && x >= rect.x && x < rect.x + rect.width
                && y >= rect.y && y < rect.y + rect.height;
    }

    /** Item 416：王座栏 / 联盟图例复用状态条那套「减少动效」开关（{@code /worldbox ui motion on|off}）。 */
    static boolean hudMotionEnabled() {
        return hudMotion;
    }

    /**
     * Item 416：当前指针的 GUI 坐标（云端 Xvfb 真鼠标冻结，走 {@code /worldbox view ctlhover} 注入）；
     * {@code null} = 没有指针。与 {@link #updateReveal()} 同一条口径，王座 / 图例不另起一套。
     */
    static double[] pointerGui() {
        if (hoverProbeActive()) {
            return new double[]{hoverProbeX, hoverProbeY};
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft != null && minecraft.screen == null
                && minecraft.mouseHandler != null && minecraft.getWindow() != null) {
            return new double[]{
                    AuiHud.toLayout(CameraDragMath.windowToGui(minecraft.mouseHandler.xpos(),
                            minecraft.getWindow().getGuiScaledWidth(), minecraft.getWindow().getScreenWidth())),
                    AuiHud.toLayout(CameraDragMath.windowToGui(minecraft.mouseHandler.ypos(),
                            minecraft.getWindow().getGuiScaledHeight(), minecraft.getWindow().getScreenHeight()))
            };
        }
        return null;
    }

    /** Item 416：hover 判定复用状态条的几何口径（{@code display:none} 不算命中）。 */
    static boolean insideRectFor(Element element, double x, double y) {
        return insideRect(element, x, y);
    }

    private static void setInline(Element element, String property, String value) {
        if (element == null) {
            return;
        }
        String current = element.getInlineStylePropertyValue(property);
        if (value.equals(current)) {
            return;
        }
        element.setInlineStyleProperty(property, value);
    }

    private static void setRevealClass(Element element, String className, boolean on) {
        if (element == null) {
            return;
        }
        boolean has = element.getClassList().contains(className);
        if (on && !has) {
            element.getClassList().add(className);
        } else if (!on && has) {
            element.getClassList().remove(className);
        }
    }

    private static String clampedProgressText(double progress) {
        return String.format(Locale.ROOT, "%.2f", Math.max(0.0d, Math.min(1.0d, progress)));
    }

    private static void paintChipReveal(String chipId, String labelId, double progress) {
        Element chip = statusDoc.getElementById(chipId);
        Element label = statusDoc.getElementById(labelId);
        if (chip == null || label == null) {
            return;
        }
        double p = Math.max(0.0d, Math.min(1.0d, progress));
        boolean visible = p > 0.0005d;
        String text = label.getTextContent();
        double naturalWidth = Size.measureText(label, text == null ? "" : text);
        setInline(label, "display", visible ? "inline-block" : "none");
        setInline(label, "width", visible ? oneDecimal(naturalWidth * p) + "px" : "0px");
        setInline(label, "opacity", visible ? clampedProgressText(p) : "0");
        setRevealClass(chip, "wb-reveal-on", visible);
    }

    private static void paintHintReveal(double progress) {
        Element hint = statusDoc.getElementById("ctl-hint");
        Element text = statusDoc.getElementById("ctl-hint-text");
        if (hint == null || text == null) {
            return;
        }
        double p = Math.max(0.0d, Math.min(1.0d, progress));
        boolean visible = p > 0.0005d;
        String copy = lastHintText == null ? "" : lastHintText;
        double naturalWidth = Size.measureText(text, copy) + 8.0d;
        setInline(text, "display", visible ? "inline-block" : "none");
        setInline(text, "width", visible ? oneDecimal(naturalWidth * p) + "px" : "0px");
        setInline(text, "opacity", visible ? clampedProgressText(p) : "0");
        setRevealClass(hint, "wb-reveal-on", visible);
    }

    /** 每 tick 推进三个展开状态；宽度从 0 长到文字量出来宽度，父容器跟着长大、把邻居往右推。 */
    private static void updateReveal() {
        if (statusDoc == null || statusDoc.isDisposed()) {
            return;
        }
        bindRevealKeyListener();
        Minecraft minecraft = Minecraft.getInstance();
        double guiX = 0.0d;
        double guiY = 0.0d;
        boolean pointer = false;
        if (hoverProbeActive()) {
            // 云端 Xvfb 里真鼠标是冻的：/worldbox view ctlhover 投进来的坐标优先（跟 updateControlHint 同一条路）。
            guiX = hoverProbeX;
            guiY = hoverProbeY;
            pointer = true;
        } else if (minecraft != null && minecraft.screen == null
                && minecraft.mouseHandler != null && minecraft.getWindow() != null) {
            guiX = AuiHud.toLayout(CameraDragMath.windowToGui(minecraft.mouseHandler.xpos(),
                    minecraft.getWindow().getGuiScaledWidth(), minecraft.getWindow().getScreenWidth()));
            guiY = AuiHud.toLayout(CameraDragMath.windowToGui(minecraft.mouseHandler.ypos(),
                    minecraft.getWindow().getGuiScaledHeight(), minecraft.getWindow().getScreenHeight()));
            pointer = true;
        }
        Element focused = statusDoc.getFocusedElement();
        String focusId = focused == null || focused.id == null ? "" : focused.id;
        if (!REVEAL_IDS.contains(focusId)) {
            focusId = "";
        }
        if (!focusId.equals(lastRevealFocus)) {
            if (!lastRevealFocus.isEmpty()) {
                setRevealClass(statusDoc.getElementById(lastRevealFocus), "wb-reveal-focus", false);
            }
            if (!focusId.isEmpty()) {
                setRevealClass(statusDoc.getElementById(focusId), "wb-reveal-focus", true);
            }
            lastRevealFocus = focusId;
        }
        boolean cityHover = pointer && insideRect(statusDoc.getElementById("chip-cities"), guiX, guiY);
        boolean armyHover = pointer && insideRect(statusDoc.getElementById("chip-armies"), guiX, guiY);
        // 悬停任一控制按钮也展开提示条：说明本来就是为那一格写的，只露个「?」没人看得懂。
        boolean hintHover = pointer && (insideRect(statusDoc.getElementById("ctl-hint"), guiX, guiY)
                || controlIdAt(guiX, guiY) != null);
        long now = Util.getMillis();
        paintChipReveal("chip-cities", "cities-label",
                CITIES_REVEAL.update(cityHover || "chip-cities".equals(focusId), now, hudMotion));
        paintChipReveal("chip-armies", "armies-label",
                ARMIES_REVEAL.update(armyHover || "chip-armies".equals(focusId), now, hudMotion));
        paintHintReveal(HINT_REVEAL.update(hintHover || "ctl-hint".equals(focusId), now, hudMotion));
    }

    private static String currentRevealFocus() {
        Element focused = statusDoc == null ? null : statusDoc.getFocusedElement();
        if (focused == null || focused.id == null || focused.id.isEmpty()) {
            return "none";
        }
        return focused.id;
    }

    private static String styleSafe(String value) {
        return value == null ? "unset" : value;
    }

    private static void logRevealChip(String chipId, String labelId, HudReveal reveal) {
        if (statusDoc == null) {
            return;
        }
        Element chip = statusDoc.getElementById(chipId);
        Element label = statusDoc.getElementById(labelId);
        Element.DOMRect chipRect = chip == null ? null : chip.getBoundingClientRect();
        Element.DOMRect labelRect = label == null ? null : label.getBoundingClientRect();
        Style chipStyle = chip == null ? null : chip.getComputedStyle();
        Style labelStyle = label == null ? null : label.getComputedStyle();
        String shadow = chipStyle == null ? "unset" : styleSafe(chipStyle.boxShadow);
        WorldBoxMod.LOGGER.info("[worldbox] REVEAL target={} chip_x={} chip_y={} chip_w={} chip_h={}"
                        + " label_display={} label_x={} label_y={} label_w={} label_h={} label_opacity={}"
                        + " label_color={} chip_bg={} border_color={} outline_width={} outline_style={}"
                        + " outline_color={} focus={} progress={} shadow={}",
                chipId, oneDecimal(chipRect == null ? 0.0d : chipRect.x),
                oneDecimal(chipRect == null ? 0.0d : chipRect.y),
                oneDecimal(chipRect == null ? 0.0d : chipRect.width),
                oneDecimal(chipRect == null ? 0.0d : chipRect.height),
                labelStyle == null ? "unset" : styleSafe(labelStyle.display),
                oneDecimal(labelRect == null ? 0.0d : labelRect.x),
                oneDecimal(labelRect == null ? 0.0d : labelRect.y),
                oneDecimal(labelRect == null ? 0.0d : labelRect.width),
                oneDecimal(labelRect == null ? 0.0d : labelRect.height),
                labelStyle == null ? "unset" : styleSafe(labelStyle.opacity),
                labelStyle == null ? "unset" : styleSafe(labelStyle.color),
                chipStyle == null ? "unset" : styleSafe(chipStyle.backgroundColor),
                chipStyle == null ? "unset" : styleSafe(chipStyle.borderColor),
                chipStyle == null ? "unset" : styleSafe(chipStyle.outlineWidth),
                chipStyle == null ? "unset" : styleSafe(chipStyle.outlineStyle),
                chipStyle == null ? "unset" : styleSafe(chipStyle.outlineColor),
                chipId.equals(currentRevealFocus()) ? 1 : 0,
                clampedProgressText(reveal.progress()), shadow);
    }

    private static void logRevealHint() {
        if (statusDoc == null) {
            return;
        }
        Element hint = statusDoc.getElementById("ctl-hint");
        Element text = statusDoc.getElementById("ctl-hint-text");
        Element.DOMRect hintRect = hint == null ? null : hint.getBoundingClientRect();
        Element.DOMRect textRect = text == null ? null : text.getBoundingClientRect();
        Style hintStyle = hint == null ? null : hint.getComputedStyle();
        Style textStyle = text == null ? null : text.getComputedStyle();
        String shadow = hintStyle == null ? "unset" : styleSafe(hintStyle.boxShadow);
        WorldBoxMod.LOGGER.info("[worldbox] REVEAL target=ctl-hint outer_x={} outer_y={} outer_w={} outer_h={}"
                        + " text_display={} text_x={} text_y={} text_w={} text_h={} text_opacity={}"
                        + " text_color={} bg={} border_color={} outline_width={} outline_style={}"
                        + " outline_color={} focus={} progress={} shadow={}",
                oneDecimal(hintRect == null ? 0.0d : hintRect.x),
                oneDecimal(hintRect == null ? 0.0d : hintRect.y),
                oneDecimal(hintRect == null ? 0.0d : hintRect.width),
                oneDecimal(hintRect == null ? 0.0d : hintRect.height),
                textStyle == null ? "unset" : styleSafe(textStyle.display),
                oneDecimal(textRect == null ? 0.0d : textRect.x),
                oneDecimal(textRect == null ? 0.0d : textRect.y),
                oneDecimal(textRect == null ? 0.0d : textRect.width),
                oneDecimal(textRect == null ? 0.0d : textRect.height),
                textStyle == null ? "unset" : styleSafe(textStyle.opacity),
                textStyle == null ? "unset" : styleSafe(textStyle.color),
                hintStyle == null ? "unset" : styleSafe(hintStyle.backgroundColor),
                hintStyle == null ? "unset" : styleSafe(hintStyle.borderColor),
                hintStyle == null ? "unset" : styleSafe(hintStyle.outlineWidth),
                hintStyle == null ? "unset" : styleSafe(hintStyle.outlineStyle),
                hintStyle == null ? "unset" : styleSafe(hintStyle.outlineColor),
                "ctl-hint".equals(currentRevealFocus()) ? 1 : 0,
                clampedProgressText(HINT_REVEAL.progress()), shadow);
    }

    /** 控制条命中区域，供按住地图工具经过 HUD 时拦下释放。 */
    static boolean coversControls(double guiX, double guiY) {
        return available() && (coversSpeedMenu(guiX, guiY) || SetupHitTest.hit(CONTROL_BOXES, guiX, guiY) != null);
    }

    /** 展开菜单的边框、内边距及档位间隙均盖住底层 HUD。坐标已经过 {@link #toLayout}。 */
    static boolean coversSpeedMenu(double layoutX, double layoutY) {
        return available() && ctlSpeedOpen && speedMenuHit.covers(layoutX, layoutY);
    }

    /** 先于底层 HUD 处理。点到空隙也消费点击，只有命中档位才发指令。 */
    static boolean speedMenuTapped(double layoutX, double layoutY) {
        return available() && ctlSpeedOpen && speedMenuHit.tap(layoutX, layoutY, AuiHud::tapControl);
    }

    private static String controlIdAt(double layoutX, double layoutY) {
        if (coversSpeedMenu(layoutX, layoutY)) {
            return speedMenuHit.hit(layoutX, layoutY);
        }
        return SetupHitTest.hit(CONTROL_BOXES, layoutX, layoutY);
    }

    /**
     * 这一击落在控制条 / 倍速芯片上吗？落在就执行并返回 {@code true}（调用方要 {@code setCanceled}，别让世界也吃到）。
     *
     * <p>速度与跳年都是房主权限，所以走服务端指令（{@code /worldbox speed <n>}、{@code /worldbox time jump <n>}）：
     * 非房主会被服务端挡下并回执，玩家看到的是「只有房主能改」，不是点了没反应。</p>
     */
    public static boolean controlTapped(double guiX, double guiY) {
        if (!available()) {
            // 文档不在（HUD 关掉 / 还没建）：屏幕上没有控制条，别把这一下算成命中。
            return false;
        }
        if (speedMenuTapped(guiX, guiY)) return true;
        String id = SetupHitTest.hit(CONTROL_BOXES, guiX, guiY);
        if (id == null) {
            return false;
        }
        tapControl(id);
        return true;
    }

    private static void tapControl(String id) {
        if (ControlBar.MENU_TOGGLE.equals(id)) {
            // Item 412：「速度 ▾」只切换 5 档的展开 / 收起，不推任何指令；展开后 5 档命中仍走 ControlBar.command。
            ctlSpeedOpen = !ctlSpeedOpen;
            applySpeedMenuState();
            refreshControlBoxes();
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        SimSnapshot snapshot = SimClientState.snapshot();
        if (minecraft == null || snapshot == null) {
            return;
        }
        if (minecraft.player == null || minecraft.player.connection == null) {
            notifyPlayer("worldbox.hud.speed.host_only");
            return;
        }
        String command = ControlBar.command(id, snapshot.speed());
        if (command == null) {
            return;
        }
        minecraft.player.connection.sendCommand(command);
        WorldBoxMod.LOGGER.info("[worldbox] {} 当前天={}", ControlBar.logName(id, snapshot.speed()), snapshot.day());
    }

    /** 屏幕上一行玩家提示：走原版聊天栏，零依赖，不占 AUI 的地盘。 */
    static void notifyPlayer(String key) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null || minecraft.gui == null) {
            return;
        }
        minecraft.gui.getChat().addMessage(net.minecraft.network.chat.Component.translatable(key));
    }

    private static String oneDecimal(double value) {
        return String.format(Locale.ROOT, "%.1f", value);
    }

    /** 每个页面里各浮层的根元素 id（探针只认这几个，别的 id 不打印）。 */
    private static List<String> rootIds(String path) {
        return switch (path) {
            // Item 298：控制条那一排也要在 RECT- 日志里读得到（判据点它的中心，得先知道矩形）。
            // Item 412 / 408：展开按钮、5 档容器与 hover 展开的标签 / 提示文字也出 RECT；默认 display:none 的由 logRect 跳过。
            case STATUS_PATH -> List.of("status", "ctl", "ctl-speed-toggle", "ctl-speed-menu", "ctl-speed-0",
                    "ctl-speed-1", "ctl-speed-2", "ctl-speed-4", "ctl-speed-8", "ctl-year", "ctl-dur", "ctl-hint",
                    "chip-cities", "chip-armies", "cities-label", "armies-label", "ctl-hint-text");
            case EVENTLOG_PATH -> List.of("eventlog");
            case PANEL_PATH -> List.of("selpanel");
            case RoyalHud.PATH -> List.of("wb-throne", "wb-coronation", "wb-bulletin");
            // 工单 place-confirm-fix：门禁要断「底框宽 ≤ 视口宽 − 16」「文字宽 ≤ 底框宽 − 4」，
            // 得能在 RECT- 日志里读到 #place / #place-hint / #place-tip 的包围盒。
            case com.yumo233.worldbox.client.setup.PlacementConfirmHud.PATH ->
                    List.of("place", "place-hint", "place-tip");
            // yumoai 的引擎提示行（C 条）：探针要读它的宽与位置，断言不与 #selpanel 交叠。
            case AuiPaths.HUD_PATH -> List.of("ya-hud-panel", "ya-hud-hint");
            // Item 200：上帝面板的根与回话行（门禁要断「有权限时面板在、没权限时不在」）。
            // 近景 9 格快捷栏的每一格也在这里出（门禁点格要真屏幕矩形，不能拿快捷栏带除以 9 ——
            // 面板避让聊天 HUD 挪位置后那条带子跟面板落点不是一回事）。格子没画时 display:none，
            // logRect 会跳过，不会白出 9 行零面积。
            // Item 249：显示设置栏（图层三选一 + 名牌 / HUD 开关 + 图例根）也要能在 RECT 里读到，
            // 非 god 玩家的判据靠这五个 id 数命中框、读中心喂 /api/input/tap。
            case GodPanel.PATH -> List.of("god", "god-msg",
                    "god-layer-kingdom", "god-layer-alliance", "god-layer-war", "god-layer-legend",
                    "god-toggle-hud", "god-toggle-labels",
                    "god-slot-0", "god-slot-1", "god-slot-2", "god-slot-3", "god-slot-4",
                    "god-slot-5", "god-slot-6", "god-slot-7", "god-slot-8");
            // Item 242：图层行根元素、当前图层那一行、图例根（门禁读它们的位置与尺寸）
            case MapLayerHud.PATH -> List.of("maplayer", "wb-maplayer-line", "wb-layer-legend");
            default -> List.of();
        };
    }

    /** 每个页面里代表「一行」的 class（探针按它遍历，日志里带行 id 方便对号）。 */
    private static List<String> rowClasses(String path) {
        return switch (path) {
            case STATUS_PATH -> List.of("wb-chip", "wb-ctl-btn");
            case EVENTLOG_PATH -> List.of("wb-log-row");
            case PANEL_PATH -> List.of("wb-row");
            // Item 200：上帝面板的按钮 / tab 也是「行」，探针按它遍历
            case GodPanel.PATH -> List.of("wb-god-cell", "wb-god-cat",
                    // Item 249：显示设置栏的按钮（图层三选一 + 两个开关）也是「行」，探针按它遍历
                    "wb-god-btn");
            // Item 242：图例的每一行（探针按它遍历，断言每行都有色块与名字）
            case MapLayerHud.PATH -> List.of("wb-legend-row");
            default -> List.of();
        };
    }
}
