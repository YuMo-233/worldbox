package com.yumo233.worldbox.net;

import com.yumo233.worldbox.game.GamePhase;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.game.GameState;
import com.yumo233.worldbox.game.RealmCommandAccess;
import com.yumo233.worldbox.sim.RealmQuestion;
import com.yumo233.worldbox.sim.RealmQuestion.Receipt;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.sim.internal.RealmDecisions;
import com.yumo233.worldbox.sim.internal.SandboxSim;
import com.yumo233.worldbox.sim.internal.WarCounsel;

import net.minecraft.network.Connection;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.UUID;

/** 在服务端主线程处理答复，按当前王国归属同步私人请示。 */
public final class RealmQuestionServer {
    private static final int SYNC_INTERVAL = 5;
    private static final Map<MinecraftServer, Map<UUID, Viewer>> VIEWERS = new IdentityHashMap<>();

    private RealmQuestionServer() {}

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        if (server.getTickCount() % SYNC_INTERVAL != 0) return;
        SandboxSim sim = SimHost.peek(server);
        if (sim != null && sim.ending() == null) sim.realmDecisions().advance(sim.day());

        Map<UUID, Viewer> viewers = VIEWERS.computeIfAbsent(server, ignored -> new HashMap<>());
        viewers.keySet().removeIf(id -> server.getPlayerList().getPlayer(id) == null);
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            Viewer viewer = resolve(player, server, viewers);
            if (viewer != null) publish(player, viewer, null, false);
        }
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        VIEWERS.remove(event.getServer());
    }

    static void receive(ServerPlayer player, Connection connection, RealmQuestionActionPayload payload) {
        MinecraftServer server = player.getServer();
        if (server == null || !hasChannels(player) || player.connection.getConnection() != connection
                || server.getPlayerList().getPlayer(player.getUUID()) != player) return;
        Map<UUID, Viewer> viewers = VIEWERS.computeIfAbsent(server, ignored -> new HashMap<>());
        Viewer viewer = resolve(player, server, viewers);
        if (viewer == null) return;
        if (!viewer.scope.equals(payload.scope())) {
            publish(player, viewer, null, true);
            return;
        }

        if (!RealmCommandAccess.canIssue(player)) {
            publish(player, viewer, new Receipt(payload.questionId(), RealmQuestion.Status.STALE,
                    "请在沙盘内退出旁观后再答复。"), false);
            return;
        }

        SandboxSim sim = viewer.access.sim();
        Receipt receipt = sim.realmDecisions().reply(payload.gameId(), payload.ownerPolityId(),
                viewer.access.owner(), payload.questionId(), payload.accept(), sim.day(), question -> {
                    var result = WarCounsel.resolveQuestion(sim, question);
                    return result.ok() ? RealmQuestion.Outcome.approved(result.message())
                            : RealmQuestion.Outcome.changed(result.message());
                });
        publish(player, viewer, receipt, false);
    }

    private static Viewer resolve(ServerPlayer player, MinecraftServer server, Map<UUID, Viewer> viewers) {
        UUID id = player.getUUID();
        Viewer previous = viewers.get(id);
        if (!hasChannels(player)) {
            viewers.remove(id);
            return null;
        }
        Access access = access(player, server);
        if (access == null) {
            viewers.remove(id);
            if (previous != null && previous.access.connection() == player.connection.getConnection()) {
                PacketDistributor.sendToPlayer(player, RealmQuestionViewPayload.closed(id));
            }
            return null;
        }
        if (previous != null && previous.access.equals(access)) return previous;
        Viewer viewer = new Viewer(access);
        viewers.put(id, viewer);
        return viewer;
    }

    private static Access access(ServerPlayer player, MinecraftServer server) {
        GameState state = GameService.state(server);
        boolean trial = state.trial();
        boolean participant = trial ? GameService.trialCommander(player)
                : state.participants().contains(player.getUUID().toString());
        if (!allowsReplies(state.phase(), trial, participant)) return null;
        SandboxSim sim = SimHost.peek(server);
        if (sim == null || sim.ending() != null) return null;
        int owner = sim.playerPolityId(player.getUUID().toString());
        if (owner <= 0 || sim.polity(owner) == null || sim.polity(owner).cityIds.isEmpty()) return null;
        RealmDecisions decisions = sim.realmDecisions();
        return new Access(player.connection.getConnection(), state.memoryId(), state.round(), state.phase(),
                sim, decisions.generation(), decisions.gameId(), owner);
    }

    static boolean allowsReplies(GamePhase phase, boolean trial, boolean participant) {
        return switch (phase) {
            case IDLE -> !trial;
            case RUNNING -> participant;
            case PLACING, ENDED -> false;
        };
    }

    private static boolean hasChannels(ServerPlayer player) {
        return player.connection != null && player.connection.getConnection().isConnected()
                && player.connection.hasChannel(RealmQuestionActionPayload.TYPE)
                && player.connection.hasChannel(RealmQuestionViewPayload.TYPE);
    }

    private static void publish(ServerPlayer player, Viewer viewer, Receipt reply, boolean force) {
        Access access = viewer.access;
        RealmDecisions decisions = access.sim().realmDecisions();
        var current = new RealmQuestionViewPayload(player.getUUID(), viewer.scope, access.memoryId(),
                access.round(), access.gameId(), access.owner(), decisions.questions(access.owner()),
                decisions.latestReceipt(access.owner()), null);
        if (force || reply != null || !current.equals(viewer.latest)) {
            viewer.latest = current;
            var view = reply == null ? current : new RealmQuestionViewPayload(current.viewerId(),
                    current.scope(), current.memoryId(), current.round(), current.gameId(),
                    current.ownerPolityId(), current.questions(), current.latest(), reply);
            PacketDistributor.sendToPlayer(player, view);
        }
    }

    private record Access(Connection connection, UUID memoryId, int round, GamePhase phase, SandboxSim sim,
                          long generation, UUID gameId, int owner) {}

    private static final class Viewer {
        private final Access access;
        private final UUID scope = UUID.randomUUID();
        private RealmQuestionViewPayload latest;

        private Viewer(Access access) { this.access = access; }
    }
}
