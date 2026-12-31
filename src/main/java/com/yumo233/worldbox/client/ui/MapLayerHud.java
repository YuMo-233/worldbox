package com.yumo233.worldbox.client.ui;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import com.sighs.apricityui.ApricityUI;
import com.sighs.apricityui.init.Document;
import com.sighs.apricityui.init.Element;
import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.client.setup.PlacementConfirmHud;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.yumoai.api.AuiPaths;

/**
 * 地图图层的常驻 HUD：一行「当前图层」+（只在联盟档）一张带联盟名的图例。
 *
 * <p>整份页面 {@code worldbox/hud/maplayer.html} 是平面文档，和状态条 / 选中框同一套：
 * 只在没有界面（{@code Minecraft.screen == null}）时画，尺寸口径是 GUI 像素。</p>
 *
 * <p>三条读数是门禁抓的（都在写完 DOM <b>之后从 DOM 回读</b>，不是拿手里那两个变量打日志，
 * 否则判据就成了自证）：</p>
 * <pre>
 * [map-layer] hud=联盟
 * [map-layer] legend=甲乙同盟:#2A6BFF
 * [map-layer] legend name=甲乙同盟 id=1 color=#2A6BFF swatch=yes
 * </pre>
 *
 * <p>图例只在 {@link MapLayerMode#ALLIANCE} 档出现：切走图层时把根元素加回 {@code wb-hidden}
 * 并清空子节点 —— 不清空就会留上一档的残影（{@code getTextContent()} 拼起来可能仍是空串，
 * 所以「有没有内容」不能靠它判，只能主动清）。</p>
 */
public final class MapLayerHud {

    /** AUI 页面路径（和 {@code HudResources} 的解压目录对齐）。 */
    public static final String PATH = "worldbox/hud/maplayer.html";

    private static final String LINE_ID = "wb-maplayer-line";
    private static final String LEGEND_ID = "wb-layer-legend";
    private static final String ROW_CLASS = "wb-legend-row";
    private static final String SWATCH_CLASS = "wb-legend-swatch";
    private static final String NAME_CLASS = "wb-legend-name";
    private static final String LINE_PREVIEW_CLASS = "wb-legend-line-preview";
    private static final String HIDDEN = "wb-hidden";

    /** Item 416：图例默认只留 3 行；多出来的收进 hover 展开的溢出区，并补一行「+N」。 */
    private static final int LEGEND_VISIBLE_ROWS = 3;
    private static final String EXTRA_CLASS = "wb-legend-extra";
    private static final String MORE_CLASS = "wb-legend-more";
    private static final HudReveal LEGEND_REVEAL = new HudReveal();
    private static Element legendExtra;
    private static Element legendMore;
    private static double legendRowHeight = -1.0d;

    private static Document doc;
    /** 上次写进 DOM 的「形态」：变了才重写，省一次重排。 */
    private static String writtenKey = "";
    private static long generation = -1L;
    private static int retryCooldown;
    private static boolean warned;

    private MapLayerHud() {}

    /**
     * 每 tick 刷一次（调用点 {@link AuiHud#tick()}，只有快照非空且 HUD 开着时才会进来）。
     *
     * @param snapshot 客户端那份世界快照；{@code null} 视为「没有世界」，整份文档拆掉
     */
    public static void update(SimSnapshot snapshot) {
        if (snapshot == null || (!snapshot.territory() && MapLayerMode.current() != MapLayerMode.STRATEGIC)) {
            detach();
            return;
        }
        if (!ensureDocument()) {
            return;
        }
        long refresh = doc.getRefreshGeneration();
        if (refresh != generation) {
            // 资源重载 / 换语言：DOM 是新的一张白纸，上一轮写的内容全没了
            generation = refresh;
            writtenKey = "";
        }
        MapLayerMode mode = MapLayerMode.current();
        MapLayerColors colors = MapLayerColors.current(snapshot);
        List<MapLayerLegend.Row> rows = MapLayerLegend.rows(snapshot, colors);
        String label = mode.label();
        String wanted = generation + "|" + label + "|" + rows;
        if (!wanted.equals(writtenKey)) {
            writtenKey = wanted;
            writeLine(label);
            writeLegend(rows);
            logStrategicPoints(snapshot, mode);
        }
        // 展开态每 tick 都要推进（hover 进 / 移出），与「内容变没变」无关。
        updateLegendReveal(rows);
    }

