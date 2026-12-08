package com.yumo233.worldbox.client.ui;

/**
 * yumoai 引擎提示行的版面常数与宽度口径（工单 {@code worldbox-place-confirm-fix} C 条）。
 *
 * <p><b>为什么单独一个类</b>：{@link EngineHintGuard} 每 tick 要碰 Minecraft / AUI / yumoai 的
 * 类型，普通 JUnit 加载不了（{@code NoClassDefFoundError: net/minecraft/world/level/LevelAccessor}）；
 * 宽度这条口径是纯算术，拆出来单测才跑得动（照 {@link AuiHudScale} 的路子）。</p>
 */
public final class EngineHintLayout {

    /** 跟 yumoai chat.css 的 {@code --ya-hud-w} 对齐（320px）：提示行不比它的面板更宽。 */
    public static final int HINT_WIDTH_CAP = 320;

    /** 工单要求：提示宽 ≤ 视口宽 − 16（左右各留 8）。 */
    public static final int VIEWPORT_INSET = 16;

    /** 钉在视口左下角：yumoai 面板离底 26，提示在它下面那条空带（沙盘里原版快捷栏是隐藏的）。 */
    public static final int HINT_LEFT = 4;
    public static final int HINT_BOTTOM = 4;

    private EngineHintLayout() {
    }

    /**
     * 提示行该有的宽度（GUI 像素）。
     *
     * @return {@code min(320, guiWidth - 16)}，下限 1（极窄视口别算出零或负数）
     */
    public static int hintWidth(int guiWidth) {
        return Math.max(1, Math.min(HINT_WIDTH_CAP, guiWidth - VIEWPORT_INSET));
    }
}