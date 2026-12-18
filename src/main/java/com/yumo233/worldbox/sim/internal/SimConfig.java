package com.yumo233.worldbox.sim.internal;

import com.yumo233.worldbox.sim.SimTerrain;

/**
 * 沙盘模拟一局的不可变配置（ADR 0028 S2：从 {@link SandboxSim} 的「不可变配置」一节机械搬出，行为不变）。
 *
 * <p>包内可见的纯数据载体，构造后整局不变；算法与状态在 {@link SandboxSim} 与 {@link SimState}。</p>
 */
final class SimConfig {

    private final long seed;
    private final int size;
    private final SimTerrain terrain;

    SimConfig(long seed, int size, SimTerrain terrain) {
        this.seed = seed;
        this.size = size;
        this.terrain = terrain == null ? SimTerrain.allLand() : terrain;
    }

    long seed() {
        return seed;
    }

    int size() {
        return size;
    }

    SimTerrain terrain() {
        return terrain;
    }
}