    /** 等王座、选择框、工具箱和通知在同一 tick 完成显隐再读占位。 */
    static void placeLegend() {
        Element root = doc == null || !doc.isActive() ? null : doc.getElementById("maplayer");
        var rect = root == null ? null : EndingHud.toBox(root.getBoundingClientRect());
        if (rect == null) {
            GodPanel.placeNearTools(null, null);
            return;
        }
        var size = doc.getViewportSize();
        var layout = FieldLayout.measure((int) Math.round(size.width()), (int) Math.round(size.height()));
        var nearTools = GodPanel.nearToolsFootprint();
        boolean strategicNear = nearTools != null && MapLayerMode.current() == MapLayerMode.STRATEGIC;
        if (!strategicNear) GodPanel.placeNearTools(null, null);
        var obstacles = legendObstacles(!strategicNear);
        var dock = GodPanel.openDockFootprint();
        if (dock != null) obstacles.add(dock);
        addObstacle(obstacles, EndingPanel.rootBox());
        addObstacle(obstacles, EventLogPanel.rootBox());
        GodPanelLayout.Box slot;
        if (strategicNear) {
            var pair = layout.strategicLegend(rect.w(), rect.h(), nearTools, obstacles);
            GodPanel.placeNearTools(nearTools, pair.tools());
            slot = pair.legend();
        } else {
            slot = layout.legend(rect.w(), rect.h(), obstacles);
        }
        setInline(root, "right", Math.round(layout.width() - slot.right()) + "px");
        setInline(root, "bottom", Math.round(layout.height() - slot.bottom()) + "px");
    }

    private static List<GodPanelLayout.Box> legendObstacles(boolean includeTools) {
        List<GodPanelLayout.Box> obstacles = new ArrayList<>();
        addObstacle(obstacles, PlacementConfirmHud.rootBox());
        addObstacle(obstacles, SelectionPanel.rootBox());
        // 聊天提示条高度随状态和缩放变化，使用当前矩形。
        for (Document page : Document.getAll()) {
            if (page == null || page.isDisposed() || !page.isActive() || !AuiPaths.HUD_PATH.equals(page.getPath())) continue;
            Element hint = page.getElementById("ya-hud-panel");
            if (hint != null) addObstacle(obstacles, hint.getBoundingClientRect());
        }
        addObstacle(obstacles, RoyalHud.activeBox());
        if (includeTools && GodPanel.visible()) {
            Document tools = GodPanel.document();
            for (String id : List.of("god", "god-strip", "god-msg", "god-name")) {
                Element element = tools.getElementById(id);
                if (element != null && !element.getClassList().contains(HIDDEN)) {
                    addObstacle(obstacles, element.getBoundingClientRect());
                }
            }
        }
        return obstacles;
    }

    private static void addObstacle(List<GodPanelLayout.Box> boxes, Element.DOMRect rect) {
        var box = EndingHud.toBox(rect);
        if (box != null) boxes.add(box);
    }

    /** 拆掉整份文档（HUD 关掉、退出沙盘、断开连接时调）。 */
    public static void detach() {
        if (doc != null) {
            ApricityUI.removeDocument(PATH);
        }
        doc = null;
        writtenKey = "";
        generation = -1L;
        retryCooldown = 0;
        warned = false;
        legendExtra = null;
        legendMore = null;
        legendRowHeight = -1.0d;
        LEGEND_REVEAL.snap(false);
    }

