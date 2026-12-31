package com.yumo233.worldbox.client.ui;

import java.util.List;
import java.util.Locale;

/**
 * 对局设置界面按钮的命中判定：纯几何，不碰 AUI / Minecraft 类型，纯单测就能钉死。
 *
 * <p>页面的 click 负责真人操作，脚本只提供 GUI 坐标，需要将布局矩形按绘制倍率换算。
 */
public final class SetupHitTest {

    /** 一个可点区域的屏幕矩形（GUI 像素，左上角原点）。 */
    public record Box(String id, double x, double y, double width, double height) {

        /** 滚出表单的按钮不能隔着裁切边缘接收脚本或鼠标点击。 */
        Box clippedTo(double left, double top, double w, double h) {
            double x0 = Math.max(x, left), y0 = Math.max(y, top);
            double x1 = Math.min(x + width, left + w), y1 = Math.min(y + height, top + h);
            return x1 <= x0 || y1 <= y0 ? null : new Box(id, x0, y0, x1 - x0, y1 - y0);
        }

        Box toGui(double scale) {
            return new Box(id, x * scale, y * scale, width * scale, height * scale);
        }

        public boolean contains(double px, double py) {
            return px >= x && px < x + width && py >= y && py < y + height;
        }
    }

    private SetupHitTest() {
    }

    /**
     * 把一份命中区列表摊成日志行：`[worldbox] setup-hitbox ui-start x=.. y=.. w=.. h=..`。
     *
     * <p>云端拍图要喂 {@code /api/input/tap} 坐标，靠这行从 {@code latest.log} 里读真实矩形，
     * 不用靠肉眼看图猜；ASCII 前缀是为了 GBK 日志也好 grep。</p>
     */
    public static String describe(List<Box> boxes) {
        return describe("setup-hitbox", boxes);
    }

    /** 同上，但日志前缀可换：外交面板用 `diplo-hitbox`，免得不认识的人把它当成设置页的框。 */
    public static String describe(String prefix, List<Box> boxes) {
        StringBuilder text = new StringBuilder();
        if (boxes == null) {
            return "";
        }
        for (Box box : boxes) {
            if (box == null || box.width() <= 0 || box.height() <= 0) {
                continue;
            }
            if (!text.isEmpty()) {
                text.append('\n');
            }
            text.append("[worldbox] ").append(prefix).append(' ').append(box.id())
                    .append(" x=").append(format(box.x()))
                    .append(" y=").append(format(box.y()))
                    .append(" w=").append(format(box.width()))
                    .append(" h=").append(format(box.height()))
                    .append(" cx=").append(format(box.x() + box.width() / 2.0d))
                    .append(" cy=").append(format(box.y() + box.height() / 2.0d));
        }
        return text.toString();
    }

    private static String format(double value) {
        return String.format(Locale.ROOT, "%.1f", value);
    }

    /**
     * 返回 (x, y) 命中的 id；一个都没命中返回 {@code null}（调用方要把这次点击交回 AUI / 原版处理）。
     *
     * <p>倒序遍历：DOM 里靠后的元素盖在上面，命中判定也就该先问它。宽高非正的区域不可点。</p>
     */
    public static String hit(List<Box> boxes, double x, double y) {
        if (boxes == null) {
            return null;
        }
        for (int i = boxes.size() - 1; i >= 0; i--) {
            Box box = boxes.get(i);
            if (box == null || box.width() <= 0 || box.height() <= 0) {
                continue;
            }
            if (box.contains(x, y)) {
                return box.id();
            }
        }
        return null;
    }
}
