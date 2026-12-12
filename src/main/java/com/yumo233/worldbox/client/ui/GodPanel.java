package com.yumo233.worldbox.client.ui;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.slf4j.Logger;

import com.mojang.logging.LogUtils;

import com.sighs.apricityui.ApricityUI;
import com.sighs.apricityui.init.Document;
import com.sighs.apricityui.init.Element;
import com.sighs.apricityui.layout.Size;

import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.neoforge.network.PacketDistributor;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.client.ViewState;
import com.yumo233.worldbox.client.ui.GodPanelLayout.Box;
import com.yumo233.worldbox.god.GodActionKind;
import com.yumo233.worldbox.god.GodRecents;
import com.yumo233.worldbox.net.GodActionPayload;
import com.yumo233.worldbox.net.GodActionResultPayload;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.yumoai.api.AuiPaths;

/**
 * 上帝面板（Item 200 第三块）：沙盘里常驻的一小块 HUD，把本仓已有的上帝能力摆到鼠标底下。
 *
 * <p><b>显隐判定只有一行</b>：{@link #tick()} 里
 * {@code if (snapshot == null || !snapshot.hud() || !snapshot.godAllowed()) { detach(); return; }}
 * —— {@code SimSnapshot.godAllowed()} 是服务端按人推的「本局房主 / 规则卡口径」（见
 * {@code SimSyncService.forPlayer}）。没权限时整个文档被拆掉，<b>不画任何占位空面板</b>，
 * 这正是主人定的口径第二条。</p>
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

    /** 这一 tick 缓存的命中框（GUI 坐标）：按钮 + tab。 */
    private static final List<SetupHitTest.Box> BOXES = new ArrayList<>();
    /** 上一次打日志的框快照指纹，变了才重打。 */
    private static String boxesDump = "";
    /** 上一次写进内联样式的落点键（视口 + 面板尺寸 + LLM 面板矩形），没变就不写、不重排。 */
    private static String placementKey = "";

    /** 3D 快捷栏当前选中第几格（0 起）。数字键改它，左键点同一格才真的执行。 */
    private static int slotSelected;

    /** 这一帧快捷栏 9 格上各是哪一种能力（协议值；空串 = 空格）。由快照的 LRU 列表填。 */
    private static List<String> slotIds = List.of();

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
     * <p><b>显隐判据就在这里</b>：不在沙盘 / 快照没到 / HUD 总开关关着 / 这个玩家没上帝权限 ——
     * 四种情况一律整份拆掉，绝不留一块空面板占屏。</p>
     */
    public static void tick() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || !SandboxDimension.isSandbox(minecraft.level)) {
            detach();
            return;
        }
        SimSnapshot snapshot = SimClientState.snapshot();
        // ── 主人定的口径：有上帝权限就常驻显示，没权限就不显示（不画占位空面板）──
        if (snapshot == null || !snapshot.hud() || !snapshot.godAllowed()) {
            detach();
            return;
        }
        // 结果包先取走：面板上一句没看完又被盖掉，是「旧了」，不算漏
        GodActionResultPayload echoed = GodActionResultPayload.poll();
        if (echoed != null && echoed.message() != null && !echoed.message().isEmpty()) {
            message = echoed.message();
            messageOk = echoed.ok();
        }
        if (!ensureDocument()) {
            return;
        }
        update(snapshot);
    }

    /**
     * {@code SandboxInputHandler} 收到左键（GUI 坐标）时调：点在面板上就执行并吃掉这一下。
     *
     * <p><b>3D（近景）段：点的是快捷栏格子</b>。格子本身就是「选中」这个动作，点在**当前选中**
     * 那一格上才真正执行（对应原版「数字键选中、左键触发这个键位」）；点在别的格子上只改选中。
     * <p><b>沙盒俯瞰段：</b>就是原来的按钮 / 分类 tab，点哪个执行哪个。</p>
     *
     * @return 命中并执行了返回 {@code true}（调用方不该再触发相机平移 / 城点选）；
     *        点在面板外面返回 {@code false}
     */
    public static boolean tap(double guiX, double guiY) {
        if (!attached || doc == null || !doc.isActive() || BOXES.isEmpty()) {
            return false;
        }
        String id = SetupHitTest.hit(BOXES, guiX, guiY);
        if (id == null) {
            return false;
        }
        if (id.startsWith("god-slot-")) {
            int index = slotIndexOf(id);
            if (index == slotSelected) {
                activate(id);
                return true;
            }
            selectSlot(index);
            return true;
        }
        activate(id);
        return true;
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
        if (index < 0 || index >= GodRecents.SLOTS) {
            return false;
        }
        if (index >= slotIds.size()) {
            // 空格（顺序还没到 9 条）不让它选中：选了个没格子的位置，用户看到的还是上一句
            return false;
        }
        if (index == slotSelected) {
            return false;
        }
        slotSelected = index;
        WorldBoxMod.LOGGER.info("[worldbox] 上帝面板快捷栏选中第 {} 格：{}", index + 1, slotIds.get(index));
        return true;
    }

    /** 面板文档活着没（调试 / 截图脚本读它）。 */
    public static boolean available() {
        return doc != null && doc.isActive();
    }

    /** 面板根元素可见没（显隐判据的证据行，门禁读它）。 */
    public static boolean visible() {
        if (doc == null || !doc.isActive()) {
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
                "上帝面板 来源=AUI 根rect=(%.1f,%.1f,%.1f,%.1f) 分类=%s 回话=%s 视口=%dx%d 快捷栏=%s LLM面板=%s 相交=%d 语言=%s 视角段=%s 快捷栏格=%s 选中格=%d 文案=[%s]",
                rect.x, rect.y, rect.width, rect.height, activeGroup.name(),
                message.isEmpty() ? "-" : message,
                viewportWidth, viewportHeight, boxText(band, 'd'), boxText(llm, 'd'),
                shared == null ? 0 : 1, HudText.language(), near ? "NEAR" : "OVERVIEW",
                GodRecents.describe(slotIds), slotSelected + 1, labelTexts());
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
        for (GodActionKind.Group group : GodActionKind.Group.values()) {
            appendLabel(out, doc.getElementById("god-cat-" + group.htmlSuffix()));
        }
        out.append(" | ");
        int mark = out.length();
        for (GodActionKind kind : GodActionKind.values()) {
            if (kind.group() != activeGroup) {
                continue;
            }
            appendLabel(out, doc.getElementById(kind.htmlId()));
        }
        if (out.length() == mark) {
            out.append('-');
        }
        return out.toString();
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
        String key = viewportWidth + "x" + viewportHeight + "|" + rect.width + "x" + rect.height + "|"
                + boxText(llm, 'f');
        if (key.equals(placementKey)) {
            return;
        }
        placementKey = key;
        setStyle(root, "left", String.format(Locale.ROOT, "%.1fpx", placed.x()));
        setStyle(root, "bottom", String.format(Locale.ROOT, "%.1fpx", viewportHeight - placed.bottom()));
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
        generation = -1L;
        BOXES.clear();
        boxesDump = "";
        placementKey = "";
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
    private static void update(SimSnapshot snapshot) {
        long refresh = doc.getRefreshGeneration();
        if (refresh != generation) {
            // 资源重载 / 换语言：DOM 是新的一张白纸，上一轮的类名与命中框都不算数
            generation = refresh;
            BOXES.clear();
            boxesDump = "";
            // 内联样式也在新 DOM 上：键必须重算，否则这一帧会跳过写入、面板停在 CSS 默认落点
            placementKey = "";
        }
        Element root = doc.getElementById("god");
        if (root != null) {
            root.getClassList().remove("wb-hidden");
        }
        boolean citySelected = snapshot.selectedKind() == SimSnapshot.SELECT_CITY;
        // ── 视角段决定画什么（主人定的口径）──
        // 3D（近景）段：只画 9 格快捷栏；沙盒俯瞰段：画完整面板（分类 tab + 全部按钮 + 回话）。
        // 以前没有这道门控，3D 下面板看得见却点不到（输入层只认俯瞰段），是个真陷阱。
        boolean near = ViewState.get().phase() == ViewState.Phase.NEAR;
        refreshMode(near);
        if (near) {
            refreshHotbar(snapshot);
        } else {
            refreshVisibility(citySelected);
            refreshMessage();
        }
        // 先挪落点再缓存命中框：面板高度是内容撑出来的，left/bottom 一写下一帧才生效，
        // 所以命中框跟着落点滞后一 tick —— 云端场景等它稳定（cacheBoxes 只在几何变了才重打日志，
        // 最后一条就是新落点的框）。
        applyPlacement(root);
        cacheBoxes(near);
    }

    /**
     * 按视角段切换画法：近景段只留 9 格快捷栏，俯瞰段只留分类 + 按钮 + 回话，两段互斥。
     *
     * <p>直接把整条文档的可见性交给这两组类名，不删节点（跟「按钮行池不动态建 DOM」同一口径），
     * 这样切来切去不需要重建文档、也没有「旧 DOM 没清理」的问题。</p>
     */
    private static void refreshMode(boolean near) {
        Element bar = doc.getElementById("god-bar");
        Element cats = doc.getElementById("god-cats");
        Element grid = doc.getElementById("god-grid");
        Element msg = doc.getElementById("god-msg");
        setHidden(bar, !near);
        setHidden(cats, near);
        setHidden(grid, near);
        setHidden(msg, near);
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

    /**
     * 3D（近景）段：把快照里的「最近用过 9 格」写进 9 个格子。
     *
     * <p>快照空表时（服务端还没填过）格子保持空格，并把选中夹到有效范围内；服务端按世界种子
     * 初填后这一 tick 就填满，不用客户端自己造随机。</p>
     */
    private static void refreshHotbar(SimSnapshot snapshot) {
        List<String> recents = snapshot.godRecents() == null ? List.of() : snapshot.godRecents();
        if (recents.size() > GodRecents.SLOTS) {
            recents = recents.subList(0, GodRecents.SLOTS);
        }
        if (slotSelected >= recents.size()) {
            slotSelected = recents.isEmpty() ? 0 : recents.size() - 1;
        }
        slotIds = List.copyOf(recents);
        for (int i = 0; i < GodRecents.SLOTS; i++) {
            Element slot = doc.getElementById("god-slot-" + i);
            if (slot == null) {
                continue;
            }
            String id = i < recents.size() ? recents.get(i) : "";
            boolean on = !id.isEmpty() && i == slotSelected;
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
            setText(slot, id.isEmpty() ? "-" : HudText.tr("worldbox.god.action." + kindKey(id)));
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

    /** 俯瞰段：tab 高亮 + 当前分类的按钮露出、其余隐藏；需要城的两枚在没选中时置灰（仍可见）。 */
    private static void refreshVisibility(boolean citySelected) {
        for (GodActionKind.Group group : GodActionKind.Group.values()) {
            Element cat = doc.getElementById("god-cat-" + group.htmlSuffix());
            if (cat == null) {
                continue;
            }
            if (group == activeGroup) {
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
            if (kind.group() == activeGroup) {
                cell.getClassList().remove("wb-hidden");
            } else {
                cell.getClassList().add("wb-hidden");
            }
            if (kind.needsCity() && !citySelected) {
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
    private static void cacheBoxes(boolean near) {
        BOXES.clear();
        if (near) {
            for (int i = 0; i < slotIds.size() && i < GodRecents.SLOTS; i++) {
                addBox("god-slot-" + i, doc.getElementById("god-slot-" + i));
            }
        } else {
            for (GodActionKind.Group group : GodActionKind.Group.values()) {
                Element cat = doc.getElementById("god-cat-" + group.htmlSuffix());
                addBox("cat-" + group.htmlSuffix(), cat);
            }
            for (GodActionKind kind : GodActionKind.values()) {
                if (kind.group() != activeGroup) {
                    continue;
                }
                Element cell = doc.getElementById(kind.htmlId());
                // 命中框用页面 id：跟 DOM 同一串，云端脚本 grep 一眼对得上，不用背协议值
                addBox(kind.htmlId(), cell);
            }
        }
        String dump = SetupHitTest.describe("god-hitbox", BOXES);
        if (dump.equals(boxesDump)) {
            return;
        }
        boxesDump = dump;
        if (!dump.isEmpty()) {
            for (String line : dump.split("\n")) {
                LOGGER.info(line);
            }
        }
        LOGGER.info("[worldbox] 上帝面板 可见={} 分类={} 根rect={}", visible(), activeGroup.name(),
                rectDebug());
    }

    private static void addBox(String id, Element element) {
        if (element == null || element.getClassList().contains("wb-hidden")) {
            return;
        }
        Element.DOMRect rect = element.getBoundingClientRect();
        if (rect == null) {
            return;
        }
        BOXES.add(new SetupHitTest.Box(id, rect.x, rect.y, rect.width, rect.height));
    }

    // ---------------------------------------------------------------- 点一下 → 动作包

    /** id → 动作。人和脚本走同一条路（真鼠标经 {@link #tap}，注入的 tap 也进 {@link #tap}）。 */
    private static void activate(String id) {
        if (id == null) {
            return;
        }
        if (id.startsWith("cat-")) {
            GodActionKind.Group group = GodActionKind.Group.valueOf(
                    id.substring("cat-".length()).toUpperCase(Locale.ROOT));
            if (group != activeGroup) {
                activeGroup = group;
                message = "";
                messageOk = true;
                boxesDump = ""; // 可见按钮换了一整套，下一 tick 必须重打命中框
            }
            return;
        }
        GodActionKind kind;
        if (id.startsWith("god-slot-")) {
            // 快捷栏格子：查这一格上排的是哪一种能力
            int index = slotIndexOf(id);
            kind = index >= 0 && index < slotIds.size() ? GodActionKind.fromId(slotIds.get(index)) : null;
        } else if (id.startsWith("god-cell-")) {
            kind = GodActionKind.fromHtmlId(id);
        } else {
            kind = GodActionKind.fromId(id);
        }
        if (kind == null) {
            return;
        }
        // 本地先给一句回话：服务端回执还在路上（聊天层是关的，等不到就永远没反馈）
        message = HudText.tr("worldbox.god.msg.sent", kind.id());
        messageOk = true;
        PacketDistributor.sendToServer(new GodActionPayload(kind.id()));
    }
}