package com.yumo233.worldbox.game;

import com.yumo233.worldbox.command.FrontierCommands;
import com.yumo233.worldbox.sim.internal.SandboxSim;
import java.util.IdentityHashMap;
import java.util.Map;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/** 本轮在线玩家的私信与时钟。队伍的剩余时间随模拟存档，关服时间不计入。 */
final class FrontierSession {
    private final Map<ServerPlayer, Integer> prompted = new IdentityHashMap<>();
    private long previous = -1;

    private void configure(MinecraftServer server, SandboxSim sim) {
        sim.setTrialFrontier(true);
        var level = server.getLevel(com.yumo233.worldbox.sandbox.SandboxDimension.KEY);
        if (level == null) {
            sim.setHomesteadCheck(null);
            sim.setHomeCenterCheck(null);
            sim.setRefugeCheck(null);
            sim.setHarborCheck(null);
            return;
        }
        sim.setHomeCenterCheck((x, z, people) -> com.yumo233.worldbox.sandbox.SetupService
                .homesteadCenter(level, x, z, people));
        sim.setRefugeCheck((city, x, z, people) -> com.yumo233.worldbox.sandbox.SetupService
                .homesteadSuitable(level, sim, city, x, z, people));
        sim.setHomesteadCheck((x, z, people) -> com.yumo233.worldbox.sandbox.SetupService
                .homesteadSuitable(level, sim, x, z, people));
        sim.setHarborCheck((city, x, z, waterX, waterZ) -> BuiltHarbors.usable(level, city, x, z, waterX, waterZ));
    }

    void open(MinecraftServer server, SandboxSim sim) {
        configure(server, sim);
        for (ServerPlayer player : GameService.participants(server)) {
            if (!GameService.trialCommander(player)) continue;
            int nation = sim.playerPolityId(player.getUUID().toString());
            var options = sim.openingAdvice(nation);
            String intro = switch (options.size()) {
                case 0 -> "暂时没找到能从首都沿陆路抵达的合法新址。";
                case 1 -> "目前找到一处可达的新址，也可以先留守。";
                default -> "这两处都能沿陆路到达。你也可以另选地方，或先留守。";
            };
            player.sendSystemMessage(Component.literal("参谋：" + intro));
            for (String option : options) player.sendSystemMessage(Component.literal(option));
        }
    }

    void close(SandboxSim sim) {
        if (sim != null) sim.setTrialFrontier(false);
        previous = -1;
        prompted.clear();
    }

    long elapsed(long now, boolean paused) {
        long delta = paused || previous < 0 ? 0 : Math.max(0, now - previous);
        previous = paused ? -1 : now;
        return delta;
    }

    void tick(MinecraftServer server, SandboxSim sim) {
        configure(server, sim); // 从存档恢复时不会再走开局流程。
        boolean paused = sim.speed() == 0 || server.tickRateManager().isFrozen();
        sim.advanceFrontier(elapsed(net.minecraft.Util.getMillis(), paused));
        var notices = sim.drainFrontierNotices();
        var players = GameService.participants(server);
        prompted.keySet().retainAll(players);
        for (ServerPlayer player : players) {
            if (!GameService.trialCommander(player)) continue;
            int nation = sim.playerPolityId(player.getUUID().toString());
            for (var notice : notices) {
                if (notice.polityId() == nation) player.sendSystemMessage(Component.literal(notice.message()));
            }
            int waiting = sim.waitingArmy(nation);
            if (waiting == 0) prompted.remove(player);
            else if (prompted.getOrDefault(player, 0) != waiting) {
                FrontierCommands.prompt(player, sim.frontierWait(nation));
                prompted.put(player, waiting);
            }
        }
    }
}
