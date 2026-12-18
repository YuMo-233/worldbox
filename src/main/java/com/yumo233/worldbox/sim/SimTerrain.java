package com.yumo233.worldbox.sim;

/**
 * 沙盘地形依赖：模拟核心想知道的东西只有「这个格子能不能盖城」和「这块地肥不肥」。
 *
 * <p>模拟核心不 import 任何 {@code net.minecraft} 类型（见 {@code docs/adr/0001-*.md}），
 * 所以地形信息从这个接口进来：真实地形由 {@code SimHost} 在沙盘高度图之上实现一份，
 * 单元测试里给一个「到处都能建、地力恒为 1.0」的假实现。v1 地力恒为 1.0。</p>
 *
 * <p>棋盘坐标约定：{@code x,z ∈ [0, size)}，棋盘外一律返回「不能建」。</p>
 */
public interface SimTerrain {

    /** 这个格子能盖城吗（不在水里、坡度 &lt; 3 格、在棋盘内）。棋盘外返回 {@code false}。 */
    boolean isSettleable(int x, int z);

    /**
     * 这个格子的土地肥力（v0 陆地恒为 1.0，海水取 0.0，只是给粮食产出用）。
     *
     * <p>v1 之后地形整形 / 生态可以把它变成 0.5~1.5，模拟核心这边不用动。</p>
     */
    default double foodYield(int x, int z) {
        return 1.0d;
    }

    /** 到处都能建、地力恒为 1.0 的默认地形：测试与没有高度图的调试环境用它。 */
    public static SimTerrain allLand() {
        return (x, z) -> true;
    }
}
