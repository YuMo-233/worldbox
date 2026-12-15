package com.yumo233.worldbox.client.ui;

import java.util.Locale;

/**
 * 成就提示的淡出配色（纯逻辑，单测直接调）：把 {@link CommandReceiptLines#alpha} 算出来的
 * 0~255 透明度换成一个<b>一定能被 AUI 解析</b>的颜色串。
 *
 * <p>为什么不用 {@code opacity}：AUI 1.3.2 不支持动画 / transition（{@code EventLogPanel}
 * 的注释写死了这条），而且透明度层会给非 persistent 文档额外开一层合成。所以这里是
 * 「每 tick 按当前透明度重写一次内联颜色」：文字色在<b>正文色与底色之间线性插值成 hex</b>
 * （hex 一定解析得了），底色用 {@code rgba(...)}（hud.css 全篇在用，同样安全）。</p>
 *
 * <p>写成插值而不是 {@code rgba} 文字色，是因为「文字色带 alpha」在 AUI 里没有现成先例；
 * 算成实色不会踩未知分支，屏幕上看到的就是渐渐融进底衬。</p>
 */
public final class EndingToastStyle {

    /** 满不透明时的文字色（跟状态条正文同色）。 */
    private static final int TEXT_RGB = 0xE8EEF7;

    /** 完全淡出时的目标色（= 提示条底色，看起来就是没了）。 */
    private static final int BACKDROP_RGB = 0x0A0F18;

    /** 提示条底色：{@code rgba} 的三个分量（0~255）。 */
    private static final int BG_R = 9;
    private static final int BG_G = 12;
    private static final int BG_B = 20;

    /** 满不透明时底色不透明度（0~1）。 */
    private static final double BG_ALPHA = 0.86d;

    private EndingToastStyle() {}

    /** 文字色：{@code alpha=255} 是正文色，{@code 0} 融进底衬。返回 {@code #RRGGBB}。 */
    public static String textColor(int alpha) {
        int a = Math.max(0, Math.min(255, alpha));
        int red = blend(TEXT_RGB, BACKDROP_RGB, a, 16);
        int green = blend(TEXT_RGB, BACKDROP_RGB, a, 8);
        int blue = blend(TEXT_RGB, BACKDROP_RGB, a, 0);
        return String.format(Locale.ROOT, "#%02X%02X%02X", red, green, blue);
    }

    /** 底色：{@code rgba(9, 12, 20, a)}，{@code alpha=255} 时是 0.86。 */
    public static String background(int alpha) {
        int a = Math.max(0, Math.min(255, alpha));
        double value = BG_ALPHA * a / 255.0d;
        return String.format(Locale.ROOT, "rgba(%d, %d, %d, %.2f)", BG_R, BG_G, BG_B, value);
    }

    /** 边框色跟着一起淡，免得淡到看不见时还留一圈亮框。 */
    public static String borderColor(int alpha) {
        int a = Math.max(0, Math.min(255, alpha));
        return String.format(Locale.ROOT, "rgba(255, 210, 74, %.2f)", 0.45d * a / 255.0d);
    }

    private static int blend(int from, int to, int alpha, int shift) {
        int a = (from >>> shift) & 0xFF;
        int b = (to >>> shift) & 0xFF;
        int mixed = (b * (255 - alpha) + a * alpha + 127) / 255;
        return Math.max(0, Math.min(255, mixed));
    }
}
