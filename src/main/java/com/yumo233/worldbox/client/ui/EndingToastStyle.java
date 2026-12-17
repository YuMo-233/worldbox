package com.yumo233.worldbox.client.ui;

import java.util.Locale;

/**
 * 成就提示的淡出配色（纯逻辑，单测直接调）：把 {@link CommandReceiptLines#alpha} 算出来的
 * 0~255 透明度换成一个<b>一定能被 AUI 解析</b>的颜色串。
 *
 * <p><b>配色 / 字号只有一处来源</b>：本类顶部那组常量是 Java 侧唯一的字面色值落点，逐条对应
 * {@code worldbox/pages/hud/ending.css} 顶部 {@code :root} 里的 {@code --wb-color-*} token
 * （A 晨光羊皮 A 套，HEX 与 docs/ui/design-language.md 第 2 节一致）。字号不归本类管，
 * 由 {@code .wb-ach-toast-text} 的 {@code font-size} 决定。
 * {@code EndingToastStyleTest} 会把两处逐位比对：改了 CSS token 而没改这里（或反过来），单测直接红。
 * 改配色仍然只改一处 —— 改 {@code ending.css} 的 token，再把这份常量跟上，别的地方不许再出现颜色值。</p>
 *
 * <p>为什么不能让 CSS 独占：AUI 1.3.2 不支持动画 / transition（{@code EventLogPanel}
 * 的注释写死了这条），而且透明度层会给非 persistent 文档额外开一层合成。所以这里是
 * 「每 tick 按当前透明度重写一次内联颜色」：文字色在<b>正文色与底色之间线性插值成 hex</b>
 * （hex 一定解析得了），底色用 {@code rgba(...)}（hud.css 全篇在用，同样安全）。
 * 内联样式必然盖过 ending.css 的声明，所以那份 CSS 里的 token 是「满不透明时的期望值」，
 * 本类 {@code alpha=255} 的输出必须与它逐位相等（{@code EndingToastStyleTest} 钉住）。</p>
 *
 * <p>写成插值而不是 {@code rgba} 文字色，是因为「文字色带 alpha」在 AUI 里没有现成先例；
 * 算成实色不会踩未知分支，屏幕上看到的就是渐渐融进底衬。</p>
 */
public final class EndingToastStyle {

    // ==================== 配色单一来源（改配色改这里 + ending.css 同名 token） ====================
    // 一个数值只出现一次：下面三条 token 名就是它在 ending.css :root 里的出处，
    // 紧跟的三个 RGB 常量是同一份值的 Java 副本（单测比对，缺一个就红）。

    /** 文字色 token：{@code --wb-color-text-primary}。 */
    static final String TEXT_TOKEN = "--wb-color-text-primary";

    /** 底色 token：{@code --wb-color-bg-raised}。 */
    static final String BG_TOKEN = "--wb-color-bg-raised";

    /** 边框色 token：{@code --wb-color-accent-success}。 */
    static final String BORDER_TOKEN = "--wb-color-accent-success";

    /** 满不透明时的文字色（跟状态条正文同色）。 */
    private static final int TEXT_RGB = 0x2B2419;

    /** 提示条底色（= 上面的 BG_TOKEN）。 */
    private static final int BG_RGB = 0xFDFAF2;

    /** 完全淡出时的目标色（= 提示条底色，看起来就是没了）。 */
    private static final int BACKDROP_RGB = BG_RGB;

    /** 边框色（= 上面的 BORDER_TOKEN）。 */
    private static final int BORDER_RGB = 0x2F6B3A;

    /** 满不透明时底色不透明度（0~1）。CSS 表达不了逐 tick 的衰减，基准值只在这里。 */
    private static final double BG_ALPHA = 0.86d;

    /** 满不透明时边框不透明度（0~1）—— 边框要能看见，但不能抢戏。 */
    private static final double BORDER_ALPHA = 0.45d;

    private EndingToastStyle() {}

    /** 文字色：{@code alpha=255} 是正文色，{@code 0} 融进底衬。返回 {@code #RRGGBB}。 */
    public static String textColor(int alpha) {
        int a = clamp(alpha);
        int red = blend(TEXT_RGB, BACKDROP_RGB, a, 16);
        int green = blend(TEXT_RGB, BACKDROP_RGB, a, 8);
        int blue = blend(TEXT_RGB, BACKDROP_RGB, a, 0);
        return String.format(Locale.ROOT, "#%02X%02X%02X", red, green, blue);
    }

    /** 底色：{@code alpha=255} 时是 {@code bg-raised} 的 0.86 版，随透明度一起收。 */
    public static String background(int alpha) {
        int a = clamp(alpha);
        return String.format(Locale.ROOT, "rgba(%d, %d, %d, %.2f)",
                channel(BG_RGB, 16), channel(BG_RGB, 8), channel(BG_RGB, 0),
                BG_ALPHA * a / 255.0d);
    }

    /** 边框色跟着一起淡，免得淡到看不见时还留一圈亮框。 */
    public static String borderColor(int alpha) {
        int a = clamp(alpha);
        return String.format(Locale.ROOT, "rgba(%d, %d, %d, %.2f)",
                channel(BORDER_RGB, 16), channel(BORDER_RGB, 8), channel(BORDER_RGB, 0),
                BORDER_ALPHA * a / 255.0d);
    }

    // ---------------------------------------------------------------- 单测探针

    /** 单测用：集中常量块里的文字色，必须等于 {@link #TEXT_TOKEN} 在 ending.css 里的值。 */
    static int textRgb() {
        return TEXT_RGB;
    }

    /** 单测用：集中常量块里的底色，必须等于 {@link #BG_TOKEN} 在 ending.css 里的值。 */
    static int bgRgb() {
        return BG_RGB;
    }

    /** 单测用：集中常量块里的边框色，必须等于 {@link #BORDER_TOKEN} 在 ending.css 里的值。 */
    static int borderRgb() {
        return BORDER_RGB;
    }

    /** 单测用：满不透明时的底色不透明度基准。 */
    static double bgAlpha() {
        return BG_ALPHA;
    }

    /** 单测用：满不透明时的边框不透明度基准。 */
    static double borderAlpha() {
        return BORDER_ALPHA;
    }

    // ---------------------------------------------------------------- 内部

    private static int clamp(int alpha) {
        return Math.max(0, Math.min(255, alpha));
    }

    private static int channel(int rgb, int shift) {
        return (rgb >>> shift) & 0xFF;
    }

    private static int blend(int from, int to, int alpha, int shift) {
        int a = channel(from, shift);
        int b = channel(to, shift);
        int mixed = (b * (255 - alpha) + a * alpha + 127) / 255;
        return Math.max(0, Math.min(255, mixed));
    }
}
