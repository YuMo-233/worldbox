package com.yumo233.worldbox.net;

import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.yumo233.worldbox.game.GamePhase;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.game.GameState;
import com.yumo233.worldbox.game.RealmCommandAccess;
import com.yumo233.worldbox.sim.Mission;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;

import net.minecraft.network.Connection;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/** 在服务端主线程处理委托，按玩家发送私有快照和进展报告。 */
public final class MissionServer {

    private static final int SYNC_INTERVAL = 5;
    private static final Map<MinecraftServer, Map<UUID, Viewer>> VIEWERS = new IdentityHashMap<>();

    private MissionServer() {}

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        if (server.getTickCount() % SYNC_INTERVAL != 0) return;

        Map<UUID, Viewer> viewers = VIEWERS.computeIfAbsent(server, ignored -> new HashMap<>());
        viewers.keySet().removeIf(id -> server.getPlayerList().getPlayer(id) == null);
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            Viewer viewer = resolveViewer(player, viewers);
            if (viewer != null) publish(player, viewer);
        }
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        VIEWERS.remove(event.getServer());
    }

    static void receive(ServerPlayer player, Connection connection, MissionActionPayload payload) {
        MinecraftServer server = player.getServer();
        if (server == null || !hasChannels(player) || player.connection.getConnection() != connection
                || server.getPlayerList().getPlayer(player.getUUID()) != player) {
            return;
        }
        Map<UUID, Viewer> viewers = VIEWERS.computeIfAbsent(server, ignored -> new HashMap<>());
        Viewer viewer = resolveViewer(player, viewers);
        if (viewer == null) return;
        if (!viewer.session.accept(payload)) {
            publish(player, viewer);
            return;
        }

        Mission before = payload.kind() == MissionActionPayload.Kind.DISPATCH
                ? findMission(viewer, payload.missionId()) : null;
        MissionReceiptPayload receipt;
        try {
            if (GameService.isTrial(server) && !RealmCommandAccess.canIssue(player)) {
                throw new IllegalArgumentException("请在沙盘内退出旁观后再办理委托。");
            }
            Mission mission = apply(viewer.access.sim(), viewer.access.polityId(), payload);
            viewer.session.acknowledge(mission);
            receipt = new MissionReceiptPayload(player.getUUID(), viewer.session.scope, payload.requestId(),
                    true, mission.id(), mission.report());
        } catch (IllegalArgumentException rejection) {
            if (before != null) {
                Mission after = findMission(viewer, before.id());
                if (after != null && after.revision() > before.revision()) viewer.session.acknowledge(after);
            }
            String reason = rejection.getMessage();
            receipt = new MissionReceiptPayload(player.getUUID(), viewer.session.scope, payload.requestId(),
                    false, 0, reason == null || reason.isBlank() ? "委托操作未能完成" : reason);
        }
        publish(player, viewer);
        PacketDistributor.sendToPlayer(player, receipt);
    }

    /** 命令已向这位玩家报告本次结果时，记录已报告的版本。必须在服务端主线程调用。 */
    public static void acknowledge(ServerPlayer player, Mission mission) {
        MinecraftServer server = player.getServer();
        if (server == null || mission == null || !hasChannels(player)
                || server.getPlayerList().getPlayer(player.getUUID()) != player) return;
        Map<UUID, Viewer> viewers = VIEWERS.computeIfAbsent(server, ignored -> new HashMap<>());
        Viewer viewer = resolveViewer(player, viewers);
        if (viewer != null && viewer.access.polityId() == mission.polityId()) {
            viewer.session.acknowledge(mission);
        }
    }

    private static Mission apply(SimControl sim, int polityId, MissionActionPayload payload) {
        return switch (payload.kind()) {
            case CREATE -> sim.createMission(polityId, payload.missionType(), payload.cityId(),
                    payload.x(), payload.z(), payload.threshold());
            case PAUSE -> sim.pauseMission(polityId, payload.missionId());
            case RESUME -> sim.resumeMission(polityId, payload.missionId());
            case CANCEL -> sim.cancelMission(polityId, payload.missionId());
            case ADJUST -> sim.adjustMission(polityId, payload.missionId(), payload.threshold());
            case DISPATCH -> sim.dispatchMission(polityId, payload.missionId());
        };
    }

    private static Viewer resolveViewer(ServerPlayer player, Map<UUID, Viewer> viewers) {
        UUID id = player.getUUID();
        Viewer previous = viewers.get(id);
        if (!hasChannels(player)) {
            viewers.remove(id);
            return null;
        }

        Access access = accessFor(player);
        if (access == null) {
            viewers.remove(id);
            if (previous != null && previous.access.connection() == player.connection.getConnection()) {
                PacketDistributor.sendToPlayer(player, MissionViewPayload.closed(id));
            }
            return null;
        }
        if (previous != null && previous.access.equals(access)) return previous;
        Viewer viewer = new Viewer(access, new Session(access.gameId(), access.round()));
        viewers.put(id, viewer);
        return viewer;
    }

    private static Access accessFor(ServerPlayer player) {
        MinecraftServer server = player.getServer();
        GameState state = GameService.state(server);
        if (state.phase() != GamePhase.RUNNING || (state.trial() && !GameService.trialCommander(player))) {
            return null;
        }
        SimControl sim = SimHost.peek(server);
        if (sim == null) return null;
        int polityId = sim.playerPolityId(player.getUUID().toString());
        if (polityId <= 0) return null;
        return new Access(player.connection.getConnection(), state.memoryId(), state.round(), sim, polityId);
    }

    private static boolean hasChannels(ServerPlayer player) {
        return player.connection != null && player.connection.getConnection().isConnected()
                && player.connection.hasChannel(MissionActionPayload.TYPE)
                && player.connection.hasChannel(MissionViewPayload.TYPE)
                && player.connection.hasChannel(MissionReceiptPayload.TYPE);
    }

    private static void publish(ServerPlayer player, Viewer viewer) {
        List<Mission> missions = viewer.access.sim().missions(viewer.access.polityId());
        MissionViewPayload view = viewer.session.update(player.getUUID(), missions);
        if (view != null) PacketDistributor.sendToPlayer(player, view);
    }

    private static Mission findMission(Viewer viewer, int missionId) {
        for (Mission mission : viewer.access.sim().missions(viewer.access.polityId())) {
            if (mission.id() == missionId) return mission;
        }
        return null;
    }

    private record Access(Connection connection, UUID gameId, int round, SimControl sim, int polityId) {}

    private record Viewer(Access access, Session session) {}

    /** 一次连接在指定对局中的王国视图，保存请求及报告水位。 */
    static final class Session {
        private final UUID scope = UUID.randomUUID();
        private final UUID gameId;
        private final int round;
        private final Map<Integer, Long> acknowledged = new HashMap<>();
        private List<Mission> latest;
        private long latestRequestId;

        Session(UUID gameId, int round) {
            this.gameId = gameId;
            this.round = round;
        }

        boolean accept(MissionActionPayload payload) {
            if (!scope.equals(payload.scope()) || payload.requestId() <= latestRequestId) return false;
            latestRequestId = payload.requestId();
            return true;
        }

        void acknowledge(Mission mission) {
            acknowledged.merge(mission.id(), mission.revision(), Math::max);
        }

        MissionViewPayload update(UUID player, List<Mission> missions) {
            if (missions.equals(latest)) return null;
            Set<Integer> reports = new HashSet<>();
            if (latest != null) {
                Map<Integer, Long> previous = new HashMap<>(acknowledged);
                for (Mission mission : latest) {
                    previous.merge(mission.id(), mission.revision(), Math::max);
                }
                for (Mission mission : missions) {
                    Long reportedRevision = previous.get(mission.id());
                    // 手动开拓入口已经回复出发结果，后续进展照常推送。
                    boolean manualDeparture = reportedRevision == null && mission.type() == Mission.Type.EXPANSION
                            && mission.state() == Mission.State.EN_ROUTE;
                    if (!manualDeparture && !mission.report().isBlank()
                            && (reportedRevision == null || mission.revision() > reportedRevision)) {
                        reports.add(mission.id());
                    }
                }
            }
            acknowledged.clear();
            latest = List.copyOf(missions);
            return new MissionViewPayload(player, scope, gameId, round, latest, reports);
        }
    }
}
