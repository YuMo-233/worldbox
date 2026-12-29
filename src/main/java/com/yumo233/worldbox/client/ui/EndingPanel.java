package com.yumo233.worldbox.client.ui;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import com.sighs.apricityui.ApricityUI;
import com.sighs.apricityui.init.Document;
import com.sighs.apricityui.init.Element;
import com.sighs.apricityui.layout.Size;
import com.sighs.apricityui.style.Style;

import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.client.ui.EndingData.ChronicleRow;
import com.yumo233.worldbox.client.ui.EndingData.ScoreRow;
import com.yumo233.worldbox.net.GameUiStatePayload;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sim.SimControl;

/**
 * 终局结算界面（Item 304）：AUI 页 {@code worldbox/hud/ending.html}。
 *
 * <p><b>什么时候显示</b>：对局阶段到 {@link GameUiStatePayload#PHASE_ENDED}，或者夹具在跑
 * （{@link EndingClientState#isPreview()}）。两者都不是就整份文档拆掉 —— 结算界面不该在
 * 中途一直杵着。</p>
 *
 * <p><b>三种形态</b>，由 {@link #write()} 按数据挑一种挂出来，另外两种挂 {@code wb-hidden}：</p>
 * <ol>
 *   <li>空态：手动结束或没有胜者。</li>
 *   <li>末国结算（{@code kind=LAST_POLITY}）—— 胜者 / 最后对手 / 天数。</li>
 *   <li>时限结算（{@code kind=TIME_UP}）—— 榜首分 + 积分榜（{@link EndingRows#scoreboard} 排）。</li>
 * </ol>
 * <p>两种结算都展示本局年表。</p>
 *
 * <p><b>读数</b>：写完 DOM 之后<b>从 DOM 回读</b>再打日志（不拿手里变量打，否则等于自证）。
 * 探针命令见 {@link EndingCommands}。</p>
 */
@OnlyIn(Dist.CLIENT)
public final class EndingPanel {

    /** AUI 页面路径（和 {@code HudResources} 的解压目录对齐）。 */
    public static final String PATH = "worldbox/hud/ending.html";

    private static final String HIDDEN = "wb-hidden";

    /** 结算面板在 CSS 里的落点 / 高度上限（GUI 坐标，与 {@code ending.css} 的 left/right/top/max-height 对齐）。
     * <p>成就提示要靠这两个数算「结算面板下面还剩多少条能塞进一条提示」，所以对外公开。
     * 改了 CSS 这里必须跟着改，否则提示会压到面板或压到快捷栏。</p> */
    public static final int PANEL_TOP = EndingToastBand.PANEL_TOP;
    public static final int PANEL_MAX_HEIGHT = EndingToastBand.PANEL_CEILING;

    /** 再怎么挤也不缩到这么矮（再矮连标题都放不下，不如让提示少挂一条）。 */
    public static final int MIN_PANEL_HEIGHT = EndingToastBand.PANEL_FLOOR;

    /** 这一档视口下面板最多能有多高：算式在 {@link EndingToastBand#panelMaxHeight(int)}（那边可单测）。 */
    public static int maxHeight(int viewportHeight) {
        return EndingToastBand.panelMaxHeight(viewportHeight);
    }

    private static Document doc;
    private static String writtenKey = "";
    private static long generation = -1L;
    private static int retryCooldown;
    private static boolean warned;

    /** 上一次写进年表的行（{@code 天数/事件/政体} 用竖线连）；年表行是动态建的节点，探针只能这么读。 */
    private static String chronicleReading = "";

    /** 胜者仪式块的「展开」时长上限（毫秒，Item 369）。
     *  <p>只动纹章金线宽度 / 字距 / 印面透明度：<b>国名文字第一帧就写全</b>，所以「谁赢了」这条
     *  信息从不被入场动画推迟（docs/ui/design-language.md §5「不得延迟信息出现」），
     *  而 200ms 也正好压在规范给的动效上限上。</p> */
    private static final long REVEAL_MS = 200L;

    /** 这次展开对应的国名文本：换了胜者才重新展开一次，同一胜者重复 tick 不再闪。 */
    private static String revealKey = "";

