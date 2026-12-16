package com.yumo233.worldbox.client.ui;

/**
 * 「哪些键归模组接管、哪些交还原版」的唯一判据（Item 315）。
 *
 * <p>主人定的口径：上帝快捷栏（数字键 1~9）与相机滚轮只在<b>上帝 / 沙盘俯瞰段</b>接管；
 * 近景段（相机贴地、走在方块世界里的 3D 段）整段交还原版 —— 以前两处都不看视角段，
 * 把原版「换手持物」的两个入口（数字键选格、滚轮切格）整段吃掉了。</p>
 *
 * <p>三个入参由调用点用 {@code ViewPhase} / {@code Minecraft} 现读（这里只读不写，不碰世界、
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
     * @param overview   当前是俯瞰段（{@code ViewPhase#overview}）
     * @return {@code true} = 模组接管；{@code false} = 交还原版选格
     */
    public static boolean godHotbar(boolean inSandbox, boolean screenOpen, boolean overview) {
        return takeover(inSandbox, screenOpen, overview);
    }

    /**
     * 滚轮该不该归相机高度。
     *
     * <p>参数与返回值同 {@link #godHotbar}：{@code false} 时不拦事件，滚轮交还原版切手持物。</p>
     */
    public static boolean cameraWheel(boolean inSandbox, boolean screenOpen, boolean overview) {
        return takeover(inSandbox, screenOpen, overview);
    }

    /** 两个入口共用的一条：沙盘里、没开界面、且正在俯瞰段。 */
    private static boolean takeover(boolean inSandbox, boolean screenOpen, boolean overview) {
        return inSandbox && !screenOpen && overview;
    }
}
