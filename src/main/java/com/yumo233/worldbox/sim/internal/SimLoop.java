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

    final DailySettlement daily;

    SimLoop(SandboxSim sim) {
        this.sim = sim;
        this.state = sim.state;
        this.config = sim.config;
        this.daily = new DailySettlement(sim);
    }

    void tick() {
        this.daily.tick();
    }

    public void setSpeed(SandboxSim sim, int speed) {
        if (SandboxSim.speedPeriodMillis(speed) < 0L) throw new IllegalArgumentException("无效倍速 " + speed);
        state.speed = speed;
        if (!sim.trialFrontier) state.advanceUnits = 0;
        state.lastAdvanceMillis = System.currentTimeMillis();
    }

    public boolean pollAdvance(SandboxSim sim) {
        if (state.speed <= 0) return false;
        state.diplomacy.tickCount++;
        int day = sim.trialFrontier ? SandboxSim.TRIAL_DAY_TICKS : SandboxSim.TICKS_PER_DAY_AT_1X;
        state.advanceUnits += state.speed;
        if (state.advanceUnits < day) return false;
        state.advanceUnits -= day;
        return true;
    }
void enqueueJumpDays(SandboxSim sim, int days) { if (days <= 0) { return; } long sum = (long) sim.state.pendingJumpDays + days; sim.state.pendingJumpDays = (int) Math.min(Integer.MAX_VALUE, sum); }
int takeJumpDays(SandboxSim sim, int maxDays) { int take = Math.min(Math.max(0, maxDays), sim.state.pendingJumpDays); sim.state.pendingJumpDays -= take; return take; }
}