    /** 展开起算时刻（{@link Util#getMillis()}）。 */
    private static long revealStart;

    /** 展开是否已经收尾（收尾后不再逐 tick 写内联样式）。 */
    private static boolean revealSettled = true;

    /** 展开次数：探针读数，证明仪式真的起了，不是静态摆着。 */
    private static int revealRuns;

    /** 「减少动效」开关（{@code /worldbox ending motion off}）：关掉后直接到终态。 */
    private static boolean motion = true;

    private EndingPanel() {}

    /** 每客户端 tick 调一次（由 {@link EndingHud#tick()} 驱动）。 */
    public static void tick() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || !SandboxDimension.isSandbox(minecraft.level)) {
            detach();
            return;
        }
        GameUiStatePayload ui = GameUiClientState.snapshot();
        boolean ended = ui != null && ui.phase() == GameUiStatePayload.PHASE_ENDED;
        if (!ended && !EndingClientState.isPreview()) {
            detach();
            return;
        }
        if (!ensureDocument()) {
            return;
        }
        long refresh = doc.getRefreshGeneration();
        if (refresh != generation) {
            // 资源重载 / 换语言：DOM 是新的一张白纸，上一轮写的都没了
            generation = refresh;
            writtenKey = "";
        }
        String wanted = contentKey();
        if (!wanted.equals(writtenKey)) {
            writtenKey = wanted;
            write();
        }
        applyLayout();
        tickReveal();
    }

    /**
     * 每 tick 按视口摆一次高度上限。
     *
     * <p>为什么要动高度而不是只动提示：面板下沿到快捷栏上沿之间是提示的地盘，小视口按 256
     * 摆完只剩 22 px —— 三条提示挤不进去。这里把上限收到 {@link #maxHeight(int)}，让面板自己
     * 收一点身子，提示就能整条挂在它下面。写内联值不变就跳过（每 tick 写会白重排一遍）。</p>
     */
    private static void applyLayout() {
        Element root = doc.getElementById("ending");
        if (root == null) {
            return;
        }
        Size size = doc.getViewportSize();
        setInline("ending", "top", PANEL_TOP + "px");
        setInline("ending", "max-height", maxHeight((int) Math.round(size.height())) + "px");
    }

    /** 拆掉文档（离开沙盘 / 结算被清 / HUD 换页时调）。 */
    public static void detach() {
        if (doc != null) {
            ApricityUI.removeDocument(PATH);
        }
        doc = null;
        writtenKey = "";
        generation = -1L;
        retryCooldown = 0;
        warned = false;
        revealKey = "";
        revealStart = 0L;
        revealSettled = true;
    }

    /** 结算界面这会儿画着没（调试 / 截图脚本读）。 */
    public static boolean available() {
        return doc != null && doc.isActive();
    }

    /** 结算、年表和成就共用卷轴，鼠标移出后仍能控制镜头。 */
    public static boolean scrollWheel(double x, double y, double delta) {
        Element.DOMRect box = rootBox();
        if (box == null || box.width <= 0 || box.height <= 0
                || x < box.x || x >= box.x + box.width || y < box.y || y >= box.y + box.height) {
            return false;
        }
        Element page = doc.getElementById("ending");
        page.setScrollTop(EndingRows.scrollTarget(page.getTargetScrollTop(), delta,
                page.scrollHeight, page.getClientHeight()));
        return true;
    }

    private static String contentKey() {
        EndingData data = EndingClientState.ending();
        return generation + "|" + HudText.language() + "|" + EndingClientState.isPreview() + "|"
                + AchievementListPanel.mode() + "|" + EndingClientState.achievements() + "|"
                + (data == null ? "null"
                        : data.kind() + "," + data.day() + "," + data.victorPolityId() + ","
                                + data.victorName() + "," + data.lastRivalPolityId() + ","
                                + data.lastRivalName() + "," + data.topScore() + ","
                                + data.scoreboard().size() + "," + data.scoreboard() + ","
                                + data.chronicle());
    }

    private static boolean ensureDocument() {
        if (doc != null && doc.isActive()) {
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
                WorldBoxMod.LOGGER.warn("worldbox 终局结算页面没建出来（{}），先不显示", PATH);
            }
            return false;
        }
        generation = -1L;
        return true;
    }

    // ---------------------------------------------------------------- 写 DOM

    private static void write() {
        EndingData data = EndingClientState.ending();
        boolean empty = data == null;
        boolean lastPolity = data != null && data.lastPolity();
        boolean timeUp = data != null && data.timeUp();
        boolean known = empty || lastPolity || timeUp;

        show("ending", true);
        show("ending-preview", EndingClientState.isPreview());
        // 角标文案由 Java 填，html 里那个 <translation> 只是兜底：探针读 element 文字时，
        // 没被 Java 写过的 <translation> 读出来是语言键本身（worldbox.ending.preview），
        // 那样「屏幕上写的是不是演示数据」就验不了。
        setText("ending-preview", EndingClientState.isPreview()
                ? HudText.tr("worldbox.ending.preview") : "");
        show("ending-empty", empty || !known);
        show("ending-last", lastPolity);
        show("ending-time", timeUp);
        show("ending-top", timeUp);
        if (timeUp) {
            // AUI 的翻译子节点自带左对齐，表头与数据都用单元格本身绘字。
            for (String column : List.of("rank", "name", "score", "population", "cities")) {
                setText("ending-col-" + column, HudText.tr("worldbox.ending.col." + column));
            }
        }
        show("ending-chronicle", !empty && known);

        // 标题右边挂「末国结算 / 时限到」（不认识的数据不写死，留空）
        setText("ending-kind", lastPolity ? HudText.tr("worldbox.ending.kind.LAST_POLITY")
                : timeUp ? HudText.tr("worldbox.ending.kind.TIME_UP") : "");

        if (empty || !known) {
            // 空态：说清楚「为什么是空的」，别让人以为界面坏了
            setText("ending-empty-main", HudText.tr("worldbox.ending.empty"));
            setText("ending-empty-hint", HudText.tr("worldbox.ending.empty_hint"));
        } else {
            // 连文字一起清掉，避免重载样式时空态与结果同时出现。
            setText("ending-empty-main", "");
            setText("ending-empty-hint", "");
        }
        if (lastPolity) {
            setText("ending-victor", HudText.tr("worldbox.ending.victor", nameOr(data.victorName())));
            setText("ending-rival", HudText.tr("worldbox.ending.rival", nameOr(data.lastRivalName())));
            setText("ending-last-day", HudText.tr("worldbox.ending.day", data.day()));
        }
        if (timeUp) {
            setText("ending-top", HudText.tr("worldbox.ending.top_score", nameOr(data.victorName()), data.topScore()));
            writeScoreRows(EndingRows.scoreboard(data.scoreboard()));
            setText("ending-formula", HudText.tr("worldbox.ending.formula", SimControl.SCORE_PER_CITY));
            int hidden = EndingRows.scoreboardHidden(data.scoreboard());
            show("ending-score-more", hidden > 0);
            setText("ending-score-more", hidden > 0
                    ? HudText.tr("worldbox.ending.score_more", hidden) : "");
        } else {
            // 不是时限到：积分块整块藏着，行也得清掉 —— 藏起来的 DOM 还留着上一次的 5 行，
            // 探针按 wb-end-sdata 数行数，残留就会报出「时限到」才有的一摞行（读数骗人）。
            clearRows("ending-score-rows");
            show("ending-score-more", false);
            setText("ending-top", "");
        }
        if (!empty && known) {
            writeChronicle(data.chronicle());
        } else {
            clearRows("ending-chronicle-rows");
            chronicleReading = "";
        }

        writeAchievements();
        logReadings(empty, lastPolity, timeUp);
    }

    private static void writeAchievements() {
        boolean visible = AchievementListPanel.shouldShow();
        show("ending-achievements", visible);
        Element rows = doc.getElementById("ending-ach-rows");
        if (rows == null || !visible) {
            return;
        }
        rows.setTextContent("");
        setText("ending-ach-title", HudText.tr("worldbox.ach.title") + "  "
                + HudText.tr("worldbox.ach.count", EndingClientState.unlockedCount(), AchievementCatalog.size()));
        for (AchievementCatalog.Entry entry : AchievementCatalog.entries()) {
            AchievementInfo info = EndingClientState.find(entry.id());
            Element line = rows.appendChild(doc.createElement("div"));
            line.getClassList().add("wb-ach-row");
            if (info == null || !info.unlocked()) {
                line.getClassList().add("wb-ach-locked");
            }
            appendCell(line, "wb-ach-name", HudText.tr(entry.nameKey()));
            appendCell(line, "wb-ach-state", AchievementListPanel.stateText(info));
        }
    }

    private static void writeScoreRows(List<ScoreRow> rows) {
        Element box = doc.getElementById("ending-score-rows");
        if (box == null) {
            return;
        }
        box.setTextContent("");
        for (ScoreRow row : rows) {
            Element line = doc.createElement("div");
            line = box.appendChild(line);
            // 两套类名：wb-end-srow 管样式（列头也用它），wb-end-sdata 只给数据行，
            // 读数按 sdata 数，才不会把列头也算成一行数据
            line.getClassList().add("wb-end-srow");
            line.getClassList().add("wb-end-sdata");
            appendCell(line, "wb-end-crank", String.valueOf(row.rank()));
            appendCell(line, "wb-end-cname", nameOr(row.name()));
            appendCell(line, "wb-end-cscore", String.valueOf(row.score()));
            appendCell(line, "wb-end-cpop", String.valueOf(row.population()));
            appendCell(line, "wb-end-ccity", String.valueOf(row.cityCount()));
        }
    }

    private static void writeChronicle(List<ChronicleRow> rows) {
        List<ChronicleRow> kept = EndingRows.chronicle(rows);
        setText("ending-chronicle-title", HudText.tr("worldbox.ending.chronicle",
                EndingRows.chronicleTotal(rows)));
        Element box = doc.getElementById("ending-chronicle-rows");
        List<String> reading = new ArrayList<>();
        if (box != null) {
            box.setTextContent("");
            for (ChronicleRow row : kept) {
                Element line = doc.createElement("div");
                line = box.appendChild(line);
                line.getClassList().add("wb-end-crow");
                // 天数只是数字，不走翻译键（语言无关），也省得「第 137 天」撑爆 44px 的日期列
                appendCell(line, "wb-end-cday", String.valueOf(row.day()));
                // 只写天数 + 政体名的话，读屏的人看不出那行到底发生了什么（建城？被灭？）
                String label = kindLabel(row.kind());
                appendCell(line, "wb-end-ckind", label);
                appendCell(line, "wb-end-ctext", nameOr(row.name()));
                reading.add(row.day() + "/" + label + "/" + nameOr(row.name()));
            }
        }
        chronicleReading = String.join("|", reading);
        show("ending-chronicle-empty", kept.isEmpty());
    }

    /**
     * 年表事件名：按数据里的 kind 走翻译键（{@code worldbox.ending.event.<kind>}）。
     *
     * <p>认不出的 kind 画一个短横，<b>不写原始标识符</b> —— 屏幕上出现 {@code city_founded}
     * 这种下划线串既不像人话，也等于把内部常量漏给玩家。</p>
     */
    private static String kindLabel(String kind) {
        if (kind == null || kind.isBlank()) {
            return HudText.dash();
        }
        String key = "worldbox.ending.event." + kind;
        String text = HudText.tr(key);
        return text == null || text.isBlank() || text.equals(key) ? HudText.dash() : text;
    }

    /** 整块清空（藏起来的容器里别留着上一次的行，读数按行数判）。 */
    private static void clearRows(String id) {
        Element box = doc.getElementById(id);
        if (box != null) {
            box.setTextContent("");
        }
    }

    private static void appendCell(Element parent, String className, String text) {
        Element cell = doc.createElement("span");
        cell = parent.appendChild(cell);
        cell.getClassList().add(className);
        cell.setTextContent(text);
    }

    // ---------------------------------------------------------------- 读数（从 DOM 回读）

    /** 写完 DOM 之后回读关键节点，打一行门禁读数。 */
    private static void logReadings(boolean empty, boolean lastPolity, boolean timeUp) {
        String mode = lastPolity ? EndingData.KIND_LAST_POLITY
                : timeUp ? EndingData.KIND_TIME_UP : "-";
        String emptyShown = isShown("ending-empty") ? "是" : "否";
        int scoreRows = countByClass("wb-end-sdata");
        int chronicleRows = countByClass("wb-end-crow");
        WorldBoxMod.LOGGER.info("[worldbox] 终局结算 显示=是 模式={} 预览={} 空态={} 胜者={} 对手={} 天数={} 积分行={} 年表行={} 文案=[{}]",
                mode, EndingClientState.isPreview() ? "是" : "否", emptyShown,
                readText("ending-victor", ""), readText("ending-rival", ""),
                readText("ending-last-day", ""), scoreRows, chronicleRows,
                empty ? readText("ending-empty-main", "") : readText("ending-victor", ""));
    }

    /**
     * 探针：整份结算界面的读数（{@code /worldbox ending status} 打这一行）。
     *
     * <p>根矩形 + 文字都从 DOM 回读，跟 {@code GodPanel#rectDebug} 同一口径。</p>
     */
    public static String rectDebug() {
        if (doc == null || !doc.isActive()) {
            return "终局结算 来源=无 根rect=(无)";
        }
        Element root = doc.getElementById("ending");
        if (root == null) {
            return "终局结算 来源=AUI 根rect=(无)";
        }
        Element.DOMRect rect = root.getBoundingClientRect();
        Size size = doc.getViewportSize();
        int viewportWidth = (int) Math.round(size.width());
        int viewportHeight = (int) Math.round(size.height());
        EndingData data = EndingClientState.ending();
        return String.format(Locale.ROOT,
                "终局结算 来源=AUI 根rect=(%.1f,%.1f,%.1f,%.1f) 视口=%dx%d 模式=%s 预览=%s 空态=%s 胜者=[%s] 对手=[%s] 天数=[%s] 积分行=%d 年表行=%d 文案=[%s] 成就=[%s] 占位可见=%s 演示标=[%s] 年表=[%s]"
                        + " 纹章=%s 金线宽=%s 胜者字号=%s 胜者色=%s 胜者描边=%s 胜者字距=%s 卷面=%s 展开=%s 展开次数=%d 动效=%s",
                rect == null ? 0.0 : rect.x, rect == null ? 0.0 : rect.y,
                rect == null ? 0.0 : rect.width, rect == null ? 0.0 : rect.height,
                viewportWidth, viewportHeight,
                data == null ? "-" : String.valueOf(data.kind()),
                EndingClientState.isPreview() ? "是" : "否",
                isShown("ending-empty") ? "是" : "否",
                readText("ending-victor", ""), readText("ending-rival", ""),
                readText("ending-last-day", ""),
                countByClass("wb-end-sdata"),
                countByClass("wb-end-crow"),
                readText("ending-empty-main", ""),
                EndingClientState.describeCatalog(),
                isShown("ending-empty") ? "是" : "否",
                readText("ending-preview", ""),
                chronicleReading,
                crestVisible() ? "是" : "否",
                inlineValue("ending-crest-rule-l", "width"),
                computed("ending-victor", "font-size"),
                computed("ending-victor", "color"),
                computed("ending-victor", "text-stroke"),
                computed("ending-victor", "letter-spacing"),
                computed("ending-victor-card", "background-image"),
                revealSettled ? "已收尾" : "展开中",
                revealRuns,
                motion ? "开" : "关");
    }

    // ---------------------------------------------------------------- 胜者仪式块（Item 369）

    /** 减少动效开关（{@code /worldbox ending motion off}）：关掉后展开直接到终态，不逐 tick 走。 */
    public static void setMotion(boolean enabled) {
        motion = enabled;
        if (!enabled) {
            revealSettled = false;
        }
    }

    /** 当前动效开关（命令回执 / 探针读）。 */
    public static boolean motion() {
        return motion;
    }

    /**
     * 每 tick 推一格「展开」：金线由短到长、字距由宽收回、印面渐显。
     *
     * <p>为什么不用 CSS transition：AUI 1.3.2 没有动画系统（{@code ending.css} 顶部注释写死了），
     * 进度只能由 Java 每 tick 写成内联样式；但这里<b>只写几何与透明度</b>，颜色一条都不写 ——
     * 金字 / 金线 / 羊皮卷面全在 {@code ending.css} 的 token 里。</p>
     *
     * <p>「换胜者才重来」：{@link #revealKey} 存当前国名文本，同一胜者重复 tick 不重播，
     * 面板常驻时不会闪。</p>
     */
    private static void tickReveal() {
        EndingData data = EndingClientState.ending();
        if (doc == null || data == null || !data.lastPolity()) {
            revealKey = "";
            revealSettled = true;
            return;
        }
        String name = readText("ending-victor", "");
        if (!name.equals(revealKey)) {
            revealKey = name;
            revealStart = Util.getMillis();
            revealSettled = false;
            revealRuns++;
            paintReveal(0.0d);
            return;
        }
        if (revealSettled) {
            return;
        }
        long elapsed = Util.getMillis() - revealStart;
        double progress = motion
                ? Math.min(1.0d, Math.max(0.0d, elapsed / (double) REVEAL_MS))
                : 1.0d;
        paintReveal(progress);
        if (progress >= 1.0d) {
            revealSettled = true;
        }
    }

    /** 把 {@code progress}（0~1）写成内联样式：金线宽 / 字距 / 印面 opacity。颜色不在这里。 */
    private static void paintReveal(double progress) {
        String rule = Math.round(progress * 64.0d) + "px";
        setInline("ending-crest-rule-l", "width", rule);
        setInline("ending-crest-rule-r", "width", rule);
        setInline("ending-victor", "letter-spacing",
                String.format(Locale.ROOT, "%.1fpx", 2.0d + (1.0d - progress) * 6.0d));
        String seal = String.format(Locale.ROOT, "%.2f", 0.25d + 0.75d * progress);
        setInline("ending-crest-seal", "opacity", seal);
        setInline("ending-crest-inner", "opacity", seal);
    }

    /** 写一条内联样式；值没变就跳过（写一次会作废样式缓存并触发重排）。 */
    private static void setInline(String id, String property, String value) {
        Element element = doc.getElementById(id);
        if (element != null && !value.equals(element.getInlineStylePropertyValue(property))) {
            element.setInlineStyleProperty(property, value);
        }
    }

    /** 探针：纹章那块真的占着像素没（宽度为 0 就是没画出来）。 */
    private static boolean crestVisible() {
        if (doc == null) {
            return false;
        }
        Element crest = doc.getElementById("ending-crest");
        if (crest == null) {
            return false;
        }
        Element.DOMRect rect = crest.getBoundingClientRect();
        return rect != null && rect.width > 0.0d && rect.height > 0.0d;
    }

    /** 探针：读一条内联样式的当前值（没写过返回 {@code -}）。 */
    private static String inlineValue(String id, String property) {
        if (doc == null) {
            return "-";
        }
        Element element = doc.getElementById(id);
        if (element == null) {
            return "-";
        }
        String value = element.getInlineStylePropertyValue(property);
        return value == null || value.isEmpty() ? "-" : value;
    }

    /**
     * 探针：某节点 AUI 真正算出来的样式值 —— {@code var(--wb-color-*)} 已解析成 HEX。
     *
     * <p>这是「配色真的走 token」的运行时证据：门禁拿它跟 {@code ending.css :root} 的 token 值
     * 逐位比，而不是读像素或相信 Java 手里的常量。</p>
     */
    private static String computed(String id, String property) {
        if (doc == null) {
            return "-";
        }
        Element element = doc.getElementById(id);
        if (element == null) {
            return "-";
        }
        Style style = element.getComputedStyle();
        return switch (property) {
            case "font-size" -> style.fontSize;
            case "color" -> style.color;
            case "text-stroke" -> style.textStroke;
            case "letter-spacing" -> style.letterSpacing;
            case "background-image" -> style.backgroundImage;
            case "background-color" -> style.backgroundColor;
            case "border-left" -> style.borderLeft;
            case "opacity" -> style.opacity;
            default -> "-";
        };
    }

    // ---------------------------------------------------------------- 小工具

    private static String nameOr(String name) {
        return name == null || name.isBlank() ? HudText.dash() : name;
    }

    private static void setText(String id, String text) {
        Element el = doc.getElementById(id);
        if (el != null && !text.equals(el.getTextContent())) {
            el.setTextContent(text);
        }
    }

    private static String readText(String id, String fallback) {
        Element el = doc.getElementById(id);
        if (el == null) {
            return fallback;
        }
        String text = el.getTextContent();
        return text == null ? fallback : text;
    }

    /**
     * 显 / 隐一个子块。
     *
     * <p><b>为什么除类表还要写内联 style</b>：AUI 1.3.2 的层叠对「同特异性按先后」不守住 ——
     * {@code .wb-end-empty{display:flex}} 会把 {@code .wb-hidden{display:none}} 顶回去
     * （类表说「藏了」，屏幕照画）。内联样式不参与层叠，与 {@link AchievementToast} 收空行同一招。
     * 显示时把内联 style 清空，回到样式表里的 display。</p>
     */
    private static void show(String id, boolean visible) {
        Element el = doc.getElementById(id);
        if (el == null) {
            return;
        }
        if (visible) {
            el.getClassList().remove(HIDDEN);
            String natural = NATURAL_DISPLAY.get(id);
            el.setAttribute("style", natural == null ? "" : "display:" + natural);
        } else {
            el.getClassList().add(HIDDEN);
            el.setAttribute("style", "display:none;");
        }
    }

    /**
     * 各块「该显示成什么」—— 写内联样式时用，值抄自 {@code ending.css}。
     *
     * <p>为什么不靠「把 style 清空」恢复：AUI 1.3.2 里删掉内联 display 后不保证回到类表那条，
     * 藏过一次再显示就可能一直是 none。干脆每次都写全，看得见 / 看不见都是一条确定的声明。</p>
     */
    private static final java.util.Map<String, String> NATURAL_DISPLAY = java.util.Map.of(
            "ending", "flex",
            "ending-preview", "inline",
            "ending-empty", "flex",
            "ending-last", "block",
            "ending-time", "flex",
            "ending-top", "inline",
            "ending-score-more", "block",
            "ending-chronicle", "flex",
            "ending-achievements", "flex",
            "ending-chronicle-empty", "block");

    /** 数一类节点的个数（{@code getElementsByClassName} 只保证可遍历，不保证是 List）。 */
    private static int countByClass(String className) {
        int count = 0;
        for (Element ignored : doc.getElementsByClassName(className)) {
            count++;
        }
        return count;
    }

    /** 真的画在屏幕上吗：类表 + 内联 display 两处都要看（类表单独读会骗人，见 {@link #show}）。 */
    private static boolean isShown(String id) {
        Element el = doc.getElementById(id);
        if (el == null) {
            return false;
        }
        String style = el.getAttribute("style");
        if (style != null && style.replace(" ", "").toLowerCase(Locale.ROOT).contains("display:none")) {
            return false;
        }
        return !el.getClassList().contains(HIDDEN);
    }

    /** 探针用：结算面板根矩形（不在场返回 {@code null}）。 */
    public static Element.DOMRect rootBox() {
        if (doc == null || !doc.isActive()) {
            return null;
        }
        Element root = doc.getElementById("ending");
        return root == null ? null : root.getBoundingClientRect();
    }

    /** 探针用：本页面视口（宽, 高），拿不到返回 {@code null}。 */
    public static double[] viewport() {
        if (doc == null || !doc.isActive()) {
            return null;
        }
        Size size = doc.getViewportSize();
        return new double[] {size.width(), size.height()};
    }
}
