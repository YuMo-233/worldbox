package com.yumo233.worldbox.sim.internal;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 主循环（ADR 0028 S8a）：每个模拟日驱动各子系统的总入口。
 */
final class SimLoop {

    private final SandboxSim sim;
    private final SimState state;
    private final SimConfig config;

    private final DailySettlement daily;

    SimLoop(SandboxSim sim) {
        this.sim = sim;
        this.state = sim.state;
        this.config = sim.config;
        this.daily = new DailySettlement(sim);
    }

    void tick() {
        this.daily.tick();
    }
}
