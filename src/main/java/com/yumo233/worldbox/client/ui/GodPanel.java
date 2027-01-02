package com.yumo233.worldbox.client.ui;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.slf4j.Logger;

import com.mojang.logging.LogUtils;

import com.sighs.apricityui.ApricityUI;
import com.sighs.apricityui.init.Document;
import com.sighs.apricityui.element.Img;
import com.sighs.apricityui.init.Element;
import com.sighs.apricityui.layout.Size;

import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.neoforge.network.PacketDistributor;


import com.yumo233.worldbox.Config;
import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.client.ViewState;
import com.yumo233.worldbox.client.ui.GodPanelLayout.Box;
import com.yumo233.worldbox.god.DisasterKind;
import com.yumo233.worldbox.god.DisasterService;
import com.yumo233.worldbox.god.GodActionKind;
import com.yumo233.worldbox.god.GodBrush;
import com.yumo233.worldbox.god.GodRecents;
import com.yumo233.worldbox.net.GodActionResultPayload;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.net.SimUiFlagPayload;
import com.yumo233.worldbox.net.TutorialResetPayload;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.yumoai.api.AuiPaths;

/**
 * 上帝面板（Item 200 第三块）：沙盘里常驻的一小块 HUD，把本仓已有的上帝能力摆到鼠标底下。
 *
 * <p>显示设置对沙盘内打开 HUD 的玩家可见。工具另外按本国指挥权限和世界工具权限显示。
 * 试赛旁观者收到上帝面板权限时仅可退出旁观。</p>
 *
 * <p><b>按钮点击不靠 AUI 事件</b>：AUI 1.3.2 的平面文档只在 {@code screen == null} 时绘制，
 * 元素输入只挂界面事件层，游戏里的鼠标分发不到元素上（这条坑 {@code PlacementConfirmHud}
 * 已经踩过并写死做法）。所以这里每 tick 缓存按钮的 GUI 坐标包围盒，由
 * {@code SandboxInputHandler} 在 {@code InputEvent.MouseButton.Pre} 里自己调
 * {@link #tap(double, double)} 命中，命中就吃掉这一下（不触发相机平移 / 城点选）。</p>
 *
 * <p><b>回话</b>：沙盘里原版聊天层是关掉的（{@code SandboxHud} 把它整个包成不画），所以
 * {@code GodActionService} 的结果经 {@link GodActionResultPayload} 回到这里，画进
 * {@code #god-msg} —— 玩家唯一能看到的「点下去发生了什么」。</p>
 *
 * <p><b>布局</b>：见 {@code god.html} 与 hud.css 的 {@code .wb-god} 段（报告 §8.2 的密度
 * 口径，缩到我们的 12 个能力 / 4 分类）。<b>落点</b>不写死在 CSS 里 —— 走
 * {@link GodPanelLayout}：落在原版快捷栏那条底带，撞上 yumoai 的 LLM 聊天 HUD 面板时顺移，
 * 两条（「在快捷栏位置」「不压聊天面板」）要同时成立只能按运行时读到的真矩形算。</p>
 */
@OnlyIn(Dist.CLIENT)
public final class GodPanel {

    /** AUI 页面路径（和 {@code HudResources} 的解压目录对齐）。 */
    public static final String PATH = "worldbox/hud/god.html";

    /** 默认选中的分类：地形类。 */
    private static GodActionKind.Group activeGroup = GodActionKind.Group.TERRAIN;

    /** 面板这一行回话（成功 / 失败原因）。 */
    private static String message = "";
    /** 上一条回话成没成（给 {@code #god-msg} 挂 wb-bad）。 */
    private static boolean messageOk = true;

    /**
     * Item 313：面板选中的笔刷档（半径 / 强度），{@code 0} 表示这一档跟随服务端的自定义档。
     *
     * <p>纯客户端本地状态：选一下只改这两个数，真正生效要等下一次捏地形把这一对带进动作包，
     * 服务端再用 {@link GodBrush#requested(int, int)} 收口 —— 面板里的数不改任何世界边界。</p>
     */
    private static int brushRadius = GodBrush.RADIUS_DEFAULT;
    private static int brushAmount = GodBrush.AMOUNT_DEFAULT;
    /** 上一次打「笔刷」读数用的指纹，变了才打（云端判据读 {@code [god-brush]} 那一行）。 */
    private static String brushDump = "";

    /** Item 295：折叠态（点 {@code #god-collapse}）—— 小屏先把分类与能力格收起来。 */
    private static boolean collapsed;
    /** Item 295：上一次点下去的那个元素 id（结果回来是失败时给它闪红）。 */
    private static String lastActionId = "";
    /** Item 295：闪红还剩几 tick（0 = 没在闪）。 */
    private static int failTicks;
    /** Item 295：正在闪红的那一格 id（空 = 没在闪）。 */
    private static String failId = "";
    /** 闪红挂多久：50 tick ≈ 2.5 秒（够云端连拍拍到，也不会一直红着）。 */
    private static final int FAIL_FLASH_TICKS = 50;
    /** 回话行的读数指纹（文本 + 好坏 + 宽高），变了才打日志。 */
    private static String msgDump = "";

    /** 这一 tick 缓存的命中框（GUI 坐标）：按钮 + tab。 */
    private static final List<SetupHitTest.Box> BOXES = new ArrayList<>();

    /**
     * 这一帧面板<b>该落</b>的位置（{@link GodPanelLayout#place} 算出来的左上角）。
     *
     * <p>为什么要单独记：{@code update()} 跑在渲染钩子里，此时 {@code getBoundingClientRect()}
     * 拿到的还是「没落位」的几何（根 rect 是 (0,0,面板自然宽,自然高)，一行一行竖着堆）。
     * 命令线程（{@code /worldbox ui rects}）才读得到落位后的真矩形 —— 两者差一个
     * {@code (placed.x - rect.x, placed.y - rect.y)} 的平移。命中框必须按「画出来的位置」算，
     * 否则面板明明在屏幕中间，{@link #tap} 却在左上角那片虚空里找格子，真人和脚本都点不中。
     */
    private static Box lastPlaced;

    private static double dockBottom() {
        return lastPlaced == null ? 0 : doc.getViewportSize().height() - lastPlaced.bottom();
    }

    private static Box nearToolsDefault;
    private static Box nearToolsOverride;
    /** 上一次打日志的框快照指纹，变了才重打。 */
    private static String boxesDump = "";
    private static List<SetupHitTest.Box> lastDebugBoxes = List.of();
    /** Item 249：当前这一份快照上「上帝能力段」该不该出现（= 有 HUD 且有上帝权限）。
     *  命中框与点一下都按它决定哪些框收进来。 */
    private static boolean godActions;
    private static boolean canUsePowers;
    private static boolean exitObservationOnly;
    private static boolean playerTab;
    private static boolean playerEnabled;
    private static ToolBelt belt;
    private static java.util.UUID beltOwner;
    private static boolean beltReadFailed;
    private static ToolPress press;
    private static boolean movedTool;

    private record ToolPress(String cell, String tool, int from, double x, double y,
                             boolean near, boolean inventory, boolean held, long generation) {}

    public static boolean cursorHeld() {
        return com.sighs.apricityui.client.CursorReleaseController.isActive()
                && com.sighs.apricityui.spi.AuiServices.keys().isReleaseMouseDown();
    }

    private static boolean isPlayerTool(String id) {
        return id != null && id.startsWith("player.") && PlayerTools.ids().contains(id);
    }

    private static boolean usable(String id) {
        return isPlayerTool(id) ? playerEnabled && PlayerTools.available()
                : actionAllowed(Minecraft.getInstance(), SimClientState.snapshot(), GodActionKind.fromId(id));
    }

    private static MapToolAccess.GodTools godTools(Minecraft client, SimSnapshot snapshot) {
        if (client.player == null || snapshot == null || !SandboxDimension.isSandbox(client.level)) {
            return MapToolAccess.GodTools.NONE;
        }
        return MapToolAccess.godTools(snapshot.hud() && snapshot.godAllowed(), snapshot.trialTime() >= 0,
                client.player.isSpectator());
    }

    static boolean actionAllowed(Minecraft client, SimSnapshot snapshot, GodActionKind kind) {
        return godTools(client, snapshot).allows(kind);
    }

    private static int shownSlotCount() {
        return exitObservationOnly ? 1 : slotIds.size();
    }

    private static String shownSlot(int index) {
        if (index < 0 || index >= shownSlotCount()) return "";
        return exitObservationOnly ? GodActionKind.VIEW_GOD_OFF.id() : slotIds.get(index);
    }

    private static String iconOf(String id) {
        if ("player.declare".equals(id)) return "player-war";
        if (isPlayerTool(id)) return id.replace('.', '-');
        GodActionKind kind = GodActionKind.fromId(id);
        return kind == null ? "" : kind.iconName();
    }

    private static void loadBelt(SimSnapshot snapshot) {
        Minecraft client = Minecraft.getInstance();
        if (client.player == null) return;
        var owner = client.player.getUUID();
        if (!owner.equals(beltOwner)) {
            cancelToolDrag();
            beltOwner = owner;
            beltReadFailed = false;
            slotIds = java.util.Collections.nCopies(ToolBelt.COUNT, "");
            var file = client.gameDirectory.toPath().resolve("config/worldbox/toolbars").resolve(owner + ".txt");
            belt = new ToolBelt(file, id -> isPlayerTool(id) || GodActionKind.fromId(id) != null);
        }
        if (beltReadFailed) return;
        try {
            var legacy = snapshot.godRecents();
            boolean firstLoad = !belt.needsRebind();
            slotIds = belt.load(legacy == null ? List.of() : legacy);
            if (firstLoad && belt.needsRebind()) rebindUntil = Util.getMillis() + 6500;
        } catch (java.io.IOException error) {
            beltReadFailed = true;
            LOGGER.warn("[worldbox] 读取玩家快捷栏失败", error);
            message = "无法读取快捷栏，请检查配置目录";
            messageOk = false;
        }
    }

    private static boolean choosePlayer(String id) {
        if (!playerEnabled || !isPlayerTool(id) || !PlayerTools.available()) return false;
        GodAim.cancel();
        GodSelection.clear();
        playerTab = true;
        showTray(Tray.POWERS);
        PlayerTools.choose(id);
        int column = PlayerTools.ids().indexOf(id) % ToolGridScroll.columnCount(PlayerTools.ids().size());
        gridOffset = Math.clamp(gridOffset, Math.max(0, column - gridColumns + 1), column);
        NAME_BAR.show(playerToolName(id), Util.getMillis());
        return true;
    }
    /** 上一次 {@code refreshSettings} 读到的「名牌 / HUD」当前值（点一下开关时拿它取反）。 */
    private static boolean currentHud;
    private static boolean currentLabels;
    private static boolean currentTerritory;
    /** 上一次打日志的「当前图层」指纹，变了才重打（面板点图层按钮时靠它出一行读数）。 */
    private static String layerDump = "";
    /** 上一次打日志的「12 个格图标加载情况」快照（Item 245 的 {@code [god-cells]} 行）。 */
    private static String cellsDump = "";
    /** 当前悬停在哪一个能力格上（空串 = 没悬停）；只在变的时候打一行 {@code [god-hover]}。 */
    private static String hoverId = "";
    /** 名字条上一帧是不是画着的（用来在它淡到 0 时打一次性 {@code [god-toast] gone}）。 */
    private static boolean nameBarShown;
    private enum Tray { POWERS, SETTINGS, MAP }
    private static int gridOffset;
    private static int gridColumns = ToolGridScroll.WIDE_COLUMNS;
    private static String lastFeedback = "";
    private static long feedbackUntil;
    private static long rebindUntil;

    private static void shiftGrid(double delta) {
        if (!playerTab || press != null) return;
        gridOffset = ToolGridScroll.scroll(PlayerTools.ids().size(), gridColumns, gridOffset, delta);
        refreshGrid();
    }

    static boolean scrollWheel(double x, double y, double delta) {
        if (!visible() || !fullPanel() || collapsed || tray != Tray.POWERS || !godActions
                || !GodDock.overPanel(x, y, lastPlaced, dockEnabled ? dockProgress : 1.0, dockBottom())) return false;
        Element.DOMRect grid = doc.getElementById("god-grid").getBoundingClientRect();
        Element.DOMRect root = doc.getElementById("god").getBoundingClientRect();
        if (grid == null || root == null || lastPlaced == null) return true;
        double localX = x - lastPlaced.x() + root.x;
        double localY = y - lastPlaced.y() + root.y - (dockEnabled ? GodDock.dockShift(dockProgress, lastPlaced.h(), dockBottom()) : 0);
        if (localX >= grid.x && localX < grid.x + grid.width && localY >= grid.y && localY < grid.y + grid.height) {
            shiftGrid(delta);
        }
        return true;
    }

    /** 只排整列，隐藏的格子也从点击区移除。 */
    private static void refreshGrid() {
        List<String> tools = PlayerTools.ids();
        int count = tools.size();
        gridOffset = ToolGridScroll.clampOffset(count, gridColumns, gridOffset);
        var shown = ToolGridScroll.visibleIndices(count, gridColumns, gridOffset);
        boolean scroll = playerTab && ToolGridScroll.columnCount(count) > gridColumns;
        String active = playerTab ? PlayerTools.activeId() : "";
        for (int i = 0; i < count; i++) {
            Element cell = doc.getElementById(tools.get(i));
            setHidden(cell, !playerTab || !shown.contains(i));
            toggleClass(cell, "wb-god-cell-on", tools.get(i).equals(active));
        }
        Element prev = doc.getElementById("god-prev");
        Element next = doc.getElementById("god-next");
        setHidden(prev, !scroll);
        setHidden(next, !scroll);
        toggleClass(prev, "wb-edge", gridOffset == 0);
        toggleClass(next, "wb-edge", gridOffset + gridColumns >= ToolGridScroll.columnCount(count));
    }

