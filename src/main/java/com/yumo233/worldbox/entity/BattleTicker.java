package com.yumo233.worldbox.entity;

import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.sim.internal.FrontBattle;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.minecraft.server.level.ServerLevel;

/** 先收实体伤亡再跑日结，暂停时不推进战场。换维度清理临时战兵。 */
public final class BattleTicker {
    private BattleTicker() {}

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void tick(ServerTickEvent.Post event) {
        var server = event.getServer();
        var level = server.getLevel(SandboxDimension.KEY);
        if (level == null) return;
        var sim = SimHost.peek(server);
        if (sim == null || sim.ending() != null || sim.speed() <= 0 || server.tickRateManager().isFrozen()) {
            if (sim != null) NearBattlefield.flush(level, sim);
            NearBattlefield.tick(level, null);
            return;
        }
        FrontBattle.attach(sim, (x, z) -> NearBattlefield.inReach(level, x, z));
        NearBattlefield.tick(level, sim);
        FrontBattle.reconcile(sim, id -> NearBattlefield.stalled(level, id));
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void stop(ServerStoppingEvent event) {
        var server = event.getServer();
        var level = server.getLevel(SandboxDimension.KEY);
        var sim = SimHost.peek(server);
        if (level != null && sim != null) NearBattlefield.flush(level, sim);
    }

    @SubscribeEvent
    public static void unload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel level && SandboxDimension.isSandbox(level)) {
            NearBattlefield.tick(level, null);
        }
    }
}
