package com.yumo233.worldbox.sim;

/**
 * 沙盘地形依赖：可建城性、基础肥力和附近的地利。
 *
 * <p>模拟核心不 import 任何 {@code net.minecraft} 类型（见 {@code docs/adr/0001-*.md}），
 * 所以地形信息从这个接口进来：真实地形由 {@code SimHost} 在沙盘高度图之上实现一份，
 * 单元测试可以用「到处都能建、地力恒为 1.0、无额外地利」的默认实现。</p>
 *
 * <p>棋盘坐标约定：{@code x,z ∈ [0, size)}，棋盘外一律返回「不能建」。</p>
 */
public interface SimTerrain {

    /** 这个格子能盖城吗（不在水里、坡度 &lt; 3 格、在棋盘内）。棋盘外返回 {@code false}。 */
    boolean isSettleable(int x, int z);

    /**
     * 这个格子的基础肥力，用于粮产、人口承载和幸福上限。
     */
    default double foodYield(int x, int z) {
        return 1.0d;
    }

    /** 这一格可供野兽采食的草场肥力。没有地表分类的简化地形沿用基础肥力。 */
    default double pastureYield(int x, int z) {
        return isSettleable(x, z) ? foodYield(x, z) : 0.0d;
    }

    /** 城市附近的地利。没有原始高度图的旧地形实现默认没有额外加成。 */
    default SiteResources siteResources(int x, int z) {
        return SiteResources.NONE;
    }

    /** 到处都能建、地力恒为 1.0 的默认地形：测试与没有高度图的调试环境用它。 */
    public static SimTerrain allLand() {
        return (x, z) -> true;
    }
}
