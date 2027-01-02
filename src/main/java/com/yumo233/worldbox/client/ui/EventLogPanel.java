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

    /** 上一次写进 DOM 的 "+N" 角标条数（-1 = 还没写过），只在变化时写 DOM。 */
    private static int appliedHiddenCount = -1;
    /**
     * 本 tick 的候选事件总条数，含 {@code /worldbox log clear} 水位线以下的旧事件；
     * {@link #update} 每 tick 填，{@link #fitToPanel} 拿它算角标里的 N。
     */
    private static int candidateCount;
    /** 「战争」过滤（Item 296）：只留打仗 / 被抢这类事件。 */
    private static boolean filterWar;
    /** 「我的国」过滤（Item 296）：只留牵到自己国家的事件。 */
    private static boolean filterMine;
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
        if (snapshot == null || !snapshot.log() || EndingPanel.available()) {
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
        RaidWatch.stop();
        if (attached) {
            // 只在「真的挂过」时记一行：hud 关着时本方法每 tick 都会被调到，别刷屏。
            WorldBoxMod.LOGGER.info("worldbox 事件日志面板已拆下（item144：hud 关着，本 tick 不重建）");
        }
        if (doc != null) {
            ApricityUI.removeDocument(PATH);
        }
        doc = null;
        attached = false;
        dragging = false;
        resizing = false;
        expandPending = false;
        // 高度与行数、位置一起保留，关闭结算后重新按视口夹边。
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

        // 最近的排在上面；清空水位线以下的不要
        List<SimSnapshot.EventInfo> shown = new ArrayList<>(ROWS);
        for (int i = all.size() - 1; i >= 0 && shown.size() < ROWS; i--) {
            SimSnapshot.EventInfo event = all.get(i);
            if (event.seq() <= clearedSeq) {
                continue;
            }
            if (!passesFilter(snapshot, event)) {
                continue;
            }
            shown.add(event);
        }

        long refresh = doc.getRefreshGeneration();
        if (refresh != generation) {
            generation = refresh; // 资源重载后 DOM 是新的一张白纸
            bindRaidWatch();
            lastKey = "";
            // DOM 重载 = 新白纸，缓存的「这行是哪座城」也必须作废，否则同文案不再重写
            java.util.Arrays.fill(rowWhere, null);
        }
        // 语言码掺进去抖键：换语言时事件序号没变，不加重画条件就会停在上一语言（item 175）。
        boolean compact = narrowLog();
        RaidWatch.tick(Minecraft.getInstance(), snapshot.raid());
        String warning = raidTitle(snapshot);
        StringBuilder key = new StringBuilder().append(HudText.language()).append(compact).append(warning).append('|').append(clearedSeq)
                .append('|').append(filterWar).append('/').append(filterMine).append('|');
        for (SimSnapshot.EventInfo event : shown) {
            key.append(event.seq()).append(':').append(event.kind()).append('|');
        }
        if (!key.toString().equals(lastKey)) {
            lastKey = key.toString();
            Element log = doc.getElementById("eventlog");
            if (log != null) {
                if (shown.isEmpty() && warning.isEmpty()) log.getClassList().add("wb-log-empty");
                else log.getClassList().remove("wb-log-empty");
                if (warning.isEmpty()) log.getClassList().remove("wb-log-alert");
                else log.getClassList().add("wb-log-alert");
            }
            toggleRow(doc, "log-raid", !warning.isEmpty());
            setTextRaw(doc, "log-raid", warning);
            setText(doc, "log-title-text", tr(compact ? "worldbox.log.brief" : "worldbox.log.title"));
            syncChips();
            for (int i = 0; i < ROWS; i++) {
                SimSnapshot.EventInfo event = i < shown.size() ? shown.get(i) : null;
                shownRows[i] = event;
                if (event == null) {
                    setTextRaw(doc, "day-" + i, "");
                    setRichText(doc, "text-" + i, "");
                    rowTexts[i] = "";
                    rowWhere[i] = "";
                    setTextRaw(doc, "where-" + i, "");
                    toggleRow(doc, "row-" + i, false);
                } else {
                    String body = line(event);
                    setTextRaw(doc, "day-" + i, compact ? Long.toString(event.day())
                            : tr("worldbox.log.day_prefix", event.day()));
                    // 只压缩常驻战报，悬停详情仍使用包含所属王国的完整事件。
                    String headline = "worldbox.log.city_founded".equals(event.messageKey()) && !event.params().isEmpty()
                            ? tr("worldbox.log.founding_brief", event.params().getFirst()) : body;
                    setRichText(doc, "text-" + i, headline);
                    rowTexts[i] = body;
                    String where = whereText(snapshot, event);
                    if (!where.equals(rowWhere[i])) {
                        rowWhere[i] = where;
                        setTextRaw(doc, "where-" + i, where);
                    }
                    toggleRow(doc, "row-" + i, true);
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

    private static void bindRaidWatch() {
        Element button = doc.getElementById("log-raid");
        if (button == null) return;
        button.addEventListener("keydown", event -> {
            if (!(event instanceof com.sighs.apricityui.event.KeyEvent key) || key.repeat || doc == null
                    || doc.getFocusedElement() != button || !(SetupEnter.isEnter(key.key) || key.keyCode == 32)
                    || button.getClassList().contains("wb-hidden")) return;
            var snapshot = SimClientState.snapshot();
            if (snapshot == null || snapshot.raid() == null) return;
            event.preventDefault();
            RaidWatch.watch(snapshot, true);
        });
    }

    private static String raidTitle(SimSnapshot snapshot) {
        var raid = snapshot.raid();
        if (raid == null) return "";
        if (!RaidWatch.marching(raid)) {
            long days = RaidWatch.warningDays(raid, snapshot.day());
            return days > 0 ? tr("worldbox.log.raid.soon", days) : tr("worldbox.log.raid.city");
        }
        String action = RaidWatch.following(raid) ? "stop" : "follow";
        return tr("worldbox.log.raid." + raid.stage().name().toLowerCase(Locale.ROOT),
                raid.remaining(), tr("worldbox.log.raid." + action));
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
            String color = "gold".equals(segment.colorName()) ? "var(--wb-color-accent-warning)"
                    : LogText.cssColor(segment.colorName());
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
        Element.DOMRect titleRect = title.getBoundingClientRect();
        double logTop = logRect.y;
        double logHeight = logRect.height;
        // Item 414：左上旧选择面板退役，日志独占左上锚点（hud.css 的 .wb-log top:50），
        // 头顶再没有要避让的面板，上内边距恒为默认值。
        double padding = DEFAULT_PADDING_TOP;
        if (Math.abs(padding - appliedPaddingTop) > 0.5) {
            appliedPaddingTop = padding;
            log.setInlineStyleProperty("padding-top", Math.round(padding) + "px");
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
        Element alert = document.getElementById("log-raid");
        if (alert != null && !alert.getClassList().contains("wb-hidden")) {
            var bounds = alert.getBoundingClientRect();
            header = Math.max(header, bounds.y + bounds.height - logTop - padding);
        }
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

    /** chip 的文字与亮灭（只在有文档时写）。 */
    private static boolean narrowLog() {
        Element panel = doc.getElementById("eventlog");
        return panel != null && panel.getBoundingClientRect().width < 206;
    }

    private static void syncChips() {
        if (doc == null || !doc.isActive()) {
            return;
        }
        setTextRaw(doc, "chip-war", tr("worldbox.log.filter_war"));
        setTextRaw(doc, "chip-mine", tr(narrowLog() ? "worldbox.log.own" : "worldbox.log.filter_mine"));
        toggleChip(doc, "chip-war", filterWar);
        toggleChip(doc, "chip-mine", filterMine);
    }

    private static void toggleChip(Document document, String id, boolean on) {
        Element chip = document.getElementById(id);
        if (chip == null) {
            return;
        }
        boolean lit = chip.getClassList().contains("wb-on");
        if (on && !lit) {
            chip.getClassList().add("wb-on");
        } else if (!on && lit) {
            chip.getClassList().remove("wb-on");
        }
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
        // 建城标题已经包含城名。
        if ("worldbox.log.city_founded".equals(event.messageKey())) return "";
        String city = "—";
        if (event.x() != SimEvent.NO_POS && event.z() != SimEvent.NO_POS) {
            SimSnapshot.CityInfo hit = cityAt(snapshot, event.x(), event.z());
            city = hit == null ? tr("worldbox.log.wild") : hit.name();
        }
        if (event.messageKey().startsWith("worldbox.log.creature_") && city.equals(tr("worldbox.log.wild"))) return "";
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
        return row < 0 || row >= ROWS ? null : shownRows[row];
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
        Element alert = doc.getElementById("log-raid");
        if (alert != null && !alert.getClassList().contains("wb-hidden")
                && inside(alert.getBoundingClientRect(), guiX, guiY)) {
            var snapshot = SimClientState.snapshot();
            if (snapshot != null) RaidWatch.watch(snapshot, true);
            return true;
        }
        // 展开按钮排在拖动把手前面：命中 #log-more 就展开，不开始拖日志。
        if (inside(moreBox(), guiX, guiY)) {
            expand();
            return true;
        }
        if (inside(chipBox(true), guiX, guiY)) {
            setFilter(true, !filterWar);
            return true;
        }
        if (inside(chipBox(false), guiX, guiY)) {
            setFilter(false, !filterMine);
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
        SimSnapshot snapshot = SimClientState.snapshot();
        SimSnapshot.EventInfo event = rowEvent(row);
        if (snapshot == null || event == null) {
            return false;
        }
        SimSnapshot.CityInfo city = cityAt(snapshot, event.x(), event.z());
        if (city == null) {
            return false;
        }
        if (RaidWatch.matches(snapshot.raid(), city.id(), event)) RaidWatch.watch(snapshot, false);
        else SandboxInputHandler.focusCity(city);
        return true;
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
                AuiHud.toLayout(minecraft.getWindow().getGuiScaledWidth()),
                AuiHud.toLayout(minecraft.getWindow().getGuiScaledHeight())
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
        log.setInlineStyleProperty("left", EventLogDrag.css(x));
        log.setInlineStyleProperty("top", EventLogDrag.css(y));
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
        log.setInlineStyleProperty("height", EventLogDrag.css(height));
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
}
