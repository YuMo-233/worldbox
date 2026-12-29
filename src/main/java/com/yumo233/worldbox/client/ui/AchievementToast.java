package com.yumo233.worldbox.client.ui;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import com.sighs.apricityui.ApricityUI;
import com.sighs.apricityui.init.Document;
import com.sighs.apricityui.init.Element;
import com.sighs.apricityui.style.Style;
import com.sighs.apricityui.layout.Size;

import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.sandbox.SandboxDimension;

/**
 * 成就提示（Item 304）：AUI 页 {@code worldbox/hud/ach-toast.html}，一行「成就达成：大城」。
 *
 * <p><b>复用的是现有 toast 机制的状态机</b>：{@link CommandReceiptLines} 管队列（最多 3 条）、
 * 寿命（6 秒）和淡出曲线（最后 0.8 秒），本类只负责把「现在该显示什么、什么颜色」画进 AUI
 * 页面。所以寿命 / 挤出 / 淡出这三条规则和左下角命令回执<b>同一份代码</b>，不会两边不一样。</p>
 *
 * <p>为什么不用原版 {@code ToastComponent}：沙盘里 {@code SandboxHud} 每 tick 把原版 toast
 * 全清掉（那是拦新手教程的提示），而且原版 toast 画在 {@code Minecraft.screen == null} 之外
 * 的层里、没有任何 DOM 端点 —— 云端探针读不到。这里一条 DOM 行既能看又能被门禁读到。</p>
 *
 * <p>淡出不靠 CSS 动画（AUI 1.3.2 不支持）：每 tick 按 {@link CommandReceiptLines#alpha}
 * 重算颜色，走 {@link EndingToastStyle} 换成 hex / rgba 内联样式，只有透明度档位变了才写。</p>
 */
@OnlyIn(Dist.CLIENT)
public final class AchievementToast {

    /** AUI 页面路径（和 {@code HudResources} 的解压目录对齐）。 */
    public static final String PATH = "worldbox/hud/ach-toast.html";

    private static final String HIDDEN = "wb-hidden";

    /**
     * 复用命令回执的队列 / 寿命 / 淡出（同一份规则，不另造一套）。
     *
     * <p>跟左下角回执的唯一差别是<b>寿命从露脸起算</b>：小视口只塞得下一行时，第二条得在队里
     * 等着，等的时候不烧寿命 —— 否则它一露脸就该过期了，等于整条提示被吞掉。</p>
     */
    private static final CommandReceiptLines LINES = new CommandReceiptLines(true);

    /** 一条提示占的高度（含行距，读自 854×480 实测 19 + 2）。 */
    private static final int ROW_PITCH = EndingToastBand.ROW_PITCH;

    private static Document doc;
    private static String writtenKey = "";
    private static long generation = -1L;
    private static int retryCooldown;
    private static boolean warned;

    /** 本会话已弹过的成就 id：同一个成就只弹一次（否则同一个解锁会连弹两遍）。 */
    private static final Set<String> TOASTED = new LinkedHashSet<>();

    private AchievementToast() {}

    /**
     * 押一条成就提示；同一成就 id 本会话只弹一次。
     *
     * <p>去重必须按 id、不能按文案：文案是翻译过的展示串，同一个成就换个语言 / 换个前缀就认不出来。
     * 夹具（{@code /worldbox achievements demo}）、真解锁（{@link EndingHud#diffUnlocks()}）、手动
     * {@code /worldbox achievements toast} 三条路都走这里，所以三条路之间也互相去重。</p>
     *
     * @return 真的弹了才 true；已弹过 / id 或文案为空返回 false
     */
    public static boolean pushOnce(String id, String text) {
        if (id == null || id.isBlank() || text == null || text.isBlank()) {
            return false;
        }
        if (!TOASTED.add(id)) {
            WorldBoxMod.LOGGER.info("[worldbox] 成就提示 去重跳过 id={}（本会话已弹过 {} 个）", id, TOASTED.size());
            return false;
        }
        LINES.push(text, true, Util.getMillis());
        WorldBoxMod.LOGGER.info("[worldbox] 成就提示 押入=[{}] id={} 队列={} 已弹={}", text, id,
                LINES.visible(Util.getMillis()).size(), TOASTED.size());
        return true;
    }

    /** 忘掉「已弹过」记录（夹具重新上屏 / 清空时用，等于开一段新会话）。 */
    public static void forgetToasts() {
        TOASTED.clear();
    }