    /** 面板自动收回时仍保留目标、费用和结果。 */
    private static void refreshReceipt() {
        Element receipt = doc.getElementById("realm-receipt");
        long now = Util.getMillis();
        String feedback = playerEnabled ? PlayerTools.feedback() : "";
        if (!lastFeedback.equals(feedback)) {
            lastFeedback = feedback;
            feedbackUntil = now + 5000;
        }
        boolean aiming = playerEnabled && PlayerTools.targeting();
        String value = aiming || now < feedbackUntil ? feedback : "";
        if (value.isBlank() && now < rebindUntil) value = HudText.tr("worldbox.realm.rebind");
        boolean hidden = value.isBlank() || !godActions || isInventoryOverlay(Minecraft.getInstance());
        setHidden(receipt, hidden);
        if (hidden) return;
        int split = value.indexOf('\n');
        setText(doc.getElementById("realm-target"), split < 0 ? value : value.substring(0, split));
        Element cost = doc.getElementById("realm-cost");
        setHidden(cost, split < 0);
        toggleClass(cost, "wb-preview-cost", split >= 0 && PlayerTools.showingCosts());
        if (split >= 0) setText(cost, value.substring(split + 1));
        Size viewport = doc.getViewportSize();
        double width = Math.min(split < 0 && value.length() <= 18 ? 296 : 400, viewport.width() - 16);
        setStyle(receipt, "width", Math.round(width) + "px");
        double bottom = fullPanel() ? 34 : 48;
        if (lastPlaced != null && fullPanel() && dockProgress > 0.0) {
            bottom = Math.max(bottom, viewport.height() - lastPlaced.y() - GodDock.dockShift(dockProgress, lastPlaced.h(), dockBottom()) + 5);
        }
        var card = SelectionPanel.rootBox();
        double left = (viewport.width() - width) / 2;
        if (card != null && card.y + card.height > viewport.height() - bottom - 66
                && card.y < viewport.height() - bottom && left < card.x + card.width && left + width > card.x) {
            if (card.x >= width + 14) left = card.x - width - 6;
            else if (viewport.width() - card.x - card.width >= width + 14) left = card.x + card.width + 6;
            else bottom = viewport.height() - card.y + 6;
        }
        Box chat = llmPanelBox();
        if (chat != null && left < chat.right() && left + width > chat.x()
                && viewport.height() - bottom > chat.y() && viewport.height() - bottom - 54 < chat.bottom()) {
            bottom = viewport.height() - chat.y() + 6;
        }
        setStyle(receipt, "left", Math.round(left) + "px");
        setStyle(receipt, "bottom", Math.round(Math.min(viewport.height() - 74, bottom)) + "px");
    }

    private static Tray tray = Tray.POWERS;
    /** 上一次写进内联样式的落点键（视口 + 面板尺寸 + LLM 面板矩形），没变就不写、不重排。 */
    private static String placementKey = "";

    /** Item 409：底部收纳条状态（几何/动异常数全在 {@link GodDock}）。 */
    private static boolean dockEnabled;
    private static boolean dockPinned;
    private static boolean dockFocus;
    private static boolean dockDismissedHover;
    private static boolean dockMotion = !systemReduceMotion();
    private static double dockProgress;
    private static boolean dockInitialized;
    private static boolean dockTargetOpen;
    private static boolean dockAnimating;
    private static double dockAnimFrom;
    private static long dockAnimStartMs;
    private static int dockAnimDurationMs;
    private static String dockAnimReason = "";
    private static long dockApproachUntilMs;
    private static boolean dockPredictLogged;
    private static boolean dockPointerValid;
    private static boolean dockPointerProbe;
    private static double dockPointerX;
    private static double dockPointerY;
    private static double dockPointerVx;
    private static double dockPointerVy;
    private static long dockPointerMs;
    private static String pinDump = "";
    private static String dockStateDump = "";

    /**
     * Item 363：背包上的详细面板上一帧是不是画着（变了才打一行日志 / 重排命中框）。
     * 三处形态的选中能力只有一份，事实源在 {@link GodSelection}，这里不存第二份。
     */
    private static boolean inventoryPanelShown;

    /** 这一帧快捷栏 9 格上各是哪一种能力（协议值；空串 = 空格）。由快照的 LRU 列表填。 */
    private static List<String> slotIds = List.of();

    /** 3D（近景）段的 2 秒淡出名字条（Item 245）：按数字键换能力时在快捷栏上方闪一下。 */
    private static final GodNameBar NAME_BAR = new GodNameBar();

    /** 悬停坐标注入（云端 Xvfb 里真鼠标坐标不可靠，跟 NameplateHover 同一个道理）。 */
    private static double probeX = Double.NaN;
    private static double probeY = Double.NaN;
    private static int probeTicks;
    /** 注入的悬停坐标活多少 tick（60 tick = 3 秒，压完图再拍下一张也够）。 */
    private static final int PROBE_TTL = 60;

    private static Document doc;
    /**
     * 面板文档是不是真的挂进 AUI 文档树了（item 144 的教训：文档被拆掉后 doc 引用仍可能非 null，
     * 只认 {@code isActive} 会拿裸文档继续排版）。拆掉之后必须置 false。
     */
    private static boolean attached;
    private static long generation = -1L;
    private static int retryCooldown;
    private static boolean warned;

    private static final Logger LOGGER = LogUtils.getLogger();

    private GodPanel() {}

    /**
     * 每客户端 tick 调一次（由 {@code SandboxHud#onClientTick} 驱动，跟
     * {@link EventLogPanel} / {@link SelectionPanel} 同一处）。
     *
     * <p><b>显隐判据就在这里（Item 249 起分两档）</b>：不在沙盘 / 快照没到 / HUD 总开关关着 ——
     * 这三种情况整份拆掉，绝不留一块空面板占屏；只是没上帝权限的话<b>不拆</b>，只收起上帝段、
     * 留下显示设置栏。</p>
     */
    public static void tick() {
        Minecraft minecraft = Minecraft.getInstance();
        SimSnapshot snapshot = minecraft.level == null || !SandboxDimension.isSandbox(minecraft.level)
                ? null : SimClientState.snapshot();
        boolean visible = snapshot != null && snapshot.hud();
        var powers = godTools(minecraft, snapshot);
        boolean canExit = powers == MapToolAccess.GodTools.EXIT_OBSERVATION;
        if (canExit != exitObservationOnly) {
            cancelToolDrag();
            NAME_BAR.clear();
            GodAim.cancel();
            GodSelection.clear();
        }
        exitObservationOnly = canExit;
        canUsePowers = powers.hasWorldTools();
        boolean countryTools = PlayerTools.available();
        boolean player = visible && countryTools;
        if (player != playerEnabled) {
            cancelToolDrag();
            playerTab = player;
            gridOffset = 0;
            if (!player) PlayerTools.cancel();
        }
        playerEnabled = player;
        godActions = canUsePowers || exitObservationOnly || playerEnabled;
        if (GodAim.active() && !powers.allows(GodActionKind.fromId(GodAim.actionId()))) {
            GodAim.cancel();
            GodSelection.clear();
        }
        // Item 363：近景段按 E 不再吞键，原版背包（InventoryScreen）自己会开；它开着这段时间
        // 面板换成完整详细版（跟俯瞰段一模一样），画在背包旁边（见 GodPanelInventoryOverlay）。
        syncInventoryPanel(minecraft);
        if (!visible) {
            NAME_BAR.clear();
            probeTicks = 0;
            detach();
            return;
        }
        // 结算只暂停工具的显示和命中，保留选中分类、折叠与钉住状态。
        if (EndingPanel.available()) {
            nearToolsDefault = null;
            nearToolsOverride = null;
            if (attached && doc != null && doc.isActive()) {
                setHidden(doc.getElementById("god"), true);
                setHidden(doc.getElementById("god-strip"), true);
                setHidden(doc.getElementById("realm-receipt"), true);
                setHidden(doc.getElementById("god-tip"), true);
                setHidden(doc.getElementById("god-aim"), true);
                BOXES.clear();
                attached = false;
            }
            return;
        }
        // 结果包先取走：面板上一句没看完又被盖掉，是「旧了」，不算漏
        GodActionResultPayload echoed = GodActionResultPayload.poll();
        if (echoed != null && echoed.message() != null && !echoed.message().isEmpty()) {
            message = echoed.message();
            messageOk = echoed.ok();
            // Item 295：点失败时把「刚才那一格」闪红 —— 只看回话行的话，眼睛不知道是哪一格不认。
            if (!echoed.ok()) {
                flashFail(lastActionId);
            }
        }
        if (!ensureDocument()) {
            return;
        }
        update(snapshot, godActions);
    }

    /**
     * {@code SandboxInputHandler} 收到左键（GUI 坐标）时调：点在面板上就执行并吃掉这一下。
     * 快捷栏和工具格只负责选中，施放由地图接收的左键负责。
     *
     * @return 命中并执行了返回 {@code true}（调用方不该再触发相机平移 / 城点选）；
     *        点在面板外面返回 {@code false}
     */
    static boolean pressTool(double guiX, double guiY) {
        return checkTool(guiX, guiY, true);
    }

    static boolean checkTool(double guiX, double guiY, boolean begin) {
        Minecraft client = Minecraft.getInstance();
        if (!attached || doc == null || !doc.isActive() || !godActions || exitObservationOnly || EndingPanel.available()
                || client.mouseHandler.isMouseGrabbed() || !client.isWindowActive() || !covers(guiX, guiY)
                || godTools(client, SimClientState.snapshot()) == MapToolAccess.GodTools.EXIT_OBSERVATION) return false;
        cacheBoxes(fullPanel(), true);
        double x = AuiHud.toLayout(guiX), y = AuiHud.toLayout(guiY);
        String cell = SetupHitTest.hit(BOXES, x, y);
        if (cell == null) return false;
        int from = slotIndexOf(cell);
        GodActionKind kind = GodActionKind.fromHtmlId(cell);
        String tool = from >= 0 && from < slotIds.size() ? slotIds.get(from)
                : isPlayerTool(cell) ? cell : kind == null ? "" : kind.id();
        if (GodAim.isControl(kind)) return false;
        if (tool.isEmpty()) return begin && from >= 0;
        if (from < 0 && !usable(tool)) return false;
        if (!begin) return press == null && belt != null && !beltReadFailed;
        movedTool = false;
        press = new ToolPress(cell, tool, from, x, y, ViewState.get().phase() == ViewState.Phase.NEAR,
                isInventoryOverlay(client), cursorHeld(), generation);
        return true;
    }

    static void cancelToolDrag() {
        press = null;
        movedTool = false;
        if (doc != null && doc.isActive()) setHidden(doc.getElementById("god-carry"), true);
    }

    private static boolean dragValid(Minecraft client) {
        return press != null && client.isWindowActive() && !client.mouseHandler.isMouseGrabbed()
                && godTools(client, SimClientState.snapshot()) != MapToolAccess.GodTools.EXIT_OBSERVATION
                && client.getOverlay() == null && (client.screen == null || isInventoryOverlay(client))
                && attached && doc != null && doc.isActive() && press.generation == doc.getRefreshGeneration()
                && press.near == (ViewState.get().phase() == ViewState.Phase.NEAR)
                && press.inventory == isInventoryOverlay(client) && (!press.held || cursorHeld())
                && !(press.near && !press.inventory && !cursorHeld())
                && !com.yumo233.worldbox.client.render.ViewTransition.active() && !EndingPanel.available();
    }

    private static void trackTool(Minecraft client) {
        if (press == null) return;
        if (!dragValid(client)) { cancelToolDrag(); return; }
        double x = pointerGuiX(client), y = pointerGuiY(client);
        movedTool |= Math.hypot(x - press.x, y - press.y) >= 4;
        if (!movedTool) return;
        Element ghost = doc.getElementById("god-carry");
        if (ghost == null) return;
        setAttr(ghost, "src", "/worldbox/icons/" + iconOf(press.tool) + ".png");
        setStyle(ghost, "left", Math.round(x - 14) + "px");
        setStyle(ghost, "top", Math.round(y - 14) + "px");
        setHidden(ghost, false);
    }

    static boolean releaseTool(double guiX, double guiY) {
        if (press == null) return false;
        Minecraft client = Minecraft.getInstance();
        try {
            if (!dragValid(client)) return true;
            cacheBoxes(fullPanel(), true);
            double x = AuiHud.toLayout(guiX), y = AuiHud.toLayout(guiY);
            Size size = doc.getViewportSize();
            if (x < 0 || y < 0 || x >= size.width() || y >= size.height()) return true;
            String hit = SetupHitTest.hit(BOXES, x, y);
            if (!movedTool && Math.hypot(x - press.x, y - press.y) < 4) {
                if (press.cell.equals(hit) && !AiscaffoldBridge.swipeDispatching()) {
                    cancelToolDrag();
                    tap(guiX, guiY);
                }
                return true;
            }
            if (belt == null || beltReadFailed) return true;
            slotIds = belt.drop(press.tool, press.from, slotIndexOf(hit));
            return true;
        } catch (java.io.IOException exception) {
            LOGGER.warn("[worldbox] 无法保存快捷栏", exception);
            message = "快捷栏保存失败，已保留原布局";
            messageOk = false;
            return true;
        } finally {
            cancelToolDrag();
        }
    }

    public static boolean tap(double guiX, double guiY) {
        if (EndingPanel.available()) return false;
        if (!attached || doc == null || !doc.isActive()) {
            LOGGER.info("[worldbox] [god-tap] x={} y={} 面板不在（attached={} doc={}）",
                    fmt(guiX), fmt(guiY), attached, doc != null);
            return false;
        }
        // 现算一遍命中框再判：注入的 tap 可能落在两帧之间、或落位还没生效的当拍到达；
        // 用上一帧的缓存会「面板明明在眼前却点不中」。真鼠标点也走这里，同样受益。
        boolean full = fullPanel();
        cacheBoxes(full, godActions);
        String id = SetupHitTest.hit(BOXES, AuiHud.toLayout(guiX), AuiHud.toLayout(guiY));
        LOGGER.info("[worldbox] [god-tap] x={} y={} full={} boxes={} hit={}",
                fmt(guiX), fmt(guiY), full, BOXES.size(), id == null ? "-" : id);
        if (id == null) {
            return covers(guiX, guiY);
        }
        if (id.equals("god-collapse") || id.equals("god-expand")) {
            toggleCollapsed();
            return true;
        }
        // Item 409：固定钮（钉住 / 解除固定）；点的时候命中框按实际落位算，门禁用 godtap 走同一条路。
        if (id.equals("god-pin")) {
            togglePin("tap");
            return true;
        }
        lastActionId = id;
        if (id.startsWith("god-slot-")) {
            selectSlot(slotIndexOf(id));
            return true;
        }
        activate(id);
        return true;
    }

