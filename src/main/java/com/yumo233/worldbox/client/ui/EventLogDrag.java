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

    /** 高度下限：3 行。 */
    public static final int MIN_ROWS = 3;

    /** 高度上限：视口高度减去这段留白（px）。 */
    public static final double VIEWPORT_MARGIN = 60.0;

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

    /** 落盘文本："x,y"（GUI 像素，整数不带 .0）。 */
    public static String format(double x, double y) {
        return num(x) + "," + num(y);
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

    /**
     * 落盘文本："x,y,rows"；rows &lt;= 0 时退回旧格式 "x,y"。
     * 旧客户端读到三段会当坏数据，所以升级只在本次写入后生效，读侧用 {@link #parsePosition} 兼容两段。
     */
    public static String format(double x, double y, int rows) {
        if (rows <= 0) {
            return format(x, y);
        }
        return num(x) + "," + num(y) + "," + rows;
    }

    /**
     * 落盘文本："x,y,rows,height"；尺寸与位置一起存。height <= 0 时退回三段
     * （rows &lt;= 0 再退回旧两段），保证只存位置的老文件读得回来。
     */
    public static String format(double x, double y, int rows, double height) {
        if (rows <= 0) {
            return format(x, y);
        }
        if (height <= 0) {
            return format(x, y, rows);
        }
        return num(x) + "," + num(y) + "," + rows + "," + num(height);
    }

    /** 整数不带小数点，非整数保留一位小数，落盘更紧凑。 */
    private static String num(double v) {
        if (Math.abs(v - Math.rint(v)) < 0.05) {
            return String.format(Locale.ROOT, "%d", Math.round(v));
        }
        return String.format(Locale.ROOT, "%.1f", v);
    }

    /** 位置解析：兼容旧 "x,y" 与新 "x,y,rows"，坏数据返回 {@code null}。 */
    public static double[] parsePosition(String text) {
        if (text == null) {
            return null;
        }
        String[] parts = text.trim().split(",");
        if (parts.length != 2 && parts.length != 3 && parts.length != 4) {
            return null;
        }
        try {
            double x = Double.parseDouble(parts[0].trim());
            double y = Double.parseDouble(parts[1].trim());
            if (!finite(x) || !finite(y)) {
                return null;
            }
            return new double[] {x, y};
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** 自定义行数解析：认三/四段（"x,y,rows" 或 "x,y,rows,height"）；旧两段/坏数据返回 {@code null}。 */
    public static Integer parseRows(String text) {
        if (text == null) {
            return null;
        }
        String[] parts = text.trim().split(",");
        if (parts.length != 3 && parts.length != 4) {
            return null;
        }
        try {
            int rows = Integer.parseInt(parts[2].trim());
            return rows < MIN_ROWS ? null : rows;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** 尺寸解析：只认四段 "x,y,rows,height"；旧三段/两段返回 {@code null}。 */
    public static Double parseHeight(String text) {
        if (text == null) {
            return null;
        }
        String[] parts = text.trim().split(",");
        if (parts.length != 4) {
            return null;
        }
        try {
            double height = Double.parseDouble(parts[3].trim());
            return height > 0 && finite(height) ? height : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** 高度 = 固定占位（内边距 + 标题 + 底边）+ 行数 × 行高；行数至少 3。 */
    public static double heightForRows(int rows, double rowHeight, double chrome) {
        int clamped = Math.max(MIN_ROWS, rows);
        return Math.max(0, chrome) + clamped * Math.max(1.0, rowHeight);
    }

    /** 当前高度装得下的整数行数（四舍五入），至少 3 行。 */
    public static int rowsForHeight(double height, double rowHeight, double chrome) {
        if (rowHeight <= 0) {
            return MIN_ROWS;
        }
        return Math.max(MIN_ROWS, (int) Math.round((height - chrome) / rowHeight));
    }

    /** 视口上限：viewH - 60；再兜一层「至少 3 行」，小视口也不会被夹到 0。 */
    public static double maxHeight(double viewH, double rowHeight, double chrome) {
        double floor = heightForRows(MIN_ROWS, rowHeight, chrome);
        return Math.max(floor, viewH - VIEWPORT_MARGIN);
    }

    /** 把目标高度夹到 [3 行, 视口-60]，并吸附到整数行。 */
    public static double snapHeight(double height, double viewH, double rowHeight, double chrome) {
        double floor = heightForRows(MIN_ROWS, rowHeight, chrome);
        double cap = maxHeight(viewH, rowHeight, chrome);
        double clamped = Math.max(floor, Math.min(height, cap));
        int rows = rowsForHeight(clamped, rowHeight, chrome);
        double snapped = heightForRows(rows, rowHeight, chrome);
        return Math.max(floor, Math.min(snapped, cap));
    }

    /** 视口-60 内最多能放几行（至少 3 行）。 */
    public static int maxRows(double viewH, double rowHeight, double chrome) {
        if (rowHeight <= 0) {
            return MIN_ROWS;
        }
        double cap = maxHeight(viewH, rowHeight, chrome);
        return Math.max(MIN_ROWS, (int) Math.floor((cap - chrome) / rowHeight));
    }

    private static boolean finite(double value) {
        return !Double.isNaN(value) && !Double.isInfinite(value);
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
