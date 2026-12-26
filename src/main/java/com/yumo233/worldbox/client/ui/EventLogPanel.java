package com.yumo233.worldbox.client.ui;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.HashSet;
import java.util.LinkedHashSet;

import com.sighs.apricityui.ApricityUI;
import com.sighs.apricityui.init.Document;
import com.sighs.apricityui.init.Element;

import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.neoforged.fml.loading.FMLPaths;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.net.LogClearPayload;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sim.SimEvent;
import com.yumo233.worldbox.sim.SimEventKind;
import com.yumo233.worldbox.sandbox.SandboxDimension;

/**
 * 左侧上部的事件日志面板（item 97；按主人要求从左下角上移，避开聊天面板；
 * Item 414 起左上旧选择面板已退役，这块日志独占左上锚点 top:50）。
 *
 * <p>纯展示的 AUI 平面文档：不写 {@code aui-mouse-events} meta，所以不拦鼠标、不抢焦点；
 * 数值全部来自服务端快照（{@link SimSnapshot#events()}），本地不复制模拟状态。
 * 文案走语言文件（{@code worldbox.log.*}），中英文各一份。</p>
 *
 * <p><b>高亮</b>：新事件的序号比上次见过的最大值大时，记一个 1.5 秒的高亮期限，
 * 每个客户端 tick 检查一次到期就把 {@code wb-log-new} 类摘掉（AUI 的 CSS 不支持动画，
 * 所以用类切换做「短暂高亮」）。</p>
 *
 * <p><b>清空</b>：{@code /worldbox log clear} 只发一个 {@link LogClearPayload}，
 * 客户端把水位线推到「已经见过的最大序号」，服务端日志一条不动 —— 和工单
 * 「只清客户端列表」的要求一致。</p>
 */
public final class EventLogPanel {

    private static final String PATH = "worldbox/hud/eventlog.html";

    /** 面板画几行。 */
    public static final int ROWS = 12;

    /** 新事件高亮多久（毫秒）。 */
    public static final long HIGHLIGHT_MILLIS = 1500L;

    private static Document doc;
    /**
     * 面板文档是不是已经挂进 AUI 文档树（item 144）。拆掉之后必须是 {@code false}，
     * 这样 {@link #tick()} 就不会在没挂载的裸文档上重建 body / CSS。
     */
    private static boolean attached;
    private static String lastKey = "";
    private static long generation = -1L;
    private static int retryCooldown;
    private static boolean warned;

    /** {@code /worldbox log clear} 的水位线：这个序号及以前的不再显示。 */
    private static long clearedSeq;
    /** 已经画过的最大序号，用来判断「哪几条是新来的」。 */
    private static long highestSeenSeq;
    /** 序号 → 高亮到期时刻（客户端墙钟毫秒，只影响显示）。 */
    private static final Map<Long, Long> highlightUntil = new HashMap<>();
    /** 当前 12 行分别对应哪条事件（没画的那行是 null）。 */
    private static final SimSnapshot.EventInfo[] shownRows = new SimSnapshot.EventInfo[ROWS];
    /** 每行现在是不是挂着高亮类，只在真正变化时才 setText / 改类。 */
    private static final boolean[] rowLit = new boolean[ROWS];

    /** 标题行右边 "+N" 角标的元素 id（hud.css 的 {@code .wb-log-more}）。 */
    private static final String MORE_ID = "log-more";
    /** {@code .wb-log} 的上内边距默认值，和 hud.css 保持一致。 */
    private static final double DEFAULT_PADDING_TOP = 3.0;
    /** 9px 字号、1.22 行高时一行文字的大致高度，只用来给上内边距封顶。 */
    private static final double MIN_ROW_HEIGHT = 11.0;
    /** 日志框底到内容底的内缩：border 1px + padding-bottom 3px（hud.css）。 */
    private static final double BOTTOM_INSET = 4.0;
    /**
     * 事件日志顶部固定占位（上内边距 + 标题行盒 + 底边内缩）：CSS 里固定、不随面板高度变化，
     * 行数与高度的换算统一用它，避免重启后按当前布局重算导致存的高度对不上。会话内实测 25.9px。
     */
    private static final double RESIZE_CHROME = 25.9;
    /** 上一 tick 实际写入的 padding-top / 可见行数，用来避免每帧写 DOM。 */
    private static double appliedPaddingTop = Double.NaN;
    private static int appliedRowCount = -1;

    /** Item 552：上一次挂到 #eventlog 上的排版档位 class（去抖，避免每 tick 改类）。 */
    private static String appliedScaleClass = "";

    /** 上一次写进 DOM 的 "+N" 角标条数（-1 = 还没写过），只在变化时写 DOM。 */
    private static int appliedHiddenCount = -1;
    /**
     * 本 tick 的候选事件总条数，含 {@code /worldbox log clear} 水位线以下的旧事件；
     * {@link #update} 每 tick 填，{@link #fitToPanel} 拿它算角标里的 N。
     */
    private static int candidateCount;
    /** 事件日志落盘文件名（和位置、拖拽同一目录）。 */
    private static final String TIER_FILE = "eventlog-tier.txt";
    /** 档位状态（要事 / 常规 / 全部 + 高级…自定义）；面板侧持有，不侵入模拟侧。 */
    private static EventFilterState tier = EventFilterState.fromText(null);
    /** 档位状态是否已从文件恢复过。 */
    private static boolean tierLoaded;
    /** 档位下拉菜单是否展开。 */
    private static boolean tierMenuOpen;
    /** 点开的摘要段（键 = dayFrom:dayTo），一期点开后不再收起。 */
    private static final Set<String> openFolds = new HashSet<>();
    /** 每行是事件行还是摘要行：0 = 事件行，1 = 摘要行。 */
    private static final int[] rowKind = new int[ROWS];
    private static final long[] foldFrom = new long[ROWS];
    private static final long[] foldTo = new long[ROWS];
    private static final int[] foldCount = new int[ROWS];
    private static final int[] rowUnderline = new int[ROWS];
    private static int lastUnderlineCount;
    /** Item 525：每行正文里加粗的段数（实体名整串加粗，含「」两侧的括号段）。 */
    private static final int[] rowBold = new int[ROWS];
    /** Item 525：每行正文里「」的对数。 */
    private static final int[] rowQuote = new int[ROWS];
    /** Item 525：每行命中的实体名，格式「名字:专名字数:通名字数」，多个用 ; 隔开，没命中 = none。 */
    private static final String[] rowNames = new String[ROWS];
    private static int lastBoldCount;
    private static int lastQuoteCount;
    private static String lastNameInfo = "none";
    /** 行类型常量。 */
    private static final int ROW_EVENT = 0;
    private static final int ROW_FOLD = 1;
    /** 候选事件（战争/我的国过滤后、最新在前），每 tick 重建。 */
    private static final List<SimSnapshot.EventInfo> candidates = new ArrayList<>();
    /** 实体名字典（城名 + 国名），正文包「」用。 */
    private static final Set<String> entityNames = new LinkedHashSet<>();
    /** 「战争」过滤（Item 296）：只留打仗 / 被抢这类事件。 */
    private static boolean filterWar;
    /** 「我的国」过滤（Item 296）：只留牵到自己国家的事件。 */
    private static boolean filterMine;
    /** Item 552（D3）：高级设置浮层开没开。 */
    private static boolean advOpen;
    /** Item 552（D3）：高级浮层里的类 chip 与类别一一对应（命中判定用）。 */
    private static final List<SimEventKind> advChipKinds = new ArrayList<>();
    private static final List<Element> advChipEls = new ArrayList<>();
    /** 每行左侧那句「在哪 / 谁跟谁」上次写进 DOM 的样子，没变就不重写。 */
    private static final String[] rowWhere = new String[ROWS];
    /**
     * 每行的实测高度（px）。正文会换行，行高不一样，不能按固定 11px 算。
     * 内容重画时标 {@link #rowHeightsDirty}，下一 tick 量一遍再收行。
     */
    private static final double[] rowHeights = new double[ROWS];
    private static boolean rowHeightsDirty = true;
    /**
     * 内容刚换过、布局还没跟上：这一 tick 只把行放出来，下一 tick 再量高度。
     *
     * <p>同一 tick 里 setText 之后 {@code getBoundingClientRect()} 拿到的是上一帧布局
     * （实测永远 11px 单行），照它收行就会把多行行高算小、行数算多，画出来溢出日志框
     * （item 175 阶段二云端 run 48223901936）。</p>
     */
    private static boolean rowFitPending;
    /** 每行上次真正写进 DOM 的正文；正文没变，量到的高度才可信。 */
    private static final String[] rowTexts = new String[ROWS];
    /** 上次量过高度的正文版本，和 {@link #rowTexts} 对齐。 */
    private static final String[] measuredTexts = new String[ROWS];

    private EventLogPanel() {}

