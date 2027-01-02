package com.yumo233.worldbox.net;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.yumo233.worldbox.game.GamePhase;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.game.GameState;
import com.yumo233.worldbox.sim.CivicJob;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;

import net.minecraft.network.Connection;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** 在服务端线程筛选民生变化，通过独立的可选通道汇报。 */
public final class CivicNetwork {

    private static final int SAMPLE_TICKS = 5;
    // 仅控制汇报频率。劳动和游戏时间由模拟层推进。
    private static final int REPORT_TICKS = 20;
    private static final Map<MinecraftServer, Map<UUID, Viewer>> VIEWERS = new IdentityHashMap<>();

    private CivicNetwork() {}

    public static void onRegisterPayloads(RegisterPayloadHandlersEvent event) {
        event.registrar("1").optional().playToClient(CivicProgressPayload.TYPE, CivicProgressPayload.STREAM_CODEC,
                (payload, context) -> {
                    Connection connection = context.connection();
                    context.enqueueWork(() -> CivicClient.receive(payload, connection));
                });
        CivicInspectionNetwork.register(event);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onServerTick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        int tick = server.getTickCount();
        if (tick % SAMPLE_TICKS != 0) return;

        GameState game = GameService.state(server);
        SimControl sim = SimHost.peek(server);
        CivicInspectionNetwork.observe(server, game, sim);
        if (!game.trial() || sim == null || (game.phase() != GamePhase.RUNNING && game.phase() != GamePhase.ENDED)) {
            VIEWERS.remove(server);
            return;
        }

        Map<UUID, Viewer> viewers = VIEWERS.computeIfAbsent(server, ignored -> new HashMap<>());
        viewers.keySet().removeIf(id -> server.getPlayerList().getPlayer(id) == null);
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            Viewer viewer = viewerFor(player, viewers, game, sim);
            if (viewer == null) continue;
            for (CivicJob job : sim.civic().jobs()) {
                if (viewer.owns(job)) viewer.observe(job);
            }
            if (tick % REPORT_TICKS == 0 || game.phase() == GamePhase.ENDED) viewer.publish(player);
        }
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        VIEWERS.remove(event.getServer());
        CivicInspectionNetwork.stopped(event.getServer());
    }

    /** 首报已包含该工单当前结果时，在发首报的服务端线程登记其版本。 */
    public static void acknowledge(ServerPlayer player, CivicJob job) {
        MinecraftServer server = player.getServer();
        if (server == null || job == null || server.getPlayerList().getPlayer(player.getUUID()) != player) return;
        SimControl sim = SimHost.peek(server);
        GameState game = GameService.state(server);
        if (sim == null || game.phase() != GamePhase.RUNNING) return;

        Map<UUID, Viewer> viewers = VIEWERS.computeIfAbsent(server, ignored -> new HashMap<>());
        Viewer viewer = viewerFor(player, viewers, game, sim);
        if (viewer == null || !viewer.owns(job)) return;
        viewer.seen.put(job.id, new Seen(job));
        viewer.pending.remove(job.id);
    }

    private static Viewer viewerFor(ServerPlayer player, Map<UUID, Viewer> viewers, GameState game, SimControl sim) {
        UUID id = player.getUUID();
        Viewer previous = viewers.get(id);
        if (player.connection == null || !player.connection.getConnection().isConnected()
                || !player.connection.hasChannel(CivicProgressPayload.TYPE)) {
            viewers.remove(id);
            return null;
        }
        int polity = sim.playerPolityId(id.toString());
        if (polity <= 0) {
            viewers.remove(id);
            return null;
        }
        Access access = new Access(player.connection.getConnection(), game.memoryId(), game.round(), sim, polity);
        if (game.phase() == GamePhase.ENDED) {
            if (previous != null && access.equals(previous.access)) return previous;
            viewers.remove(id);
            return null;
        }
        if (game.trial() && !GameService.trialCommander(player)) {
            viewers.remove(id);
            return null;
        }
        if (previous != null && access.equals(previous.access)) return previous;
        Viewer viewer = new Viewer(access);
        for (CivicJob job : sim.civic().jobs()) {
            if (viewer.owns(job)) viewer.seen.put(job.id, new Seen(job));
        }
        viewers.put(id, viewer);
        return viewer;
    }

    private record Access(Connection connection, UUID gameId, int round, SimControl sim, int polityId) {}

    private static final class Seen {
        private int revision;
        private int delivered;
        private CivicJob.Stage stage;
        private boolean blockedReported;

        Seen(CivicJob job) {
            revision = job.revision;
            delivered = job.delivered;
            stage = job.stage;
            blockedReported = blocked(job);
        }

        Seen() {}
    }

    private static final class Viewer {
        private final Access access;
        private final Map<Integer, Seen> seen = new HashMap<>();
        private final Map<Integer, CivicProgressPayload.Report> pending = new LinkedHashMap<>();

        Viewer(Access access) {
            this.access = access;
        }

        boolean owns(CivicJob job) {
            return !job.automatic && job.owner == access.polityId();
        }

        void observe(CivicJob job) {
            Seen previous = seen.computeIfAbsent(job.id, ignored -> new Seen());
            if (job.revision <= previous.revision) return;
            boolean delivery = job.delivered > previous.delivered;
            if (delivery) previous.blockedReported = false;
            boolean majorBlock = blocked(job) && !previous.blockedReported;
            boolean finished = !job.active() && job.stage != previous.stage;
            previous.revision = job.revision;
            previous.delivered = job.delivered;
            previous.stage = job.stage;
            if (majorBlock) previous.blockedReported = true;
            if (delivery || majorBlock || finished) {
                pending.put(job.id, new CivicProgressPayload.Report(job.id, job.revision, describe(job)));
            }
        }

        void publish(ServerPlayer player) {
            if (pending.isEmpty()) return;
            List<CivicProgressPayload.Report> reports = new ArrayList<>(pending.values());
            for (int i = 0; i < reports.size(); i += CivicProgressPayload.MAX_REPORTS) {
                int end = Math.min(i + CivicProgressPayload.MAX_REPORTS, reports.size());
                PacketDistributor.sendToPlayer(player, new CivicProgressPayload(access.gameId(), access.round(),
                        player.getUUID(), access.polityId(), reports.subList(i, end)));
            }
            pending.clear();
        }
    }

    private static boolean blocked(CivicJob job) {
        return job.stage == CivicJob.Stage.BLOCKED
                || (job.stage == CivicJob.Stage.RETURNING && job.hasCargo() && !job.reason.isBlank());
    }

    private static String describe(CivicJob job) {
        String subject = job.title() + "工单 #" + job.id + job.location();
        String status = switch (job.stage) {
            case DONE -> "已完成";
            case CANCELLED -> "已取消";
            case BLOCKED -> "受阻";
            default -> blocked(job) ? "回仓受阻" : "已交货";
        };
        String receipts = job.delivered > 0 ? "，累计入库 " + job.delivered + " 份" : "";
        String reason = job.reason.isBlank() ? "" : "。" + job.reason;
        return subject + status + receipts + reason;
    }
}
