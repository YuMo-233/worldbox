package com.yumo233.worldbox.client.ui;

import com.sighs.apricityui.ApricityUI;
import com.sighs.apricityui.init.Document;
import com.sighs.apricityui.init.Element;
import com.sighs.apricityui.layout.Size;
import com.sighs.apricityui.loader.ClientLoader;

import com.mojang.blaze3d.platform.Window;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.tree.CommandNode;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import net.minecraft.client.Minecraft;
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
    private static final String SELECTION_PATH = "worldbox/hud/selection.html";

    private static Document statusDoc;
    private static Document selectionDoc;
    private static String statusKey = "";
    private static String selectionKey = "";
    private static int lastKind = Integer.MIN_VALUE;
    private static boolean selectionPanelHidden;
    private static long statusGeneration = -1L;
    /** Item 372：顶栏当前挂的文明阶段（1..4），-1 = 尚未下发。 */
    private static int statusEra = -1;
    private static long selectionGeneration = -1L;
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
        updateSelection(minecraft, snapshot);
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
        AiscaffoldBridge.uninstall(controlBarBridge);
        controlBarBridge = null;
        ctlSpeedOpen = false;
        hintVisible = false;
        lastControlProbe = "";
        if (statusDoc == null && selectionDoc == null) {
            return;
        }
        WorldBoxMod.LOGGER.info("worldbox AUI HUD 已拆掉：{}", reason);
        ApricityUI.removeDocument(STATUS_PATH);
        ApricityUI.removeDocument(SELECTION_PATH);
        statusDoc = null;
        selectionDoc = null;
        statusKey = "";
        selectionKey = "";
        lastKind = Integer.MIN_VALUE;
    }

    private static boolean ensureDocuments() {
        boolean statusAlive = statusDoc != null && statusDoc.isActive();
        boolean selectionAlive = selectionDoc != null && selectionDoc.isActive();
        if (statusAlive && selectionAlive) {
            return true;
        }
        if (retryCooldown > 0) {
            retryCooldown--;
            return false;
        }
        if (statusAlive || selectionAlive) {
            // 只剩一份了：两份一起清掉重建，省的 ID 缓存对不上
            remove("只剩一份文档，一起重建");
        }
        statusDoc = Document.create(STATUS_PATH);
        selectionDoc = Document.create(SELECTION_PATH);
        if (statusDoc == null || selectionDoc == null) {
            // 页面没释放出来（模板缺失）：退纯文字，过 5 秒再试一次
            statusDoc = null;
            selectionDoc = null;
            retryCooldown = 100;
            if (!warned) {
                warned = true;
                WorldBoxMod.LOGGER.warn("worldbox HUD 页面没建出来（{} / {}），退回纯文字版本", STATUS_PATH,
                        SELECTION_PATH);
            }
            return false;
        }
        statusKey = "";
        selectionKey = "";
        statusGeneration = -1L;
        selectionGeneration = -1L;
        statusEra = -1;
        lastKind = Integer.MIN_VALUE;
        // 先按当前 GUI 档位把 zoom 拨到位，下面的「视口 WxH」和第一帧排版才用得上补偿后的视口（item 117）
        applyGuiScaleCompensation(statusDoc, STATUS_PATH);
        applyGuiScaleCompensation(selectionDoc, SELECTION_PATH);
        if (!announced) {
            announced = true;
            WorldBoxMod.LOGGER.info("worldbox AUI HUD 页面已就绪: {} / {}（视口 {}x{}）", STATUS_PATH,
                    SELECTION_PATH, statusDoc.getViewportSize().width(), statusDoc.getViewportSize().height());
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
            "chip-speed", ControlBar.MENU_TOGGLE, "ctl-speed-0", "ctl-speed-1", "ctl-speed-2", "ctl-speed-4",
            "ctl-speed-8", "ctl-year");

    /** 控制条 / 倍速芯片的可点区域（GUI 像素），内容和刷新见 {@link #refreshControlBoxes()}。 */
    private static final java.util.List<SetupHitTest.Box> CONTROL_BOXES = new java.util.ArrayList<>();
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
            // 新文档里 #ctl-hint 与 #ctl-speed-menu 都是页面默认的收起态，本侧状态跟着归零再重新对账。
            hintVisible = false;
        }
        String phase = phaseChip(GameUiClientState.snapshot(), paused);
        // Item 412：折叠态先落到 DOM 上，再量命中框 —— 收起时 5 档不该进 CONTROL_BOXES。
        applySpeedMenuState();
        // 控制条 / 倍速芯片的可点区域随 DOM 重排变，每帧重量（量不到就空着，点了算没命中，交还原版）。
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
        String speedLabel = HudText.tr("worldbox.hud.ctl.menu", speedControlLabel(snapshot.speed()));
        String key = HudText.language() + "|" + snapshot.day() + "|" + speed + "|" + cities + "|" + armies + "|"
                + countdown + "|" + phase + "|" + duration + "|" + speedLabel;
        if (key.equals(statusKey)) {
            return;
        }
        statusKey = key;
        setText(statusDoc, "phase", phase);
        setText(statusDoc, "day", Long.toString(snapshot.day()));
        setText(statusDoc, "speed", speed);
        setText(statusDoc, "ctl-speed-label", speedLabel);
        setText(statusDoc, "cities", HudText.tr("worldbox.hud.status.cities", cities));
        setText(statusDoc, "armies", HudText.tr("worldbox.hud.status.armies", armies));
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

    private static void updateSelection(Minecraft minecraft, SimSnapshot snapshot) {
        int kind = SimClientState.selectedKind();
        int id = SimClientState.selectedId();
        StringBuilder key = new StringBuilder().append(HudText.language()).append('|').append(kind).append('|').append(id);

        String title;
        if (kind == SimSnapshot.SELECT_CITY) {
            SimSnapshot.CityInfo city = snapshot.city(id);
            if (city == null) {
                title = HudText.tr("worldbox.hud.selection.city_gone", id);
            } else {
                title = HudText.tr("worldbox.hud.selection.city_named", city.id(), city.name());
            }
        } else if (kind == SimSnapshot.SELECT_ARMY) {
            title = HudText.tr("worldbox.hud.selection.army", id);
        } else {
            title = HudText.tr("worldbox.hud.selection.none");
        }

        if (kind == SimSnapshot.SELECT_CITY) {
            SimSnapshot.CityInfo city = snapshot.city(id);
            key.append('|').append(city == null ? "" : city.name())
                    .append('|').append(city == null ? 0 : city.population());
        } else if (kind == SimSnapshot.SELECT_ARMY) {
            SimSnapshot.ArmyInfo army = snapshot.army(id);
            key.append('|').append(army == null ? -1 : army.strength());
        }

        long generation = selectionDoc == null ? -1L : selectionDoc.getRefreshGeneration();
        if (generation != selectionGeneration) {
            selectionGeneration = generation;
            selectionKey = "";
            lastKind = Integer.MIN_VALUE;
            selectionPanelHidden = false;
        }
        // 两条隐藏规则合成一个出口：
        // 1) item 98 收口：右上角新面板在场时，左上角这套旧面板让位，同一时刻只留一套（工单 G163）；
        // 2) 没选中就整块不画——空面板只是噪音，还会跟 Event Log 上下叠在一起（2026-12-08 主人看图拍的板）。
        boolean hasSelection = kind == SimSnapshot.SELECT_CITY || kind == SimSnapshot.SELECT_ARMY;
        setSelectionPanelHidden(!hasSelection || snapshot.panel());
        boolean geometryChanged = kind != lastKind;
        if (!geometryChanged && key.toString().equals(selectionKey)) {
            return;
        }
        selectionKey = key.toString();

        if (selectionDoc == null) {
            return;
        }
        setText(selectionDoc, "title", title);
        if (geometryChanged) {
            lastKind = kind;
            showRows(selectionDoc, kind);
        }

        if (kind == SimSnapshot.SELECT_CITY) {
            SimSnapshot.CityInfo city = snapshot.city(id);
            if (city == null) {
                clearRows(selectionDoc, "polity", "population", "food", "troops", "happiness", "tech", "tier",
                        "walls", "territory", "position");
                return;
            }
            setText(selectionDoc, "polity", polityName(snapshot, city.polityId()));
            setText(selectionDoc, "population", Integer.toString(city.population()));
            setText(selectionDoc, "food", Integer.toString(city.food()));
            setText(selectionDoc, "troops", Integer.toString(city.troops()));
            setText(selectionDoc, "happiness", Integer.toString(city.happiness()));
            setText(selectionDoc, "tech", Integer.toString(city.tech()));
            setText(selectionDoc, "tier", Integer.toString(city.tier()));
            setText(selectionDoc, "walls", Integer.toString(city.walls()));
            setText(selectionDoc, "territory", Integer.toString(city.territoryRadius()));
            setText(selectionDoc, "position", city.x() + ", " + city.z());
        } else if (kind == SimSnapshot.SELECT_ARMY) {
            SimSnapshot.ArmyInfo army = snapshot.army(id);
            if (army == null) {
                clearRows(selectionDoc, "polity", "troops", "home", "target", "marching", "position");
                return;
            }
            setText(selectionDoc, "polity", polityName(snapshot, army.polityId()));
            setText(selectionDoc, "troops", Integer.toString(army.strength()));
            setText(selectionDoc, "home", cityName(snapshot, army.homeCityId()));
            setText(selectionDoc, "target", army.marching() && army.targetCityId() != 0
                    ? cityName(snapshot, army.targetCityId())
                    : HudText.none());
            setText(selectionDoc, "marching",
                    HudText.tr(army.marching() ? "worldbox.hud.yes" : "worldbox.hud.no"));
            setText(selectionDoc, "position", army.x() + ", " + army.z());
        } else {
            clearRows(selectionDoc, "polity", "troops", "position");
        }
    }

    /** 一串行一起清成占位短横（{@code worldbox.hud.dash}）。 */
    private static void clearRows(Document document, String... ids) {
        for (String id : ids) {
            setText(document, id, HudText.dash());
        }
    }

    /** 选城时只留城那几行，选军队时只留军队那几行（`wb-city` / `wb-army` 两个类）。 */
    private static void showRows(Document document, int kind) {
        toggleRows(document, "wb-city", kind == SimSnapshot.SELECT_CITY);
        toggleRows(document, "wb-army", kind == SimSnapshot.SELECT_ARMY);
    }

    /**
     * 左上角选中面板整块隐藏 / 恢复：只改 {@code #panel} 根元素的 {@code wb-hidden}，
     * 不动里面任何数值，所以重新选中时数值原样回来。
     *
     * <p>隐藏的两条理由（见 {@link #updateSelection} 调用点）：右上角新面板在场时让位；
     * 什么都没选中时不再画一块「未选中」的空板子。</p>
     */
    private static void setSelectionPanelHidden(boolean hidden) {
        if (hidden == selectionPanelHidden) {
            return;
        }
        selectionPanelHidden = hidden;
        if (selectionDoc == null) {
            return;
        }
        Element panel = selectionDoc.getElementById("panel");
        if (panel == null) {
            return;
        }
        if (hidden) {
            panel.getClassList().add("wb-hidden");
        } else {
            panel.getClassList().remove("wb-hidden");
        }
    }

    private static void toggleRows(Document document, String className, boolean visible) {
        for (Element element : document.getElementsByClassName(className)) {
            if (element == null) {
                continue;
            }
            if (visible) {
                element.getClassList().remove("wb-hidden");
            } else {
                element.getClassList().add("wb-hidden");
            }
        }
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

    private static String polityName(SimSnapshot snapshot, int polityId) {
        SimSnapshot.PolityInfo polity = snapshot.polity(polityId);
        return polity == null ? HudText.none() : polity.name();
    }

    private static String cityName(SimSnapshot snapshot, int cityId) {
        if (cityId == 0) {
            return HudText.none();
        }
        SimSnapshot.CityInfo city = snapshot.city(cityId);
        return city == null ? "#" + cityId : city.name();
    }

    // ------------------------------------------------------------------ 界面缩放（item 117）

    /** 事件日志 / 选中信息两块浮层的模板路径（它们由各自的 Panel 类建文档，这里只用来扫）。 */
    private static final String EVENTLOG_PATH = "worldbox/hud/eventlog.html";
    private static final String PANEL_PATH = "worldbox/hud/panel.html";

    /** 8 个 HUD 页面：缩放补偿只碰这几个，别的 mod 的文档一概不动。 */
    private static final List<String> HUD_PATHS = List.of(STATUS_PATH, SELECTION_PATH, EVENTLOG_PATH, PANEL_PATH,
            com.yumo233.worldbox.client.setup.PlacementConfirmHud.PATH,
            // Item 200：上帝面板也是我们的平面文档，zoom 必须跟着 GUI 档位补偿，
            // 否则面板会按未补偿的视口排版、按钮框和真实命中区对不上。
            GodPanel.PATH,
            // Item 242：图层行是常驻浮层，同样吃缩放补偿（色块是 GUI 像素，不补偿会偏）
            MapLayerHud.PATH,
            // Item 373 Phase 2B：王座顶栏 / 加冕 / 战报也是常驻浮层，缩放补偿要跟上
            RoyalHud.PATH);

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
    }

    /**
     * 文档建好 / 重载后立刻补偿一次，不等 tick（重载后视口可能还是旧的，先拨到位再排版）。
     */
    private static void applyGuiScaleCompensation(Document document, String path) {
        if (document == null || document.isDisposed()) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        Window window = minecraft == null ? null : minecraft.getWindow();
        if (window == null) {
            return;
        }
        int guiScale = (int) Math.round(window.getGuiScale());
        double zoom = AuiHudScale.compensatingZoom(guiScale);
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

    /** 扫一遍已打开的 HUD 文档，逐个对齐 zoom（按 {@link #HUD_PATHS} 白名单，别的文档不碰）。 */
    private static void compensateHudDocuments() {
        Minecraft minecraft = Minecraft.getInstance();
        Window window = minecraft == null ? null : minecraft.getWindow();
        if (window == null) {
            return;
        }
        int guiScale = (int) Math.round(window.getGuiScale());
        // 工单 §2：宽度按 GUI 视口算（窗口像素 ÷ GUI 档位），不是窗口像素本身。
        int viewportWidth = OverlayBudget.guiViewportWidth(window.getScreenWidth(), guiScale);
        int viewportHeight = OverlayBudget.guiViewportHeight(window.getScreenHeight(), guiScale);
        int selectedKind = SimClientState.selectedKind();
        boolean hasSelection = selectedKind == SimSnapshot.SELECT_CITY
                || selectedKind == SimSnapshot.SELECT_ARMY;
        // 去抖表按文档实例键，拆掉的文档不会自己消失；顺手清掉已 dispose 的条目，别让表长。
        var appliedIterator = overlayAppliedKey.keySet().iterator();
        while (appliedIterator.hasNext()) {
            Document stale = appliedIterator.next();
            if (stale == null || stale.isDisposed()) {
                appliedIterator.remove();
            }
        }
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
            applyOverlayBudget(document, path, viewportWidth, viewportHeight, hasSelection);
            applyViewportTier(document, path, viewportWidth, viewportHeight);
        }
    }

    /**
     * 把预算算出来的裸 px 宽高写进文档根元素（{@code --wb-ov-w} / {@code --wb-ov-h}），
     * 并给 {@code <body>} 挂 {@code form-<形态>} 类。
     *
     * <p>三块浮层都接预算（2026-12-09 主人拍板：城市信息贴左上、事件日志顺延到它下面，
     * 日志顶边 = 26 + 同一档位高 + 4）：左 {@code #panel}、左 {@code #eventlog}、
     * 右 {@code #selpanel} 都吃 {@code --wb-ov-w} / {@code --wb-ov-h}，日志的 {@code top}
     * 也按这份高度算（见 hud.css 的 {@code .wb-log}）。</p>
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
            case SELECTION_PATH -> AuiHudScale.OverlayPage.SELECTION;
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
            root.getStyle().setProperty("--wb-ov-w", slot.width() + "px");
            root.getStyle().setProperty("--wb-ov-h", slot.height() + "px");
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
    private static final int HUD_FONT_NORMAL = 13;
    private static final int HUD_FONT_SMALL = 12;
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
    private static void applyViewportTier(Document document, String path, int viewportWidth, int viewportHeight) {
        if (document.isDisposed()) {
            return;
        }
        boolean small = OverlayBudget.isSmallViewport(viewportWidth, viewportHeight);
        int font = small ? HUD_FONT_SMALL : HUD_FONT_NORMAL;
        String key = viewportWidth + "x" + viewportHeight + "|" + font;
        if (key.equals(tierAppliedKey.get(document))) {
            return;
        }
        tierAppliedKey.put(document, key);
        Element root = document.documentElement;
        if (root != null) {
            root.getStyle().setProperty("--wb-view-w", viewportWidth + "px");
            root.getStyle().setProperty("--wb-view-h", viewportHeight + "px");
            root.getStyle().setProperty("--wb-hud-font", font + "px");
        }
        Element body = document.body;
        if (body != null) {
            if (small) {
                body.getClassList().add("wb-small-view");
            } else {
                body.getClassList().remove("wb-small-view");
            }
        }
        boolean counted = PANEL_PATH.equals(path);
        int rowsCity = counted ? foldTotal(document, "wb-selcity") : 0;
        int rowsArmy = counted ? foldTotal(document, "wb-selarmy") : 0;
        int foldedCity = counted ? foldHidden(rowsCity, FOLD_KEEP_CITY, small) : 0;
        int foldedArmy = counted ? foldHidden(rowsArmy, FOLD_KEEP_ARMY, small) : 0;
        if (counted) {
            // 折哪些行由「总数 − 保留数」推出来（CSS 只认 Java 挂的 wb-folded），不再写死行 id
            markFolded(document, "wb-selcity", FOLD_KEEP_CITY, small);
            markFolded(document, "wb-selarmy", FOLD_KEEP_ARMY, small);
            setBadgeText(document, "sel-more-city", "+" + foldedCity);
            setBadgeText(document, "sel-more-army", "+" + foldedArmy);
        }
        WorldBoxMod.LOGGER.info(
                "[worldbox] HUD-FONT doc={} vw={} vh={} tier={} size={} small={} fold_threshold={} "
                        + "threshold_source=OverlayBudget.SMALL_VIEWPORT_HEIGHT rows_city={} rows_army={} "
                        + "folded_city={} folded_army={} hardcoded_400_would_fold={}",
                path, viewportWidth, viewportHeight, small ? "small" : "normal", font, small ? 1 : 0,
                OverlayBudget.SMALL_VIEWPORT_HEIGHT, rowsCity, rowsArmy, foldedCity, foldedArmy,
                viewportHeight <= 400 ? 8 : 0);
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

    /** 小视口按「保留前 keep 行」把其余行挂上 wb-folded；正常视口全摘掉。 */
    private static void markFolded(Document document, String className, int keep, boolean small) {
        int index = 0;
        for (Element element : document.getElementsByClassName(className)) {
            if (element.getClassList().contains("wb-sel-more")) {
                continue;
            }
            if (small && index >= keep) {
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
                    .then(Commands.literal("ui").then(rects).then(panelscroll))
                    .then(godPanel));
            return;
        }
        CommandNode<CommandSourceStack> ui = worldbox.getChild("ui");
        if (ui == null) {
            worldbox.addChild(Commands.literal("ui").then(rects).then(panelscroll).build());
        } else {
            if (ui.getChild("rects") == null) {
                ui.addChild(rects.build());
            }
            if (ui.getChild("panelscroll") == null) {
                ui.addChild(panelscroll.build());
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

    private static int printRects(CommandSourceStack source) {
        Minecraft minecraft = Minecraft.getInstance();
        minecraft.execute(AuiHud::dumpRects);
        source.sendSuccess(() -> Component.literal("HUD 元素矩形已写进日志（搜 RECT-）"), false);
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
            if (button != 0) {
                return false;
            }
            // 有界面开着时注入槽该归那个界面：控制条不能抛开面板偷偷发指令（面板自己会挂桥）。
            if (Minecraft.getInstance().screen != null) {
                return false;
            }
            // 事件日志的 +N / 过滤 chip / 行点击和真人鼠标共用 handleClick 判定；
            // 注入 tap 不经过 InputEvent，所以这里补上同一条入口（Item 413）。
            if (EventLogPanel.handleClick(guiX, guiY)) {
                return true;
            }
            return controlTapped(guiX, guiY);
        });
    }

    private static void refreshControlBoxes() {
        CONTROL_BOXES.clear();
        if (statusDoc == null) {
            return;
        }
        for (String id : CONTROL_IDS) {
            Element element = statusDoc.getElementById(id);
            if (element == null || element.getClassList().contains("wb-hidden")) {
                continue;
            }
            if ("none".equals(element.getComputedStyle().display)) {
                continue;
            }
            Element.DOMRect rect = element.getBoundingClientRect();
            if (rect == null || rect.width <= 0 || rect.height <= 0) {
                continue;
            }
            CONTROL_BOXES.add(new SetupHitTest.Box(id, rect.x, rect.y, rect.width, rect.height));
        }
    }

    /** 控制条上当前速度那一档点亮，其余归零（每帧按快照对账，不在客户端另记一份状态）。 */
    private static void paintControlButtons(SimSnapshot snapshot) {
        if (statusDoc == null) {
            return;
        }
        int speed = snapshot.speed();
        for (String id : CONTROL_IDS) {
            // 只点亮 5 个直选档；展开按钮（ctl-speed-toggle）与其它格子不参与。
            if (ControlBar.speedOf(id) < 0) {
                continue;
            }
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
                Long.toString(GameDuration.remainingMinutes(snapshot.day(), days, snapshot.speed())));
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
                guiX = CameraDragMath.windowToGui(minecraft.mouseHandler.xpos(),
                        minecraft.getWindow().getGuiScaledWidth(), minecraft.getWindow().getScreenWidth());
                guiY = CameraDragMath.windowToGui(minecraft.mouseHandler.ypos(),
                        minecraft.getWindow().getGuiScaledHeight(), minecraft.getWindow().getScreenHeight());
                havePointer = true;
            }
        }
        String id = havePointer ? SetupHitTest.hit(CONTROL_BOXES, guiX, guiY) : null;
        setHintVisible(id != null);
        if (id != null) {
            setText(statusDoc, "ctl-hint", HudText.tr(controlHintKey(id)));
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
        Element menu = statusDoc.getElementById("ctl-speed-menu");
        if (menu == null) {
            return;
        }
        boolean hidden = menu.getClassList().contains("wb-hidden");
        if (!ctlSpeedOpen && !hidden) {
            menu.getClassList().add("wb-hidden");
        } else if (ctlSpeedOpen && hidden) {
            menu.getClassList().remove("wb-hidden");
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
        hoverProbeX = guiX;
        hoverProbeY = guiY;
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

    /**
     * 这一击落在控制条 / 倍速芯片上吗？落在就执行并返回 {@code true}（调用方要 {@code setCanceled}，别让世界也吃到）。
     *
     * <p>速度与跳年都是房主权限，所以走服务端指令（{@code /worldbox speed <n>}、{@code /worldbox time jump <n>}）：
     * 非房主会被服务端挡下并回执，玩家看到的是「只有房主能改」，不是点了没反应。</p>
     */
    public static boolean controlTapped(double guiX, double guiY) {
        if (statusDoc == null) {
            // 文档不在（HUD 关掉 / 还没建）：屏幕上没有控制条，别把这一下算成命中。
            return false;
        }
        String id = SetupHitTest.hit(CONTROL_BOXES, guiX, guiY);
        if (id == null) {
            return false;
        }
        if (ControlBar.MENU_TOGGLE.equals(id)) {
            // Item 412：「速度 ▾」只切换 5 档的展开 / 收起，不推任何指令；展开后 5 档命中仍走 ControlBar.command。
            ctlSpeedOpen = !ctlSpeedOpen;
            applySpeedMenuState();
            refreshControlBoxes();
            return true;
        }
        Minecraft minecraft = Minecraft.getInstance();
        SimSnapshot snapshot = SimClientState.snapshot();
        if (minecraft == null || snapshot == null) {
            return true;
        }
        if (minecraft.player == null || minecraft.player.connection == null) {
            notifyPlayer("worldbox.hud.speed.host_only");
            return true;
        }
        String command = ControlBar.command(id, snapshot.speed());
        if (command == null) {
            // 命中区里有映射不认识的格子：照旧吃掉，别把 HUD 上的点击漏进世界。
            return true;
        }
        minecraft.player.connection.sendCommand(command);
        WorldBoxMod.LOGGER.info("[worldbox] {} 当前天={}", ControlBar.logName(id, snapshot.speed()), snapshot.day());
        return true;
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
            // Item 412：展开按钮与 5 档容器也出 RECT（门禁要点展开按钮、要看展开前后 5 档的可见性）。
            case STATUS_PATH -> List.of("status", "ctl", "ctl-speed-toggle", "ctl-speed-menu", "ctl-speed-0",
                    "ctl-speed-1", "ctl-speed-2", "ctl-speed-4", "ctl-speed-8", "ctl-year", "ctl-dur", "ctl-hint");
            case SELECTION_PATH -> List.of("panel");
            case EVENTLOG_PATH -> List.of("eventlog");
            case PANEL_PATH -> List.of("selpanel");
            case RoyalHud.PATH -> List.of("wb-throne", "wb-coronation", "wb-bulletin");
            // 工单 place-confirm-fix：门禁要断「底框宽 ≤ 视口宽 − 16」「文字宽 ≤ 底框宽 − 4」，
            // 得能在 RECT- 日志里读到 #place / #place-hint / #place-tip 的包围盒。
            case com.yumo233.worldbox.client.setup.PlacementConfirmHud.PATH ->
                    List.of("place", "place-hint", "place-tip");
            // yumoai 的引擎提示行（C 条）：探针要读它的宽与位置，断言不与 #selpanel / #panel 交叠。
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
            case SELECTION_PATH, PANEL_PATH -> List.of("wb-row");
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
