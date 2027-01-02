package com.yumo233.worldbox.net;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.game.GameService.Outcome;
import com.yumo233.worldbox.game.RealmMapPreset;
import com.yumo233.worldbox.game.TrialLobby;
import com.yumo233.worldbox.host.HostCheck;

import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.network.PacketDistributor;

/** 服务端线程上的试玩报名网络桥。世界切换和真正开局由生命周期回调负责。 */
public final class TrialServer {
    private static final AtomicLong NEXT_ROUND = new AtomicLong();
    private static final Map<MinecraftServer, Room> ROOMS = new HashMap<>();
    private static Lifecycle lifecycle;

    public interface Lifecycle {
        /** 世界侧如需回滚，在返回失败前自行清理。 */
        Outcome open(ServerPlayer host, TrialLobby lobby);

        default void refreshStarts(MinecraftServer server, TrialLobby lobby) {}

        /** 开局失败可继续报名，世界侧如需回滚，在返回失败前自行清理。 */
        Outcome start(MinecraftServer server, List<TrialLobby.Entrant> entrants);

        void close(MinecraftServer server);
    }

    private TrialServer() {}

    public static void setLifecycle(Lifecycle callbacks) {
        lifecycle = Objects.requireNonNull(callbacks);
    }

    public static boolean active(MinecraftServer server) {
        return ROOMS.containsKey(server);
    }

    static void receive(ServerPlayer player, TrialAction action) {
        MinecraftServer server = player.getServer();
        UUID sender = player.getUUID();
        if (server == null || server.getPlayerList().getPlayer(sender) != player || !hasTrialChannels(player)) {
            return;
        }
        Room room = ROOMS.get(server);
        if (action instanceof TrialAction.Start) {
            if (room != null) {
                sendView(player, room.id, room.lobby.snapshot(), "试玩报名已开启");
            } else if (GameService.developmentOpening(server) && player.serverLevel().dimension() == Level.OVERWORLD) {
                Outcome result = open(player, null, 0);
                if (!result.ok()) rejectOpen(player, result.message());
            } else {
                rejectOpen(player, GameService.SELECT_PRESET);
            }
            return;
        }
        if (room == null) {
            sendClosed(player, action.roundId(), null, "当前没有进行中的试玩报名");
            return;
        }
        if (action.roundId() != room.id) {
            sendView(player, room.id, room.lobby.snapshot(), "报名已更新，请重新操作");
            return;
        }
        TrialLobby.Snapshot before = room.lobby.snapshot();
        if (before.players().stream().noneMatch(member -> member.id().equals(sender))) {
            return;
        }
        boolean hostAction = action instanceof TrialAction.MoveToSpectator || action instanceof TrialAction.Cancel;
        if (hostAction && (!room.hostId.equals(sender) || !HostCheck.isHost(player))) {
            sendView(player, room.id, before, "只有房主可以执行这项操作");
            return;
        }
        if (action instanceof TrialAction.Cancel) {
            if (before.phase() == TrialLobby.Phase.STARTING) {
                sendView(player, room.id, before, "正在开局，暂时无法取消报名");
            } else {
                close(server, "房主已取消试玩报名");
            }
            return;
        }
        if (!apply(room.lobby, sender, action)) {
            sendView(player, room.id, before, "操作未生效，请核对席位、颜色或起点后再试");
            return;
        }
        if (action instanceof TrialAction.ChooseRole || action instanceof TrialAction.MoveToSpectator) {
            lifecycle.refreshStarts(server, room.lobby);
        }
        publish(server, room, room.lobby.snapshot(), "");
    }

    private static boolean apply(TrialLobby lobby, UUID sender, TrialAction action) {
        return switch (action) {
            case TrialAction.Start ignored -> false;
            case TrialAction.Cancel ignored -> false;
            case TrialAction.ChooseRole role -> lobby.chooseRole(sender, TrialLobby.Role.valueOf(role.role().name()));
            case TrialAction.MoveToSpectator move -> lobby.moveToSpectator(sender, move.target());
            case TrialAction.UpdateProfile profile ->
                    lobby.updateProfile(sender, profile.nationName(), profile.capitalName(), profile.flagColor());
            case TrialAction.ChooseStart start -> lobby.chooseStart(sender, start.startId());
            case TrialAction.RequestSwap swap -> lobby.requestSwap(sender, swap.target());
            case TrialAction.SetReady ready -> lobby.setReady(sender, ready.ready());
        };
    }

