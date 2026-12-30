package com.yumo233.worldbox.client.setup;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.ToIntFunction;

import com.yumo233.worldbox.client.ui.NameplateTextLayout;
import com.yumo233.yumoai.ui.TextWrap;

/**
 * 放置确认框的版面数学（工单 {@code worldbox-place-confirm-fix} 的 A / B 两条）。
 *
 * <p>三条硬要求在这里落成纯函数，不用起客户端也能单测：</p>
 * <ol>
 *   <li><b>A 不溢出</b>：底框宽 ≤ 视口宽 − {@link #VIEWPORT_INSET}（{@link #panelWidth}），
 *       框内文字可用宽 = 底框宽 − {@link #PANEL_CHROME_X}（{@link #textWidth}，比底框宽 − 4 更紧），
 *       文字在框内换行（{@link #wrap}，兜底路径用；AUI 路径靠 hud.css 的
 *       {@code white-space: normal} + {@code word-break: normal} + place.html 的
 *       {@code aui-hyphen-break=none} + inline 宽度 —— item 138：两条路径都按词换行，
 *       不许把 {@code Right-click} 从中间切开）。</li>
 *   <li><b>B 不盖名牌</b>：确认框矩形与任一名牌屏幕矩形相交时整体上下让位
 *       （{@link #resolveBottom}），让位后仍夹在视口内。横向永远居中，只动纵向 ——
 *       工单明写「不许挪到屏幕角落」。</li>
 *   <li>AUI 缺席时的纯文字兜底（{@link PlacementOverlay}）走同一个 {@link #resolveBottom}，
 *       两种形态点的是同一块地方。</li>
 * </ol>
 *
 * <p>量纲一律 GUI 像素：AUI {@code mode=gui} 下 1 CSS px = 1 GUI px，
 * {@code Window#getGuiScaledWidth/Height} 也是这个量纲，两边不用换算。</p>
 */
public final class PlacementHudLayout {

    /** 底框定死宽度（hud.css {@code .wb-place width}）；视口更窄时由 {@link #panelWidth} 收。 */
    public static final int PANEL_WIDTH = 220;

    /** 底框宽度上限 = 视口宽 − 这个数（工单硬要求；左右各留 {@link #VIEWPORT_INSET} / 2）。 */
    public static final int VIEWPORT_INSET = 16;

    /**
     * 底框横向 chrome：padding 5×2 + border 1×2 = 12（hud.css {@code .wb-place}）。
     * 文字可用宽 = 底框宽 − 这个数，比工单要求的「底框宽 − 4」更紧一档。
     */
    public static final int PANEL_CHROME_X = 12;

    /** 视口窄到这个数以下时不再往下夹（避免算出 0 宽）；正常情况下 {@link #panelWidth} 就等于视口宽 − 16。 */
    public static final int MIN_PANEL_WIDTH = 1;

    /** 底框默认离视口底边（hud.css {@code .wb-place bottom}）。 */
    public static final int PANEL_BOTTOM = 52;

    /** 让位之后仍要留的最小视口边距（顶边或底边）。 */
    public static final int VIEWPORT_PAD = 4;

    /** 让位时与名牌之间留的缝。 */
    public static final int PLATE_GAP = 4;

    /** 让位迭代上限：两张牌上下夹着时也最多挪这么多次，不死循环。 */
    public static final int SHIFT_LIMIT = 12;

    /** 兜底路径（AUI 缺席）的文字行高，与 {@code PlacementOverlay} 里画的一行对齐。 */
    public static final int FALLBACK_LINE_HEIGHT = 11;

    /** 兜底整块离视口底边的默认距离：单行时说明行底边落在 {@code vh - 8}（与改之前一模一样）。 */
    public static final int FALLBACK_BLOCK_BOTTOM = 8;

    private PlacementHudLayout() {
    }

