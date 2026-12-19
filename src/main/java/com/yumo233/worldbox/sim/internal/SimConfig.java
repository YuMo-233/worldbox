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
    private final com.yumo233.worldbox.sim.SimWorldProbe hazardProbe;

    SimConfig(long seed, int size, SimTerrain terrain) {
        this(seed, size, terrain, null);
    }

    SimConfig(long seed, int size, SimTerrain terrain,
            com.yumo233.worldbox.sim.SimWorldProbe hazardProbe) {
        this.seed = seed;
        this.size = size;
        this.terrain = terrain == null ? SimTerrain.allLand() : terrain;
        this.hazardProbe = hazardProbe;
    }

    com.yumo233.worldbox.sim.SimWorldProbe hazardProbe() {
        return hazardProbe;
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