    /** 日志里的小数格式：坐标一律一位小数，云端脚本好 grep。 */
    private static String fmt(double value) {
        return String.format(Locale.ROOT, "%.1f", value);
    }

    /** {@code god-slot-N} → N；认不出来的返回 -1。 */
    static int slotIndexOf(String id) {
        if (id == null || !id.startsWith("god-slot-")) {
            return -1;
        }
        try {
            return Integer.parseInt(id.substring("god-slot-".length()));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /**
     * 数字键 1~9 选第几格（0 起）：只改选中，**不执行**（执行是左键的事）。
     *
     * @return 这次选择有没有真的动（没动就没必要重打日志 / 重排）
     */
    public static boolean selectSlot(int index) {
        if (EndingPanel.available()) return false;
        if (index < 0 || index >= GodRecents.SLOTS || index >= shownSlotCount()) {
            // 空格（顺序还没到 9 条）不让它选中：选了个没格子的位置，用户看到的还是上一句
            return false;
        }
        String id = shownSlot(index);
        if (!attached || press != null || !usable(id)) return false;
        if (exitObservationOnly) { runControl(GodActionKind.VIEW_GOD_OFF); return true; }
        if (isPlayerTool(id)) return choosePlayer(id);
        GodActionKind selected = GodActionKind.fromId(id);
        if (selected == null) {
            return false;
        }
        // Item 299：选中能力只是「拿起来」，不立刻执行——进入瞄准态，等左键落点（右键取消）。
        return selectKind(selected, "key", index);
    }

    private static boolean citySelected() {
        return SimClientState.selectedKind() == SimSnapshot.SELECT_CITY && SimClientState.selectedId() > 0;
    }

    /**
     * Item 363：三处形态（俯瞰详细面板 / 近景 9 格快捷栏 / 背包上的详细面板）唯一的选中入口。
     *
     * <p>选中态写进 {@link GodSelection}（唯一事实源），同时把瞄准态、分类分组都对齐到同一种能力：
     * 详细面板按分组只露一组格子，选中别组的能力时分组跟着切过去，三处才看得到同一格。</p>
     *
     * @param source 从哪一处改的：{@code panel}（详细面板）/ {@code slot}（快捷栏）/ {@code key}（数字键）
     * @return 选中态有没有真的变
     */
    private static boolean selectKind(GodActionKind kind, String source, int slotIndex) {
        if (!actionAllowed(Minecraft.getInstance(), SimClientState.snapshot(), kind)) return false;
        GodSelection.Result result = GodSelection.select(kind, citySelected());
        if (result == GodSelection.Result.BLOCKED) {
            message = HudText.tr("worldbox.god.tools.need_city");
            messageOk = false;
            LOGGER.info("[worldbox] [god-blocked] id={} source={} reason=need_city", kind.id(), source);
            return false;
        }
        message = "";
        messageOk = true;
        tray = Tray.POWERS;
        boolean changed = result == GodSelection.Result.CHANGED;
        boolean groupSwitch = kind.group() != activeGroup;
        if (groupSwitch) {
            activeGroup = kind.group();
        }
        // Item 386：选中态变了也要重打面板读数行。旧的只在「切分类」时清指纹，
        // 点同分类的格时命中框没变、读数行就不刷新，云端读到的还是上一条旧读数。
        if (groupSwitch || changed) {
            boxesDump = "";
        }
        playerTab = false;
        PlayerTools.cancel();
        GodAim.arm(kind);
        int slot = slotIndex >= 0 ? slotIndex + 1 : slotOf(kind.id());
        WorldBoxMod.LOGGER.info("[worldbox] [god-select] id={} group={} slot={} source={} changed={}",
                kind.id(), kind.group().name(), slot, source, changed ? 1 : 0);
        if (source.equals("key")) {
            String name = HudText.tr("worldbox.god.action." + kindKey(kind.id()));
            NAME_BAR.show(name, Util.getMillis());
            WorldBoxMod.LOGGER.info("[worldbox] [god-toast] slot={} name={}", slot, name);
        }
        return changed;
    }

    /** 能力协议值在 9 格快捷栏里排第几（1 起）；不在里面返回 0。 */
    private static int slotOf(String id) {
        if (exitObservationOnly) return GodActionKind.VIEW_GOD_OFF.id().equals(id) ? 1 : 0;
        int index = id == null ? -1 : slotIds.indexOf(id);
        return index < 0 ? 0 : index + 1;
    }

    /**
     * 能力在上帝面板静态行池里的下标（1 起；认不出来返回 0）。
     *
     * <p>行池就是 {@link GodActionKind#values()} 的顺序，与 {@code god.html} 里 12 个
     * {@code .wb-god-cell} 的 DOM 顺序一致（放火 = 第 8 格）。近景段的「选中格」仍走
     * {@link #slotOf}（快捷栏槽位号），两段口径不同，读数按视角段分。</p>
     */
    private static int cellIndexOf(String id) {
        GodActionKind kind = GodActionKind.fromId(id);
        return kind == null ? 0 : kind.ordinal() + 1;
    }

    /**
     * 面板文档本身（活着才返回；暂停菜单的显示设置栏由它直接画，见 {@link GodPanelPauseOverlay}）。
     */
    public static Document document() {
        return doc != null && doc.isActive() ? doc : null;
    }

    /** 图例在工具展开前就留出整块落点，避免弹出首帧覆盖撤销键。 */
    static Box dockFootprint() {
        return visible() && dockEnabled ? lastPlaced : null;
    }

    /** 从开始打开到完全收起，给标题按钮和工具保留完整空间。 */
    static Box openDockFootprint() {
        return dockTargetOpen || dockProgress > 0.0 ? dockFootprint() : null;
    }

    /** 九格栏及其上方回话的默认占位，用与命中框相同的落点。 */
    static Box nearToolsFootprint() {
        if (!visible() || nearToolsDefault == null || fullPanel()) return null;
        var msg = doc.getElementById("god-msg");
        var root = doc.getElementById("god");
        Box base = nearToolsDefault;
        if (root == null || msg == null || msg.getClassList().contains("wb-hidden")) return base;
        Box measuredRoot = EndingHud.toBox(root.getBoundingClientRect());
        Box measuredMsg = EndingHud.toBox(msg.getBoundingClientRect());
        if (measuredRoot == null || measuredMsg == null) return base;
        double overhang = Math.max(0, measuredRoot.y() - measuredMsg.y());
        return new Box(base.x(), base.y() - overhang, base.w(), base.h() + overhang);
    }

    static void placeNearTools(Box footprint, Box slot) {
        if (nearToolsDefault == null || !visible() || fullPanel()) return;
        var root = doc.getElementById("god");
        if (root == null) return;
        var base = nearToolsDefault;
        nearToolsOverride = slot == null || slot.equals(footprint) ? null
                : new Box(slot.x(), base.y() + slot.y() - footprint.y(),
                base.w(), base.h());
        Box placed = nearToolsOverride == null ? base : nearToolsOverride;
        if (placed.equals(lastPlaced)) return;
        lastPlaced = placed;
        writePlacement(root, placed, (int) Math.round(doc.getViewportSize().height()));
        cacheBoxes(false, godActions);
    }

    /** 面板根元素可见没（显隐判据的证据行，门禁读它）。 */
    public static boolean visible() {
        if (!attached || doc == null || !doc.isActive()) {
            return false;
        }
        Element root = doc.getElementById("god");
        if (root == null) {
            return false;
        }
        return !root.getClassList().contains("wb-hidden");
    }

    /**
     * 面板根元素这一帧排出来的包围盒（GUI 坐标），外加落位判据要读的四样读数：
     * <ul>
     *   <li>{@code 根rect} —— 面板自己的矩形（显隐 / 宽度 / 越界判据读它）；</li>
     *   <li>{@code 视口 / 快捷栏} —— 落点是不是快捷栏那条底带（{@link GodPanelLayout#hotbar}）；</li>
     *   <li>{@code LLM面板} —— yumoai 聊天 HUD 面板的真矩形；</li>
     *   <li>{@code 相交} —— 两者<b>严格几何</b>交集（{@code 0} = 一根像素都不共用）；
     *       {@code 文案} —— tab 与当前分类按钮的实际文字（语言是否真的生效读它，不读像素）。</li>
     * </ul>
     */
    public static String rectDebug() {
        Element root = doc == null || !doc.isActive() ? null : doc.getElementById("god");
        if (root == null) {
            return "上帝面板 来源=无 根rect=(无)";
        }
        Element.DOMRect rect = root.getBoundingClientRect();
        if (rect == null || rect.width <= 0.0 || rect.height <= 0.0) {
            return "上帝面板 来源=AUI 根rect=(无)";
        }
        Size size = doc.getViewportSize();
        int viewportWidth = (int) Math.round(size.width());
        int viewportHeight = (int) Math.round(size.height());
        Box band = GodPanelLayout.hotbar(viewportWidth, viewportHeight);
        Box self = new Box(rect.x, rect.y, rect.width, rect.height);
        Box llm = llmPanelBox();
        Box shared = llm == null ? null : Box.intersection(self, llm);
        boolean near = ViewState.get().phase() == ViewState.Phase.NEAR;
        return String.format(Locale.ROOT,
                "上帝面板 来源=AUI 根rect=(%.1f,%.1f,%.1f,%.1f) 分类=%s 回话=%s 视口=%dx%d 快捷栏=%s LLM面板=%s 相交=%d 语言=%s 视角段=%s 快捷栏格=%s 选中格=%d 选中能力=%s 背包面板=%s 悬停=%s 王国工具=%s 文案=[%s]",
                rect.x, rect.y, rect.width, rect.height, playerTab ? "PLAYER" : activeGroup.name(),
                message.isEmpty() ? "-" : message,
                viewportWidth, viewportHeight, boxText(band, 'd'), boxText(llm, 'd'),
                shared == null ? 0 : 1, HudText.language(), near ? "NEAR" : "OVERVIEW",
                GodRecents.describe(slotIds),
                near ? slotOf(GodSelection.selected()) : cellIndexOf(GodSelection.selected()),
                GodSelection.selected().isEmpty() ? "-" : GodSelection.selected(),
                inventoryPanelShown ? "开" : "关", hoverLabel(),
                PlayerTools.activeId().isEmpty() ? "none" : PlayerTools.activeId(), labelTexts());
    }

    private static String boxText(Box box, char digits) {
        if (box == null) {
            return "(无)";
        }
        String format = digits == 'd' ? "(%.0f,%.0f,%.0f,%.0f)" : "(%.1f,%.1f,%.1f,%.1f)";
        return String.format(Locale.ROOT, format, box.x(), box.y(), box.w(), box.h());
    }

    /**
     * 面板上一屏的实际文案：4 个分类 tab + 当前分类的每个能力按钮，**每个都打成
     * {@code 键=当前语言下的解析结果}**（{@code worldbox.god.group.terrain=地形/… | …=抬高}）。
     *
     * <p>为什么要打两截：页面里那些标签是静态 {@code <translation>} 元素，AUI 1.3.2 的
     * {@code getTextContent()} 只回<b>键</b>（翻译在排版时才替换，没有可读的 DOM 文本端点，
     * 见 {@code PlacementConfirmHud} 里同一坑）。所以这里把 DOM 里的键拿给
     * {@link HudText#tr}（= {@code Component.translatable().getString()}，跟 AUI 走同一份语言表）
     * 解析一次并排出来 —— 云端口禁据此判「面板这块真的出中文」，既不读像素也不靠猜。</p>
     */
    private static String labelTexts() {
        StringBuilder out = new StringBuilder();
        if (playerEnabled) appendLabel(out, doc.getElementById("god-cat-player"));
        for (GodActionKind.Group group : GodActionKind.Group.values()) {
            if (doc.getElementById("god-cat-" + group.htmlSuffix()) == null) continue;
            appendLabel(out, doc.getElementById("god-cat-" + group.htmlSuffix()));
        }
        out.append(" | ");
        int mark = out.length();
        for (GodActionKind kind : GodActionKind.values()) {
            if (!inGrid(kind)) {
                continue;
            }
            appendKindLabel(out, kind);
        }
        if (out.length() == mark) {
            out.append('-');
        }
        return out.toString();
    }

    /**
     * 一个能力格打成 {@code 键=译文}（Item 245 之后格子内容是一张 {@code <img>}，DOM 里已经没有文本，
     * 键由 {@link GodActionKind#id()} 推出来，跟页面渲的是同一串 —— 云端口禁据此判「真的出中文」）。
     */
    private static void appendKindLabel(StringBuilder out, GodActionKind kind) {
        if (out.length() > 0 && out.charAt(out.length() - 1) != ' ') {
            out.append('/');
        }
        String key = "worldbox.god.action." + kindKey(kind.id());
        out.append(key).append('=').append(HudText.tr(key));
    }

    /** 一个标签打成 {@code 键=译文}；元素缺了就记 {@code -}。 */
    private static void appendLabel(StringBuilder out, Element element) {
        if (out.length() > 0 && out.charAt(out.length() - 1) != ' ') {
            out.append('/');
        }
        if (element == null) {
            out.append('-');
            return;
        }
        String key = element.getTextContent().trim();
        out.append(key).append('=').append(key.isEmpty() ? "-" : HudText.tr(key));
    }

    /**
     * yumoai 的 LLM 聊天 HUD 面板（{@code #ya-hud-panel}）的真矩形；不在场（没装 / 没建出来 /
     * 这一帧没画）返回 {@code null}。
     *
     * <p>读别人的文档只做<b>只读</b>查询，不改它的任何样式（{@code EngineHintGuard} 的红线同理）。
     * yumoai 的覆盖层预算会把小视口的聊天面板压成 176×22 贴底 26 处，所以落位口径不能写死宽度。</p>
     */
    private static Box llmPanelBox() {
        try {
            for (Document other : Document.get(AuiPaths.HUD_PATH)) {
                if (other == null || other.isDisposed()) {
                    continue;
                }
                Element panel = other.getElementById("ya-hud-panel");
                if (panel == null) {
                    continue;
                }
                Element.DOMRect rect = panel.getBoundingClientRect();
                if (rect == null || rect.width <= 0.0 || rect.height <= 0.0) {
                    continue;
                }
                return new Box(rect.x, rect.y, rect.width, rect.height);
            }
        } catch (RuntimeException ignored) {
            // 文档树没起来 / 类加载异常：这一帧当「聊天面板不在场」，下 tick 再来
            return null;
        }
        return null;
    }

    /**
     * 把面板挪到算出来的落点（{@link GodPanelLayout}）。写 {@code left} + {@code bottom} 两个内联样式：
     * 面板高度是内容撑出来的（CSS 不写死 height），所以拿 {@code bottom} 锚底比 {@code top} 稳，
     * 也不会出现「top/bottom 同时写、auto 高度被拉长」。
     *
     * <p>只在落点变了才写：写内联样式会作废样式缓存、触发重排（{@code AuiHud} 的预算下发同一坑）。</p>
     */
    private static void applyPlacement(Element root) {
        if (root == null) {
            return;
        }
        Element.DOMRect rect = root.getBoundingClientRect();
        if (rect == null || rect.width <= 0.0 || rect.height <= 0.0) {
            return;
        }
        Size size = doc.getViewportSize();
        int viewportWidth = (int) Math.round(size.width());
        int viewportHeight = (int) Math.round(size.height());
        Box llm = llmPanelBox();
        Box placed = GodPanelLayout.place(viewportWidth, viewportHeight, rect.width, rect.height, llm);
        if (isInventoryOverlay(Minecraft.getInstance())) {
            // Item 363：背包上的详细面板贴着原版背包摆（右 → 左 → 下 → 上顺移），不压住背包格子
            placed = GodPanelLayout.placeBeside(viewportWidth, viewportHeight, rect.width, rect.height,
                    GodPanelLayout.inventory(viewportWidth, viewportHeight));
        }
        Box base = godActions && !fullPanel() ? placed : null;
        if (base == null || !base.equals(nearToolsDefault)) nearToolsOverride = null;
        nearToolsDefault = base;
        if (nearToolsOverride != null) placed = nearToolsOverride;
        // 先记下落点：命中框（cacheBoxes）与悬停都要按这个位置平移，不能等 inline 样式生效
        lastPlaced = placed;
        String key = (isInventoryOverlay(Minecraft.getInstance()) ? "i" : "n") + viewportWidth + "x" + viewportHeight
                + "|" + rect.width + "x" + rect.height + "|" + boxText(llm, 'f');
        // 落点本身也要进 key：视口和聊天面板没变、面板却因为别的原因换了个位置（比如详情开关
        // 让高度变了）时，光比「视口+尺寸」会认为「没变」而跳过写样式，面板就留在旧位置。
        String fullKey = key + "|" + boxText(placed, 'f');
        if (fullKey.equals(placementKey)) {
            return;
        }
        placementKey = fullKey;
        writePlacement(root, placed, viewportHeight);
    }

    private static void writePlacement(Element root, Box placed, int viewportHeight) {
        // 位置一变，上一帧的命中框就全过期了：把去抖指纹清零，让 cacheBoxes 重新打一组，
        // 云端脚本读到的才不是平移前那套坐标（不然点了就落空）。
        boxesDump = "";
        hoverId = "";
        setStyle(root, "left", String.format(Locale.ROOT, "%.1fpx", placed.x()));
        double drawBottom = viewportHeight - placed.bottom();
        if (godActions && fullPanel() && !isInventoryOverlay(Minecraft.getInstance())) {
            drawBottom = GodDock.bottomOffset(drawBottom, dockProgress, placed.h());
        }
        setStyle(root, "bottom", String.format(Locale.ROOT, "%.1fpx", drawBottom));
    }

    private static void setStyle(Element element, String property, String value) {
        if (!value.equals(element.getInlineStylePropertyValue(property))) {
            element.setInlineStyleProperty(property, value);
        }
    }

    /**
     * 拆掉文档。{@code AuiHud#remove(String)} 也会调它 —— 面板和状态条同属 HUD 文档，
     * 离开沙盘时一起清。
     */
    public static void detach() {
        cancelToolDrag();
        if (playerEnabled) PlayerTools.cancel();
        playerEnabled = playerTab = canUsePowers = exitObservationOnly = false;
        if (attached) {
            // 只在「真的挂过」时记一行：没权限时本方法每 tick 都会被调到，别刷屏。
            // 这一行也是门禁的「面板确实被拆掉」证据（有权限→没权限时日志里必须出现它）。
            WorldBoxMod.LOGGER.info("[worldbox] 上帝面板已拆下（不在沙盘 / hud 关着 / 这个玩家没有上帝权限）");
        }
        if (doc != null) {
            ApricityUI.removeDocument(PATH);
        }
        doc = null;
        attached = false;
        nearToolsDefault = null;
        nearToolsOverride = null;
        generation = -1L;
        BOXES.clear();
        boxesDump = "";
        placementKey = "";
        cellsDump = "";
        hoverId = "";
        inventoryPanelShown = false;
        NAME_BAR.clear();
        tray = Tray.POWERS;
        gridOffset = 0;
        lastFeedback = "";
        feedbackUntil = rebindUntil = 0;
        collapsed = false;
        GodAim.clear();
        probeTicks = 0;
        resetDockState();
        // 回话不在这清：玩家可能马上又进沙盘，上一句没读完不该凭空消失
    }

    // ---------------------------------------------------------------- 内部

    private static boolean ensureDocument() {
        if (doc != null && doc.isActive()) {
            attached = true;
            return true;
        }
        if (retryCooldown > 0) {
            retryCooldown--;
            attached = false;
            return false;
        }
        doc = Document.create(PATH);
        if (doc == null) {
            doc = null;
            attached = false;
            retryCooldown = 100;
            if (!warned) {
                warned = true;
                WorldBoxMod.LOGGER.warn("worldbox 上帝面板页面没建出来（{}），面板先不显示", PATH);
            }
            return false;
        }
        attached = true;
        generation = -1L;
        // 可见性 / 命中框都由紧跟其后的 update() 按真实选中态刷，这里不预先猜一份
        return true;
    }

    /** 按 activeGroup 把 tab 与按钮的可见类、置灰类刷一遍（文案由页面静态 <translation> 提供）。 */
    private static void update(SimSnapshot snapshot, boolean godActions) {
        long refresh = doc.getRefreshGeneration();
        if (refresh != generation) {
            // 资源重载 / 换语言：DOM 是新的一张白纸，上一轮的类名与命中框都不算数
            generation = refresh;
            cancelToolDrag();
            BOXES.clear();
            boxesDump = "";
            // 内联样式也在新 DOM 上：键必须重算，否则这一帧会跳过写入、面板停在 CSS 默认落点
            placementKey = "";
            resetDockState();
        }
        Element root = doc.getElementById("god");
        if (root != null) {
            root.getClassList().remove("wb-hidden");
        }
        boolean citySelected = citySelected();
        // ── 视角段决定画什么（主人定的口径）──
        // 3D（近景）段：只画 9 格快捷栏；沙盒俯瞰段：画完整面板（分类 tab + 全部按钮 + 回话）。
        // 以前没有这道门控，3D 下面板看得见却点不到（输入层只认俯瞰段），是个真陷阱。
        // Item 245：3D 下按 E 打开详情面板后，这条规则让位 —— 面板变成俯瞰那块的翻版。
        boolean near = ViewState.get().phase() == ViewState.Phase.NEAR;
        boolean full = fullPanel();
        refreshMode(full, godActions);
        if (godActions) {
            // 详细面板和近景始终显示相同九格。
            refreshHotbar(snapshot, citySelected);
        }
        if (godActions && full) {
            refreshVisibility(citySelected);
            refreshDesk(citySelected);
            refreshBrush();
        }
        // Item 295：回话行不再只在完整面板里刷。近景（3D）段点失败也必须出一行字 ——
        // 以前这一行藏在 {@code full} 后面，近景点失败屏幕上「一字不回」，玩家以为点空了。
        if (godActions) {
            refreshMessage();
            tickFailFlash();
        }
        // 先挪落点再缓存命中框：面板高度是内容撑出来的，left/bottom 一写下一帧才生效，
        // 所以命中框跟着落点滞后一 tick —— 云端场景等它稳定（cacheBoxes 只在几何变了才重打日志，
        // 最后一条就是新落点的框）。
        refreshSettings(snapshot);
        applyPlacement(root);
        cacheBoxes(full, godActions);
        // 图标是否真加载每 tick 复查（不放在 cacheBoxes 里）：详情面板刚开的那一帧 12 张图可能还没解出来，
        // 只在命中框变了那一次打，会把 icons 读数钉死在 0，门禁就再没有变绿的机会。
        if (full) {
            logCellIcons();
        }
        // 悬停名与名字条都排在最后：它们要读刚算好的命中框与落点
        refreshHover(full && godActions && press == null);
        refreshReceipt();
        if (!GodAim.active() || !godActions || Minecraft.getInstance().screen != null) {
            setHidden(doc.getElementById("god-aim"), true);
        }
        refreshNameBar(godActions && near && !full);
    }

    /**
     * 按「画完整版 / 只画快捷栏」切换两组元素的显隐：
     * 3D（近景）段只留 9 格快捷栏；俯瞰段（或 3D 下按 E 打开的详情面板）只留分类 + 能力格 + 回话。
     *
     * <p>直接把整条文档的可见性交给这两组类名，不删节点（跟「按钮行池不动态建 DOM」同一口径），
     * 这样切来切去不需要重建文档、也没有「旧 DOM 没清理」的问题。</p>
     *
     * @param full 画完整版（分类 + 能力格 + 回话）而不是只画快捷栏
     */
    private static void refreshMode(boolean full, boolean godActions) {
        // 俯瞰与背包显示完整工具栏，近景只保留九格快捷栏。
        Element root = doc.getElementById("god");
        if (root != null) {
            if (full || !godActions) {
                root.getClassList().remove("wb-god-belt");
                root.getClassList().add("wb-god-detail");
            } else {
                root.getClassList().remove("wb-god-detail");
                if (godActions) root.getClassList().add("wb-god-belt");
                else root.getClassList().remove("wb-god-belt");
            }
        }
        boolean tools = godActions && full;
        if (!tools || collapsed) tray = Tray.POWERS;
        boolean expanded = tools && !collapsed;
        boolean powers = expanded && tray == Tray.POWERS;
        setHidden(doc.getElementById("god-tools"), !expanded);
        setHidden(doc.getElementById("god-expand"), !tools || !collapsed);
        setHidden(doc.getElementById("god-main"), !powers || exitObservationOnly);
        setHidden(doc.getElementById("god-observing"), !exitObservationOnly);
        setHidden(doc.getElementById("god-bar"), !godActions || full && (collapsed || exitObservationOnly));
        setHidden(doc.getElementById("god-settings"), godActions && (!expanded || powers));
        setHidden(doc.getElementById("god-settings-layers"), godActions && tray != Tray.MAP);
        setHidden(doc.getElementById("god-settings-toggles"), godActions && tray != Tray.SETTINGS);
        setHidden(doc.getElementById("god-return"), !godActions);
        setHidden(doc.getElementById("god-toggle-motion"), !godActions);
        if (root != null) {
            Size viewport = doc.getViewportSize();
            Box chat = llmPanelBox();
            double space = viewport.width() - (chat == null ? 0 : chat.right() + GodPanelLayout.GAP);
            boolean roomy = expanded && !exitObservationOnly && space >= 510 && viewport.height() >= 320;
            boolean narrow = expanded && viewport.width() < 388;
            gridColumns = narrow ? ToolGridScroll.NARROW_COLUMNS : roomy ? 5 : ToolGridScroll.WIDE_COLUMNS;
            toggleClass(root, "wb-god-roomy", roomy);
            toggleClass(root, "wb-god-narrow", narrow);
            toggleClass(root, "wb-god-collapsed", tools && collapsed);
            toggleClass(root, "wb-god-display", !godActions);
        }
        setLayerSelected("god-map-toggle", tray == Tray.MAP);
        setLayerSelected("god-settings-toggle", tray == Tray.SETTINGS);
        // Item 295：回话行只跟「有没有上帝权限」走，不跟「是不是完整面板」走（近景也要看得见）。
        setHidden(doc.getElementById("god-msg"), !godActions || message.isEmpty());
        // Item 409：小条只在完整上帝面板 & 上帝段里由 updateDock 控制显隐；其余形态先藏掉。
        if (!godActions || !full) {
            setHidden(doc.getElementById("god-strip"), true);
        }
    }

    /** 文明分类切换地图着色和名牌。图例只在地图右下方画一次。 */
    private static void refreshSettings(SimSnapshot snapshot) {
        currentHud = snapshot.hud();
        currentLabels = snapshot.labels();
        currentTerritory = snapshot.territory();
        setLayerSelected("god-layer-terrain", !currentTerritory);
        for (MapLayerMode mode : List.of(MapLayerMode.KINGDOM, MapLayerMode.ALLIANCE, MapLayerMode.WAR, MapLayerMode.STRATEGIC)) {
            setLayerSelected("god-layer-" + mode.id(), currentTerritory && MapLayerMode.current() == mode);
        }
        setText(doc.getElementById("god-toggle-labels"), HudText.tr(currentLabels
                ? "worldbox.god.toggle.labels" : "worldbox.god.toggle.showLabels"));
        setText(doc.getElementById("god-toggle-motion"), HudText.tr(dockMotion
                ? "worldbox.god.tools.motion.off" : "worldbox.god.tools.motion.on"));
        setLayerSelected("god-toggle-motion", !dockMotion);
        boolean cycle = Config.SANDBOX_DAYLIGHT_CYCLE.get();
        setText(doc.getElementById("god-toggle-cycle"), HudText.tr(cycle
                ? "worldbox.god.tools.cycle.on" : "worldbox.god.tools.cycle.off"));
        setLayerSelected("god-toggle-cycle", cycle);
        String layer = currentTerritory ? MapLayerMode.current().id() : "terrain";
        String dump = layer + "|" + currentHud + "|" + currentLabels;
        if (!dump.equals(layerDump)) {
            layerDump = dump;
            int rows = MapLayerLegend.rows(snapshot, MapLayerColors.current(snapshot)).size();
            WorldBoxMod.LOGGER.info("[worldbox] [godpanel] mode=display layer={} legendRows={} hud={} labels={}",
                    layer, rows, currentHud, currentLabels);
        }
    }

    /** 图层按钮按当前 {@link MapLayerMode} 加 / 去 {@code wb-selected}。 */
    private static void setLayerSelected(String id, boolean on) {
        Element element = doc.getElementById(id);
        if (element == null) {
            return;
        }
        if (on) {
            element.getClassList().add("wb-selected");
        } else {
            element.getClassList().remove("wb-selected");
        }
    }


    // ---------------------------------------------------------------- Item 313 笔刷档位

    /** 笔刷「自定义」按钮的页面 id（面板里唯一不带数字的那一格）。 */
    private static final String BRUSH_CUSTOM_ID = "god-brush-custom";

    /** 半径档按钮的页面 id：命中框 / 选中色 / 云端脚本三处共用这一处拼法，别各写一遍。 */
    private static String brushRadiusId(int radius) {
        return "god-brush-r-" + radius;
    }

    /** 强度档按钮的页面 id（同上）。 */
    private static String brushAmountId(int amount) {
        return "god-brush-a-" + amount;
    }

    /**
     * 把选中的笔刷档落到按钮上（选中档描金，跟图层按钮同一个 {@code wb-selected} 口径），
     * 变了才打一行读数 —— 云端判据读 {@code [god-brush]} 这一行，不去比像素。
     */
    private static void refreshBrush() {
        for (int radius : GodBrush.RADIUS_PRESETS) {
            setLayerSelected(brushRadiusId(radius), brushRadius == radius);
        }
        for (int amount : GodBrush.AMOUNT_PRESETS) {
            setLayerSelected(brushAmountId(amount), brushAmount == amount);
        }
        setLayerSelected(BRUSH_CUSTOM_ID, brushRadius <= 0 && brushAmount <= 0);
        String dump = brushRadius + "|" + brushAmount;
        if (dump.equals(brushDump)) {
            return;
        }
        brushDump = dump;
        // 这一行同时回答两个问题：面板上亮的是哪一档、这一档真正会发出去的是多少
        GodBrush sent = GodBrush.requested(brushRadius, brushAmount);
        WorldBoxMod.LOGGER.info("[worldbox] [god-brush] radius={} amount={} custom={} 发送半径={} 发送强度={}",
                brushRadius <= 0 ? "自定义" : String.valueOf(brushRadius),
                brushAmount <= 0 ? "自定义" : String.valueOf(brushAmount),
                brushRadius <= 0 && brushAmount <= 0 ? 1 : 0,
                sent.radius(), sent.amount());
    }

    private static Box stripPlacement(int width, int height) {
        var card = SelectionPanel.rootBox();
        return GodDock.avoidCard(GodDock.stripBox(lastPlaced, width, height),
                card == null ? null : new Box(card.x, card.y, card.width, card.height), width);
    }

    /** 和点击共用外框，防止鼠标放在工具上时仍在下方画地图落点。 */
    static boolean covers(double x, double y) {
        x = AuiHud.toLayout(x);
        y = AuiHud.toLayout(y);
        if (!attached || doc == null || !doc.isActive()) return false;
        if (GodDock.overPanel(x, y, lastPlaced, dockEnabled ? dockProgress : 1.0, dockBottom())) return true;
        if (!dockEnabled || lastPlaced == null || !GodDock.stripVisible(true, dockProgress)) return false;
        Size size = doc.getViewportSize();
        return size != null && GodDock.inside(stripPlacement(
                (int) Math.round(size.width()), (int) Math.round(size.height())), x, y);
    }

    /** 关闭界面会连同面板一起卸下，恢复键不能依赖面板仍挂在文档树上。 */
    static boolean toggleHud() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen != null || mc.level == null || !SandboxDimension.isSandbox(mc.level)
                || EndingPanel.available()) return false;
        SimSnapshot snapshot = SimClientState.snapshot();
        if (snapshot == null) return false;
        if (snapshot.hud()) GodAim.cancel();
        sendFlag("hud", !snapshot.hud());
        return true;
    }

