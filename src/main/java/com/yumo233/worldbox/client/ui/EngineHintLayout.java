package com.yumo233.worldbox.client.ui;

import com.yumo233.yumoai.ui.TextWrap;
import com.yumo233.worldbox.client.setup.PlacementHudLayout;

/**
 * yumoai 引擎提示的版面常数与宽度口径（工单 {@code worldbox-place-confirm-fix} C 条）。
 *
 * <p><b>为什么单独一个类</b>：{@link EngineHintGuard} 每 tick 要碰 Minecraft / AUI / yumoai 的
 * 类型，普通 JUnit 加载不了（{@code NoClassDefFoundError: net/minecraft/world/level/LevelAccessor}）；
 * 提示现在<b>留在 yumoai 面板正常流里</b>（不再 {@code position:fixed}），宽度天然就是「yumoai
 * 面板的内容宽」，这条口径是纯算术，拆出来单测才跑得动（照 {@link AuiHudScale} 的路子）。</p>
 *
 * <p>yumoai {@code chat.css} 1.1.6 里 {@code .ya-hud-panel} 是 {@code position:fixed;
 * left:4px; bottom:26px; box-sizing:border-box; width:min(var(--ya-hud-w)=320px, calc(100vw − 8px));
 * display:flex; flex-direction:column; padding:3px 5px; border:2px solid}，而
 * {@code #ya-hud-hint} 是它的子元素 —— 提示只要开换行，面板就会自己向上长，
 * 永远待在小视口（高 240）下边那条空带之上，也碰不到沙盘里被隐藏的快捷栏。</p>
 */
public final class EngineHintLayout {

    /** 跟 yumoai chat.css 的 {@code --ya-hud-w} 对齐（320px）：提示行不比它的面板更宽。 */
    public static final int PANEL_WIDTH_CAP = 320;

    /** yumoai chat.css：{@code width:min(var(--ya-hud-w), calc(100vw − 8px))}。 */
    public static final int PANEL_SIDE_INSET = 8;

    /** yumoai chat.css：{@code padding:3px 5px} + {@code border:2px solid}，左右共 14px 装饰。 */
    public static final int PANEL_HORIZONTAL_CHROME = 14;

    /** 提示行该有的最大宽度 = 面板内容宽（工单要求：≤ 视口宽 − 16）。 */
    public static final int VIEWPORT_INSET = 16;

    /** yumoai chat.css：矮视口下 {@code .ya-hud-panel{max-height:100px}}，面板底边离视口底 26px。 */
    public static final int PANEL_BOTTOM = 26;
    public static final int PANEL_MAX_HEIGHT = 100;

    private EngineHintLayout() {
    }

    /**
     * 提示行该有的宽度上限（GUI 像素）= yumoai 面板的内容宽。
     *
     * @return {@code max(1, min(320, guiWidth − 8) − 14)}，下限 1（极窄视口别算出零或负数）
     */
    public static int hintWidth(int guiWidth) {
        int outer = Math.max(1, Math.min(PANEL_WIDTH_CAP, guiWidth - PANEL_SIDE_INSET));
        return Math.max(1, outer - PANEL_HORIZONTAL_CHROME);
    }

    /**
     * yumoai 面板自身的屏幕矩形（GUI 像素）：左缘 = 4 边距 + 2 边框，底边离视口底 {@link #PANEL_BOTTOM}。
     *
     * <p>提示留在面板正常流里之后，「提示矩形 ⊆ 面板矩形」就等价于「没脱离文档流」，
     * 云端断言和单测都用这个外框口径。</p>
     *
     * @param panelHeight 面板当前实际高度（内容撑出来的，含 padding 与 border）
     */
    public static PlacementHudLayout.Box panelBox(int guiWidth, int guiHeight, double panelHeight) {
        double height = Math.max(1, Math.min(panelHeight, Math.min(PANEL_MAX_HEIGHT, guiHeight - 2 * PANEL_SIDE_INSET)));
        double bottom = Math.max(0, guiHeight - PANEL_BOTTOM);
        double top = Math.max(0, bottom - height);
        return new PlacementHudLayout.Box(6.0, top,
                Math.max(1, Math.min(PANEL_WIDTH_CAP, guiWidth - PANEL_SIDE_INSET)), height);
    }

    /**
     * 提示矩形是否<b>留在文档流里</b>：必须整套落在面板矩形内（含边框以内），
     * 上下左右任一边越出面板就算「脱离正常流」。
     */
    public static boolean staysInsidePanel(PlacementHudLayout.Box hint, PlacementHudLayout.Box panel) {
        return hint.x() >= panel.x() - 0.5
                && hint.right() <= panel.right() + 0.5
                && hint.y() >= panel.y() - 0.5
                && hint.bottom() <= panel.bottom() + 0.5;
    }

    /**
     * 提示文字在面板内容宽下会折成哪几行 —— 转调 yumoai 的通用工具 {@link TextWrap#wrap}，
     * 与放置确认框、外交面板用<b>同一份</b>换行实现，不再各写一套。
     * @param guiWidth 视口逻辑宽（GUI 像素）
     * @param measure  量一段文字的宽度（生产里传 {@code minecraft.font::width}）
     */
    public static java.util.List<String> hintLines(String text, int guiWidth,
                                                   java.util.function.ToIntFunction<String> measure) {
        return TextWrap.wrap(text, hintWidth(guiWidth), measure::applyAsInt);
    }

    /**
     * 提示文字在面板内容宽下会不会折行（= 一行装不下）。单行盒里为真即「会被截断」，
     * 转调 {@link TextWrap#fits} 的取反。
     */
    public static boolean hintNeedsWrap(String text, int guiWidth,
                                        java.util.function.ToIntFunction<String> measure) {
        return !TextWrap.fits(text, hintWidth(guiWidth), measure::applyAsInt);
    }
}