    public static Outcome openPreset(ServerPlayer player, RealmMapPreset preset, int aiNeighbors) {
        Objects.requireNonNull(preset, "preset");
        if (!RealmMapPreset.validAiNeighbors(aiNeighbors)) return Outcome.fail("AI 邻国数量须为 0 到 8");
        return open(player, preset, aiNeighbors);
    }

    private static Outcome open(ServerPlayer player, RealmMapPreset preset, int aiNeighbors) {
        MinecraftServer server = player.getServer();
        UUID hostId = player.getUUID();
        if (server == null || server.getPlayerList().getPlayer(hostId) != player || !hasTrialChannels(player)) {
            return Outcome.fail("当前连接不支持准备大厅，请更新客户端后重新连接");
        }
        if (!HostCheck.isHost(player)) return Outcome.fail("只有房主可以发起试玩");
        Room current = ROOMS.get(server);
        if (current != null) {
            sendView(player, current.id, current.lobby.snapshot(), "试玩报名已开启");
            return Outcome.ok("试玩报名已开启");
        }
        if (lifecycle == null) return Outcome.fail("试玩尚未启用");

        Room room = new Room(NEXT_ROUND.incrementAndGet(), hostId, new TrialLobby(hostId, preset, aiNeighbors));
        syncMembers(server, room.lobby);
        ROOMS.put(server, room);
        Outcome result;
        try {
            result = lifecycle.open(player, room.lobby);
        } catch (RuntimeException error) {
            WorldBoxMod.LOGGER.error("[worldbox] 打开试玩报名失败，轮次 {}", room.id, error);
            result = Outcome.fail("试玩报名打开失败，请查看服务端日志");
        }
        if (!result.ok()) {
            ROOMS.remove(server, room);
        } else if (ROOMS.get(server) == room) {
            publish(server, room, room.lobby.snapshot(), result.message());
        }
        return result;
    }

    private static void rejectOpen(ServerPlayer player, String message) {
        sendClosed(player, 0, null, message);
        player.displayClientMessage(Component.literal(message), false);
    }

    /** 每个服务端 tick 同步连接和起点，然后推进倒数。 */
    public static void tick(MinecraftServer server) {
        Room room = ROOMS.get(server);
        if (room == null) {
            return;
        }
        ServerPlayer host = server.getPlayerList().getPlayer(room.hostId);
        if (host == null || !hasTrialChannels(host)) {
            close(server, "房主已离开，试玩报名已关闭");
            return;
        }

        syncMembers(server, room.lobby);
        lifecycle.refreshStarts(server, room.lobby);
        var entrants = room.lobby.tick(TimeUnit.NANOSECONDS.toMillis(System.nanoTime()));
        if (entrants.isEmpty()) {
            TrialLobby.Snapshot snapshot = room.lobby.snapshot();
            if (!snapshot.equals(room.published)) {
                publish(server, room, snapshot, "");
            } else {
                resendForReconnectedPlayers(server, room, snapshot);
            }
            return;
        }

        publish(server, room, room.lobby.snapshot(), "");
        Outcome result;
        try {
            result = lifecycle.start(server, entrants.get());
        } catch (RuntimeException error) {
            WorldBoxMod.LOGGER.error("[worldbox] 试玩开局失败，轮次 {}", room.id, error);
            result = Outcome.fail("试玩开局失败，请查看服务端日志");
        }
        if (ROOMS.get(server) != room) {
            return;
        }
        if (result.ok()) {
            room.lobby.completeStart();
            ROOMS.remove(server, room);
        } else {
            room.lobby.failStart();
        }
        publish(server, room, room.lobby.snapshot(), result.message());
    }