    /** 底框宽 = {@code min(220, 视口宽 - 16)}，下限 {@link #MIN_PANEL_WIDTH}。 */
    public static int panelWidth(int guiWidth) {
        return Math.max(MIN_PANEL_WIDTH, Math.min(PANEL_WIDTH, guiWidth - VIEWPORT_INSET));
    }

    /** 框内文字可用宽 = 底框宽 − {@link #PANEL_CHROME_X}（padding + border）。 */
    public static int textWidth(int guiWidth) {
        return Math.max(1, panelWidth(guiWidth) - PANEL_CHROME_X);
    }

    /** 底框矩形（横向居中、离视口底边 {@code bottom} 像素）；{@code height} 用上一帧实测值。 */
    public static Box panelBox(int guiWidth, int guiHeight, int width, double height, double bottom) {
        return new Box((guiWidth - width) / 2.0, guiHeight - bottom - height, width, height);
    }

    /**
     * 让位后的 {@code bottom} 值。
     *
     * <p>基准是 {@link #PANEL_BOTTOM}；与任一名牌矩形相交时，在「框底顶到牌上缘」与
     * 「框顶落到牌下缘」两个候选里挑<b>位移更小</b>的那个，两个都夹进
     * {@code [VIEWPORT_PAD, guiHeight - height - VIEWPORT_PAD]}；挪不动（牌占满整条竖线）
     * 就停，最多挪 {@link #SHIFT_LIMIT} 次。</p>
     *
     * @param plates 这一帧的名牌屏幕矩形（{@link #plateBoxes} 转的），可为 null / 空
     * @param height 底框高（实测；≤0 时只夹基准，不做让位）
     */
    public static double resolveBottom(int guiWidth, int guiHeight, int width, double height, List<Box> plates) {
        return resolveBottom(guiWidth, guiHeight, width, height, plates, PANEL_BOTTOM);
    }

    /**
     * 同 {@link #resolveBottom(int, int, int, double, List)}，但基准距离由 {@code baseBottom} 指定
     * （AUI 面板用 {@link #PANEL_BOTTOM}，纯文字兜底用 {@link #FALLBACK_BLOCK_BOTTOM}）。
     */
    public static double resolveBottom(int guiWidth, int guiHeight, int width, double height, List<Box> plates,
            double baseBottom) {
        double minBottom = VIEWPORT_PAD;
        double maxBottom = Math.max(minBottom, guiHeight - height - VIEWPORT_PAD);
        double bottom = clamp(baseBottom, minBottom, maxBottom);
        if (plates == null || plates.isEmpty() || height <= 0.0) {
            return bottom;
        }
        for (int step = 0; step < SHIFT_LIMIT; step++) {
            Box hit = firstOverlap(panelBox(guiWidth, guiHeight, width, height, bottom), plates);
            if (hit == null) {
                return bottom;
            }
            // 框底边 = guiHeight - bottom，所以「顶到牌上缘」= guiHeight - (牌上缘 - 缝)
            double above = guiHeight - (hit.y() - PLATE_GAP);
            // 「框顶落到牌下缘」= guiHeight - (牌下缘 + 缝 + 框高)
            double below = guiHeight - (hit.y() + hit.height() + PLATE_GAP + height);
            double up = clamp(above, minBottom, maxBottom);
            double down = clamp(below, minBottom, maxBottom);
            double next = Math.abs(up - bottom) <= Math.abs(down - bottom) ? up : down;
            if (Math.abs(next - bottom) < 0.5) {
                return bottom; // 两边都挤不出去，别来回抖
            }
            bottom = next;
        }
        return bottom;
    }

