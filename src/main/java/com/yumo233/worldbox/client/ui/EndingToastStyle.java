package com.yumo233.worldbox.client.ui;

import java.util.Locale;

/**
 * 成就提示的淡出（Item 304 起，Item 369 收口）：把 {@link CommandReceiptLines#alpha} 算出来的
 * 0~255 透明度换成 AUI 一定解析得了的 {@code opacity} 串。
 *
 * <p><b>本类一个颜色值都不留</b>：提示条的底色 / 描边 / 文字色 / 左侧金脊全部由
 * {@code worldbox/pages/hud/ending.css} 的 {@code --wb-color-*} token 决定，Java 每 tick 只写
 * {@code opacity} —— AUI 的 opacity 是整元素一层合成，一次就把底色 + 描边 + 文字一起淡掉。
 * Item 369 之前这里逐 tick 写 {@code #RRGGBB} / {@code rgba()} 内联颜色，等于把配色抄了第二份
 * （改 token 不改 Java 就两处不一致）；现在唯一来源是 CSS，本类只报 token 名给单测核对
 * 「CSS 那条规则真的引用了它」，以及把 alpha 换成 opacity 字符串。</p>
 *
 * <p>字号不归本类管，由 {@code .wb-ach-toast-text} 的 {@code font-size} 决定（Java 不写 font-size）。</p>
 */
public final class EndingToastStyle {

    // ==================== 配色只有一处来源：ending.css 的 :root token ====================
    // 这里只留 token 名，不留色值 —— 值改了不用动 Java，单测会核对 CSS 真的引用了这四个 token。

    /** 提示正文文字色 token（{@code --wb-color-text-primary}）。 */
    static final String TEXT_TOKEN = "--wb-color-text-primary";

    /** 提示条底色 token（{@code --wb-color-bg-raised}）。 */
    static final String BG_TOKEN = "--wb-color-bg-raised";

    /** 提示条描边 token（{@code --wb-color-accent-success}，与成就列表的状态色同一语义）。 */
    static final String BORDER_TOKEN = "--wb-color-accent-success";

    /** 提示条左脊金色 token（{@code --wb-color-god-creation}，与终局纹章那条金线同一档）。 */
    static final String GOLD_TOKEN = "--wb-color-god-creation";

    /** Java 唯一会往提示行上写的样式属性。 */
    public static final String PROPERTY = "opacity";

    private EndingToastStyle() {}

    /**
     * 0~255 → {@code opacity} 串：满不透明 {@code 1.000}，淡到 0 就是 {@code 0.000}
     * （行还在、只是全透明；行数仍按视口算，撤行由 {@code AchievementToast} 按寿命裁）。
     */
    public static String opacity(int alpha) {
        return String.format(Locale.ROOT, "%.3f", clamp(alpha) / 255.0d);
    }

    /** 单测用：透明度夹取口径（越界直接夹到两端，不抛）。 */
    static int clamp(int alpha) {
        return Math.max(0, Math.min(255, alpha));
    }
}