    /** 预览跟随地图光标，收起工具栏不影响它。 */
    static void aimLabel(Box bounds, String text) {
        if (doc == null || !doc.isActive()) return;
        Element tip = doc.getElementById("god-aim");
        if (tip == null) return;
        Size size = doc.getViewportSize();
        if (!attached || bounds == null || size == null || !godActions) {
            setHidden(tip, true);
            return;
        }
        setText(doc.getElementById("god-aim-title"), text);
        setHidden(tip, false);
        Element.DOMRect rect = tip.getBoundingClientRect();
        double w = rect == null || rect.width < 1 ? 188 : rect.width;
        double h = rect == null || rect.height < 1 ? 44 : rect.height;
        double limit = lastPlaced != null && (!dockEnabled || dockProgress > 0.0)
                ? lastPlaced.y() : size.height() - GodDock.STRIP_HEIGHT;
        Box spot = GodHover.aimBox(bounds, w, h, size.width(), size.height(), limit);
        if (spot != null) {
            setStyle(tip, "left", Math.round(spot.x()) + "px");
            setStyle(tip, "top", Math.round(spot.y()) + "px");
        }
    }

    /** 瞄准地形时，Alt + 滚轮只选笔刷，首尾不循环。 */
    static boolean scrollBrush(double delta) {
        if (!godActions || EndingPanel.available() || delta == 0) return false;
        if (!GodAim.sculpting() && !(tray == Tray.POWERS && brushVisible() && dockProgress > 0.99 && fullPanel())) return false;
        brushRadius = GodBrush.nextRadius(brushRadius, delta > 0);
        return true;
    }