    /** 按需建文档；页面还没解压出来时给一段冷却，别每 tick 都试一次。 */
    private static boolean ensureDocument() {
        if (doc != null) {
            return true;
        }
        if (retryCooldown > 0) {
            retryCooldown--;
            return false;
        }
        doc = Document.create(PATH);
        if (doc == null) {
            doc = null;
            retryCooldown = 100;
            if (!warned) {
                warned = true;
                WorldBoxMod.LOGGER.warn("worldbox 地图图层页面没建出来（{}），这一行先不显示", PATH);
            }
            return false;
        }
        return true;
    }

    private static void writeLine(String label) {
        Element line = doc.getElementById(LINE_ID);
        if (line == null) {
            if (!warned) {
                warned = true;
                WorldBoxMod.LOGGER.warn("worldbox 地图图层页面缺 #{}（{}）", LINE_ID, PATH);
            }
            // 空读数就是红：门禁读的是这一行，没字就说明页面上真没那一行。
            WorldBoxMod.LOGGER.info("[map-layer] hud=");
            return;
        }
        if (!label.equals(line.getTextContent())) {
            line.setTextContent(label);
        }
        WorldBoxMod.LOGGER.info("[map-layer] hud={}", line.getTextContent());
    }

    private static void writeLegend(List<MapLayerLegend.Row> rows) {
        Element legend = doc.getElementById(LEGEND_ID);
        if (legend == null) {
            WorldBoxMod.LOGGER.info("[map-layer] legend=");
            return;
        }
        if (rows.isEmpty()) {
            legend.setTextContent("");
            legend.getClassList().add(HIDDEN);
            WorldBoxMod.LOGGER.info("[map-layer] legend=");
            return;
        }
        legend.getClassList().remove(HIDDEN);
        legend.setTextContent("");
        legendExtra = null;
        legendMore = null;
        legendRowHeight = -1.0d;
        appendRowsCapped(doc, legend, rows, LEGEND_VISIBLE_ROWS);
        logLegend(rows);
    }

    /**
     * 把图例名册逐行写进任意一个容器（上帝面板的显示设置栏复用同一套 DOM 口径，不重抄一遍）。
     *
     * <p>行结构与 {@link #logLegend} 的读数口径一致：一行 = 一个色块（战争档再加一个对侧色块）
     * + 名字 + 线型小样本。调用方负责清空容器与显隐，这里只管逐行建。</p>
     */
    public static void appendRows(Document document, Element legend, List<MapLayerLegend.Row> rows) {
        for (MapLayerLegend.Row row : rows) {
            appendOneRow(document, legend, row);
        }
    }

    /** Item 416：图例默认只画前 {@code limit} 行，其余行收进一个高度压 0 的溢出容器，再补一行「+N」。 */
    private static void appendRowsCapped(Document document, Element legend,
                                         List<MapLayerLegend.Row> rows, int limit) {
        Element extra = null;
        for (int i = 0; i < rows.size(); i++) {
            Element target = legend;
            if (i >= limit) {
                if (extra == null) {
                    extra = document.createElement("div");
                    extra = legend.appendChild(extra);
                    extra.getClassList().add(EXTRA_CLASS);
                    legendExtra = extra;
                }
                target = extra;
            }
            appendOneRow(document, target, rows.get(i));
        }
        if (extra != null && rows.size() > limit) {
            Element more = document.createElement("div");
            more = legend.appendChild(more);
            more.getClassList().add(MORE_CLASS);
            more.setTextContent(HudText.tr("worldbox.maplayer.legend.more", rows.size() - limit));
            legendMore = more;
        }
    }

