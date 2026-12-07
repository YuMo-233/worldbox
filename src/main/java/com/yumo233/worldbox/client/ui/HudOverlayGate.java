package com.yumo233.worldbox.client.ui;

/**
 * HUD 浮层的总闸判定（item 144）。
 *
 * <p>单独放一个不引用任何 Minecraft / AUI 类型的类，是为了让这条判定能在普通 JUnit 里跑：
 * {@link EventLogPanel} 这种类一加载就要解析 Minecraft 的类，单测 JVM 里没有那套 classpath。</p>
 *
 * <p>语义只有一条：<b>hud 是总闸</b>。{@code /worldbox ui hud off} 之后所有浮层（事件日志、
 * 选中信息面板）都不许跑，也不许重建自己的文档；HUD 文档树没挂上时同理。</p>
 */
public final class HudOverlayGate {

    private HudOverlayGate() {}

    /**
     * 这一 tick 该不该画浮层。
     *
     * @param hudOn   HUD 总开关（沙盘维度 + 快照已到 + {@code snapshot.hud()}）
     * @param mounted HUD 文档树还挂着（AuiHud 建好主文档后置位，拆 HUD 时清掉）
     * @return 两个条件同时成立才画；hud 关时无论挂载标记如何都不画
     */
    public static boolean shouldTick(boolean hudOn, boolean mounted) {
        return hudOn && mounted;
    }
}