    /** 取消报名或关服。成功开局由 tick 发出最终快照，直接释放报名。 */
    public static void close(MinecraftServer server) {
        close(server, "试玩报名已关闭");
    }

    private static void close(MinecraftServer server, String message) {
        Room room = ROOMS.remove(server);
        if (room == null) {
            return;
        }
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            sendClosed(player, room.id, room.hostId, message);
        }
        lifecycle.close(server);
    }

    private static void syncMembers(MinecraftServer server, TrialLobby lobby) {
        for (TrialLobby.Player member : lobby.snapshot().players()) {
            ServerPlayer player = server.getPlayerList().getPlayer(member.id());
            if (player == null || !hasTrialChannels(player)) {
                lobby.removePlayer(member.id());
            }
        }
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (hasTrialChannels(player)) {
                lobby.upsertPlayer(player.getUUID(), player.getGameProfile().getName());
            }
        }
    }

    private static void publish(MinecraftServer server, Room room, TrialLobby.Snapshot snapshot, String message) {
        room.viewerConnections.clear();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (hasTrialChannels(player)) {
                room.viewerConnections.put(player.getUUID(), player.connection.getConnection());
                sendView(player, room.id, snapshot, message);
            }
        }
        room.published = snapshot;
    }

    private static void resendForReconnectedPlayers(MinecraftServer server, Room room, TrialLobby.Snapshot snapshot) {
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (hasTrialChannels(player)) {
                Connection connection = player.connection.getConnection();
                if (room.viewerConnections.put(player.getUUID(), connection) != connection) {
                    sendView(player, room.id, snapshot, "");
                }
            }
        }
    }

    private static void sendView(ServerPlayer player, long roundId, TrialLobby.Snapshot snapshot, String message) {
        if (!hasTrialChannels(player)) {
            return;
        }
        List<TrialView.Player> players = snapshot.players().stream().map(p -> new TrialView.Player(
                p.id(), p.playerName(), TrialView.Role.valueOf(p.role().name()), p.nationName(), p.capitalName(),
                p.flagColor(), p.startId(), p.ready(), p.swapTargetId())).toList();
        List<TrialView.Start> starts = snapshot.starts().stream().map(s -> new TrialView.Start(s.id(), s.x(), s.z())).toList();
        PacketDistributor.sendToPlayer(player, new TrialView(roundId, TrialView.Phase.valueOf(snapshot.phase().name()),
                player.getUUID(), snapshot.hostId(), players, starts, snapshot.flagColors(), snapshot.countdownSeconds(),
                snapshot.requestedAiNeighbors(), snapshot.aiNeighbors(), snapshot.participantLimit(), limitMessage(message)));
    }

    private static void sendClosed(ServerPlayer player, long roundId, UUID hostId, String message) {
        if (hasTrialChannels(player)) {
            PacketDistributor.sendToPlayer(player, new TrialView(roundId, TrialView.Phase.CLOSED, player.getUUID(),
                    hostId, List.of(), List.of(), List.of(), 0, limitMessage(message)));
        }
    }

    private static boolean hasTrialChannels(ServerPlayer player) {
        return player.connection != null && player.connection.getConnection().isConnected()
                && player.connection.hasChannel(TrialView.TYPE) && player.connection.hasChannel(TrialAction.TYPE);
    }

    private static String limitMessage(String message) {
        if (message.length() <= TrialView.MESSAGE_LIMIT) {
            return message;
        }
        int end = TrialView.MESSAGE_LIMIT;
        if (Character.isHighSurrogate(message.charAt(end - 1))) {
            end--;
        }
        return message.substring(0, end);
    }

    private static final class Room {
        private final long id;
        private final UUID hostId;
        private final TrialLobby lobby;
        private final Map<UUID, Connection> viewerConnections = new HashMap<>();
        private TrialLobby.Snapshot published;

        private Room(long id, UUID hostId, TrialLobby lobby) {
            this.id = id;
            this.hostId = hostId;
            this.lobby = lobby;
        }
    }
}