    /**
     * 每客户端 tick 调一次（由 {@link SandboxHud#onClientTick} 驱动）。
     *
     * <p><b>item 144</b>：hud 总开关关掉时，{@link AuiHud#tick()} 会先把本面板的文档拆掉；
     * 这里如果照旧 {@code ensureDocument()}，就等于每 tick 把裸文档重建一遍
     * （实测 ≈17 次/秒，见 {@link EventLogTickGate}）。所以先过
     * {@link EventLogTickGate#shouldTick(boolean, boolean)}：hud 关 → 只拆不建；
     * 还没挂载 → 这一 tick 只做挂载，内容等挂好之后再写。</p>
     */
    public static void tick() {
        AuiHud.bootstrap();
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || !SandboxDimension.isSandbox(minecraft.level)) {
            detach();
            return;
        }
        SimSnapshot snapshot = SimClientState.snapshot();
        if (snapshot == null || !snapshot.log()) {
            detach();
            return;
        }
        boolean hudOn = snapshot.hud();
        // 标记按 AUI 的真实状态现算：资源重载把文档踢掉时光看 doc 非 null 会漏判。
        attached = doc != null && doc.isActive();
        if (!EventLogTickGate.shouldTick(hudOn, attached)) {
            if (hudOn) {
                // hud 开着、文档还没挂上：只挂载，一个 body / CSS 都不写。
                ensureDocument();
            } else {
                // hud 关着：一个 DOM 操作都不做，绝不让裸文档再回到屏幕上。
                detach();
            }
            return;
        }
        if (LogClearPayload.consume()) {
            clearLocal();
        }
        update(snapshot);
    }

    /** 面板文档活着没（调试 / 截图脚本读它）。 */
    public static boolean available() {
        return doc != null && doc.isActive();
    }

    /** 探针用：日志面板根矩形（不在场返回 {@code null}）。 */
    public static Element.DOMRect rootBox() {
        if (doc == null || !doc.isActive()) {
            return null;
        }
        Element root = doc.getElementById("eventlog");
        return root == null ? null : root.getBoundingClientRect();
    }

    /** 探针（Item 552）：逻辑视口宽高。 */
    public static double[] viewPort() {
        return viewport();
    }

    /** 探针（Item 552）：当前排版档位名。 */
    public static String scaleTier() {
        return EventLogScale.COMPACT_CLASS.equals(appliedScaleClass) ? "compact" : "regular";
    }

    /** 探针（Item 552）：面板盒宽高。 */
    public static String logBox() {
        Element.DOMRect r = rootBox();
        return r == null ? "w=- h=-" : "w=" + clipValue(r.width) + " h=" + clipValue(r.height);
    }

    /** 探针（Item 552）：面板滚动量，判内容不裁切（scroll ≤ client）。 */
    public static String logClip() {
        if (doc == null || !doc.isActive()) {
            return "scroll=-1 client=-1";
        }
        Element root = doc.getElementById("eventlog");
        if (root == null) {
            return "scroll=-1 client=-1";
        }
        return "scroll=" + clipValue(root.scrollHeight) + " client=" + clipValue(root.getClientHeight());
    }

    /**
     * 探针（Item 552）：高级浮层几何 —— 标题 / 副标题 / 还原按钮 / 提示各报自己的框，
     * 外加浮层自身滚动量，门禁据此判「标题与副标题不相交、按钮不压字、内容可滚不被裁」。
     * 框全按视口坐标（与 LOG-SCALE 的 #eventlog 同口径），不在场的一律给 -1。
     */
    public static String logAdvGeometry() {
        if (doc == null || !doc.isActive()) {
            return "open=-1 adv=-1 title=-1 desc=-1 restore=-1 hint=-1 clip=-1";
        }
        Element adv = doc.getElementById("log-adv");
        Element title = doc.getElementById("log-adv-title");
        Element desc = doc.getElementById("log-adv-desc");
        Element restore = doc.getElementById("log-adv-restore");
        Element hint = doc.getElementById("log-adv-hint");
        Element.DOMRect a = boxOf(adv);
        Element.DOMRect t = boxOf(title);
        Element.DOMRect d = boxOf(desc);
        Element.DOMRect r = boxOf(restore);
        Element.DOMRect h = boxOf(hint);
        boolean open = adv != null && adv.getClassList().contains("wb-open");
        return "open=" + (open ? 1 : 0)
                + " adv=" + rectLine(a)
                + " title=" + rectLine(t)
                + " desc=" + rectLine(d)
                + " restore=" + rectLine(r)
                + " hint=" + rectLine(h)
                + " clip=" + (adv == null ? "-1" : clipValue(adv.scrollHeight) + "/" + clipValue(adv.getClientHeight()));
    }

    /**
     * 探针（Item 552）：高级浮层里「落在浮层可视框内」的分类 chip 个数 / 总数。
     * chip 被挤到浮层外面（含被 overflow 裁掉）时 shown 会小于 total，门禁据此判「chip 真的看得到」。
     */
    public static String logAdvChips() {
        if (doc == null || !doc.isActive()) {
            return "shown=-1 total=-1";
        }
        Element adv = doc.getElementById("log-adv");
        Element.DOMRect a = boxOf(adv);
        if (a == null) {
            return "shown=-1 total=-1";
        }
        double ar = a.x + a.width;
        double ab = a.y + a.height;
        int shown = 0;
        int total = 0;
        for (Element chip : doc.getElementsByClassName("wb-log-adv-chip")) {
            Element.DOMRect c = chip == null ? null : chip.getBoundingClientRect();
            if (c == null || c.width <= 0.5d || c.height <= 0.5d) {
                continue;
            }
            total++;
            // 只算「真看得到」：横向在浮层内，且竖向露出 ≥8px（被滚出视口的行不算，
            // 半露的底行算 —— 滚动容器本来就允许边缘裁一点，别把可滚误判成不可见）。
            double visTop = Math.max(c.y, a.y);
            double visBottom = Math.min(c.y + c.height, ab);
            if (c.x >= a.x - 0.5d && c.x + c.width <= ar + 0.5d && visBottom - visTop >= 8.0d) {
                shown++;
            }
        }
        return "shown=" + shown + " total=" + total;
    }

    /**
     * 探针（Item 552）：把高级浮层滚到底，看最后那个 chip 是不是真的露出来（露出≥8px 算可见）。
     * 这条才是「33 类一一对应且可达」的真判据 —— 只证明能滚不够，得证明末尾那个也够得着、
     * 不是被 overflow 吃掉。滚完留在底部（截图正是滚到底的样子，跟判据一致）。
     * last=最后一个 chip 滚到底后落在可视框内的竖向露出量（px，0 表示够不着）。
     */
    public static String logAdvLastChip() {
        if (doc == null || !doc.isActive()) {
            return "last=-1 total=-1";
        }
        Element adv = doc.getElementById("log-adv");
        if (adv == null) {
            return "last=-1 total=-1";
        }
        double limit = Math.max(0.0d, adv.scrollHeight - adv.getClientHeight());
        adv.setScrollTop(limit);
        adv.scrollTop = limit;
        Element.DOMRect r = adv.getBoundingClientRect();
        if (r == null) {
            return "last=-1 total=0";
        }
        double ar = r.x + r.width;
        double ab = r.y + r.height;
        double last = -1.0d;
        int total = 0;
        for (Element chip : doc.getElementsByClassName("wb-log-adv-chip")) {
            Element.DOMRect c = chip == null ? null : chip.getBoundingClientRect();
            if (c == null || c.width <= 0.5d || c.height <= 0.5d) {
                continue;
            }
            total++;
            last = c.y + c.height;
        }
        if (last < 0) {
            return "last=-1 total=" + total;
        }
        double visBottom = Math.min(last, ab);
        return "last=" + clipValue(Math.max(0.0d, visBottom - r.y)) + " total=" + total;
    }

    /**
     * 探针（Item 552）：几何口径的「不裁切」 —— 所有可见行（高>0.5）的底边都不许越过面板底边。
     * 直接比真实框，不依赖 scrollHeight/clientHeight 的 border/padding 口径，堵掉 2~3px 的口子。
     * 返回 slack=面板底 - 最低可见行底（≥0 才算不裁切）、rows=可见行数。
     */
    public static String logFit() {
        if (doc == null || !doc.isActive()) {
            return "slack=-1 rows=-1";
        }
        Element root = doc.getElementById("eventlog");
        Element.DOMRect panel = root == null ? null : root.getBoundingClientRect();
        if (panel == null) {
            return "slack=-1 rows=-1";
        }
        double panelBottom = panel.y + panel.height;
        double lastBottom = Double.NaN;
        int rows = 0;
        for (int i = 0; i < ROWS; i++) {
            Element row = doc.getElementById("row-" + i);
            Element.DOMRect r = row == null ? null : row.getBoundingClientRect();
            if (r == null || r.width <= 0.5d || r.height <= 0.5d) {
                continue;
            }
            rows++;
            double bottom = r.y + r.height;
            if (Double.isNaN(lastBottom) || bottom > lastBottom) {
                lastBottom = bottom;
            }
        }
        if (rows == 0 || Double.isNaN(lastBottom)) {
            return "slack=-1 rows=-1";
        }
        return "slack=" + clipValue(panelBottom - lastBottom) + " rows=" + rows;
    }

    /**
     * Item 552：把高级浮层高度钉到「视口底部 - 浮层顶 - 余量」，并给它一个最小高度。
     * 面板已临时放开裁切（.wb-adv-open），所以浮层能长到视口底部；chip 超出部分由 overflow-y 滚动。
     * 高度用 px 写死（AUI 的 max-height 只吃裸长度，min/calc 不可靠）。
     */
    private static void fitAdvHeight(Element adv, Element panel) {
        if (adv == null) {
            return;
        }
        double[] view = viewport();
        if (view[1] <= 0) {
            return;
        }
        Element.DOMRect panelRect = panel == null ? null : panel.getBoundingClientRect();
        double top = panelRect == null ? 0 : panelRect.y;
        double advTop = top + (EventLogScale.COMPACT_CLASS.equals(appliedScaleClass) ? 12 : 17);
        double bottom = view[1] - 6;
        double height = bottom - advTop;
        // 上限 280px：再大就盖掉半个 HUD，超出内容交给 overflow-y 滚动。
        if (height > 280) {
            height = 280;
        }
        double min = EventLogScale.COMPACT_CLASS.equals(appliedScaleClass) ? 60 : 80;
        if (height < min) {
            height = min;
        }
        adv.getStyle().setProperty("height", String.format(java.util.Locale.ROOT, "%.0fpx", height));
    }

    /**
     * Item 552（D3 返工）：浮层已挪到 #eventlog 外面（body 层级）+ position:fixed，
     * 定位基准是「视口」而不是面板了，所以 left/top 直接按视口写绝对 px：
     * 左边对齐面板左边缘、宽度照抄面板宽，顶边从面板顶下方 17/12px 起，
     * 高度到视口底部 -6，上限仍是 280px。
     */
    private static void fitAdvGeometry(Element adv, Element panel) {
        if (adv == null) {
            return;
        }
        double[] view = viewport();
        if (view[1] <= 0) {
            return;
        }
        Element.DOMRect panelRect = panel == null ? null : panel.getBoundingClientRect();
        double left = panelRect == null ? 6 : panelRect.x;
        double top = panelRect == null ? 0 : panelRect.y;
        double advTop = top + (EventLogScale.COMPACT_CLASS.equals(appliedScaleClass) ? 12 : 17);
        double advWidth = panelRect == null ? 0 : panelRect.width;
        double bottom = view[1] - 6;
        double height = bottom - advTop;
        // 上限 280px：再大就盖掉半个 HUD，超出内容交给 overflow-y 滚动。
        if (height > 280) {
            height = 280;
        }
        double min = EventLogScale.COMPACT_CLASS.equals(appliedScaleClass) ? 60 : 80;
        if (height < min) {
            height = min;
        }
        // 宽度兜一个下限，避免面板宽度读成 0 时浮层压成一条。
        if (advWidth < 120) {
            advWidth = 120;
        }
        adv.getStyle().setProperty("left", String.format(java.util.Locale.ROOT, "%.0fpx", left));
        adv.getStyle().setProperty("top", String.format(java.util.Locale.ROOT, "%.0fpx", advTop));
        adv.getStyle().setProperty("width", String.format(java.util.Locale.ROOT, "%.0fpx", advWidth));
        adv.getStyle().setProperty("height", String.format(java.util.Locale.ROOT, "%.0fpx", height));
        // Item 552：AUI 只在面板自己的盒子内绘制子树，面板不长高，浮层下半截就画不出来。
        // 打开期间把面板高度撑到刚好包住浮层（不超出视口），关掉时还原。
        if (panel != null && panelRect != null) {
            if (Double.isNaN(advPanelPrevHeight)) {
                advPanelPrevHeight = panelRect.height;
            }
            double need = (advTop - top) + height + 6;
            double cap = view[1] - top - 2;
            if (need > cap && cap > 40) {
                need = cap;
            }
            if (need > panelRect.height + 0.5) {
                panel.getStyle().setProperty("height", String.format(java.util.Locale.ROOT, "%.0fpx", need));
            }
        }
    }

    /** 单个元素在视口里的框，取不到给 null。 */
    private static Element.DOMRect boxOf(Element element) {
        if (element == null) {
            return null;
        }
        Element.DOMRect rect = element.getBoundingClientRect();
        return rect == null || rect.width <= 0.5d || rect.height <= 0.5d ? null : rect;
    }

    /** 框打成一格 "x,y,w,h"，取不到给 "n"。 */
    private static String rectLine(Element.DOMRect rect) {
        if (rect == null) {
            return "n";
        }
        return clipValue(rect.x) + "," + clipValue(rect.y) + ","
                + clipValue(rect.width) + "," + clipValue(rect.height);
    }

    private static String clipValue(double v) {
        return v < 0 ? "-1" : String.format(java.util.Locale.ROOT, "%.1f", v);
    }

    /** 只清本地面板：水位线推到见过的最大序号，服务端日志不动。 */
    public static void clearLocal() {
        clearedSeq = highestSeenSeq;
        highlightUntil.clear();
        lastKey = "";
        for (int i = 0; i < ROWS; i++) {
            shownRows[i] = null;
            rowLit[i] = false;
        }
        resetRowFit();
    }

    /** 拆掉文档（离开沙盘 / 日志被关掉）。{@link AuiHud#remove(String)} 也会调它。 */
    public static void detach() {
        if (attached) {
            // 只在「真的挂过」时记一行：hud 关着时本方法每 tick 都会被调到，别刷屏。
            WorldBoxMod.LOGGER.info("worldbox 事件日志面板已拆下（item144：hud 关着，本 tick 不重建）");
        }
        if (doc != null) {
            ApricityUI.removeDocument(PATH);
        }
        doc = null;
        attached = false;
        appliedScaleClass = "";
        dragging = false;
        resizing = false;
        expandPending = false;
        customHeight = null;
        appliedHeight = Double.NaN;
        lastKey = "";
        generation = -1L;
        for (int i = 0; i < ROWS; i++) {
            shownRows[i] = null;
            rowLit[i] = false;
        }
        highlightUntil.clear();
        java.util.Arrays.fill(rowWhere, null);
        resetRowFit();
    }

    /** 日志重建 / 清空后重新量行高、重新收行（padding 与行数都回到默认）。 */
    private static void resetRowFit() {
        appliedPaddingTop = Double.NaN;
        appliedRowCount = -1;
        rowHeightsDirty = true;
        rowFitPending = true;
        java.util.Arrays.fill(rowHeights, 0.0);
        java.util.Arrays.fill(measuredTexts, (String) null);
    }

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
                WorldBoxMod.LOGGER.warn("worldbox 事件日志页面没建出来（{}），面板先不显示", PATH);
            }
            return false;
        }
        appliedScaleClass = "";
        lastKey = "";
        generation = -1L;
        java.util.Arrays.fill(rowWhere, null);
        resetRowFit();
        attached = true;
        WorldBoxMod.LOGGER.info("worldbox 事件日志面板已挂载（{}），本 tick 不再写 body/CSS（item144）", PATH);
        // 页面刚建出来：把已有的旧事件当「见过」，免得一进来 12 行全在闪
        highestSeenSeq = Math.max(highestSeenSeq, newestSeq(SimClientState.snapshot()));
        return true;
    }

    private static long newestSeq(SimSnapshot snapshot) {
        if (snapshot == null || snapshot.events().isEmpty()) {
            return 0L;
        }
        return snapshot.events().get(snapshot.events().size() - 1).seq();
    }

    private static void update(SimSnapshot snapshot) {
        long now = System.currentTimeMillis();

        List<SimSnapshot.EventInfo> all = snapshot.events();
        candidateCount = all.size();
        long newest = newestSeq(snapshot);
        if (newest > highestSeenSeq) {
            for (SimSnapshot.EventInfo event : all) {
                if (event.seq() > highestSeenSeq) {
                    highlightUntil.put(event.seq(), now + HIGHLIGHT_MILLIS);
                }
            }
            highestSeenSeq = newest;
        }
        // 到期的先摘掉，别让这张表无限长
        Iterator<Map.Entry<Long, Long>> it = highlightUntil.entrySet().iterator();
        while (it.hasNext()) {
            if (it.next().getValue() <= now) {
                it.remove();
            }
        }

        // Item 525：先按「战争 / 我的国」筛出候选（最新在前），再按档位决定哪条画成事件行、
        // 哪条折进摘要行（摘要按天分段，同一天的事件必落进同一段，方案 D1）。
        candidates.clear();
        for (int i = all.size() - 1; i >= 0; i--) {
            SimSnapshot.EventInfo event = all.get(i);
            if (event.seq() <= clearedSeq) {
                continue;
            }
            if (!passesFilter(snapshot, event)) {
                continue;
            }
            candidates.add(event);
        }
        // 实体名字典：快照里的国名 + 城名，正文里出现就包「」并给专名下划线（追加 2 / 追加 3）。
        entityNames.clear();
        for (SimSnapshot.PolityInfo polity : snapshot.polities()) {
            if (polity != null && polity.name() != null && EntityNames.hasGeneric(polity.name())) {
                entityNames.add(polity.name());
            }
        }
        for (SimSnapshot.CityInfo city : snapshot.cities()) {
            if (city != null && city.name() != null && EntityNames.hasGeneric(city.name())) {
                entityNames.add(city.name());
            }
        }
        // 档位决定每条显不显示；点开的摘要段按「已显示」重排（一期点开后不再收起）。
        boolean[] shownArr = new boolean[candidates.size()];
        for (int i = 0; i < candidates.size(); i++) {
            shownArr[i] = tier().accepts(candidates.get(i).eventKind());
        }
        if (!openFolds.isEmpty()) {
            for (EventFoldPlan.Row row : EventFoldPlan.plan(itemsOf(candidates, shownArr))) {
                if (row.isFold() && openFolds.contains(foldKey(row.dayFrom(), row.dayTo()))) {
                    for (int j = row.index(); j < row.index() + row.count(); j++) {
                        shownArr[j] = true;
                    }
                }
            }
        }
        List<EventFoldPlan.Row> plan = EventFoldPlan.plan(itemsOf(candidates, shownArr));

        long refresh = doc.getRefreshGeneration();
        if (refresh != generation) {
            generation = refresh; // 资源重载后 DOM 是新的一张白纸
            lastKey = "";
            // DOM 重载 = 新白纸，缓存的「这行是哪座城」也必须作废，否则同文案不再重写
            java.util.Arrays.fill(rowWhere, null);
        }
        // 语言码 + 档位 + 点开段掺进抖键：换语言 / 切档 / 点开摘要时事件序号没变，
        // 不加重画条件就会停在上一画面（item 175）。
        StringBuilder key = new StringBuilder().append(HudText.language()).append('|').append(clearedSeq)
                .append('|').append(filterWar).append('/').append(filterMine)
                .append('|').append(tier().preset().name()).append('/').append(tier().custom())
                .append('|').append(openFolds.size()).append('|');
        for (SimSnapshot.EventInfo event : candidates) {
            key.append(event.seq()).append(':').append(event.kind()).append('|');
        }
        if (!key.toString().equals(lastKey)) {
            lastKey = key.toString();
            setText(doc, "log-title-text", tr("worldbox.log.title"));
            syncChips();
            syncTier();
            for (int i = 0; i < ROWS; i++) {
                EventFoldPlan.Row row = i < plan.size() ? plan.get(i) : null;
                if (row == null) {
                    shownRows[i] = null;
                    rowKind[i] = ROW_EVENT;
                    foldFrom[i] = 0;
                    foldTo[i] = 0;
                    foldCount[i] = 0;
                    setTextRaw(doc, "day-" + i, "");
                    setRichText(doc, "text-" + i, "");
                    rowTexts[i] = "";
                    rowWhere[i] = "";
                    setTextRaw(doc, "where-" + i, "");
                    toggleRow(doc, "row-" + i, false);
                    continue;
                }
                if (row.isFold()) {
                    renderFoldRow(doc, i, row);
                } else {
                    renderEventRow(doc, i, candidates.get(row.index()), snapshot);
                }
            }
            rowHeightsDirty = true;
            rowFitPending = true;
        }

        // 日志挂在左上信息面板下面（顶边 = 26 + 档位高 + 4，hud.css 按预算档位定），
        // 面板高度是内容驱动的，这里每帧按它的包围盒兜一层：万一面板比档位高还高（超长内容），
        // 就用 padding-top 把日志内容顶到面板下方，再按剩余高度收行。
        fitToPanel(doc);

        if (!highlightUntil.isEmpty()) {
            applyHighlight(now);
        }
    }

    /** 一条事件的正文：语言文件里的模板 + 参数。 */
    private static String line(SimSnapshot.EventInfo event) {
        // 语言键参数的翻法三处共用（见 {@link com.yumo233.worldbox.net.EventText}）
        return Component.translatable(event.messageKey(), com.yumo233.worldbox.net.EventText.params(event.params()))
                .getString();
    }

    /**
     * 把一条正文写进 {@code #text-i}：语言模板里的 {@code §6…§r} 颜色码在
     * {@link LogText#parse(String)} 里切段，每段落成一个 {@code <span>}（金色 / 加粗），
     * 不把 {@code §} 原样漏到画面上（AUI 不认颜色码，item 175 阶段二）。
     */
    private static void setRichText(Document document, String id, String raw) {
        Element element = document.getElementById(id);
        if (element == null) {
            return;
        }
        if (raw == null || raw.isEmpty()) {
            // 不带相等判断：旧内容可能是多个 span，getTextContent() 拼起来可能仍是空串。
            element.setTextContent("");
            return;
        }
        if (!LogText.isStyled(raw)) {
            String text = LogText.plain(raw);
            if (!text.equals(element.getTextContent())) {
                element.setTextContent(text);
            }
            return;
        }
        // 有颜色码才拆段；一条日志最多几段，重建比逐段比对便宜。
        element.setTextContent("");
        for (LogText.Segment segment : LogText.parse(raw)) {
            Element span = document.createElement("span");
            Element appended = element.appendChild(span);
            if (appended != null) {
                span = appended;
            }
            StringBuilder style = new StringBuilder();
            String color = LogText.cssColor(segment.colorName());
            if (!color.isEmpty()) {
                style.append("color:").append(color).append(';');
            }
            if (segment.bold()) {
                style.append("font-weight:bold;");
            }
            if (style.length() > 0) {
                span.setAttribute("style", style.toString());
            }
            span.setTextContent(segment.text());
        }
    }

    /**
     * 按日志框的实际高度收日志行数（2026-12-09：日志换到左上信息面板下面）。
     *
     * <p>锚点在 hud.css 里按预算档位定死（{@code left:6px; top:calc(30px + --wb-ov-h)}，
     * 主档 176×106 / 紧凑 176×73 / 窄档 140×44），这里一行都不动位置，只按
     * {@code logRect.height} 从上往下放行；装不下的旧事件直接 {@code display:none}
     * （不是省略号），一行都不画；藏起来的条数写进标题行右边的 "+N" 角标，
     * 可见行数只认 {@link EventLogRows#visible(double[], int, double)} 一个真源，
     * 本类不再兜「最少 N 行」——窄档 44px 装不下 3 行就只画 2 行，剩下的由角标报数。
     *
     * <p>{@code padding-top} 那段是**兜底**：面板内容撑得比档位高还高时才把日志内容下推到
     * 固定默认值（Item 414 起头顶已没有面板需要避让）。</p>
     */
    private static void fitToPanel(Document document) {
        Element log = document.getElementById("eventlog");
        Element title = document.getElementById("log-title");
        if (log == null || title == null) {
            return;
        }
        applySavedPosition();
        Element.DOMRect logRect = log.getBoundingClientRect();
        if (logRect.width <= 0.5 || logRect.height <= 0.5) {
            return;
        }
        // Item 552：按实测面板盒宽高判排版档，给 #eventlog 挂档位 class，排版交给 hud.css 的两档规则。
        // 档位变化时行高要重测，否则下一轮仍按旧档量的行高收行。
        String scaleClass = EventLogScale.classOf(logRect.width, logRect.height);
        if (!scaleClass.equals(appliedScaleClass)) {
            if (!appliedScaleClass.isEmpty()) {
                log.getClassList().remove(appliedScaleClass);
            }
            log.getClassList().add(scaleClass);
            appliedScaleClass = scaleClass;
            rowHeightsDirty = true;
            rowFitPending = true;
        }
        Element.DOMRect titleRect = title.getBoundingClientRect();
        double logTop = logRect.y;
        double logHeight = logRect.height;
        // Item 414：左上旧选择面板退役，日志独占左上锚点（hud.css 的 .wb-log top:50），
        // 头顶再没有要避让的面板，上内边距恒为默认值。
        double padding = DEFAULT_PADDING_TOP;
        if (Math.abs(padding - appliedPaddingTop) > 0.5) {
            appliedPaddingTop = padding;
            log.getStyle().setProperty("padding-top", Math.round(padding) + "px");
        }

        if (rowFitPending) {
            // 内容刚换过、布局还没排：这一 tick 只把所有行放出来（隐藏行不参与布局，量不到真高度），
            // 下一帧排完版再量。这里不写 padding、不量高度、不收行。
            rowFitPending = false;
            for (int i = 0; i < ROWS; i++) {
                if (shownRows[i] != null) {
                    toggleRow(document, "row-" + i, true);
                }
            }
            appliedRowCount = -1;
            return;
        }
        if (rowHeightsDirty) {
            rowHeightsDirty = false;
            boolean waiting = false;
            for (int i = 0; i < ROWS; i++) {
                if (shownRows[i] == null) {
                    rowHeights[i] = 0;
                    measuredTexts[i] = "";
                    continue;
                }
                String text = rowTexts[i] == null ? "" : rowTexts[i];
                if (!text.equals(measuredTexts[i])) {
                    // 正文刚换、这一帧的量到的还是旧版：先按最小行高保守算，下一 tick 再量。
                    waiting = true;
                    rowHeights[i] = MIN_ROW_HEIGHT;
                    measuredTexts[i] = text;
                    continue;
                }
                Element row = document.getElementById("row-" + i);
                double height = row == null ? 0 : row.getBoundingClientRect().height;
                rowHeights[i] = height > 0.5 ? height : MIN_ROW_HEIGHT;
                measuredTexts[i] = text;
            }
            rowHeightsDirty = waiting;
        }

        // 标题那一块占多高不靠 #log-title 的包围盒猜（AUI 里它的量出来是 0，真排版却占 11px），
        // 直接拿第一行离框顶的距离反推：header = row0Top - logTop - padding。
        double header = Math.max(titleRect.height, 0);
        Element firstRow = document.getElementById("row-0");
        if (firstRow != null) {
            Element.DOMRect firstRect = firstRow.getBoundingClientRect();
            if (firstRect.height > 0.5 && firstRect.y > 0) {
                header = Math.max(header, firstRect.y - logTop - padding);
            }
        }
        double available = logHeight - padding - BOTTOM_INSET - header;
        if (available < 0) {
            available = 0;
        }
        // 可见行数只认 EventLogRows 一个真源：行高是实测的，装不下的旧事件整行不画，
        // 不再「再挤也留 3 行」——窄档 44px 就只装得下 2 行，藏掉的交给角标报数。
        int filled = 0;
        while (filled < ROWS && shownRows[filled] != null) {
            filled++;
        }
        int fit = EventLogRows.visible(rowHeights, filled, available);
        int visible = EventLogFold.visible(fit, customRows != null);
        if (visible != appliedRowCount) {
            appliedRowCount = visible;
            int seen = 0;
            for (int i = 0; i < ROWS; i++) {
                if (shownRows[i] == null) {
                    toggleRow(document, "row-" + i, false);
                    continue;
                }
                seen++;
                toggleRow(document, "row-" + i, seen <= visible);
            }
        }
        // 展开后之前 display:none 的行可能只按 11px 兜底量过：量高轮把行放出来后
        // 若仍装不下 12 行，就按实测行高继续补高，直到全露出或触到视口上限。
        if (expandPending) {
            if (customRows == null || customRows < EventLogFold.EXPANDED_ROWS
                    || visible >= Math.min(ROWS, filled)) {
                expandPending = false;
            } else {
                double[] view = viewport();
                double cap = EventLogDrag.maxHeight(view[1] - logTop, MIN_ROW_HEIGHT, RESIZE_CHROME);
                double needed = EventLogFold.heightForRows(rowHeights, ROWS, MIN_ROW_HEIGHT,
                        padding + BOTTOM_INSET + header + 1.0);
                double next = Math.min(Math.max(needed, logHeight), cap);
                if (next > logHeight + 0.5) {
                    customHeight = next;
                    applyHeight(log, next);
                    savePosition();
                    return;
                }
                expandPending = false;
            }
        }
        // "+N" 角标：藏起来的条数（含水位线以下的旧事件）。一行都不画不等于丢掉，
        // 把数量报出来，玩家才知道日志框外面还压着多少条。
        int hidden = EventLogRows.hidden(candidateCount, visible);
        // 已经展开到 12 行后不再显示 "+N"：上限就是 12 行，留着按钮也没有下一步可点。
        int badge = foldExpanded() ? 0 : hidden;
        if (badge != appliedHiddenCount) {
            appliedHiddenCount = badge;
            setTextRaw(document, MORE_ID, badge > 0 ? "+" + badge : "");
            Element more = document.getElementById(MORE_ID);
            if (more != null) {
                if (badge > 0) {
                    more.getClassList().add("wb-log-more");
                } else {
                    more.getClassList().remove("wb-log-more");
                }
            }
        }
    }

    private static void applyHighlight(long now) {
        if (doc == null) {
            return;
        }
        for (int i = 0; i < ROWS; i++) {
            SimSnapshot.EventInfo event = shownRows[i];
            Long until = event == null ? null : highlightUntil.get(event.seq());
            boolean lit = until != null && now < until;
            if (lit == rowLit[i]) {
                continue;
            }
            rowLit[i] = lit;
            Element row = doc.getElementById("row-" + i);
            if (row == null) {
                continue;
            }
            if (lit) {
                row.getClassList().add("wb-log-new");
            } else {
                row.getClassList().remove("wb-log-new");
            }
        }
    }

    // ------------------------------------------------------------------
    // 过滤 / 城名国名 / 点击行飞镜头（item 296）
    // ------------------------------------------------------------------

    /** 「战争」过滤开着没。 */
    public static boolean filterWar() {
        return filterWar;
    }

    /** 「我的国」过滤开着没。 */
    public static boolean filterMine() {
        return filterMine;
    }

    /** 拨开关：调试命令与面板 chip 点击走同一条路。 */
    public static void setFilter(boolean war, boolean on) {
        if (war) {
            filterWar = on;
        } else {
            filterMine = on;
        }
        lastKey = "";
        syncChips();
    }

    /** Item 552：标题行不再放过滤 chip（只留档位胶囊）；chip DOM 已撤，这里不再刷。 */
    private static void syncChips() {
    }

    /** 当前两个过滤放不放这条事件过去。 */
    private static boolean passesFilter(SimSnapshot snapshot, SimSnapshot.EventInfo event) {
        if (filterWar && !isWarEvent(event)) {
            return false;
        }
        if (filterMine) {
            int mine = myPolityId();
            if (mine <= 0 || (event.polityId() != mine && event.otherPolityId() != mine)) {
                return false;
            }
        }
        return true;
    }

    /** 打仗 / 被抢这一家：战斗、破城、袭城、居民被咬都算。 */
    private static boolean isWarEvent(SimSnapshot.EventInfo event) {
        String key = event.messageKey() == null ? "" : event.messageKey();
        return key.contains("battle") || key.contains("captur") || key.contains("raid")
                || key.contains("creature_killed") || key.contains("war");
    }

    /** 本地玩家自己的王国 id（找不到就是 0）。 */
    public static int myPolityId() {
        Minecraft minecraft = Minecraft.getInstance();
        SimSnapshot snapshot = SimClientState.snapshot();
        if (minecraft.player == null || snapshot == null) {
            return 0;
        }
        String uuid = minecraft.player.getUUID().toString();
        for (SimSnapshot.PolityInfo polity : snapshot.polities()) {
            if (uuid.equalsIgnoreCase(polity.playerUuid())) {
                return polity.id();
            }
        }
        return 0;
    }

    /** 一行左边那句「在哪 / 谁跟谁」：{@code 城名 · 国A 与 国B}（真交手的写「打」）。 */
    private static String whereText(SimSnapshot snapshot, SimSnapshot.EventInfo event) {
        String city = "—";
        if (event.x() != SimEvent.NO_POS && event.z() != SimEvent.NO_POS) {
            SimSnapshot.CityInfo hit = cityAt(snapshot, event.x(), event.z());
            city = hit == null ? tr("worldbox.log.wild") : hit.name();
        }
        String a = participantName(snapshot, event, false);
        String b = participantName(snapshot, event, true);
        if (a != null && b != null) {
            // 结盟 / 停战 / 宣战这些「两家一起出现但没交手」的事，别写成「A 打 B」
            return tr(isFightEvent(event) ? "worldbox.log.where_vs" : "worldbox.log.where_pair", city, a, b);
        }
        if (a != null) {
            return tr("worldbox.log.where_one", city, a);
        }
        if (b != null) {
            return tr("worldbox.log.where_one", city, b);
        }
        return city;
    }

    /**
     * 参战方叫什么：快照里有（还没亡）就用快照，亡了就用事件当时记下的名字。
     *
     * <p>国被消灭后 {@code snapshot.polity(id)} 查不到，以前这里回 {@code null}，调用点又拿城名
     * 顶上 —— 日志于是变成「城名 · 城名 打 国B」。现在按事件种类从参数里取「事件当时」那份名字
     * （{@code SandboxSim} 发射时就把名字塞进 params），实在都没有就报编号：
     * <b>绝不拿城名顶替国名</b>。</p>
     */
    private static String participantName(SimSnapshot snapshot, SimSnapshot.EventInfo event, boolean other) {
        int id = other ? event.otherPolityId() : event.polityId();
        if (id <= 0) {
            return null;
        }
        String live = polityNameAt(snapshot, id);
        if (live != null) {
            return live;
        }
        String kept = keptPolityName(event, other);
        if (kept != null) {
            return kept;
        }
        return tr("worldbox.log.polity_unknown", Integer.toString(id));
    }

    /** 事件参数里那份「事件当时」的国名；下标对齐 {@code SandboxSim} 各处的 emit。 */
    private static String keptPolityName(SimSnapshot.EventInfo event, boolean other) {
        List<String> params = event.params();
        String key = event.messageKey() == null ? "" : event.messageKey();
        int index;
        if (SimEvent.KEY_CITY_CAPTURED.equals(key)) {
            index = other ? 2 : 1;              // 城名, 攻方, 守方
        } else if (SimEvent.KEY_POLITY_DESTROYED.equals(key)) {
            index = other ? 1 : 0;              // 亡国, 拿下它的
        } else if (SimEvent.KEY_WAR_DECLARED.equals(key) || SimEvent.KEY_WAR_ENDED.equals(key)
                || SimEvent.KEY_ALLIANCE_FORMED.equals(key)) {
            index = other ? 1 : 0;              // 甲方, 乙方
        } else if (SimEvent.KEY_CITY_FOUNDED.equals(key)) {
            index = other ? -1 : 1;             // 城名, 所属国
        } else if (SimEvent.KEY_ALLIANCE_LEVEL_UP.equals(key)) {
            index = other ? -1 : 0;             // 国名, 等级
        } else {
            index = -1;                         // 战报这类只带数字，交给编号兜底
        }
        if (index < 0 || index >= params.size()) {
            return null;
        }
        String name = params.get(index);
        return name == null || name.isEmpty() ? null : name;
    }

    /**
     * 哪些事件的「A 与 B」是真交过手：宣战、破城、战报。
     *
     * <p>停战、结盟、建城这类「两家一起出现但没打」的事走中性的 {@code where_pair}，
     * 否则停战日志写着「A 打 B」，读起来像刚打完一仗。</p>
     */
    private static boolean isFightEvent(SimSnapshot.EventInfo event) {
        String key = event.messageKey() == null ? "" : event.messageKey();
        return SimEvent.KEY_WAR_DECLARED.equals(key) || SimEvent.KEY_CITY_CAPTURED.equals(key)
                || SimEvent.KEY_BATTLE.equals(key);
    }

    private static SimSnapshot.CityInfo cityAt(SimSnapshot snapshot, int x, int z) {
        if (snapshot == null) {
            return null;
        }
        for (SimSnapshot.CityInfo city : snapshot.cities()) {
            if (city.x() == x && city.z() == z) {
                return city;
            }
        }
        return null;
    }

    /**
     * 第 {@code row} 行事件的坐标上是不是真有一座城。

     * <p>旷野事件（狼吃羊 / 野兽出现）也带坐标，但那些坐标上没有城，点了也飞不动 ——
     * 门禁要的正是「点一行真飞到那座城」，所以点行前先用这个把带城坐标的行挑出来。
     */
    public static boolean rowHasCity(int row) {
        SimSnapshot snapshot = SimClientState.snapshot();
        SimSnapshot.EventInfo event = rowEvent(row);
        return snapshot != null && event != null && cityAt(snapshot, event.x(), event.z()) != null;
    }

    private static String polityNameAt(SimSnapshot snapshot, int polityId) {
        if (snapshot == null || polityId <= 0) {
            return null;
        }
        SimSnapshot.PolityInfo polity = snapshot.polity(polityId);
        return polity == null ? null : polity.name();
    }

    /** 探针：第 {@code row} 行画的是哪条事件（没有返回 {@code null}）。 */
    public static SimSnapshot.EventInfo rowEvent(int row) {
        return row < 0 || row >= ROWS || rowKind[row] == ROW_FOLD ? null : shownRows[row];
    }

    /** 探针：第 {@code row} 行的正文。 */
    public static String rowText(int row) {
        return row < 0 || row >= ROWS || rowTexts[row] == null ? "" : rowTexts[row];
    }

    /** 探针：第 {@code row} 行左边的城名国名。 */
    public static String rowWhereText(int row) {
        return row < 0 || row >= ROWS || rowWhere[row] == null ? "" : rowWhere[row];
    }

    /** 探针：第 {@code row} 行的矩形（不在场返回 {@code null}）。 */
    public static Element.DOMRect rowBox(int row) {
        if (doc == null || !doc.isActive()) {
            return null;
        }
        Element element = doc.getElementById("row-" + row);
        return element == null ? null : element.getBoundingClientRect();
    }

    /** 探针：chip 的矩形（不在场返回 {@code null}）。 */
    public static Element.DOMRect chipBox(boolean war) {
        if (doc == null || !doc.isActive()) {
            return null;
        }
        Element element = doc.getElementById(war ? "chip-war" : "chip-mine");
        return element == null ? null : element.getBoundingClientRect();
    }

    /** 探针：展开按钮的矩形（不存在或当前没有隐藏行时返回 {@code null}）。 */
    public static Element.DOMRect moreBox() {
        if (doc == null || !doc.isActive()) {
            return null;
        }
        Element element = doc.getElementById(MORE_ID);
        if (element == null || !element.getClassList().contains("wb-log-more")) {
            return null;
        }
        return element.getBoundingClientRect();
    }

    /** 探针：当前是不是展开态（按自适应行高开了 12 行）。 */
    public static boolean foldExpanded() {
        return customRows != null && customRows >= EventLogFold.EXPANDED_ROWS;
    }

    /** 探针：最近一帧真画出来的日志行数。 */
    public static int visibleRowCount() {
        return Math.max(0, appliedRowCount);
    }

    /** 探针：最近一帧报给 "+N" 的隐藏条数。 */
    public static int hiddenRowCount() {
        return Math.max(0, appliedHiddenCount);
    }

    /**
     * 点一下（GUI 坐标）：先认展开按钮、再认两个 chip，最后认 12 行。
     *
     * <p>行点了就飞镜头到那条事件的城：复用 {@code SandboxInputHandler#focusCity}，
     * 相机就是本地玩家，不另写一套移动逻辑。返回 {@code true} 表示这一下被日志面板吃掉。</p>
     */
    public static boolean handleClick(double guiX, double guiY) {
        if (doc == null || !doc.isActive()) {
            return false;
        }
        // 别的界面（背包 / 聊天 / 暂停）开着时，这一一下属于那个界面，日志不许顺手吃掉：
        // 否则点开物品栏再点一下，日志行照样跳一下，像是自己响应了。
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft != null && minecraft.screen != null) {
            return false;
        }
        // 展开按钮排在拖动把手前面：命中 #log-more 就展开，不开始拖日志。
        if (inside(moreBox(), guiX, guiY)) {
            expand();
            return true;
        }
        // Item 552：档位按钮 → 展开/收起下拉；菜单项 → 切档/开高级浮层；菜单开着点外面 → 收起。
        if (inside(tierBox(), guiX, guiY)) {
            advOpen = false;
            tierMenuOpen = !tierMenuOpen;
            syncTier();
            return true;
        }
        // Item 552（D3）：高级浮层开着时，先吃它的点击（还原默认 / 类 chip / 点外面收起）。
        if (advOpen) {
            if (inside(tierItemBox(3), guiX, guiY)) {
                tierMenuOpen = false;
                advOpen = false;
                syncTier();
                return true;
            }
            if (inside(advRestoreBox(), guiX, guiY)) {
                tier().select(tier().preset());
                saveTierText();
                lastKey = "";
                syncTier();
                return true;
            }
            for (SimEventKind kind : SimEventKind.values()) {
                if (inside(advChipBox(kind), guiX, guiY)) {
                    Set<SimEventKind> next = tier().visible();
                    if (!next.remove(kind)) {
                        next.add(kind);
                    }
                    tier().customize(next);
                    saveTierText();
                    lastKey = "";
                    syncTier();
                    return true;
                }
            }
            advOpen = false;
            syncTier();
            return true;
        }
        if (tierMenuOpen) {
            for (int k = 0; k < 4; k++) {
                if (inside(tierItemBox(k), guiX, guiY)) {
                    selectTier(k);
                    return true;
                }
            }
            tierMenuOpen = false;
            syncTier();
            return true;
        }
        for (int i = 0; i < ROWS; i++) {
            if (!inside(rowBox(i), guiX, guiY)) {
                continue;
            }
            clickRow(i);
            return true;
        }
        return false;
    }

    /** 点 "+N"：把面板补高到能装下 12 行实测高度（受视口-60 限制），并落盘记住。 */
    public static boolean expand() {
        if (doc == null || !doc.isActive()) {
            return false;
        }
        Element log = doc.getElementById("eventlog");
        if (log == null) {
            return false;
        }
        Element.DOMRect rect = log.getBoundingClientRect();
        if (rect.width <= 0.5 || rect.height <= 0.5) {
            return false;
        }
        double[] view = viewport();
        if (view[1] <= 0) {
            return false;
        }
        double padding = Double.isNaN(appliedPaddingTop)
                ? DEFAULT_PADDING_TOP
                : Math.max(DEFAULT_PADDING_TOP, appliedPaddingTop);
        double header = measuredHeader(rect, padding);
        double needed = EventLogFold.heightForRows(rowHeights, ROWS, MIN_ROW_HEIGHT,
                padding + BOTTOM_INSET + header + 1.0);
        double cap = EventLogDrag.maxHeight(view[1] - rect.y, MIN_ROW_HEIGHT, RESIZE_CHROME);
        double height = Math.min(Math.max(needed, rect.height), cap);
        height = Math.max(height, EventLogDrag.heightForRows(EventLogDrag.MIN_ROWS, MIN_ROW_HEIGHT, RESIZE_CHROME));
        customRows = EventLogFold.EXPANDED_ROWS;
        customHeight = height;
        expandPending = true;
        applyHeight(log, height);
        savePosition();
        WorldBoxMod.LOGGER.info("[eventlog-fold] expanded=1 rows={} visible={} hidden={} height={} needed={} cap={}",
                customRows, appliedRowCount, appliedHiddenCount, height, needed, cap);
        return true;
    }

    /** 当前标题行占高：AUI 里 #log-title 的包围盒可能为 0，就拿 row-0 距框顶反推。 */
    private static double measuredHeader(Element.DOMRect logRect, double padding) {
        if (doc == null) {
            return RESIZE_CHROME - DEFAULT_PADDING_TOP - BOTTOM_INSET;
        }
        Element title = doc.getElementById("log-title");
        double header = title == null ? 0 : title.getBoundingClientRect().height;
        Element first = doc.getElementById("row-0");
        if (first != null) {
            Element.DOMRect firstRect = first.getBoundingClientRect();
            if (firstRect.height > 0.5 && firstRect.y > 0) {
                header = Math.max(header, firstRect.y - logRect.y - padding);
            }
        }
        if (header <= 0.5) {
            header = RESIZE_CHROME - DEFAULT_PADDING_TOP - BOTTOM_INSET;
        }
        return Math.max(0, header);
    }

    /** 点第 {@code row} 行：飞到那条事件的城。返回有没有飞成。 */
    public static boolean clickRow(int row) {
        if (row >= 0 && row < ROWS && rowKind[row] == ROW_FOLD) {
            toggleFold(row);
            return true;
        }
        SimSnapshot snapshot = SimClientState.snapshot();
        SimSnapshot.EventInfo event = rowEvent(row);
        if (snapshot == null || event == null) {
            return false;
        }
        SimSnapshot.CityInfo city = cityAt(snapshot, event.x(), event.z());
        if (city == null) {
            return false;
        }
        SandboxInputHandler.focusCity(city);
        return true;
    }

    // ---------------------------------------------------------------- Item 525：档位 / 摘要 / 实体名

    /** 档位状态（首次用时从文件读，之后一直用内存这份）。 */
    private static EventFilterState tier() {
        if (!tierLoaded) {
            tierLoaded = true;
            tier = EventFilterState.fromText(readTierText());
        }
        return tier;
    }

    /** 摘要段的落盘键（键 = dayFrom:dayTo）。 */
    private static String foldKey(long from, long to) {
        return from + ":" + to;
    }

    /** 候选 + 显隐 → 折叠计划输入。 */
    private static List<EventFoldPlan.Item> itemsOf(List<SimSnapshot.EventInfo> events, boolean[] shown) {
        List<EventFoldPlan.Item> items = new ArrayList<>(events.size());
        for (int i = 0; i < events.size(); i++) {
            items.add(new EventFoldPlan.Item(events.get(i).day(), shown[i]));
        }
        return items;
    }

    /** 档位按钮上的字对应的语言键。 */
    private static String tierLabelKey(EventTier.Preset preset) {
        switch (preset) {
            case NORMAL:
                return "worldbox.log.tier_normal";
            case ALL:
                return "worldbox.log.tier_all";
            default:
                return "worldbox.log.tier_key";
        }
    }

    /** 刷新档位按钮字 + 菜单展开态 + 菜单里哪一项是当前档。 */
    private static void syncTier() {
        if (doc == null || !doc.isActive()) {
            return;
        }
        setTextRaw(doc, "log-tier-text", tr(tierLabelKey(tier().preset())));
        Element menu = doc.getElementById("log-tier-menu");
        if (menu != null) {
            if (tierMenuOpen) {
                menu.getClassList().add("wb-open");
            } else {
                menu.getClassList().remove("wb-open");
            }
        }
        EventTier.Preset[] presets = EventTier.Preset.values();
        for (int k = 0; k < presets.length; k++) {
            Element item = doc.getElementById("tier-item-" + k);
            if (item == null) {
                continue;
            }
            boolean cur = presets[k] == tier().preset() && !tier().custom();
            if (cur) {
                item.getClassList().add("wb-cur");
            } else {
                item.getClassList().remove("wb-cur");
            }
            setTextRaw(doc, "tier-tick-" + k, cur ? "✓" : "");
            setTextRaw(doc, "tier-name-" + k, tr(tierLabelKey(presets[k])));
            setTextRaw(doc, "tier-sub-" + k, tr("worldbox.log.tier_sub", presets[k].shownKinds()));
        }
        // Item 552（D2/D3）：高级…不再是灰占位，可点开浮层；副标签「逐类调整」。
        Element adv = doc.getElementById("tier-item-3");
        if (adv != null) {
            adv.getClassList().remove("wb-off");
            if (tier().custom()) {
                adv.getClassList().add("wb-cur");
            } else {
                adv.getClassList().remove("wb-cur");
            }
        }
        setTextRaw(doc, "tier-name-3", tr("worldbox.log.tier_adv"));
        setTextRaw(doc, "tier-sub-3", tr("worldbox.log.tier_adv_sub"));
        setTextRaw(doc, "tier-tick-3", "");
        // 浮层开着时跟着刷一遍 chip 点亮态；关着时顺手收起。
        syncAdv();
    }

    /** 摘要行文案：「第 120–125 天 · 14 条杂事 · 点开」。 */
    private static String foldSummary(EventFoldPlan.Row row) {
        String days = row.dayFrom() == row.dayTo()
                ? tr("worldbox.log.fold_day", row.dayFrom())
                : tr("worldbox.log.fold_span", row.dayFrom(), row.dayTo());
        return tr("worldbox.log.fold_summary", days, row.count());
    }

    /** 普通事件行：左「第几天」、中「在哪」、右正文（实体名包「」+ 专名下划线）。 */
    private static void renderEventRow(Document document, int i, SimSnapshot.EventInfo event, SimSnapshot snapshot) {
        shownRows[i] = event;
        rowKind[i] = ROW_EVENT;
        foldFrom[i] = 0;
        foldTo[i] = 0;
        foldCount[i] = 0;
        String body = line(event);
        setTextRaw(document, "day-" + i, "[" + tr("worldbox.log.day_prefix", event.day()) + "]");
        String plainText = writeEntityRichText(document, "text-" + i, body);
        rowUnderline[i] = lastUnderlineCount;
        rowBold[i] = lastBoldCount;
        rowQuote[i] = lastQuoteCount;
        rowNames[i] = lastNameInfo;
        rowTexts[i] = plainText == null ? body : plainText;
        String where = whereText(snapshot, event);
        if (!where.equals(rowWhere[i])) {
            rowWhere[i] = where;
            setTextRaw(document, "where-" + i, where);
        }
        Element evRowEl = document.getElementById("row-" + i);
        if (evRowEl != null) {
            evRowEl.getClassList().remove("wb-log-fold");
        }
        toggleRow(document, "row-" + i, true);
    }

    /**
     * 摘要行：复用同一个 row-N 槽位，正文换成「第 X–Y 天 · N 条杂事 · 点开」，左右两列清空。
     *
     * <p>shownRows[i] 仍指向这段的第一条事件，fitToPanel 那几处「这行填了没」的判断
     * 才继续把摘要行算进去；rowKind[i] = ROW_FOLD 让点击 / 探针走摘要分支。</p>
     */
    private static void renderFoldRow(Document document, int i, EventFoldPlan.Row row) {
        shownRows[i] = candidates.get(row.index());
        rowKind[i] = ROW_FOLD;
        Element foldRowEl = document.getElementById("row-" + i);
        if (foldRowEl != null) {
            foldRowEl.getClassList().add("wb-log-fold");
        }
        foldFrom[i] = row.dayFrom();
        foldTo[i] = row.dayTo();
        foldCount[i] = row.count();
        rowUnderline[i] = 0;
        rowBold[i] = 0;
        rowQuote[i] = 0;
        rowNames[i] = "none";
        String body = foldSummary(row);
        setTextRaw(document, "day-" + i, "");
        setTextRaw(document, "where-" + i, "");
        // Item 552（D1）：折叠摘要条结构化 —— ▸ 天数区间 [计数徽] 杂事 … 点开（cta 右对齐）。
        Element textEl = document.getElementById("text-" + i);
        if (textEl != null) {
            textEl.setTextContent("");
            appendFoldSpan(document, textEl, "wb-fold-caret", "▸");
            String days = row.dayFrom() == row.dayTo()
                    ? tr("worldbox.log.fold_day", row.dayFrom())
                    : tr("worldbox.log.fold_span", row.dayFrom(), row.dayTo());
            appendFoldSpan(document, textEl, "wb-fold-range", days);
            appendFoldSpan(document, textEl, "wb-fold-count", String.valueOf(row.count()));
            appendFoldSpan(document, textEl, "wb-fold-label", tr("worldbox.log.tier_trivial"));
            appendFoldSpan(document, textEl, "wb-fold-cta", tr("worldbox.log.fold_cta"));
        }
        rowTexts[i] = body;
        rowWhere[i] = "";
        toggleRow(document, "row-" + i, true);
    }

    /**
     * 写正文，并把里面出现的实体名包成「」：整个名字加粗，只有专名加下划线。
     * 返回拼好的纯文本（量行高用）；没有实体名命中时退回原来的纯色文本。
     */
    private static String writeEntityRichText(Document document, String id, String raw) {
        lastUnderlineCount = 0;
        lastBoldCount = 0;
        lastQuoteCount = 0;
        lastNameInfo = "none";
        Element element = document.getElementById(id);
        if (element == null) {
            return null;
        }
        if (raw == null || raw.isEmpty()) {
            element.setTextContent("");
            return "";
        }
        List<EventRichText.Run> runs = EventRichText.runs(raw, entityNames);
        for (EventRichText.Run run : runs) {
            if (run.underline()) {
                lastUnderlineCount++;
            }
            if (run.bold()) {
                lastBoldCount++;
            }
        }
        lastQuoteCount = countChar(EventRichText.plain(runs), EventRichText.OPEN);
        lastNameInfo = nameInfo(raw);
        if (runs.isEmpty()) {
            element.setTextContent("");
            return "";
        }
        String plain = EventRichText.plain(runs);
        // 没有实体名命中（plain 与 § 剥离后的原文一致）→ 退回原来的纯色文本，省一次重建。
        if (plain.equals(LogText.plain(raw))) {
            setRichText(document, id, raw);
            return plain;
        }
        element.setTextContent("");
        for (EventRichText.Run run : runs) {
            Element span = document.createElement("span");
            Element appended = element.appendChild(span);
            if (appended != null) {
                span = appended;
            }
            StringBuilder style = new StringBuilder();
            String color = LogText.cssColor(run.colorName());
            if (!color.isEmpty()) {
                style.append("color:").append(color).append(';');
            }
            if (run.bold()) {
                style.append("font-weight:bold;");
            }
            if (run.underline()) {
                style.append("text-decoration:underline;");
            }
            if (style.length() > 0) {
                span.setAttribute("style", style.toString());
            }
            span.setTextContent(run.text());
        }
        return plain;
    }

    /** 点摘要行：把这段盖住的杂事逐条画出来（一期：点开后不再收起）。 */
    private static void toggleFold(int row) {
        if (row < 0 || row >= ROWS || rowKind[row] != ROW_FOLD) {
            return;
        }
        openFolds.add(foldKey(foldFrom[row], foldTo[row]));
        lastKey = "";
    }

    /** 选一档预设（0=要事 1=常规 2=全部）：一键复位，丢掉自定义，落盘记住。3=「高级…」开高级设置浮层。 */
    private static void selectTier(int index) {
        tierMenuOpen = false;
        // Item 552（D3）：点「高级…」开高级设置浮层（不改档位），浮层盖在菜单位上。
        if (index == 3) {
            advOpen = true;
            syncTier();
            return;
        }
        EventTier.Preset[] presets = EventTier.Preset.values();
        if (index < 0 || index >= presets.length) {
            return;
        }
        advOpen = false;
        tier().select(presets[index]);
        openFolds.clear();
        saveTierText();
        lastKey = "";
        syncTier();
    }

    /** Item 552（D1）：往父元素里追加一个带类名的 span。 */
    private static void appendFoldSpan(Document document, Element parent, String className, String text) {
        Element span = document.createElement("span");
        Element appended = parent.appendChild(span);
        if (appended == null) {
            return;
        }
        appended.getClassList().add(className);
        appended.setTextContent(text);
    }

    /** Item 552（D3）：建/刷高级设置浮层（按档分组的类 chips），并切显隐。 */
    private static void syncAdv() {
        if (doc == null || !doc.isActive()) {
            return;
        }
        Element adv = doc.getElementById("log-adv");
        if (adv == null) {
            return;
        }
        advChipKinds.clear();
        advChipEls.clear();
        Element panel = doc.getElementById("eventlog");
        if (!advOpen) {
            adv.getClassList().remove("wb-open");
            if (panel != null && !Double.isNaN(advPanelPrevHeight)) {
                panel.getStyle().setProperty("height", String.format(java.util.Locale.ROOT, "%.0fpx", advPanelPrevHeight));
                advPanelPrevHeight = Double.NaN;
            }
            adv.getClassList().remove(EventLogScale.COMPACT_CLASS);
            if (panel != null) {
                panel.getClassList().remove("wb-adv-open");
            }
            // Item 552 返工：关闭浮层，解除文档抬层，恢复默认文档层序。
            if (doc.body != null) {
                doc.body.getStyle().removeProperty("transform");
            }
            return;
        }
        adv.getClassList().add("wb-open");
        // Item 552 返工：高级浮层是模态浮层，打开时把整个事件日志文档抬到最上层——
        // body 加 translateZ 建立堆叠上下文，避免浮层下半截被下方 god 面板盖住。
        // AUI 的 fixed 定位按视口算（viewportContainingBlockSize 忽略 transform），
        // 纯 Z 变换不改变布局与裁切（affectsXY=false），静态门禁只禁 transform: scale。
        if (doc.body != null) {
            doc.body.getStyle().setProperty("transform", "translateZ(1px)");
        }
        // Item 552：浮层已挪到 body 层，脱离 .wb-log 的祖先选择器；
        // 把面板的档位 class 同步给浮层自己，紧凑档的浮层排版才继续生效。
        if (panel != null && EventLogScale.COMPACT_CLASS != null
                && panel.getClassList().contains(EventLogScale.COMPACT_CLASS)) {
            adv.getClassList().add(EventLogScale.COMPACT_CLASS);
        }
        // Item 552：面板不再裁切，浮层高度按视口算到贴底，chip 才有可视区（不再靠压扁按钮吸收溢出）。
        if (panel != null) {
            panel.getClassList().add("wb-adv-open");
        }
        fitAdvGeometry(adv, panel);
        setTextRaw(doc, "log-adv-title", tr("worldbox.log.adv_title"));
        setTextRaw(doc, "log-adv-desc", tr("worldbox.log.adv_desc"));
        setTextRaw(doc, "log-adv-hint", tr("worldbox.log.adv_hint"));
        setTextRaw(doc, "log-adv-restore", tr("worldbox.log.adv_restore"));
        Element groups = doc.getElementById("log-adv-groups");
        if (groups == null) {
            return;
        }
        groups.setTextContent("");
        Set<SimEventKind> visible = tier().visible();
        String[] labels = {
            tr("worldbox.log.tier_key"), tr("worldbox.log.tier_normal"), tr("worldbox.log.tier_trivial")
        };
        EventTier[] tiers = { EventTier.KEY, EventTier.NORMAL, EventTier.TRIVIAL };
        for (int g = 0; g < labels.length; g++) {
            Element title = doc.createElement("div");
            Element appendedTitle = groups.appendChild(title);
            if (appendedTitle != null) {
                // Item 552 返工：标题必须用块级分组标题类（wb-log-adv-group-title），
                // 旧版误加 wb-log-adv-group（display:flex），标题文本被拆成 flex item
                // 与首个 chip 同行，造成「常规」压在「破城」上的叠字。
                appendedTitle.getClassList().add("wb-log-adv-group-title");
                appendedTitle.setTextContent(labels[g]);
            }
            // 这一档的 chip 放进独立的 flex 容器，标题与 chip 分属不同层，不再叠字。
            Element row = doc.createElement("div");
            Element appendedRow = groups.appendChild(row);
            appendedRow.getClassList().add("wb-log-adv-group");
            for (SimEventKind kind : SimEventKind.values()) {
                if (EventTier.of(kind) != tiers[g]) {
                    continue;
                }
                Element chip = doc.createElement("span");
                Element appendedChip = appendedRow.appendChild(chip);
                if (appendedChip == null) {
                    continue;
                }
                appendedChip.getClassList().add("wb-log-adv-chip");
                appendedChip.getClassList().add(visible.contains(kind) ? "wb-on" : "wb-off");
                appendedChip.setTextContent(tr("worldbox.log.kind." + kind.name()));
                advChipKinds.add(kind);
                advChipEls.add(appendedChip);
            }
        }
    }

    /** Item 552（D3）：高级浮层「还原默认」按钮的矩形。 */
    private static Element.DOMRect advRestoreBox() {
        return rectOf("log-adv-restore");
    }

    /** Item 552（D3）：高级浮层某一类 chip 的矩形。 */
    private static Element.DOMRect advChipBox(SimEventKind kind) {
        for (int i = 0; i < advChipKinds.size(); i++) {
            if (advChipKinds.get(i) == kind) {
                Element el = advChipEls.get(i);
                return el == null ? null : el.getBoundingClientRect();
            }
        }
        return null;
    }

    /** 取一个元素的屏幕矩形，没有就返回 null。 */
    private static Element.DOMRect rectOf(String id) {
        if (doc == null || !doc.isActive()) {
            return null;
        }
        Element element = doc.getElementById(id);
        return element == null ? null : element.getBoundingClientRect();
    }

    /** 档位按钮的矩形。 */
    private static Element.DOMRect tierBox() {
        return rectOf("log-tier");
    }

    /** 第 k 个菜单项的矩形（k = 0..3）。 */
    private static Element.DOMRect tierItemBox(int item) {
        return rectOf("tier-item-" + item);
    }

    /** 读档位落盘。 */
    private static String readTierText() {
        try {
            Path file = FMLPaths.GAMEDIR.get().resolve("apricity").resolve("worldbox").resolve(TIER_FILE);
            return Files.isRegularFile(file) ? Files.readString(file) : null;
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /** 写档位落盘。 */
    private static void saveTierText() {
        try {
            Path file = FMLPaths.GAMEDIR.get().resolve("apricity").resolve("worldbox").resolve(TIER_FILE);
            Files.createDirectories(file.getParent());
            Files.writeString(file, tier().toText());
        } catch (IOException | RuntimeException e) {
            // 落盘失败不影响这一次切档，下次重开回到默认档而已。
        }
    }

    /** 探针：第 {@code row} 行是不是摘要行。 */
    public static boolean rowFold(int row) {
        return row >= 0 && row < ROWS && rowKind[row] == ROW_FOLD;
    }

    /** 探针：摘要行盖住的天区间与条数（{dayFrom, dayTo, count}）。 */
    public static long[] foldRange(int row) {
        return row >= 0 && row < ROWS ? new long[] {foldFrom[row], foldTo[row], foldCount[row]} : new long[3];
    }

    /** 探针：第 {@code row} 行正文里有几段加了专名下划线。 */
    public static int rowUnderlineCount(int row) {
        return row >= 0 && row < ROWS ? rowUnderline[row] : 0;
    }

    /** 探针：第 {@code row} 行正文里有几段加了粗。 */
    public static int rowBoldCount(int row) {
        return row >= 0 && row < ROWS ? rowBold[row] : 0;
    }

    /** 探针：第 {@code row} 行正文里有几对「」。 */
    public static int rowQuoteCount(int row) {
        return row >= 0 && row < ROWS ? rowQuote[row] : 0;
    }

    /** 探针：第 {@code row} 行命中的实体名，格式「名字:专名字数:通名字数」，多个用 ; 隔开。 */
    public static String rowNameInfo(int row) {
        return row >= 0 && row < ROWS ? rowNames[row] : "none";
    }

    /** 探针：当前档位名（KEY / NORMAL / ALL）。 */
    public static String tierPresetName() {
        return tier().preset().name();
    }

    /** 探针 / 调试：直接切一档（KEY / NORMAL / ALL），和点菜单同一条路。 */
    public static void setTierPreset(String name) {
        tier().select(EventTier.Preset.valueOf(name));
        openFolds.clear();
        saveTierText();
        lastKey = "";
    }

    // ---------------------------------------------------------------- Item 372：拖动把手

    /** 拖动把手元素 id（eventlog.html 的 {@code #log-handle}：日志顶端那一条）。 */
    public static final String HANDLE_ID = "log-handle";

    /** 拖过之后记住的位置（GUI 像素左上角）；{@code null} = 还没拖过，走 hud.css 的默认锚点。 */
    private static double[] customPos;
    private static boolean dragging;
    private static double grabDx;
    private static double grabDy;
    private static boolean stateLoaded;
    /** 上一次写进 inline style 的位置：值没变就不重复写，省得每 tick 触发重排。 */
    private static double appliedPosX = Double.NaN;
    private static double appliedPosY = Double.NaN;

    // ------------------------------------------------------------ Item 372 评论 e5002：高度可拖

    /** 底部拖动热区元素 id（eventlog.html 的 {@code #log-resize}）。 */
    public static final String RESIZE_ID = "log-resize";

    /** 自定义行数（>= 3）；{@code null} = 没调过，走 hud.css 的默认高度。 */
    private static Integer customRows;
    /** 拖动/命令确定下来的高度；和行数一起落盘，重开客户端按它精确还原。 */
    private static Double customHeight;
    /** 点开 "+N" 后还在补高/等实测行高，直到 12 行全露出或触到视口上限。 */
    private static boolean expandPending;
    private static boolean resizing;
    private static double resizeStartY;
    private static double resizeStartHeight;
    private static double resizeRowHeight = MIN_ROW_HEIGHT;
    private static double resizeChrome = RESIZE_CHROME;
    private static double resizeAvail = Double.MAX_VALUE;
    /** 上一次写进 inline style 的面板高度；值没变就不重复写。 */
    private static double appliedHeight = Double.NaN;
    /** Item 552：开高级浮层前的面板高度（关掉时还原用）。 */
    private static double advPanelPrevHeight = Double.NaN;

    /** 按住日志顶端把手（GUI 坐标）：命中就开始拖。返回 {@code true} 表示这一下被把手吃掉。 */
    public static boolean beginDrag(double guiX, double guiY) {
        if (doc == null || !doc.isActive()) {
            return false;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft != null && minecraft.screen != null) {
            return false;
        }
        Element handle = doc.getElementById(HANDLE_ID);
        Element.DOMRect head = handle == null ? null : handle.getBoundingClientRect();
        if (!inside(head, guiX, guiY)) {
            return false;
        }
        Element log = doc.getElementById("eventlog");
        Element.DOMRect rect = log == null ? null : log.getBoundingClientRect();
        if (rect == null || rect.width <= 0.5 || rect.height <= 0.5) {
            return false;
        }
        grabDx = guiX - rect.x;
        grabDy = guiY - rect.y;
        dragging = true;
        return true;
    }

    /** 现在是不是正在拖（输入层每帧问它要不要跟手 / 要不要吞松手）。 */
    public static boolean isDragging() {
        return dragging;
    }

    /** 拖动中每帧调一次：日志左上角 = 指针 − 抓点偏移，按视口夹边。 */
    public static boolean moveDrag(double guiX, double guiY) {
        if (!dragging || doc == null || !doc.isActive()) {
            return false;
        }
        Element log = doc.getElementById("eventlog");
        Element.DOMRect rect = log == null ? null : log.getBoundingClientRect();
        if (log == null || rect == null || rect.width <= 0.5 || rect.height <= 0.5) {
            return false;
        }
        double[] view = viewport();
        double[] next = EventLogDrag.follow(guiX, guiY, grabDx, grabDy, rect.width, rect.height, view[0], view[1]);
        customPos = next;
        applyPosition(log, next[0], next[1]);
        return true;
    }

    /** 松手：结束拖动 + 落盘记住。返回之前是不是在拖（给输入层决定要不要吞这一下）。 */
    public static boolean endDrag() {
        if (!dragging) {
            return false;
        }
        dragging = false;
        savePosition();
        return true;
    }

    /** 云端脚本 / 探针：走跟真鼠标同一条状态机（按下 → 4 步移动 → 松手落盘），返回一行读数。 */
    public static String debugDrag(double guiX, double guiY, double dx, double dy) {
        Element.DOMRect before = rootBox();
        if (!beginDrag(guiX, guiY)) {
            return String.format(Locale.ROOT, "logdrag miss 按下=(%.1f,%.1f) 框前=%s 存=%s",
                    guiX, guiY, rectText(before), positionText());
        }
        int steps = 4;
        for (int i = 1; i <= steps; i++) {
            moveDrag(guiX + dx * i / steps, guiY + dy * i / steps);
        }
        endDrag();
        Element.DOMRect after = rootBox();
        return String.format(Locale.ROOT, "logdrag hit 按下=(%.1f,%.1f) 位移=(%.1f,%.1f) 框前=%s 框后=%s 存=%s",
                guiX, guiY, dx, dy, rectText(before), rectText(after), positionText());
    }

    private static String rectText(Element.DOMRect rect) {
        return rect == null ? "null"
                : String.format(Locale.ROOT, "(%.1f,%.1f,%.1fx%.1f)", rect.x, rect.y, rect.width, rect.height);
    }

    private static String positionText() {
        if (customPos == null) {
            if (customRows == null) {
                return "none";
            }
            return "rows=" + customRows
                    + (customHeight == null ? "" : " h=" + Math.round(customHeight));
        }
        return EventLogDrag.format(customPos[0], customPos[1],
                customRows == null ? 0 : customRows, customHeight == null ? 0.0 : customHeight);
    }

    /** 视口 GUI 尺寸；拿不到窗口时给个不夹边的大数。 */
    private static double[] viewport() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null || minecraft.getWindow() == null) {
            return new double[] {Double.MAX_VALUE, Double.MAX_VALUE};
        }
        return new double[] {
                minecraft.getWindow().getGuiScaledWidth(),
                minecraft.getWindow().getGuiScaledHeight()
        };
    }

    /** 把记住的位置与行数写进 inline style；每 tick 调一次，视口变了自动重新夹边。 */
    private static void applySavedPosition() {
        if (doc == null || !doc.isActive()) {
            return;
        }
        if (!stateLoaded) {
            stateLoaded = true;
            customPos = loadPosition();
            customRows = loadRows();
            customHeight = loadHeight();
            expandPending = customRows != null && customRows >= EventLogFold.EXPANDED_ROWS;
        }
        applySavedHeight();
        if (customPos == null) {
            return;
        }
        Element log = doc.getElementById("eventlog");
        if (log == null) {
            return;
        }
        Element.DOMRect rect = log.getBoundingClientRect();
        if (rect.width <= 0.5 || rect.height <= 0.5) {
            return;
        }
        double[] view = viewport();
        // 刚重开时样式/布局还没落定，日志可能被量成一整屏宽（甚至视口都是 0），
        // 这时候夹边会把记住的 x 夹成 0，所以布局没稳定前先不夹、也不回写。
        if (view[0] <= 0 || view[1] <= 0 || rect.width > view[0] || rect.height > view[1]) {
            return;
        }
        // 夹边只决定这一帧画在哪儿，别覆盖记住的位置：下次视口大了还能回到原位。
        double x = EventLogDrag.clampX(customPos[0], rect.width, view[0]);
        double y = EventLogDrag.clampY(customPos[1], rect.height, view[1]);
        applyPosition(log, x, y);
    }

    private static void applyPosition(Element log, double x, double y) {
        if (x == appliedPosX && y == appliedPosY) {
            return;
        }
        appliedPosX = x;
        appliedPosY = y;
        log.getStyle().setProperty("left", EventLogDrag.css(x));
        log.getStyle().setProperty("top", EventLogDrag.css(y));
    }

    // ------------------------------------------------------------- Item 372 评论 e5002：高度可拖

    /** 按住底部 8px 热区（GUI 坐标）开始拖高度：命中就开始，行数取整、夹边。 */
    public static boolean beginResize(double guiX, double guiY) {
        if (doc == null || !doc.isActive()) {
            return false;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft != null && minecraft.screen != null) {
            return false;
        }
        Element handle = doc.getElementById(RESIZE_ID);
        Element.DOMRect head = handle == null ? null : handle.getBoundingClientRect();
        if (!inside(head, guiX, guiY)) {
            return false;
        }
        Element log = doc.getElementById("eventlog");
        Element.DOMRect rect = log == null ? null : log.getBoundingClientRect();
        if (rect == null || rect.width <= 0.5 || rect.height <= 0.5) {
            return false;
        }
        // 行数 → 高度用固定基准行高（单行 11px）：量当前 row-0 会因换行时高时低，重开后行数对不上。
        resizeRowHeight = MIN_ROW_HEIGHT;
        // 上限按「面板顶到视口底」算：底边留 60px，面板不会被拖出屏幕。
        resizeAvail = viewport()[1] - rect.y;
        resizeStartY = guiY;
        resizeStartHeight = rect.height;
        resizing = true;
        return true;
    }

    /** 现在是不是正在拖高度（输入层每帧问它要不要吞跟手 / 松手）。 */
    public static boolean isResizing() {
        return resizing;
    }

    /** 拖动中每帧调一次：高度 = 起始高度 + 指针位移，吸附到整数行，夹到 [3 行, 视口-60]。 */
    public static boolean moveResize(double guiY) {
        if (!resizing || doc == null || !doc.isActive()) {
            return false;
        }
        Element log = doc.getElementById("eventlog");
        Element.DOMRect rect = log == null ? null : log.getBoundingClientRect();
        if (log == null || rect == null || rect.width <= 0.5 || rect.height <= 0.5) {
            return false;
        }
        double[] view = viewport();
        if (view[0] <= 0 || view[1] <= 0) {
            return false;
        }
        double target = resizeStartHeight + (guiY - resizeStartY);
        int rows = EventLogDrag.rowsForHeight(target, resizeRowHeight, resizeChrome);
        rows = Math.max(EventLogDrag.MIN_ROWS,
                Math.min(rows, EventLogDrag.maxRows(resizeAvail, resizeRowHeight, resizeChrome)));
        customRows = rows;
        double height = EventLogDrag.heightForRows(rows, resizeRowHeight, resizeChrome);
        customHeight = height;
        applyHeight(log, height);
        return true;
    }

    /** 松手：结束拖动 + 落盘（位置与行数一起）。返回之前是不是在拖。 */
    public static boolean endResize() {
        if (!resizing) {
            return false;
        }
        resizing = false;
        savePosition();
        WorldBoxMod.LOGGER.info("[eventlog-resize] 结束 rows={} height={} avail={} startH={} startY={} rowH={} chrome={}",
                customRows, Double.isNaN(appliedHeight) ? -1.0 : appliedHeight,
                resizeAvail, resizeStartHeight, resizeStartY, resizeRowHeight, resizeChrome);
        return true;
    }

    /** 把行数换算成高度写进 inline style；行数变化时让下一 tick 重新收行。 */
    private static void applyHeight(Element log, double height) {
        if (Math.abs(height - appliedHeight) < 0.5) {
            return;
        }
        appliedHeight = height;
        log.getStyle().setProperty("height", EventLogDrag.css(height));
        // 行高是实测的，面板变高/变矮后必须重新量行、重新收行：复用现成的行布局流程。
        rowFitPending = true;
        rowHeightsDirty = true;
        appliedRowCount = -1;
    }

    /** 把记住的行数写回 inline style（每 tick 调一次，视口变了重新夹边）。 */
    private static void applySavedHeight() {
        if (customRows == null) {
            return;
        }
        Element log = doc.getElementById("eventlog");
        if (log == null) {
            return;
        }
        Element.DOMRect rect = log.getBoundingClientRect();
        if (rect.width <= 0.5 || rect.height <= 0.5) {
            return;
        }
        double[] view = viewport();
        if (view[0] <= 0 || view[1] <= 0) {
            return;
        }
        // 行数与高度的换算统一用基准行高；展开态的高度是按实测行高算出的非整数倍，
        // 重开时原样保留，别再按 11px 吸附把 12 行高度吸掉。
        double rowHeight = MIN_ROW_HEIGHT;
        double chrome = RESIZE_CHROME;
        double raw = customHeight != null
                ? customHeight
                : EventLogDrag.heightForRows(customRows, rowHeight, chrome);
        double cap = EventLogDrag.maxHeight(view[1] - rect.y, rowHeight, chrome);
        double floor = EventLogDrag.heightForRows(EventLogDrag.MIN_ROWS, rowHeight, chrome);
        double height = raw;
        if (raw > cap + 0.5) {
            height = EventLogDrag.snapHeight(raw, view[1] - rect.y, rowHeight, chrome);
            customRows = EventLogDrag.rowsForHeight(height, rowHeight, chrome);
            customHeight = height;
        } else {
            height = Math.max(floor, raw);
        }
        applyHeight(log, height);
    }

    /** 云端脚本 / 探针：按下底部热区 → 4 步移动 → 松手落盘，返回一行读数。 */
    public static String debugResizeDrag(double guiX, double guiY, double dy) {
        Element.DOMRect before = rootBox();
        if (!beginResize(guiX, guiY)) {
            return String.format(Locale.ROOT, "logresizedrag miss 按下=(%.1f,%.1f) 框前=%s 存=%s",
                    guiX, guiY, rectText(before), positionText());
        }
        int steps = 4;
        for (int i = 1; i <= steps; i++) {
            moveResize(guiY + dy * i / steps);
        }
        endResize();
        Element.DOMRect after = rootBox();
        return String.format(Locale.ROOT, "logresizedrag hit 按下=(%.1f,%.1f) 位移=(0,%.1f) 框前=%s 框后=%s 存=%s",
                guiX, guiY, dy, rectText(before), rectText(after), positionText());
    }

    /** 命令 {@code logresize <rows>}：直接设行数（仍走夹边与落盘），并打一行日志。 */
    public static String debugResize(int rows) {
        Element.DOMRect before = rootBox();
        if (doc == null || !doc.isActive()) {
            return String.format(Locale.ROOT, "logresize miss 行数=%d 框前=%s 存=%s",
                    rows, rectText(before), positionText());
        }
        Element log = doc.getElementById("eventlog");
        Element.DOMRect rect = log == null ? null : log.getBoundingClientRect();
        if (log == null || rect == null || rect.width <= 0.5 || rect.height <= 0.5) {
            return String.format(Locale.ROOT, "logresize miss 行数=%d 框前=%s 存=%s",
                    rows, rectText(before), positionText());
        }
        double[] view = viewport();
        if (view[0] <= 0 || view[1] <= 0) {
            return String.format(Locale.ROOT, "logresize miss 行数=%d 框前=%s 存=%s",
                    rows, rectText(before), positionText());
        }
        double rowHeight = MIN_ROW_HEIGHT;
        double chrome = RESIZE_CHROME;
        int clamped = Math.max(EventLogDrag.MIN_ROWS,
                Math.min(rows, EventLogDrag.maxRows(view[1] - rect.y, rowHeight, chrome)));
        customRows = clamped;
        double height = EventLogDrag.snapHeight(EventLogDrag.heightForRows(clamped, rowHeight, chrome),
                view[1] - rect.y, rowHeight, chrome);
        customRows = EventLogDrag.rowsForHeight(height, rowHeight, chrome);
        customHeight = height;
        applyHeight(log, height);
        savePosition();
        String cmdLine = String.format(Locale.ROOT,
                "logresize rows=%d clamped=%d height=%.1f view=%dx%d rectY=%.1f avail=%.1f cap=%.1f maxRows=%d chrome=%.1f",
                rows, clamped, height, (int) view[0], (int) view[1], rect.y,
                view[1] - rect.y, EventLogDrag.maxHeight(view[1] - rect.y, rowHeight, chrome),
                EventLogDrag.maxRows(view[1] - rect.y, rowHeight, chrome), chrome);
        WorldBoxMod.LOGGER.info("[eventlog-resize] 命令 {}", cmdLine);
        Element.DOMRect after = rootBox();
        return String.format(Locale.ROOT, "logresize hit 行数=%d 框前=%s 框后=%s 存=%s",
                customRows, rectText(before), rectText(after), positionText());
    }

    /** 记住的位置还在不在（fitToPanel 用它决定要不要跑「面板顶下推」那段兜底）。 */
    public static boolean hasCustomPosition() {
        return customPos != null;
    }

    private static Path positionFile() {
        return FMLPaths.GAMEDIR.get().resolve("apricity").resolve("worldbox").resolve(EventLogDrag.FILE);
    }

    private static String readState() {
        try {
            Path file = positionFile();
            if (!Files.isRegularFile(file)) {
                return null;
            }
            return Files.readString(file);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private static double[] loadPosition() {
        String text = readState();
        return text == null ? null : EventLogDrag.parsePosition(text);
    }

    private static Integer loadRows() {
        String text = readState();
        return text == null ? null : EventLogDrag.parseRows(text);
    }

    private static Double loadHeight() {
        String text = readState();
        return text == null ? null : EventLogDrag.parseHeight(text);
    }

    private static void savePosition() {
        if (customPos == null && customRows == null && customHeight == null) {
            return;
        }
        double x;
        double y;
        if (customPos != null) {
            x = customPos[0];
            y = customPos[1];
        } else {
            Element.DOMRect rect = rootBox();
            if (rect == null) {
                return;
            }
            x = rect.x;
            y = rect.y;
        }
        try {
            Path file = positionFile();
            Files.createDirectories(file.getParent());
            Files.writeString(file, EventLogDrag.format(x, y, customRows == null ? 0 : customRows,
                    customHeight == null ? 0.0 : customHeight));
        } catch (IOException | RuntimeException e) {
            // 落盘失败不影响这一次拖动，下次重开回到默认锚点而已。
        }
    }

    private static boolean inside(Element.DOMRect rect, double guiX, double guiY) {
        return rect != null && rect.width > 0 && rect.height > 0
                && guiX >= rect.x && guiX <= rect.x + rect.width
                && guiY >= rect.y && guiY <= rect.y + rect.height;
    }

    private static void toggleRow(Document document, String id, boolean visible) {
        Element row = document.getElementById(id);
        if (row == null) {
            return;
        }
        boolean hidden = row.getClassList().contains("wb-hidden");
        if (visible && hidden) {
            row.getClassList().remove("wb-hidden");
        } else if (!visible && !hidden) {
            row.getClassList().add("wb-hidden");
        }
    }

    private static void setText(Document document, String id, String value) {
        setTextRaw(document, id, value == null || value.isEmpty() ? "-" : value);
    }

    private static void setTextRaw(Document document, String id, String value) {
        Element element = document.getElementById(id);
        if (element == null) {
            return;
        }
        String text = value == null ? "" : value;
        if (!text.equals(element.getTextContent())) {
            element.setTextContent(text);
        }
    }

    private static String tr(String key, Object... args) {
        return Component.translatable(key, args).getString();
    }

    /** 数一段文字里某个字符出现几次（「」成对与嵌套判定用）。 */
    private static int countChar(String text, char c) {
        int n = 0;
        if (text != null) {
            for (int i = 0; i < text.length(); i++) {
                if (text.charAt(i) == c) {
                    n++;
                }
            }
        }
        return n;
    }

    /** 这一行里命中了哪些实体名，按「名字:专名字数:通名字数」拼成读数串（探针 / 门禁用）。 */
    private static String nameInfo(String raw) {
        Set<String> hits = EntityNames.collect(raw, entityNames);
        if (hits.isEmpty()) {
            return "none";
        }
        StringBuilder sb = new StringBuilder();
        for (String name : hits) {
            if (sb.length() > 0) {
                sb.append(";");
            }
            sb.append(name).append(":").append(EntityNames.coreLength(name))
                    .append(":").append(EntityNames.genericLength(name));
        }
        return sb.toString();
    }
}
