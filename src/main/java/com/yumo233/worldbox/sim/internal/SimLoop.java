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

public void setSpeed(SandboxSim sim, int speed) { if (sim.speedPeriodMillis(speed) < 0L) { throw new IllegalArgumentException("速度只能是 0 / 1 / 2 / 4 / 8，收到 " + speed); } sim.state.speed = speed; sim.state.advanceUnits = 0; sim.state.lastAdvanceMillis = System.currentTimeMillis(); }
public boolean pollAdvance(SandboxSim sim) { if (sim.state.speed <= 0) { sim.state.advanceUnits = 0; return false; } sim.state.diplomacy.tickCount++; sim.state.advanceUnits += sim.state.speed; if (sim.state.advanceUnits < sim.TICKS_PER_DAY_AT_1X) { return false; } sim.state.advanceUnits -= sim.TICKS_PER_DAY_AT_1X; return true; }
void enqueueJumpDays(SandboxSim sim, int days) { if (days <= 0) { return; } long sum = (long) sim.state.pendingJumpDays + days; sim.state.pendingJumpDays = (int) Math.min(Integer.MAX_VALUE, sum); }
int takeJumpDays(SandboxSim sim, int maxDays) { int take = Math.min(Math.max(0, maxDays), sim.state.pendingJumpDays); sim.state.pendingJumpDays -= take; return take; }
}
