package com.yumo233.worldbox.client.ui;

/**
 * AUI HUD 的界面缩放补偿（item 117）。这里只放纯算术，不碰 Minecraft / AUI 类，
 * 这样在普通 JUnit 里就能直接测（门禁 G181），也方便别的地方复用同一套公式。
 *
 * <p>口径（2026-12-06 主人定）：1 个 CSS px 永远等于 1 个 GUI px，HUD 的大小靠 CSS 里的
 * 原版控件尺寸锚定（字号 9px、状态条 22px、面板 176px），<b>不自己乘倍率</b>。
 * 只有一处必须补偿：AUI 1.3.2 的 gui 模式把文档档位夹在 5（{@code ApricityViewport.gui()}
 * 里的 {@code min(actualGuiScale, 5)}），N &gt; 5 档时 HUD 只有原版 GUI 的 5/N 大，
 * 所以要按 N/5 放大回来：</p>
 *
 * <pre>
 *   layout      = (screen / 5) / (N / 5) = screen / N   ← 正好等于原版 GUI 视口
 *   renderScale = (5 / N) * (N / 5)      = 1
 * </pre>
 *
 * <p>N ≤ 5 时原版自己就够用，返回 1.0（顺手把上次大屏跑下来的残留 zoom 拨回去）。
 * {@code max-zoom=4} 只覆盖到 20 档，20 档以上在这里夹住。</p>
 */
public final class AuiHudScale {

    /** AUI 1.3.2 的 gui 模式最多按 5 档排版（{@code ApricityViewport#MAX_DOCUMENT_GUI_SCALE}）。 */
    public static final int AUI_MAX_DOCUMENT_GUI_SCALE = 5;

    /** 页面 meta 里写的 {@code max-zoom=4}：补偿倍数超过它会被 AUI 夹回去，所以这里也夹住。 */
    public static final double MAX_COMPENSATING_ZOOM = 4.0d;

    private AuiHudScale() {}

    /**
     * GUI 缩放 N 档时，HUD 文档要放大多少倍，才能让 1 个 CSS px 仍然等于 1 个 GUI px。
     *
     * @param guiScale 原版界面缩放档位（0 / 负数按 1 档算）
     */
    public static double compensatingZoom(int guiScale) {
        int scale = Math.max(1, guiScale);
        double wanted = Math.max(1.0d, scale / (double) AUI_MAX_DOCUMENT_GUI_SCALE);
        return Math.min(MAX_COMPENSATING_ZOOM, wanted);
    }
}