    private static void selectBrush(int radius, int amount) {
        brushRadius = radius;
        brushAmount = amount;
        showTray(Tray.POWERS);
    }

    private static void showTray(Tray next) {
        tray = next;
        message = "";
        messageOk = true;
        boxesDump = "";
    }

    /** {@code god-brush-r-24} 尾巴上的数 → 24；认不出来给 0（当成没选，什么都不改）。 */
    private static int brushValue(String text) {
        try {
            return Integer.parseInt(text);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** 面板当前选的半径档（{@link GodAim} 发动作包时读它；{@code 0} = 跟随自定义档）。 */
    public static int brushRadius() {
        return brushRadius;
    }

    /** 面板当前选的强度档（同上）。 */
    public static int brushAmount() {
        return brushAmount;
    }

    /** 发一个界面开关到服务端（显示设置栏的按钮点一下走这里）；值以服务端下一份快照为准。 */
    private static void sendFlag(String flag, boolean on) {
        PacketDistributor.sendToServer(new SimUiFlagPayload(flag, on));
        WorldBoxMod.LOGGER.info("[worldbox] [godpanel] toggle={}={}", flag, on ? "on" : "off");
    }

    /** 挂 / 摘 {@code wb-hidden}（DOMTokenList 只有 add/remove/contains，没有带条件的 toggle）。 */
    private static void setHidden(Element element, boolean hidden) {
        if (element == null) {
            return;
        }
        if (hidden) {
            element.getClassList().add("wb-hidden");
        } else {
            element.getClassList().remove("wb-hidden");
        }
    }
    /** 近景、俯瞰和背包使用同一个本地格号表，空格不补位。 */
    private static void refreshHotbar(SimSnapshot snapshot, boolean citySelected) {
        if (!exitObservationOnly) loadBelt(snapshot);
        String playerTool = PlayerTools.activeId();
        for (int i = 0; i < GodRecents.SLOTS; i++) {
            Element slot = doc.getElementById("god-slot-" + i);
            if (slot == null) {
                continue;
            }
            setHidden(slot, exitObservationOnly && i != 0);
            String id = shownSlot(i);
            boolean on = !id.isEmpty() && (id.equals(GodAim.actionId()) || id.equals(playerTool));
            if (on) {
                slot.getClassList().add("wb-god-slot-on");
            } else {
                slot.getClassList().remove("wb-god-slot-on");
            }
            if (id.isEmpty()) {
                slot.getClassList().add("wb-god-slot-empty");
            } else {
                slot.getClassList().remove("wb-god-slot-empty");
            }
            GodActionKind kind = id.isEmpty() ? null : GodActionKind.fromId(id);
            toggleClass(slot, "wb-god-cell-off", !id.isEmpty() && (!usable(id)
                    || kind != null && !GodSelection.available(kind, citySelected)));
            Element icon = doc.getElementById("god-slot-ico-" + i);
            setHidden(icon, id.isEmpty());
            setHidden(doc.getElementById("god-key-" + i), !id.isEmpty());
            if (!id.isEmpty()) setAttr(icon, "src", "/worldbox/icons/" + iconOf(id) + ".png");
        }
    }



    /** 只在值真的变了才写属性：{@code Img} 每 tick 比一次 src，反复写是会重复排队加载的。 */
    private static void setAttr(Element element, String name, String value) {
        if (!value.equals(element.getAttribute(name))) {
            element.setAttribute(name, value);
        }
    }

    /** 协议值（{@code sculpt.raise}）→ 语言键（{@code worldbox.god.action.sculpt_raise}）。 */
    private static String kindKey(String protocolId) {
        return protocolId == null ? "" : protocolId.toLowerCase(Locale.ROOT).replace('.', '_');
    }

    /** 只在文字真的变了才写 DOM（每 tick 重写会白触发一次排版）。 */
    private static void setText(Element element, String text) {
        if (!text.equals(element.getTextContent())) {
            element.setTextContent(text);
        }
    }

    private static GodActionKind viewCommand() {
        Minecraft client = Minecraft.getInstance();
        var kind = client.player != null && client.player.isSpectator() ? GodActionKind.VIEW_GOD_OFF : GodActionKind.VIEW_GOD_ON;
        return actionAllowed(client, SimClientState.snapshot(), kind) ? kind : null;
    }

    private static boolean inGrid(GodActionKind kind) {
        if (kind.group() == GodActionKind.Group.VIEW) return false;
        return canUsePowers && !playerTab && kind.group() == activeGroup && activeGroup != GodActionKind.Group.CIV
                && actionAllowed(Minecraft.getInstance(), SimClientState.snapshot(), kind);
    }

    private static void toggleClass(Element el, String name, boolean on) {
        if (el == null || el.getClassList().contains(name) == on) return;
        if (on) el.getClassList().add(name);
        else el.getClassList().remove(name);
    }

    private static GodActionKind heldTool() {
        GodActionKind kind = GodActionKind.fromId(GodAim.actionId());
        return kind != null && inGrid(kind) ? kind : null;
    }

    private static boolean brushVisible() {
        if (!canUsePowers || playerTab) return false;
        GodActionKind held = heldTool();
        return held == null ? activeGroup == GodActionKind.Group.TERRAIN : GodStroke.terrain(held);
    }

    /** 台面只解释实际生效的参数。天罚显示服务端半径，不能误用地形笔刷。 */
    private static void refreshDesk(boolean citySelected) {
        GodActionKind kind = heldTool();
        boolean brush = brushVisible();
        boolean step = brush && kind != GodActionKind.SCULPT_FLATTEN;
        setHidden(doc.getElementById("god-brush"), !brush);
        setHidden(doc.getElementById(BRUSH_CUSTOM_ID), !brush);
        setHidden(doc.getElementById("god-brush-amount"), !step);
        setHidden(doc.getElementById("god-notes"), brush);
        boolean disasters = !playerTab && activeGroup == GodActionKind.Group.DISASTER;
        toggleClass(doc.getElementById("god"), "wb-disasters", disasters);
        setHidden(doc.getElementById("god-desk"), playerTab || disasters);
        if (disasters) {
            for (DisasterKind hazard : List.of(DisasterKind.FIRE, DisasterKind.PLAGUE, DisasterKind.QUAKE)) {
                setText(doc.getElementById("god-impact-" + hazard.name().toLowerCase(Locale.ROOT)),
                        HudText.tr("worldbox.god.tools.impact", DisasterService.defaultRadius(hazard)));
            }
        }
        if (playerTab || disasters) return;
        String title = kind == null ? HudText.tr(brush ? "worldbox.god.tools.terrain" : "worldbox.god.tools.ready")
                : HudText.tr("worldbox.god.tools.active", HudText.tr("worldbox.god.action." + kindKey(kind.id())));
        setText(doc.getElementById("god-desk-title"), title);
        if (brush) {
            setText(doc.getElementById("god-radius-title"), brushRadius > 0
                    ? HudText.tr("worldbox.god.brush.radius", brushRadius) : HudText.tr("worldbox.god.brush.server"));
            setText(doc.getElementById("god-brush-height"), !step ? HudText.tr("worldbox.god.brush.flat")
                    : brushAmount > 0 ? HudText.tr("worldbox.god.brush.amount", brushAmount) : HudText.tr("worldbox.god.brush.custom"));
            return;
        }
        DisasterKind disaster = kind == null ? null : switch (kind) {
            case DISASTER_FIRE -> DisasterKind.FIRE;
            case DISASTER_PLAGUE -> DisasterKind.PLAGUE;
            case DISASTER_QUAKE -> DisasterKind.QUAKE;
            default -> null;
        };
        String effect = kind == null ? "pick" : switch (kind) {
            case DISASTER_FIRE -> "fire";
            case DISASTER_PLAGUE -> "plague";
            case DISASTER_QUAKE -> "quake";
            case SETTLE -> "settle";
            case ORDER_ATTACK -> "attack";
            case ORDER_EXPAND -> "expand";
            case VIEW_GOD_ON -> "on";
            case VIEW_GOD_OFF -> "off";
            case SCULPT_UNDO -> "undo";
            default -> "terrain";
        };
        setText(doc.getElementById("god-effect"), HudText.tr("worldbox.god.tools." + effect));
        String scope = disaster != null ? HudText.tr("worldbox.god.tools.impact", DisasterService.defaultRadius(disaster))
                : kind != null && kind.needsCity() ? HudText.tr(citySelected ? "worldbox.god.tools.city" : "worldbox.god.tools.need_city") : "";
        setText(doc.getElementById("god-range"), scope);
        setText(doc.getElementById("god-gesture"), kind == null ? "" : HudText.tr(GodStroke.usesPoint(kind)
                ? "worldbox.god.tools.drag" : "worldbox.god.tools.direct"));
        setHidden(doc.getElementById("god-release"), kind == null);
    }

    private static void refreshVisibility(boolean citySelected) {
        toggleClass(doc.getElementById("god"), "wb-player-tools", playerTab);
        toggleClass(doc.getElementById("god"), "wb-dual-tools", playerEnabled && canUsePowers);
        setHidden(doc.getElementById("god-cat-player"), !playerEnabled);
        toggleClass(doc.getElementById("god-cat-player"), "wb-god-cat-on", tray == Tray.POWERS && playerTab);
        refreshGrid();
        for (GodActionKind.Group group : GodActionKind.Group.values()) {
            Element cat = doc.getElementById("god-cat-" + group.htmlSuffix());
            if (cat == null) {
                continue;
            }
            setHidden(cat, !canUsePowers || group == GodActionKind.Group.CIV);
            if (tray == Tray.POWERS && !playerTab && group == activeGroup) {
                cat.getClassList().add("wb-god-cat-on");
            } else {
                cat.getClassList().remove("wb-god-cat-on");
            }
        }
        for (GodActionKind kind : GodActionKind.values()) {
            Element cell = doc.getElementById(kind.htmlId());
            if (cell == null) {
                continue;
            }
            if (kind.group() == GodActionKind.Group.VIEW ? kind == viewCommand() : inGrid(kind)) {
                cell.getClassList().remove("wb-hidden");
            } else {
                cell.getClassList().add("wb-hidden");
            }
            // Item 363：三处共用的选中态——当前选中的能力格亮出来（跟快捷栏金边同一套语义）
            if (kind.id().equals(GodAim.actionId())) {
                cell.getClassList().add("wb-god-cell-on");
            } else {
                cell.getClassList().remove("wb-god-cell-on");
            }
            if (!GodSelection.available(kind, citySelected)) {
                cell.getClassList().add("wb-god-cell-off");
            } else {
                cell.getClassList().remove("wb-god-cell-off");
            }
            if (kind.group() == GodActionKind.Group.DISASTER) {
                cell.getClassList().add("wb-god-cell-danger");
            } else {
                cell.getClassList().remove("wb-god-cell-danger");
            }
        }
    }

    private static void refreshMessage() {
        Element msg = doc.getElementById("god-msg");
        if (msg == null) {
            return;
        }
        String text = message.isEmpty() ? "-" : message;
        if (!text.equals(msg.getTextContent())) {
            msg.setTextContent(text);
        }
        if (messageOk) {
            msg.getClassList().remove("wb-bad");
        } else {
            msg.getClassList().add("wb-bad");
        }
        // Item 295：内容 / 好坏 / 真实宽高每变一次打一行读数 —— 云端门禁 V1 读这一行判
        // 「失败后有一行字且没被截成一条」，不读像素（图只存盘）。
        Element.DOMRect rect = msg.getBoundingClientRect();
        double width = rect == null ? 0.0d : rect.width;
        double height = rect == null ? 0.0d : rect.height;
        String key = text + "|" + messageOk + "|" + width + "x" + height;
        if (!key.equals(msgDump)) {
            msgDump = key;
            LOGGER.info("[worldbox] [god-msg] text={} bad={} w={} h={}", text.replace(' ', '_'),
                    messageOk ? 0 : 1, fmt(width), fmt(height));
        }
    }

    /** Item 295：折叠开关。收起 / 展开分类 + 能力格，只留设置栏与回话行。 */
    private static void toggleCollapsed() {
        collapsed = !collapsed;
        tray = Tray.POWERS;
        // 面板高度是内容撑出来的：折叠一开一关高度就变，落位与命中框都得重算一遍。
        placementKey = "";
        boxesDump = "";
        LOGGER.info("[worldbox] [god-collapse] on={}", collapsed ? 1 : 0);
    }

    /** Item 295：把刚点失败的那一格挂上 wb-god-fail（红边 + 红底），并留一行读数。 */
    private static void flashFail(String id) {
        if (doc == null || id == null || id.isEmpty()) {
            return;
        }
        Element previous = failId.isEmpty() ? null : doc.getElementById(failId);
        if (previous != null) {
            previous.getClassList().remove("wb-god-fail");
        }
        failId = id;
        failTicks = FAIL_FLASH_TICKS;
        Element element = doc.getElementById(failId);
        if (element != null) {
            element.getClassList().add("wb-god-fail");
        }
        LOGGER.info("[worldbox] [god-fail] id={} ticks={} found={}", failId, failTicks, element != null);
    }

    /** Item 295：闪红计时；到点把类摘掉（不靠 CSS 动画，AUI 那边没有 animation 依据）。 */
    private static void tickFailFlash() {
        if (failTicks <= 0) {
            return;
        }
        failTicks--;
        if (failTicks > 0) {
            return;
        }
        Element element = doc == null || failId.isEmpty() ? null : doc.getElementById(failId);
        if (element != null) {
            element.getClassList().remove("wb-god-fail");
        }
        LOGGER.info("[worldbox] [god-fail] id={} ticks=0", failId.isEmpty() ? "-" : failId);
        failId = "";
    }

    /**
     * 把这一帧可点的包围盒存下来给 {@link #tap} 用（GUI 坐标，zoom 已补偿）。
     *
     * <p>两段各一套：俯瞰段 = 分类 tab + 当前分类的按钮；近景段 = 9 个快捷栏格子
     * （id 用 {@code god-slot-N}，云端脚本 grep 就对得上，点击回来由 {@link #slotIndexOf} 翻回序号）。</p>
     *
     * <p>只在变了的时候重打日志：云端场景脚本要拿 {@code cx= / cy=} 喂 {@code /api/input/tap}，
     * 每 tick 一行会把日志刷爆。指纹 = 可见按钮 id + 各自矩形。</p>
     */
    private static void cacheBoxes(boolean full, boolean godActions) {
        BOXES.clear();
        // 命中框一律换成「画出来的位置」：渲染钩子里读到的 rect 还是未落位的自然几何，
        // 拿 lastPlaced 与它的差做平移（两者相等时平移为 0，落位前后都对）。
        Element root = doc.getElementById("god");
        Element.DOMRect rootRect = root == null ? null : root.getBoundingClientRect();
        double dx = 0.0;
        double dy = 0.0;
        if (lastPlaced != null && rootRect != null) {
            dx = lastPlaced.x() - rootRect.x;
            boolean dockNow = godActions && full && !isInventoryOverlay(Minecraft.getInstance());
            double shift = dockNow ? GodDock.dockShift(dockProgress, lastPlaced.h(), dockBottom()) : 0.0;
            dy = lastPlaced.y() + shift - rootRect.y;
        }
        // 子节点在父容器收起时仍可能保留旧矩形，只登记当前页。
        if (!godActions || tray == Tray.MAP) {
            for (String id : List.of("terrain", "kingdom", "alliance", "war", "strategic")) {
                String key = "god-layer-" + id;
                addBox(key, doc.getElementById(key), dx, dy);
            }
        }
        if (!godActions || tray == Tray.SETTINGS) {
            for (String id : List.of("god-toggle-hud", "god-toggle-labels", "god-btn-tutorial", "god-toggle-motion",
                    "god-toggle-cycle")) {
                addBox(id, doc.getElementById(id), dx, dy);
            }
        }
        if (godActions && full && !collapsed) {
            for (String id : List.of("god-pin", "god-collapse", "god-map-toggle", "god-settings-toggle")) {
                addBox(id, doc.getElementById(id), dx, dy);
            }
            var view = viewCommand();
            if (view != null) addBox(view.htmlId(), doc.getElementById(view.htmlId()), dx, dy);
            if (playerEnabled) addBox("cat-player", doc.getElementById("god-cat-player"), dx, dy);
            if (canUsePowers) for (GodActionKind.Group group : GodActionKind.Group.values()) {
                String key = "cat-" + group.htmlSuffix();
                addBox(key, doc.getElementById("god-" + key), dx, dy);
            }
            if (tray != Tray.POWERS) addBox("god-return", doc.getElementById("god-return"), dx, dy);
            else {
                if (playerTab) {
                    addBox("god-prev", doc.getElementById("god-prev"), dx, dy);
                    addBox("god-next", doc.getElementById("god-next"), dx, dy);
                    for (String id : PlayerTools.ids()) addBox(id, doc.getElementById(id), dx, dy);
                }
                for (GodActionKind kind : GodActionKind.values()) {
                    if (inGrid(kind)) addBox(kind.htmlId(), doc.getElementById(kind.htmlId()), dx, dy);
                }
                if (brushVisible()) {
                    for (int r : GodBrush.RADIUS_PRESETS) addBox(brushRadiusId(r), doc.getElementById(brushRadiusId(r)), dx, dy);
                    if (heldTool() != GodActionKind.SCULPT_FLATTEN) {
                        for (int a : GodBrush.AMOUNT_PRESETS) addBox(brushAmountId(a), doc.getElementById(brushAmountId(a)), dx, dy);
                    }
                    addBox(BRUSH_CUSTOM_ID, doc.getElementById(BRUSH_CUSTOM_ID), dx, dy);
                }
            }
        } else if (godActions && full) {
            addBox("god-expand", doc.getElementById("god-expand"), dx, dy);
        }
        if (godActions && !(full && (collapsed || exitObservationOnly))) {
            for (int i = 0; i < shownSlotCount() && i < GodRecents.SLOTS; i++) {
                addBox("god-slot-" + i, doc.getElementById("god-slot-" + i), dx, dy);
            }
        }
        double scale = doc.getViewport().renderScale();
        // 先比较坐标，只有变化时才为每个按钮格式化六个小数。
        List<SetupHitTest.Box> currentBoxes = BOXES.stream().map(b -> b.toGui(scale)).toList();
        if (!boxesDump.isEmpty() && currentBoxes.equals(lastDebugBoxes)) return;
        lastDebugBoxes = currentBoxes;
        String dump = SetupHitTest.describe("god-hitbox", currentBoxes);
        if (dump.equals(boxesDump)) {
            return;
        }
        boxesDump = dump;
        if (!dump.isEmpty()) {
            for (String line : dump.split("\n")) {
                LOGGER.info(line);
            }
        }
        LOGGER.info("[worldbox] 上帝面板 可见={} 分类={} 根rect={}", visible(), playerTab ? "PLAYER" : activeGroup.name(),
                rectDebug());
    }

    // ---------------------------------------------------------------- 悬停名 / 名字条 / 详情面板

    /**
     * 悬停名：指针压在某个能力格上时，把它的中文名贴到格子上方。
     *
     * <p>只在「完整版」时生效：3D 快捷栏那段鼠标被原版抓走、且不画面板。名字从
     * {@link GodActionKind} + {@link HudText#tr} 推出来，不再从 DOM 读字 —— 格子内容已经换成
     * 一张 {@code <img>}，DOM 里没有文本了。</p>
     */
    private static void refreshHover(boolean full) {
        Element tip = doc.getElementById("god-tip");
        if (tip == null) {
            return;
        }
        if (probeTicks > 0) {
            probeTicks--;
        }
        String id = full ? hoveredCellId() : null;
        for (String tool : PlayerTools.ids()) toggleClass(doc.getElementById(tool), "wb-pointed", tool.equals(id));
        for (GodActionKind kind : GodActionKind.values()) {
            toggleClass(doc.getElementById(kind.htmlId()), "wb-pointed", kind.htmlId().equals(id));
        }
        String name = hoverText(id);
        Box cell = name == null ? null : boxById(id);
        Size viewport = doc.getViewportSize();
        if (cell == null || viewport == null) {
            setHidden(tip, true);
            hoverId = "";
            return;
        }
        setText(tip, name);
        setHidden(tip, false);
        Element.DOMRect own = tip.getBoundingClientRect();
        Box spot = GodHover.tipBox(cell,
                own == null ? 0.0 : own.width, own == null ? 0.0 : own.height,
                viewport.width(), viewport.height());
        if (spot == null) {
            setHidden(tip, true);
            return;
        }
        setStyle(tip, "left", String.format(Locale.ROOT, "%.1fpx", spot.x()));
        setStyle(tip, "top", String.format(Locale.ROOT, "%.1fpx", spot.y()));
        if (!id.equals(hoverId)) {
            hoverId = id;
            LOGGER.info("[worldbox] [god-hover] id={} name={}", id, name);
        }
    }

    /** 指针现在压在哪个能力格上（命中框里查；不在格子上返回 {@code null}）。 */
    private static String hoveredCellId() {
        if (BOXES.isEmpty()) {
            return null;
        }
        Minecraft minecraft = Minecraft.getInstance();
        double guiX = pointerGuiX(minecraft);
        double guiY = pointerGuiY(minecraft);
        if (Double.isNaN(guiX) || Double.isNaN(guiY)) {
            return null;
        }
        return SetupHitTest.hit(BOXES, guiX, guiY);
    }

    private static String playerToolName(String id) {
        return HudText.language().startsWith("zh_") ? PlayerTools.label(id) : HudText.tr("worldbox." + id);
    }

    private static String hoverText(String id) {
        if (isPlayerTool(id)) return HudText.tr("worldbox.realm.aim." + id.substring(7));
        if ("god-cell-sculpt-undo".equals(id)) return HudText.tr("worldbox.realm.undo");
        int index = slotIndexOf(id);
        if (index >= 0 && index < shownSlotCount()) {
            String key = shownSlot(index);
            if (key.isEmpty()) return HudText.tr("worldbox.realm.empty");
            if (isPlayerTool(key)) return playerToolName(key);
            return HudText.tr("worldbox.god.action." + kindKey(key));
        }
        if (id == null) return null;
        if (id.startsWith("god-brush-r-")) return HudText.tr("worldbox.god.brush.tip", id.substring(12));
        if (id.startsWith("god-brush-a-")) return HudText.tr("worldbox.god.brush.height", id.substring(12));
        if (id.equals(BRUSH_CUSTOM_ID)) return HudText.tr("worldbox.god.brush.customTip");
        GodActionKind kind = GodActionKind.fromHtmlId(id);
        if (kind != null && !GodSelection.available(kind, citySelected())) {
            return HudText.tr("worldbox.god.tools.need_city");
        }
        return null;
    }

    /**
     * 指针的 GUI 横坐标：注入口优先，其次真鼠标（跟 {@code SandboxInputHandler} 同一套换算）。
     *
     * <p>云端 Xvfb 里真鼠标是“冻”着的，靠它永远得不到悬停；注入的坐标跑的是同一条
     * {@link SetupHitTest#hit}，不是另建一套判定。</p>
     */
    private static double pointerGuiX(Minecraft minecraft) {
        if (probeTicks > 0) {
            return probeX;
        }
        return AuiHud.toLayout(CameraDragMath.windowToGui(minecraft.mouseHandler.xpos(),
                minecraft.getWindow().getGuiScaledWidth(), minecraft.getWindow().getScreenWidth()));
    }

    /** 指针的 GUI 纵坐标（同 {@link #pointerGuiX}）。 */
    private static double pointerGuiY(Minecraft minecraft) {
        if (probeTicks > 0) {
            return probeY;
        }
        return AuiHud.toLayout(CameraDragMath.windowToGui(minecraft.mouseHandler.ypos(),
                minecraft.getWindow().getGuiScaledHeight(), minecraft.getWindow().getScreenHeight()));
    }

    /** 命中框里按 id 取矩形（悬停名要格子的位置）。 */
    private static Box boxById(String id) {
        if (id == null) {
            return null;
        }
        for (SetupHitTest.Box box : BOXES) {
            if (box.id().equals(id)) {
                return new Box(box.x(), box.y(), box.width(), box.height());
            }
        }
        return null;
    }

    /**
     * 名字条：3D 段按数字键换能力后，在快捷栏正上方显示能力名，2 秒内淡出。
     *
     * <p>淡出只用内联 {@code opacity}（AUI 1.3.2 没有 {@code text-shadow}，但 opacity 是支持的），
     * 所以不需要逐帧重排，也不会跟 AUI 的布局算帐。"已经淡完"那一刻打一次
     * {@code [god-toast] gone after=<毫秒>}：{@code after=} 是计时器自己量的存活时长，
     * 云端门禁靠它与 2 秒对账（日志时间戳只到秒，拿它算 1.5~2.6 秒的窗口会很噪）。</p>
     *
     * @param near 是不是 3D 段（只有这一段才画）
     */
    private static void refreshNameBar(boolean near) {
        Element bar = doc.getElementById("god-name");
        if (bar == null) {
            return;
        }
        long now = Util.getMillis();
        boolean show = near && NAME_BAR.visible(now);
        if (!show) {
            setHidden(bar, true);
            if (nameBarShown) {
                nameBarShown = false;
                LOGGER.info("[worldbox] [god-toast] gone after={}ms", NAME_BAR.elapsed(now));
            }
            return;
        }
        setText(bar, NAME_BAR.text());
        setStyle(bar, "opacity", String.format(Locale.ROOT, "%.3f", NAME_BAR.alpha(now)));
        setHidden(bar, false);
        nameBarShown = true;
    }

    /**
     * 12 个能力格的高清图标是否真的加载出来了（{@code [god-cells] count=12 icons=12}）。
     *
     * <p>判据是 {@code Img#getNaturalWidth() > 0}：只有文件真的解出纹理、宽度才不是 0。
     * 图标没打进 jar / {@code HudResources} 名字表没同步 / 页面路径写错，都会在这里变成
     * {@code icons<12}，而不是默默画一片空白。</p>
     */
    private static void logCellIcons() {
        int count = 0;
        int icons = 0;
        for (GodActionKind kind : GodActionKind.values()) {
            count++;
            Element img = doc.getElementById(kind.htmlId() + "-ico");
            if (img instanceof Img image && image.getNaturalWidth() > 0) {
                icons++;
            }
        }
        String line = "count=" + count + " icons=" + icons;
        if (line.equals(cellsDump)) {
            return;
        }
        cellsDump = line;
        LOGGER.info("[worldbox] [god-cells] {}", line);
    }

    /** 完整版详细面板（Item 363）：俯瞰段常驻；近景段只有开着原版背包（E 键）时才画。 */
    private static boolean fullPanel() {
        return ViewState.get().phase() != ViewState.Phase.NEAR || isInventoryOverlay(Minecraft.getInstance()) || cursorHeld();
    }

    /** 原版背包（E 键）界面是不是开着 —— 只认原版的 {@link InventoryScreen}。 */
    private static boolean isInventoryOverlay(Minecraft minecraft) {
        return minecraft.screen instanceof InventoryScreen;
    }

    /**
     * 背包上的详细面板这一帧该不该画（{@code GodPanelInventoryOverlay} 问这一句）。
     *
     * <p>判据跟 {@link #fullPanel()} 同源：原版背包界面开着 + 面板文档活着 + 有上帝权限。</p>
     */
    public static boolean inventoryPanelActive() {
        return attached && doc != null && doc.isActive() && godActions
                && isInventoryOverlay(Minecraft.getInstance());
    }

    /**
     * Item 363：背包上的详细面板一开一关的读数。原版背包界面打开 / 关上各打一行，
     * 并把版式与命中框指纹清零重排（面板换了一档画法，旧的落点与包围盒都不算数）。
     */
    private static void syncInventoryPanel(Minecraft minecraft) {
        boolean shown = godActions && attached && doc != null && doc.isActive() && isInventoryOverlay(minecraft);
        if (shown == inventoryPanelShown) {
            return;
        }
        inventoryPanelShown = shown;
        placementKey = "";
        boxesDump = "";
        hoverId = "";
        if (shown) {
            LOGGER.info("[worldbox] [god-panel] open source=inventory screen=true paused={}", minecraft.isPaused());
            LOGGER.info("[worldbox] [god-panel] mouse=graboff grabbed={}", minecraft.mouseHandler.isMouseGrabbed());
        } else {
            LOGGER.info("[worldbox] [god-panel] close");
            LOGGER.info("[worldbox] [god-panel] mouse=regrab grabbed={}", minecraft.mouseHandler.isMouseGrabbed());
        }
    }

    /**
     * 悬停坐标注入口：喂的是 GUI 坐标，跟命中框 / 版式同一套单位。
     *
     * @return 面板文档活着返回 {@code true}（没活着注入了也没人读）
     */
    public static boolean probeHover(double guiX, double guiY) {
        probeX = AuiHud.toLayout(guiX);
        probeY = AuiHud.toLayout(guiY);
        probeTicks = PROBE_TTL;
        return attached;
    }

    // ---------------------------------------------------------------- Item 409：底部收纳条 / 动效 / 键盘

    private static boolean systemReduceMotion() {
        String env = System.getenv("WORLDBOX_REDUCE_MOTION");
        if (env != null && (env.equals("1") || env.equalsIgnoreCase("true") || env.equalsIgnoreCase("on"))) {
            return true;
        }
        return Boolean.getBoolean("worldbox.reduceMotion");
    }

    private static void resetDockState() {
        dockEnabled = false;
        dockPinned = false;
        dockFocus = false;
        dockDismissedHover = false;
        dockProgress = 0.0;
        dockInitialized = false;
        dockTargetOpen = false;
        dockAnimating = false;
        dockAnimFrom = 0.0;
        dockAnimStartMs = 0L;
        dockAnimDurationMs = 0;
        dockAnimReason = "";
        dockApproachUntilMs = 0L;
        dockPredictLogged = false;
        dockPointerValid = false;
        dockPointerProbe = false;
        dockPointerX = 0.0;
        dockPointerY = 0.0;
        dockPointerVx = 0.0;
        dockPointerVy = 0.0;
        dockPointerMs = 0L;
        pinDump = "";
        dockStateDump = "";
    }

    /** 每帧由 {@code SandboxInputHandler.onRenderFramePre} 调：指针采样 + 速度/方向预判 + 弹出/收回动效。 */
    public static void frame(Minecraft minecraft) {
        trackTool(minecraft);
        if (!attached || doc == null || !doc.isActive()) {
            return;
        }
        if (doc.getRefreshGeneration() != generation) {
            return;
        }
        boolean dockNow = godActions && fullPanel() && !isInventoryOverlay(minecraft);
        updateDock(minecraft, dockNow);
    }

    private static void updateDock(Minecraft minecraft, boolean dockNow) {
        Element root = doc.getElementById("god");
        Element strip = doc.getElementById("god-strip");
        if (root == null) {
            return;
        }
        long now = System.nanoTime() / 1_000_000L;
        if (!dockNow) {
            if (dockEnabled) {
                dockEnabled = false;
                LOGGER.info("[worldbox] [god-dock] state=normal reason=undocked");
            }
            dockProgress = 1.0;
            dockAnimating = false;
            dockInitialized = false;
            dockTargetOpen = false;
            dockFocus = false;
            dockDismissedHover = false;
            dockApproachUntilMs = 0L;
            dockPredictLogged = false;
            setHidden(strip, true);
            setHidden(doc.getElementById("god-tip"), true);
            refreshPinElement();
            applyDockShift(root);
            return;
        }
        dockEnabled = true;
        Size size = doc.getViewportSize();
        if (size == null || lastPlaced == null) {
            return;
        }
        int vw = (int) Math.round(size.width());
        int vh = (int) Math.round(size.height());
        Box stripBox = stripPlacement(vw, vh);
        setStyle(strip, "left", String.format(Locale.ROOT, "%.1fpx", stripBox.x()));
        setStyle(strip, "bottom", String.format(Locale.ROOT, "%.1fpx", vh - stripBox.bottom()));

        boolean probe = probeTicks > 0;
        double px = pointerGuiX(minecraft);
        double py = pointerGuiY(minecraft);
        boolean valid = !Double.isNaN(px) && !Double.isNaN(py);
        double vx = 0.0;
        double vy = 0.0;
        if (valid) {
            if (!dockPointerValid || probe != dockPointerProbe) {
                dockPointerX = px;
                dockPointerY = py;
                dockPointerMs = now;
                dockPointerVx = 0.0;
                dockPointerVy = 0.0;
            } else {
                double dtMs = (double) (now - dockPointerMs);
                if (dtMs > 0.5 && dtMs <= 500.0) {
                    double instVx = (px - dockPointerX) * 1000.0 / dtMs;
                    double instVy = (py - dockPointerY) * 1000.0 / dtMs;
                    dockPointerVx = dockPointerVx * 0.35 + instVx * 0.65;
                    dockPointerVy = dockPointerVy * 0.35 + instVy * 0.65;
                } else if (dtMs > 500.0) {
                    dockPointerVx = 0.0;
                    dockPointerVy = 0.0;
                }
                dockPointerX = px;
                dockPointerY = py;
                dockPointerMs = now;
            }
            dockPointerProbe = probe;
            dockPointerValid = true;
            vx = dockPointerVx;
            vy = dockPointerVy;
        } else {
            dockPointerValid = false;
            dockPointerVx = 0.0;
            dockPointerVy = 0.0;
        }

        boolean predicted = valid && GodDock.predictsApproach(px, py, vx, vy, stripBox, vh);
        if (predicted) {
            dockApproachUntilMs = now + GodDock.APPROACH_LATCH_MS;
            if (!dockPredictLogged) {
                dockPredictLogged = true;
                LOGGER.info("[worldbox] [god-dock] predict=1 x={} y={} vx={} vy={} zone={}ms latch={}ms",
                        fmt(px), fmt(py), fmt(vx), fmt(vy),
                        (int) GodDock.APPROACH_ZONE_HEIGHT, GodDock.APPROACH_LATCH_MS);
            }
        } else if (now > dockApproachUntilMs && dockPredictLogged) {
            dockPredictLogged = false;
        }
        boolean approachActive = now < dockApproachUntilMs;
        // 收起时只感应底部小条。展开后，整块底板（含设置和按钮间隙）都能保持展开。
        boolean inHot = valid && (GodDock.inHotZone(px, py, stripBox, vh)
                || GodDock.overPanel(px, py, lastPlaced, dockProgress, dockBottom()));
        boolean inApproach = approachActive && valid && GodDock.inApproachZone(px, py, stripBox, vh);
        if (dockDismissedHover && valid
                && !inHot
                && !GodDock.inApproachZone(px, py, stripBox, vh)) {
            dockDismissedHover = false;
        }
        boolean hover = (inHot || inApproach) && !dockDismissedHover;
        boolean targetOpen = press != null || dockPinned || dockFocus || hover;
        String reason = dockPinned ? "pin"
                : dockFocus ? "focus"
                : (inApproach && hover) ? "approach"
                : hover ? "hover"
                : dockDismissedHover ? "unpin" : "leave";

        if (!dockInitialized) {
            dockInitialized = true;
            dockTargetOpen = targetOpen;
            dockProgress = targetOpen ? 1.0 : 0.0;
            dockAnimating = false;
            dockStateDump = "";
            LOGGER.info("[worldbox] [god-dock] init state={} progress={} pin={} focus={} strip={}x{} hot={}x{} approach={}x{}",
                    targetOpen ? "open" : "closed", fmt(dockProgress), dockPinned ? 1 : 0, dockFocus ? 1 : 0,
                    fmt(GodDock.STRIP_WIDTH), fmt(GodDock.STRIP_HEIGHT),
                    fmt(GodDock.STRIP_WIDTH + 2 * GodDock.HOT_ZONE_SIDE_PAD), fmt(GodDock.HOT_ZONE_HEIGHT),
                    fmt(GodDock.STRIP_WIDTH + 2 * GodDock.APPROACH_LANE_PAD), fmt(GodDock.APPROACH_ZONE_HEIGHT));
        } else if (targetOpen != dockTargetOpen) {
            dockTargetOpen = targetOpen;
            double to = targetOpen ? 1.0 : 0.0;
            if (dockProgress != to) {
                dockAnimFrom = dockProgress;
                dockAnimStartMs = now;
                dockAnimDurationMs = targetOpen ? GodDock.OPEN_MS : GodDock.CLOSE_MS;
                dockAnimReason = reason;
                dockAnimating = true;
                LOGGER.info("[worldbox] [god-dock] start state={} reason={} from={} pin={} focus={} open_ms={} close_ms={} max_ms={}",
                        targetOpen ? "open" : "closed", reason, fmt(dockProgress),
                        dockPinned ? 1 : 0, dockFocus ? 1 : 0,
                        GodDock.OPEN_MS, GodDock.CLOSE_MS, GodDock.HARD_CAP_MS);
            }
        }
        if (dockAnimating) {
            double to = dockTargetOpen ? 1.0 : 0.0;
            // 动效时间轴封顶在硬上限：软件渲染偶发长帧时，下一帧直接按封顶时间收尾，
            // 不把帧间隔算成动效被拉长（真实帧间隔属于渲染节拍，不是动画时长）。
            long elapsed = Math.min(Math.max(0L, now - dockAnimStartMs), GodDock.HARD_CAP_MS);
            boolean done = GodDock.motionComplete(elapsed, dockAnimDurationMs, dockMotion);
            dockProgress = GodDock.progressAt(dockAnimFrom, to, elapsed, dockAnimDurationMs, dockMotion);
            if (done) {
                dockProgress = to;
                dockAnimating = false;
                dockStateDump = "";
                LOGGER.info("[worldbox] [god-dock] done state={} reason={} elapsed={}ms duration={}ms instant={} pin={} focus={} progress={}",
                        dockTargetOpen ? "open" : "closed", dockAnimReason, elapsed, dockAnimDurationMs,
                        dockMotion ? 0 : 1, dockPinned ? 1 : 0, dockFocus ? 1 : 0, fmt(dockProgress));
            }
        }
        setHidden(strip, !GodDock.stripVisible(true, dockProgress));
        setHidden(doc.getElementById("god-msg"), message.isEmpty() || dockProgress < 0.999);
        if (dockProgress < 0.5) {
            setHidden(doc.getElementById("god-tip"), true);
        }
        applyDockShift(root);
        refreshPinElement();
        String settled = dockAnimating ? "moving"
                : (dockProgress >= 0.999 ? "open" : dockProgress <= 0.001 ? "closed" : "moving");
        if (!dockAnimating && !settled.equals(dockStateDump)) {
            dockStateDump = settled;
            LOGGER.info("[worldbox] [god-dock] state={} progress={} pin={} focus={} reason={}",
                    settled, fmt(dockProgress), dockPinned ? 1 : 0, dockFocus ? 1 : 0, reason);
        }
    }

    private static void applyDockShift(Element root) {
        if (root == null || doc == null || lastPlaced == null) {
            return;
        }
        Size size = doc.getViewportSize();
        if (size == null) {
            return;
        }
        double baseBottom = size.height() - lastPlaced.bottom();
        double bottom = dockEnabled
                ? GodDock.bottomOffset(baseBottom, dockProgress, lastPlaced.h()) : baseBottom;
        setStyle(root, "bottom", String.format(Locale.ROOT, "%.1fpx", bottom));
    }

    private static void refreshPinElement() {
        Element pin = doc == null ? null : doc.getElementById("god-pin");
        if (pin == null) {
            return;
        }
        String text = HudText.tr(dockPinned ? "worldbox.god.pin.on" : "worldbox.god.pin.off");
        String key = text + "|" + dockPinned + "|" + dockFocus;
        if (key.equals(pinDump)) {
            return;
        }
        pinDump = key;
        setText(pin, text);
        if (dockPinned) {
            pin.getClassList().add("wb-on");
        } else {
            pin.getClassList().remove("wb-on");
        }
        if (dockFocus) {
            pin.getClassList().add("wb-god-focus");
        } else {
            pin.getClassList().remove("wb-god-focus");
        }
        LOGGER.info("[worldbox] [god-dock] pin={} focus={} text={}",
                dockPinned ? 1 : 0, dockFocus ? 1 : 0, text.replace(' ', '_'));
    }

    private static void togglePin(String source) {
        dockPinned = !dockPinned;
        // 解除固定：即使指针还压在面板上，也立刻收起，直到指针离开感应区再重新悬停触发。
        dockDismissedHover = !dockPinned;
        LOGGER.info("[worldbox] [god-dock] pin={} source={}", dockPinned ? 1 : 0, source);
        refreshPinElement();
    }

    /** {@code /worldbox view godpin on|off}：直接钉住 / 解除固定（旧视觉场景兼容用）。 */
    public static void setDockPinned(boolean pinned) {
        if (dockPinned == pinned) {
            refreshPinElement();
            return;
        }
        dockPinned = pinned;
        dockDismissedHover = !pinned;
        LOGGER.info("[worldbox] [god-dock] pin={} source=command", pinned ? 1 : 0);
        refreshPinElement();
    }

    /** {@code /worldbox view godmotion on|off}：减少动效开关（off = 状态瞬切）。 */
    public static void setDockMotion(boolean enabled) {
        dockMotion = enabled;
        LOGGER.info("[worldbox] [god-dock] motion={}", enabled ? "开" : "关");
    }

    public static boolean dockMotion() {
        return dockMotion;
    }

    /** 键盘热键 P：打开并聚焦固定钮（再按一次失焦）；不在完整上帝面板时返回 false。 */
    public static boolean toggleDockFocus() {
        if (!dockFocusAvailable()) {
            return false;
        }
        dockFocus = !dockFocus;
        LOGGER.info("[worldbox] [god-dock] focus={} pin={}", dockFocus ? 1 : 0, dockPinned ? 1 : 0);
        refreshPinElement();
        return true;
    }

    /** 焦点在固定钮上时按 Enter / 空格：切换钉住（不只鼠标能操作固定钮）。 */
    public static boolean dockFocusActivate() {
        if (!dockFocus || !dockFocusAvailable()) {
            return false;
        }
        togglePin("focus");
        return true;
    }

    private static boolean dockFocusAvailable() {
        return MapToolAccess.dockHotkeysAllowed(attached && doc != null && doc.isActive() && godActions && fullPanel(),
                Minecraft.getInstance().screen != null, EndingPanel.available());
    }

    /** 停靠读数（供 /worldbox view goddock 写一行日志，门禁读它）。 */
    public static String dockDebug() {
        String state = dockProgress >= 0.999 ? "open" : dockProgress <= 0.001 ? "closed" : "moving";
        return String.format(Locale.ROOT,
                "上帝停靠 enabled=%d state=%s progress=%.3f pin=%d focus=%d motion=%d strip=%.0fx%.0f hot_h=%.0f approach_h=%.0f open_ms=%d close_ms=%d max_ms=%d",
                dockEnabled ? 1 : 0, state, dockProgress, dockPinned ? 1 : 0, dockFocus ? 1 : 0,
                dockMotion ? 1 : 0, GodDock.STRIP_WIDTH, GodDock.STRIP_HEIGHT,
                GodDock.HOT_ZONE_HEIGHT, GodDock.APPROACH_ZONE_HEIGHT,
                GodDock.OPEN_MS, GodDock.CLOSE_MS, GodDock.HARD_CAP_MS);
    }

    /** 收掉注入的坐标（回到真鼠标）。 */
    public static void clearHoverProbe() {
        probeTicks = 0;
        probeX = Double.NaN;
        probeY = Double.NaN;
        hoverId = "";
    }

    /** 悬停读数（给 {@code rectDebug} 用）：{@code id=… name=…}，没悬停就是 {@code -}。 */
    private static String hoverLabel() {
        if (hoverId.isEmpty()) {
            return "-";
        }
        GodActionKind kind = GodActionKind.fromHtmlId(hoverId);
        return hoverId + " name="
                + (kind == null ? "-" : HudText.tr("worldbox.god.action." + kindKey(kind.id())));
    }

    private static void addBox(String id, Element element, double dx, double dy) {
        if (element == null || element.getClassList().contains("wb-hidden")) {
            return;
        }
        Element.DOMRect rect = element.getBoundingClientRect();
        if (rect == null || rect.width <= 0 || rect.height <= 0) {
            return;
        }
        BOXES.add(new SetupHitTest.Box(id, rect.x + dx, rect.y + dy, rect.width, rect.height));
    }

    // ---------------------------------------------------------------- 点一下 → 动作包

    /** id → 动作。人和脚本走同一条路（真鼠标经 {@link #tap}，注入的 tap 也进 {@link #tap}）。 */
    private static void runControl(GodActionKind kind) {
        PlayerTools.clearAim();
        GodAim.cancel();
        GodSelection.clear();
        if (!GodAim.runControl(Minecraft.getInstance(), kind)) {
            message = HudText.tr("worldbox.realm.close_bag");
            messageOk = false;
        }
    }

    private static void activate(String id) {
        if (id == null) {
            return;
        }
        if (id.equals("god-layer-terrain")) {
            if (currentTerritory) sendFlag("territory", false);
            return;
        }
        if (id.startsWith("god-layer-")) {
            MapLayerMode mode = MapLayerMode.parse(id.substring("god-layer-".length()));
            if (mode != null && !currentTerritory) sendFlag("territory", true);
            if (mode != null && mode != MapLayerMode.current()) {
                MapLayerMode.setCurrent(mode);
                WorldBoxMod.LOGGER.info("[worldbox] [maplayer] layer={} （{}）from=god-panel",
                        mode.id(), mode.label());
            }
            return;
        }
        switch (id) {
            case "god-settings-toggle", "god-map-toggle", "god-return" -> {
                PlayerTools.clearAim();
                GodAim.cancel();
                Tray next = id.equals("god-map-toggle") ? Tray.MAP : Tray.SETTINGS;
                showTray(id.equals("god-return") || tray == next ? Tray.POWERS : next);
                return;
            }
            case "god-toggle-cycle" -> {
                Config.SANDBOX_DAYLIGHT_CYCLE.set(!Config.SANDBOX_DAYLIGHT_CYCLE.get());
                Config.SANDBOX_DAYLIGHT_CYCLE.save();
                return;
            }
            case "god-toggle-motion" -> { setDockMotion(!dockMotion); return; }
            case "cat-player" -> {
                if (playerEnabled) {
                    GodAim.cancel();
                    playerTab = true;
                    showTray(Tray.POWERS);
                }
                return;
            }
            case "god-prev", "god-next" -> { shiftGrid(id.equals("god-prev") ? 1 : -1); return; }
        }
        // 「重看教程」是个动作不是状态位：点一下就把服务端档上的已广播标记清掉，
        // 下一次进世界会再念一次引导。服务端回一句确认，这里不本地改状态。
        if (id.equals("god-btn-tutorial")) {
            PacketDistributor.sendToServer(new TutorialResetPayload());
            WorldBoxMod.LOGGER.info("[worldbox] [godpanel] 重看教程");
            return;
        }
        if (id.startsWith("god-toggle-")) {
            String flag;
            boolean next;
            if (id.equals("god-toggle-hud")) {
                flag = "hud";
                next = !currentHud;
            } else if (id.equals("god-toggle-labels")) {
                flag = "labels";
                next = !currentLabels;
            } else {
                return;
            }
            sendFlag(flag, next);
            return;
        }
        if (isPlayerTool(id)) { choosePlayer(id); return; }
        if (GodActionKind.VIEW_GOD_OFF.htmlId().equals(id) && exitObservationOnly) {
            runControl(GodActionKind.VIEW_GOD_OFF);
            return;
        }
        if (!canUsePowers) return;
        if (id.startsWith("cat-")) {
            PlayerTools.cancel();
            playerTab = false;
            GodActionKind.Group group = GodActionKind.Group.valueOf(
                    id.substring("cat-".length()).toUpperCase(Locale.ROOT));
            if (group != activeGroup) GodAim.cancel();
            activeGroup = group;
            showTray(Tray.POWERS);
            return;
        }
        // Item 313：笔刷档位。整行都是本地状态 —— 点一下只记住这一档，真正生效要等下一格捏地形
        // 把这一对带进动作包，服务端再用 GodBrush 收口（面板里选什么都改不了世界边界）。
        if (id.equals(BRUSH_CUSTOM_ID)) {
            selectBrush(0, 0);
            return;
        }
        if (id.startsWith("god-brush-r-")) {
            int radius = brushValue(id.substring("god-brush-r-".length()));
            if (radius > 0) {
                selectBrush(radius, brushAmount);
            }
            return;
        }
        if (id.startsWith("god-brush-a-")) {
            int amount = brushValue(id.substring("god-brush-a-".length()));
            if (amount > 0) {
                selectBrush(brushRadius, amount);
            }
            return;
        }
        GodActionKind kind;
        if (id.startsWith("god-slot-")) {
            // 快捷栏格子：查这一格上排的是哪一种能力
            int index = slotIndexOf(id);
            kind = GodActionKind.fromId(shownSlot(index));
        } else if (id.startsWith("god-cell-")) {
            kind = GodActionKind.fromHtmlId(id);
        } else {
            kind = GodActionKind.fromId(id);
        }
        if (kind == null) {
            return;
        }
        if (GodAim.isControl(kind)) { runControl(kind); return; }
        // Item 299：选中能力进入瞄准态，左键才落点（右键取消）——不再一按就执行。
        // Item 363：点能力格 = 改「当前选中的能力」，详细面板 / 快捷栏 / 背包面板三处一起亮
        selectKind(kind, id.startsWith("god-slot-") ? "slot" : "panel",
                id.startsWith("god-slot-") ? slotIndexOf(id) : -1);
    }
}
