package com.yumo233.worldbox.client.ui;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import com.sighs.apricityui.ApricityUI;
import com.sighs.apricityui.init.Document;
import com.sighs.apricityui.init.Element;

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

    /** 复用命令回执的队列 / 寿命 / 淡出（同一份规则，不另造一套）。 */
    private static final CommandReceiptLines LINES = new CommandReceiptLines();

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

    /** 去抖键：文本 + 透明度档位（16 级）+ 语言 + 代数。 */
    private static String contentKey(List<CommandReceiptLines.Line> lines, long now) {
        StringBuilder key = new StringBuilder();
        key.append(generation).append('|').append(HudText.language()).append('|');
        for (CommandReceiptLines.Line line : lines) {
            key.append(line.text()).append(':')
                    .append(CommandReceiptLines.alpha(now, line.bornMillis()) / 16).append(';');
        }
        return key.toString();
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

    /**
     * 这一档视口最多能画几条。
     *
     * <p>提示落在「结算面板下沿 → 快捷栏上沿」那条带子里（{@code ending.css} 里 bottom:28px
     * 贴的是同一条带的下沿）。带子高度随视口变：854×480 有 142 px 够 3 条，640×360 只剩
     * 22 px 只够 1 条 —— 愣画 2 条就会压到快捷栏上沿（二审就是这么穿帮的）。
     * 所以条数按带子高度切，宁少不多。</p>
     */
    private static int rowsFit() {
        if (doc == null || !doc.isActive()) {
            return CommandReceiptLines.MAX_VISIBLE;
        }
        return EndingToastBand.rows((int) Math.round(doc.getViewportSize().height()),
                EndingPanel.PANEL_TOP, EndingPanel.PANEL_MAX_HEIGHT);
    }

    /** 探针用：提示根矩形（不在场返回 {@code null}）。 */
    public static Element.DOMRect rootBox() {
        if (doc == null || !doc.isActive()) {
            return null;
        }
        Element root = doc.getElementById("ach-toast");
        return root == null ? null : root.getBoundingClientRect();
    }

    private static void write(List<CommandReceiptLines.Line> lines, long now) {
        Element root = doc.getElementById("ach-toast");
        if (root == null) {
            WorldBoxMod.LOGGER.warn("worldbox 成就提示页面缺 #ach-toast（{}）", PATH);
            return;
        }
        root.getClassList().remove(HIDDEN);
        int maxRows = rowsFit();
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
            int alpha = CommandReceiptLines.alpha(now, line.bornMillis());
            row.getClassList().remove(HIDDEN);
            if (!line.text().equals(text.getTextContent())) {
                text.setTextContent(line.text());
            }
            // 内联样式每档位才写一次：写一次会作废样式缓存、触发重排
            row.setAttribute("style", "background:" + EndingToastStyle.background(alpha)
                    + ";border-color:" + EndingToastStyle.borderColor(alpha) + ";");
            text.setAttribute("style", "color:" + EndingToastStyle.textColor(alpha) + ";");
        }
        WorldBoxMod.LOGGER.info("[worldbox] 成就提示 显示={} 上限={} 首行=[{}] 透明度={}",
                Math.min(lines.size(), maxRows), maxRows, lines.get(0).text(),
                CommandReceiptLines.alpha(now, lines.get(0).bornMillis()));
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
            if (row == null || text == null || rowHidden(row)) {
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
                        + "队列=[%s] 文字=[%s]",
                rect == null ? 0.0 : rect.x, rect == null ? 0.0 : rect.y,
                rect == null ? 0.0 : rect.width, rect == null ? 0.0 : rect.height,
                visibleCount(), visible, lastBottom, queue, texts);
    }
}