    private static void appendOneRow(Document document, Element legend, MapLayerLegend.Row row) {
        Element item = document.createElement("div");
        item = legend.appendChild(item);
        item.getClassList().add(ROW_CLASS);
        Element swatch = document.createElement("span");
        swatch = item.appendChild(swatch);
        swatch.getClassList().add(SWATCH_CLASS);
        swatch.setAttribute("style", "background:" + MapLayerLegend.hex(row.colorArgb()) + ";");
        if (row.colorArgbB() != 0) {
            // 战争行：第二个色块是交战另一方，DOM 上紧挨着主色块，所以图例上「一对色块」照抄即可。
            Element second = document.createElement("span");
            second = item.appendChild(second);
            second.getClassList().add(SWATCH_CLASS);
            second.setAttribute("style", "background:" + MapLayerLegend.hex(row.colorArgbB()) + ";");
        }
        Element name = document.createElement("span");
        name = item.appendChild(name);
        name.getClassList().add(NAME_CLASS);
        name.setTextContent(row.name());
        // Item 308：线型小样本（色盲辅助的图例侧读数，DOM 上能回读文字）。
        Element preview = document.createElement("span");
        preview = item.appendChild(preview);
        preview.getClassList().add(LINE_PREVIEW_CLASS);
        preview.setAttribute("data-line", row.lineStyle().id());
        // Item 308 评审：图形字符后面跟中文名，图例回读才有可读文本；「无」的图形字符
        // 本来就是空串，保持原样。
        ColorBlindAid.LineStyle style = row.lineStyle();
        preview.setTextContent(style == ColorBlindAid.LineStyle.NONE ? style.glyph()
                : style.glyph() + " " + style.label());
    }

    // ------------------------------------------------------------------ Item 416：图例 hover 展开

    /**
     * 联盟多过 3 个时默认收起；hover 图例才把溢出区展开，长度 {@link HudReveal#DURATION_MS}（≤150ms），
     * {@code /worldbox ui motion off} 时直达终态。溢出区不用 {@code display:none}，高度压 0 ——
     * 溢出行的名字仍留在 DOM 里，{@link #logLegend} 的服务器对账读数不受影响。
     */
    private static void updateLegendReveal(List<MapLayerLegend.Row> rows) {
        if (doc == null || legendExtra == null || rows.size() <= LEGEND_VISIBLE_ROWS) {
            LEGEND_REVEAL.snap(false);
            return;
        }
        Element legend = doc.getElementById(LEGEND_ID);
        if (legend == null || legend.getClassList().contains(HIDDEN)) {
            LEGEND_REVEAL.snap(false);
            return;
        }
        double[] pointer = AuiHud.pointerGui();
        boolean hover = pointer != null && AuiHud.insideRectFor(legend, pointer[0], pointer[1]);
        long now = System.currentTimeMillis();
        double progress = LEGEND_REVEAL.update(hover, now, AuiHud.hudMotionEnabled());
        paintLegendExtra(progress, rows);
    }

    private static void paintLegendExtra(double progress, List<MapLayerLegend.Row> rows) {
        double p = Math.max(0.0d, Math.min(1.0d, progress));
        if (legendRowHeight <= 0.0d) {
            for (Element node : doc.getElementsByClassName(ROW_CLASS)) {
                Element.DOMRect rect = node == null ? null : node.getBoundingClientRect();
                if (rect != null && rect.height > 0.0d) {
                    legendRowHeight = rect.height;
                    break;
                }
            }
            if (legendRowHeight <= 0.0d) {
                legendRowHeight = 16.0d;
            }
        }
        int extraCount = rows.size() - LEGEND_VISIBLE_ROWS;
        double natural = legendRowHeight * Math.max(1, extraCount);
        setInline(legendExtra, "height", oneDecimal(natural * p) + "px");
        setInline(legendExtra, "opacity", clampedProgressText(p));
        if (legendMore != null) {
            setInline(legendMore, "display", p > 0.0005d ? "none" : "block");
        }
    }

    private static void setInline(Element element, String property, String value) {
        if (element == null) {
            return;
        }
        if (value.equals(element.getInlineStylePropertyValue(property))) {
            return;
        }
        element.setInlineStyleProperty(property, value);
    }

    private static String oneDecimal(double value) {
        return String.format(Locale.ROOT, "%.1f", value);
    }

    private static String clampedProgressText(double value) {
        return String.format(Locale.ROOT, "%.2f", Math.max(0.0d, Math.min(1.0d, value)));
    }

