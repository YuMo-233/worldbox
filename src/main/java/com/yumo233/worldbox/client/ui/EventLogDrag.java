package com.yumo233.worldbox.client.ui;

import java.util.Locale;

/**
 * 事件日志拖动把手的纯数学（Item 372）：夹边 + 落盘文本读写。
 *
 * <p>只有函数，没有状态：真正的拖动状态机在 {@link EventLogPanel}（按住把手 → 每帧跟随 →
 * 松手落盘）。拆出来是为了单测能直接喂数字，不用起客户端。</p>
 */
public final class EventLogDrag {

    /** 落盘文件名（放在 {@code <gameDir>/apricity/worldbox/} 下，重开游戏还在）。 */
    public static final String FILE = "eventlog-pos.txt";

    private EventLogDrag() {}

    /** 日志左上角 x 夹在 [0, viewW - width] 里。视口比日志还窄时贴 0（宁可右溢出也不左溢出）。 */
    public static double clampX(double x, double width, double viewW) {
        return clamp(x, viewW - width);
    }

    /** 日志左上角 y 夹在 [0, viewH - height] 里。 */
    public static double clampY(double y, double height, double viewH) {
        return clamp(y, viewH - height);
    }

    private static double clamp(double value, double max) {
        if (Double.isNaN(value)) {
            return 0;
        }
        double upper = max < 0 ? 0 : max;
        if (value < 0) {
            return 0;
        }
        return Math.min(value, upper);
    }

    /** 拖动中：指针位置减去「按下时指针离日志左上角的偏移」，再按视口夹边。 */
    public static double[] follow(double guiX, double guiY, double grabDx, double grabDy,
                                  double width, double height, double viewW, double viewH) {
        return new double[] {
                clampX(guiX - grabDx, width, viewW),
                clampY(guiY - grabDy, height, viewH)
        };
    }

    /** 落盘文本："x,y"（GUI 像素，一位小数）。 */
    public static String format(double x, double y) {
        return String.format(Locale.ROOT, "%.1f,%.1f", x, y);
    }

    /** 解析落盘文本；空/坏数据返回 {@code null}（走 hud.css 的默认锚点）。 */
    public static double[] parse(String text) {
        if (text == null) {
            return null;
        }
        String[] parts = text.trim().split(",");
        if (parts.length != 2) {
            return null;
        }
        try {
            double x = Double.parseDouble(parts[0].trim());
            double y = Double.parseDouble(parts[1].trim());
            if (Double.isNaN(x) || Double.isNaN(y) || Double.isInfinite(x) || Double.isInfinite(y)) {
                return null;
            }
            return new double[] {x, y};
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** 写回 inline style 的长度值：整数像素不带小数，其余保留一位。 */
    public static String css(double value) {
        double v = Double.isNaN(value) ? 0 : value;
        long rounded = Math.round(v);
        if (Math.abs(v - rounded) < 0.05) {
            return rounded + "px";
        }
        return String.format(Locale.ROOT, "%.1fpx", v);
    }
}