    /** 每客户端 tick 调一次（由 {@link EndingHud#tick()} 驱动）。 */
    public static void tick() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || !SandboxDimension.isSandbox(minecraft.level)) {
            detach();
            return;
        }
        long now = Util.getMillis();
        List<CommandReceiptLines.Line> lines = LINES.visible(now);
        if (lines.isEmpty()) {
            detach();
            return;
        }
        if (!ensureDocument()) {
            return;
        }
        long refresh = doc.getRefreshGeneration();
        if (refresh != generation) {
            generation = refresh;
            writtenKey = "";
        }
        String wanted = contentKey(lines, now);
        if (wanted.equals(writtenKey)) {
            return;
        }
        writtenKey = wanted;
        write(lines, now);
    }

    public static void detach() {
        if (doc != null) {
            ApricityUI.removeDocument(PATH);
        }
        doc = null;
        writtenKey = "";
        generation = -1L;
        retryCooldown = 0;
        warned = false;
    }

    /** 断开连接 / 换存档：队列也清掉（残留的成就提示跨局显示是错的）。 */
    public static void reset() {
        LINES.clear();
        TOASTED.clear();
        detach();
    }

    public static boolean available() {
        return doc != null && doc.isActive();
    }

    /** 现在屏幕上挂几条（探针 / 调试读）。 */
    public static int visibleCount() {
        return LINES.visible(Util.getMillis()).size();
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
                WorldBoxMod.LOGGER.warn("worldbox 成就提示页面没建出来（{}），提示先不显示", PATH);
            }
            return false;
        }
        generation = -1L;
        return true;
    }

    /**
     * 去抖键：文本 + 透明度档位（16 级）+ 语言 + 代数 + <b>视口与槽位</b>。
     *
     * <p>视口必须进键：能挂几行是按视口高算的，改窗口大小以后行数与横向位置都会变，
     * 只比文字的话写完就再也不重排了（撑大窗口后仍只画一行）。</p>
     *
     * <p>横向槽位也要进键：同屏弹窗（建城放置框 / 选中面板 / 成就列表）一进一出，
     * 算出来的左沿会在左右两侧之间跳，行数却可能不变 —— 只比行数就会误复用上一帧的 left。</p>
     */
    private static String contentKey(List<CommandReceiptLines.Line> lines, long now) {
        StringBuilder key = new StringBuilder();
        key.append(generation).append('|').append(HudText.language()).append('|');
        Size size = doc.getViewportSize();
        double[] slot = slot(size);
        key.append((int) Math.round(size.width())).append('x')
                .append((int) Math.round(size.height())).append('|')
                .append(slot == null ? "none"
                        : ((int) slot[0]) + "," + ((int) slot[1])).append('|');
        for (CommandReceiptLines.Line line : lines) {
            key.append(line.text()).append(':')
                    .append(CommandReceiptLines.alpha(now, line) / 16).append(';');
        }
        return key.toString();
    }

    /** 这一帧的提示槽位（左沿 + 行数）；一处都放不下返回 {@code null}。 */
    private static double[] slot(Size size) {
        int vh = (int) Math.round(size.height());
        return EndingHudSlot.toastSlot((int) Math.round(size.width()), vh,
                EndingPanel.PANEL_TOP, EndingPanel.maxHeight(vh), EndingHud.toastBlockers());
    }

    /** 这一行是藏着的吗：类表 + 内联 display 两处都算（类表单独读会骗人）。 */
    private static boolean rowHidden(Element row) {
        if (row == null) {
            return true;
        }
        if (row.getClassList().contains(HIDDEN)) {
            return true;
        }
        String style = row.getAttribute("style");
        return style != null && style.replace(" ", "").toLowerCase(Locale.ROOT).contains("display:none");
    }

    /** 探针 / 让位算式用的视口（提示页不在场返回 {@code null}）。 */
    public static double[] viewport() {
        if (doc == null || !doc.isActive()) {
            return null;
        }
        Size size = doc.getViewportSize();
        return new double[] {size.width(), size.height()};
    }

    /** 探针 / 让位用：提示根矩形（不在场、或槽位放不下整块收起时返回 {@code null}）。 */
    public static Element.DOMRect rootBox() {
        if (doc == null || !doc.isActive()) {
            return null;
        }
        Element root = doc.getElementById("ach-toast");
        if (root == null || root.getClassList().contains(HIDDEN)) {
            return null;
        }
        return root.getBoundingClientRect();
    }

    private static void write(List<CommandReceiptLines.Line> lines, long now) {
        Element root = doc.getElementById("ach-toast");
        if (root == null) {
            WorldBoxMod.LOGGER.warn("worldbox 成就提示页面缺 #ach-toast（{}）", PATH);
            return;
        }
        double[] slot = slot(doc.getViewportSize());
        if (slot == null) {
            // 同屏弹窗把这条带子整块占了（640×360 + 建城放置框就是这一档）：宁可不画也不叠着画。
            root.getClassList().add(HIDDEN);
            root.setAttribute("style", "display:none;");
            WorldBoxMod.LOGGER.info("[worldbox] 成就提示 槽位=无处可放，整块收起（队列={}）", lines.size());
            return;
        }
        int maxRows = (int) slot[1];
        root.getClassList().remove(HIDDEN);
        // 横向位置每帧写一次：CSS 只有居中，撞上同屏弹窗时要顺移（单写 left 盖掉 50% + 负边距）。
        root.setAttribute("style", "left:" + Math.round(slot[0]) + "px;bottom:"
                + EndingToastBand.TOAST_BOTTOM + "px;margin-left:0px;display:flex;");
        for (int i = 0; i < CommandReceiptLines.MAX_VISIBLE; i++) {
            Element row = doc.getElementById("ach-toast-" + i);
            Element text = doc.getElementById("ach-toast-text-" + i);
            if (row == null || text == null) {
                continue;
            }
            if (i >= lines.size() || i >= maxRows) {
                // 空行用内联 display:none 收掉：类表那条 .wb-hidden 和 .wb-ach-toast-row 的
                // display:flex 同特异性、谁在后面谁赢，靠样式表排顺序太脆（实测空行还占着高度，
                // 提示框凭空高出两三行，640×360 档就压到结算面板上了）。
                row.getClassList().add(HIDDEN);
                row.setAttribute("style", "display:none;");
                continue;
            }
            CommandReceiptLines.Line line = lines.get(i);
            // 真的画到屏幕上了：从这一刻起算寿命（排队那段时间不算，见 CommandReceiptLines(boolean)）。
            line.markShown(now);
            int alpha = CommandReceiptLines.alpha(now, line);
            row.getClassList().remove(HIDDEN);
            if (!line.text().equals(text.getTextContent())) {
                text.setTextContent(line.text());
            }
            // 内联样式每档位才写一次：写一次会作废样式缓存、触发重排。
            // Item 369：这里只写 opacity —— 底色 / 描边 / 文字色 / 左脊金线全在 ending.css 的 token 里，
            // Java 一个颜色值都不留（淡出靠整元素透明度层，一行底色 + 描边 + 文字一起收）。
            row.setAttribute("style", EndingToastStyle.PROPERTY + ":" + EndingToastStyle.opacity(alpha) + ";");
        }
        WorldBoxMod.LOGGER.info("[worldbox] 成就提示 显示={} 上限={} 首行=[{}] 透明度={}",
                Math.min(lines.size(), maxRows), maxRows, lines.get(0).text(),
                CommandReceiptLines.alpha(now, lines.get(0)));
    }

    /** 探针：根矩形 + 每条提示的实际文字（{@code /worldbox achievements status} 打这一行）。 */
    public static String rectDebug() {
        if (doc == null || !doc.isActive()) {
            return "成就提示 来源=无 根rect=(无)";
        }
        Element root = doc.getElementById("ach-toast");
        if (root == null) {
            return "成就提示 来源=AUI 根rect=(无)";
        }
        Element.DOMRect rect = root.getBoundingClientRect();
        // 整块收起时 root 挂 display:none，子行自己没挂 —— 不先判断 root，子行会被当成「可见」
        // 报出来（读数说挂了 N 条，屏幕上一条没有）。
        boolean rootHidden = rowHidden(root);
        StringBuilder queue = new StringBuilder();
        for (CommandReceiptLines.Line line : LINES.visible(Util.getMillis())) {
            if (queue.length() > 0) {
                queue.append('|');
            }
            queue.append(line.text());
        }
        StringBuilder texts = new StringBuilder();
        double lastBottom = 0.0;
        int visible = 0;
        for (int i = 0; i < CommandReceiptLines.MAX_VISIBLE; i++) {
            Element row = doc.getElementById("ach-toast-" + i);
            Element text = doc.getElementById("ach-toast-text-" + i);
            if (rootHidden || row == null || text == null || rowHidden(row)) {
                continue;
            }
            Element.DOMRect rowRect = row.getBoundingClientRect();
            if (rowRect != null) {
                lastBottom = Math.max(lastBottom, rowRect.y + rowRect.height);
            }
            visible++;
            if (texts.length() > 0) {
                texts.append('|');
            }
            texts.append(text.getTextContent());
        }
        return String.format(Locale.ROOT,
                "成就提示 来源=AUI 根rect=(%.1f,%.1f,%.1f,%.1f) 条数=%d 可见=%d 末行底=%.1f "
                        + "队列=[%s] 文字=[%s] 底色=%s 字色=%s 左脊=%s 不透明=%s 内联=%s",
                rect == null ? 0.0 : rect.x, rect == null ? 0.0 : rect.y,
                rect == null ? 0.0 : rect.width, rect == null ? 0.0 : rect.height,
                visibleCount(), visible, lastBottom, queue, texts,
                computed("ach-toast-0", "background-color"),
                computed("ach-toast-text-0", "color"),
                computed("ach-toast-0", "border-left"),
                computed("ach-toast-0", "opacity"),
                inlineCssText("ach-toast-0"));
    }

    /** 探针：某节点 AUI 真正算出来的样式值 —— {@code var(--wb-color-*)} 已解析成 HEX。 */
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
            case "background-color" -> style.backgroundColor;
            case "color" -> style.color;
            case "border-left" -> style.borderLeft;
            case "opacity" -> style.opacity;
            case "font-size" -> style.fontSize;
            default -> "-";
        };
    }

    /** 探针：内联样式原文 —— 证明 Java 只写 {@code opacity}，没写颜色（{@code ,} 换 {@code ;} 便于单行读数）。 */
    private static String inlineCssText(String id) {
        if (doc == null) {
            return "-";
        }
        Element element = doc.getElementById(id);
        if (element == null) {
            return "-";
        }
        String css = element.getInlineStyleCssText();
        return css == null || css.isEmpty() ? "-" : css.replace(";", ",").trim();
    }
}
