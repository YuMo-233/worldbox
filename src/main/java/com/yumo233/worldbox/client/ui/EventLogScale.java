package com.yumo233.worldbox.client.ui;

/**
 * Item 552：事件日志面板按实测可用宽高分两档排版。
 *
 * <p>判定口径只看面板实测盒（{@code #eventlog} 的 {@code getBoundingClientRect()}）：宽或高
 * 任一小于阈值即进紧凑档。Java 只负责给面板挂档位 class，具体排版（字号 / 行高 / 内边距 /
 * 胶囊高度 / 圆角 / 间距）全部由 hud.css 的两档规则承担，Java 不写任何尺寸。
 *
 * <p>设计约束：设计语言 §3 正文最小档 13px、小视口也不得低于 13px；§4 圆角不超 14px。
 * 所以两档正文字号都钉在 13px，缩放落在行高、内边距、胶囊、圆角与间距上。
 */
public final class EventLogScale {
    /** 紧凑档宽度阈值：面板实测盒宽小于它（{@code <}）即进紧凑档。 */
    public static final double COMPACT_WIDTH = 160.0d;
    /** 紧凑档高度阈值：面板实测盒高小于它（{@code <}）即进紧凑档。 */
    public static final double COMPACT_HEIGHT = 80.0d;
    /** 紧凑档挂在 #eventlog 上的 class。 */
    public static final String COMPACT_CLASS = "wb-log-compact";
    /** 常规档挂在 #eventlog 上的 class。 */
    public static final String REGULAR_CLASS = "wb-log-regular";

    private EventLogScale() {
    }

    /** 宽或高任一低于阈值 → 紧凑档。 */
    public static boolean isCompact(double width, double height) {
        return width < COMPACT_WIDTH || height < COMPACT_HEIGHT;
    }

    /** 档位名，探针读数用。 */
    public static String name(double width, double height) {
        return isCompact(width, height) ? "compact" : "regular";
    }

    /** 应挂到面板上的档位 class。 */
    public static String classOf(double width, double height) {
        return isCompact(width, height) ? COMPACT_CLASS : REGULAR_CLASS;
    }
}