    /** 回执（含底衬）撞上选点框才上移。优先放在名牌上方，战报与选点框之间挤不下时保选点。 */
    public static Box receiptStack(Box stack, Box panel, double upperHudBottom, List<Box> plates) {
        if (!stack.overlaps(panel)) {
            return stack;
        }
        double ceiling = Math.ceil(upperHudBottom);
        double top = Math.max(VIEWPORT_PAD, Math.floor(panel.y()) - PLATE_GAP - stack.height());
        Box moved = stack.moved(0, top - stack.y());
        for (int step = 0; step < SHIFT_LIMIT && moved.y() > ceiling; step++) {
            Box hit = firstOverlap(moved, plates);
            if (hit == null) {
                break;
            }
            top = Math.max(ceiling, Math.floor(hit.y()) - PLATE_GAP - stack.height());
            moved = stack.moved(0, top - stack.y());
        }
        return moved;
    }

    /** 战报与名牌之间放不下整叠时，短行若能完整放在牌右侧，就不盖住牌。 */
    public static int receiptLeft(Box row, int guiWidth, List<Box> plates) {
        Box moved = row;
        Box hit;
        while ((hit = firstOverlap(moved, plates)) != null) {
            double left = Math.ceil(hit.right()) + PLATE_GAP;
            if (left + row.width() > guiWidth - VIEWPORT_PAD) {
                return (int) row.x();
            }
            moved = row.moved(left - row.x(), 0);
        }
        return (int) moved.x();
    }

    /** 与这个矩形相交的第一块名牌；不相交返回 null。 */
    public static Box firstOverlap(Box box, List<Box> plates) {
        if (box == null || plates == null) {
            return null;
        }
        for (Box plate : plates) {
            if (plate != null && box.overlaps(plate)) {
                return plate;
            }
        }
        return null;
    }

    /**
     * 兜底路径的折行：转调 yumoai 的通用工具 {@link TextWrap#wrap}（口径见那边：贪心装，优先在空格处断，
     * CJK / 数字串 / 超长英文词就地硬断，与 AUI 的按词换行同一口径）。
     *
     * <p>保留这个方法只为不改 {@code PlacementOverlay} 的调用点与既有单测；实现只此一份（在 yumoai）。</p>
     *
     * @param maxWidth 一行最多能装多少像素
     * @param measure  量一段文字的宽度（生产里传 {@code minecraft.font.width}）
     */
    public static List<String> wrap(String text, int maxWidth, ToIntFunction<String> measure) {
        return TextWrap.wrap(text, maxWidth, measure::applyAsInt);
    }

    /** 名牌条目 → 屏幕矩形（牌面 GUI 像素，含名牌自己的避让位移）。 */
    public static List<Box> plateBoxes(List<NameplateTextLayout.Entry> entries) {
        if (entries == null || entries.isEmpty()) {
            return List.of();
        }
        List<Box> boxes = new ArrayList<>(entries.size());
        for (NameplateTextLayout.Entry entry : entries) {
            if (entry == null || entry.width() <= 0.0 || entry.height() <= 0.0) {
                continue;
            }
            boxes.add(new Box(entry.left(), entry.top(), entry.width(), entry.height()));
        }
        return boxes;
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    /**
     * 屏幕矩形（GUI 像素）。名牌与确认框都统一用它比交叠。
     *
     * @param x      左上角 x
     * @param y      左上角 y
     * @param width  宽
     * @param height 高
     */
    public record Box(double x, double y, double width, double height) {

        public double right() {
            return x + width;
        }

        public double bottom() {
            return y + height;
        }

        /** 严格相交（边贴边不算交叠）。 */
        public boolean overlaps(Box other) {
            if (other == null || width <= 0.0 || height <= 0.0 || other.width() <= 0.0 || other.height() <= 0.0) {
                return false;
            }
            return x < other.right() && other.x < right() && y < other.bottom() && other.y < bottom();
        }

        /** 整块平移（纵向让位用）。 */
        public Box moved(double dx, double dy) {
            return new Box(x + dx, y + dy, width, height);
        }

        /** 门禁读数口径：{@code (x,y,w,h)}，一位小数，与 {@code PlacementConfirmHud.rectDebug} 同款。 */
        @Override
        public String toString() {
            return String.format(Locale.ROOT, "(%.1f,%.1f,%.1f,%.1f)", x, y, width, height);
        }
    }
}