    /**
     * Item 373：战略档的逐点读数（门禁按 {@code point=} 行数点）。
     *
     * <p>点和图例同源（{@link MapLayerOverlay#points}），切档那一帧读一次就够。
     */
    private static void logStrategicPoints(SimSnapshot snapshot, MapLayerMode mode) {
        if (mode != MapLayerMode.STRATEGIC) {
            return;
        }
        List<MapLayerOverlay.Point> points = MapLayerOverlay.points(snapshot);
        WorldBoxMod.LOGGER.info("[map-layer] mode=strategic points={}", points.size());
        for (MapLayerOverlay.Point point : points) {
            WorldBoxMod.LOGGER.info("[map-layer] point id={} kind={} name={} x={} z={} value={}",
                    point.cityId(), point.kind().name(), point.name(), point.x(), point.z(), point.value());
        }
    }

    /** 图例读数：先一行汇总（名字 + 色），再逐行从 DOM 回读（名字是页面上真渲染的那段字）。 */
    private static void logLegend(List<MapLayerLegend.Row> rows) {
        StringBuilder summary = new StringBuilder();
        for (MapLayerLegend.Row row : rows) {
            if (summary.length() > 0) {
                summary.append(',');
            }
            summary.append(row.name()).append(':').append(MapLayerLegend.hex(row.colorArgb()));
            if (row.colorArgbB() != 0) {
                summary.append('/').append(MapLayerLegend.hex(row.colorArgbB()));
            }
        }
        WorldBoxMod.LOGGER.info("[map-layer] legend={}", summary);

        List<String> names = new ArrayList<>();
        for (Element node : doc.getElementsByClassName(NAME_CLASS)) {
            names.add(node == null ? "" : node.getTextContent());
        }
        int swatches = 0;
        for (Element node : doc.getElementsByClassName(SWATCH_CLASS)) {
            if (node != null) {
                if (node.getAttribute("style") != null && node.getAttribute("style").contains("background:")) {
                    swatches++;
                }
            }
        }
        // 线型预览块：有图案的行必须真的画出来（数量对不上 = DOM 没照名册建）。
        List<String> previews = new ArrayList<>();
        for (Element node : doc.getElementsByClassName(LINE_PREVIEW_CLASS)) {
            previews.add(node == null ? "" : node.getAttribute("data-line"));
        }
        // 行数与色块数对不上本身就说明 DOM 没照名册建：「只写了名字没画色块」会在这里露出来。
        int lines = Math.max(names.size(), swatches);
        for (int i = 0; i < lines; i++) {
            MapLayerLegend.Row row = i < rows.size() ? rows.get(i) : null;
            WorldBoxMod.LOGGER.info("[map-layer] legend name={} id={} color={} swatch={}",
                    i < names.size() ? names.get(i) : "",
                    row == null ? -1 : row.id(),
                    row == null ? "" : MapLayerLegend.hex(row.colorArgb()),
                    // 名字与色块都按名册顺序追加；单色块行只算一个色块，同一下标就是同一行
                    i < swatches ? "yes" : "no");
            // Item 308：线型字段追加在行尾（前缀与原格式一字不差，老解析器的正则照样命中）。
            MapLayerLegend.Row styleRow = row;
            String previewLine = i < previews.size() ? previews.get(i) : "";
            WorldBoxMod.LOGGER.info("[map-layer] legend-line name={} line={} lineLabel={} preview={}",
                    i < names.size() ? names.get(i) : "",
                    styleRow == null ? ColorBlindAid.LineStyle.NONE.id() : styleRow.lineStyle().id(),
                    styleRow == null ? ColorBlindAid.LineStyle.NONE.label() : styleRow.lineStyle().label(),
                    styleRow != null && styleRow.lineStyle() != ColorBlindAid.LineStyle.NONE
                            && styleRow.lineStyle().id().equals(previewLine) ? "yes" : "no");
        }
    }
}
