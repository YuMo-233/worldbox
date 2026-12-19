package com.yumo233.worldbox.sandbox;

/**
 * 海洋环带海水的生成闸门（Item 428）。
 *
 * <p>光影包在用时（{@link com.yumo233.worldbox.client.IrisCompat#active()}），棋盘外的海洋环带
 * 改由原版水体渲染：{@code SandboxChunkGenerator} 在环带区块里填原版海水方块，近处的海面就
 * 能吃到光影包的水体着色。非光影模式继续用自绘 {@code OceanPlane}，这里保持 false。</p>
 *
 * <p>为什么不让生成器直接读 IrisCompat：那是 {@code @OnlyIn(Dist.CLIENT)} 的客户端类，
 * 专用服务端（含 game-test）不该被它牵连；客户端 tick 把光影状态同步到这个纯 Java 的静态
 * 开关上，服务端读同一个 JVM 里的 volatile 就行（集成服务端与客户端同进程）。</p>
 */
public final class OceanGenGate {
    private static volatile boolean shadersActive;

    private OceanGenGate() {
    }

    /** 客户端每次刷新光影状态时调用：true = 光影包在用，环带生成原版海水。 */
    public static void setShadersActive(boolean active) {
        shadersActive = active;
    }

    /** 当前是否处于「光影包在用」状态（默认 false → 不生成环带海水）。 */
    public static boolean shadersActive() {
        return shadersActive;
    }
}