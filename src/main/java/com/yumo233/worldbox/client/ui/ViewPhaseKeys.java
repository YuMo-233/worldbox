package com.yumo233.worldbox.client.ui;

/**
 * 「哪些键归模组接管、哪些交还原版」的唯一判据（Item 315；2026-12-17 返工去掉视角段门）。
 *
 * <p>主人定的口径：上帝快捷栏（数字键 1~9）与相机滚轮在<b>沙盘内且没有打开任何界面</b>时一律接管，
 * <b>不再按视角段区分</b> —— 3D 视角（近景段）下法术本来就以快捷栏形式显示、按快捷键切换，
 * 滚轮本来就该调相机高度；只有开了界面时按键属于那个界面，不接管。</p>
 *
 * <p>两个入参由调用点用 {@code ViewPhase} / {@code Minecraft} 现读（这里只读不写，不碰世界、
 * 不改状态机），所以单测能把这张真值表钉死（{@code ViewPhaseKeysTest}）。</p>
 */
public final class ViewPhaseKeys {

    private ViewPhaseKeys() {
    }

    /**
     * 数字键 1~9 该不该被上帝快捷栏（{@code GodPanel} 的 9 格）吃掉。
     *
     * @param inSandbox  在沙盘维度里
     * @param screenOpen 有界面盖在上面
     * @return {@code true} = 模组接管；{@code false} = 交还原版选格
     */
    public static boolean godHotbar(boolean inSandbox, boolean screenOpen) {
        return takeover(inSandbox, screenOpen);
    }

    /**
     * 滚轮该不该归相机高度。
     *
     * <p>参数与返回值同 {@link #godHotbar}：{@code false} 时不拦事件，滚轮交还原版切手持物。</p>
     */
    public static boolean cameraWheel(boolean inSandbox, boolean screenOpen) {
        return takeover(inSandbox, screenOpen);
    }

    /** 镜头已经接管此次滚轮时，创造模式可从地面直接起飞。 */
    static boolean startCameraFlight(boolean creative, boolean mayFly, boolean flying) {
        return creative && mayFly && !flying;
    }

    /** 两个入口共用的一条：在沙盘里、且没开界面（不分视角段）。 */
    private static boolean takeover(boolean inSandbox, boolean screenOpen) {
        return inSandbox && !screenOpen;
    }
}
