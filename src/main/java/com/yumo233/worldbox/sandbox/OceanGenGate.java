package com.yumo233.worldbox.sandbox;

/**
 * 海洋环带海水的生成闸门（Item 428）。
 *
 * <p><b>已停用（郁酱 2026-12-25 拍板「B 改底线规矩，外海变真水方块」）</b>：棋盘外海洋环带
 * 现在无条件铺原版海水，不再由这里的开关决定，{@code SandboxChunkGenerator} 也不再读它。
 * 留下的 {@code shadersActive} 只是客户端把光影状态同步过来的老通道（{@link
 * com.yumo233.worldbox.client.IrisCompat#active()} 自己就能判，这里不参与任何判定），
 * 保留它只为不动原有时序，读它的代码已不存在。</p>
 *
 * <p>为什么当初要它：不想让生成器直接读 IrisCompat——那是 {@code @OnlyIn(Dist.CLIENT)} 的
 * 客户端类，专用服务端（含 game-test）不该被它牵连；客户端 tick 把光影状态同步到这个纯 Java 的
 * 静态开关上，服务端读同一个 JVM 里的 volatile 就行（集成服务端与客户端同进程）。</p>
 */
public final class OceanGenGate {
    private static volatile boolean shadersActive;

    private OceanGenGate() {
    }

    /** 客户端每次刷新光影状态时调用：true = 光影包在用，环带生成原版海水。 */
    public static void setShadersActive(boolean active) {
        shadersActive = active;
    }

    /** 当前是否处于「光影包在用」状态（默认 false；生成器已不读它，仅存档用）。 */
    public static boolean shadersActive() {
        return shadersActive;
    }
}