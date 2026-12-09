package com.yumo233.worldbox.client.ui;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

import com.sighs.apricityui.ApricityUI;
import com.sighs.apricityui.init.Document;
import com.sighs.apricityui.init.Element;

import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.net.LogClearPayload;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sandbox.SandboxDimension;

/**
 * 左侧中部的事件日志面板（item 97；按主人要求从左下角上移，避开聊天面板）。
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

    /** 只清本地面板：水位线推到见过的最大序号，服务端日志不动。 */
    public static void clearLocal() {
        clearedSeq = highestSeenSeq;
        highlightUntil.clear();
        lastKey = "";
        for (int i = 0; i < ROWS; i++) {
            shownRows[i] = null;
            rowLit[i] = false;
        }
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
        lastKey = "";
        generation = -1L;
        for (int i = 0; i < ROWS; i++) {
            shownRows[i] = null;
            rowLit[i] = false;
        }
        highlightUntil.clear();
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
            shown.add(event);
        }

        long refresh = doc.getRefreshGeneration();
        if (refresh != generation) {
            generation = refresh; // 资源重载后 DOM 是新的一张白纸
            lastKey = "";
        }
        // 语言码掺进去抖键：换语言时事件序号没变，不加重画条件就会停在上一语言（item 175）。
        StringBuilder key = new StringBuilder().append(HudText.language()).append('|').append(clearedSeq).append('|');
        for (SimSnapshot.EventInfo event : shown) {
            key.append(event.seq()).append(':').append(event.kind()).append('|');
        }
        if (!key.toString().equals(lastKey)) {
            lastKey = key.toString();
            setText(doc, "log-title", tr("worldbox.log.title"));
            for (int i = 0; i < ROWS; i++) {
                SimSnapshot.EventInfo event = i < shown.size() ? shown.get(i) : null;
                shownRows[i] = event;
                if (event == null) {
                    setTextRaw(doc, "day-" + i, "");
                    setTextRaw(doc, "text-" + i, "");
                    toggleRow(doc, "row-" + i, false);
                } else {
                    setTextRaw(doc, "day-" + i, "[" + tr("worldbox.log.day_prefix", event.day()) + "]");
                    setTextRaw(doc, "text-" + i, line(event));
                    toggleRow(doc, "row-" + i, true);
                }
            }
        }

        if (!highlightUntil.isEmpty()) {
            applyHighlight(now);
        }
    }

    /** 一条事件的正文：语言文件里的模板 + 参数。 */
    private static String line(SimSnapshot.EventInfo event) {
        return Component.translatable(event.messageKey(), event.params().toArray()).getString();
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

    private static void toggleRow(Document document, String id, boolean visible) {
        Element row = document.getElementById(id);
        if (row == null) {
            return;
        }
        if (visible) {
            row.getClassList().remove("wb-hidden");
        } else {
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