package com.yumo233.worldbox.net;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.function.Consumer;

import org.slf4j.Logger;

import com.mojang.logging.LogUtils;
import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.client.ui.EventLogPanel;
import com.yumo233.worldbox.client.ui.GameUiClientState;
import com.yumo233.worldbox.game.GamePhase;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.game.RealmCommandAccess;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;

import io.netty.handler.codec.DecoderException;
import net.minecraft.client.Minecraft;
import net.minecraft.network.Connection;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** 地图上的王国指令只以服务端确认的本国身份执行。 */
public final class PlayerToolsNetwork {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final String VERSION = "2";
    private static final Map<ServerPlayer, Session> SESSIONS = new WeakHashMap<>();
    private static final long REQUEST_INTERVAL = 250_000_000L;
    static final int JOB_LIMIT = 24;

    private PlayerToolsNetwork() {}

    public static void onRegisterPayloads(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar(VERSION).optional();
        registrar.playToServer(Request.TYPE, Request.CODEC, (request, context) -> context.enqueueWork(() -> {
            if (context.player() instanceof ServerPlayer player && player.connection != null
                    && player.connection.hasChannel(Response.TYPE)) handle(player, request);
        }));
        registrar.playToClient(Response.TYPE, Response.CODEC, (response, context) -> {
            Connection connection = context.connection();
            context.enqueueWork(() -> Client.receive(response, connection));
        });
    }

    /** 返回正请求号。当前连线没有工具渠道时返回 0。 */
    public static long send(String kind, String mode, int cityId, int id, int x0, int z0, int x1, int z1,
                            String option, String token) {
        return Client.send(kind, mode, cityId, id, x0, z0, x1, z1, option, token);
    }

    public static void listen(Consumer<Result> listener) { Client.listener = listener; }

    public record WorkItem(int id, String label) {}

    public record Result(long requestId, String kind, boolean ok, String message, String token, List<WorkItem> jobs,
                         PreviewInfo preview) {
        public Result { jobs = List.copyOf(jobs); }

        public Result(long requestId, String kind, boolean ok, String message, String token, List<WorkItem> jobs) {
            this(requestId, kind, ok, message, token, jobs, null);
        }

        public Result(long requestId, String kind, boolean ok, String message, String token) {
            this(requestId, kind, ok, message, token, List.of());
        }
    }

    private static final class Session {
        final UUID gameId;
        final int round;
        final int owner;
        final WeakReference<SimControl> board;
        final PlayerToolService.Previews previews = new PlayerToolService.Previews();
        long lastRequest;
        long nextQuery;
        long nextChange;

        Session(UUID gameId, int round, int owner, SimControl board) {
            this.gameId = gameId;
            this.round = round;
            this.owner = owner;
            this.board = new WeakReference<>(board);
        }
    }

    private static void handle(ServerPlayer player, Request request) {
        var server = player.getServer();
        if (server == null || server.getPlayerList().getPlayer(player.getUUID()) != player) return;
        var game = GameService.state(server);
        var sim = SimHost.peek(server);
        String playerId = player.getUUID().toString();
        int owner = sim == null ? 0 : sim.playerPolityId(playerId);
        if (!game.memoryId().equals(request.gameId()) || game.round() != request.round()) {
            refuse(player, request, null, "game_changed", "对局已变更，请重新选择。");
            return;
        }
        if (game.phase() != GamePhase.RUNNING || !SandboxDimension.isSandbox(player.level())
                || !game.participants().contains(playerId) || sim == null || owner <= 0
                || sim.polity(owner) == null || sim.polity(owner).cityIds.isEmpty()) {
            refuse(player, request, null, "permission", "需要进行中对局的本国参战身份。");
            return;
        }
        Session session = SESSIONS.get(player);
        if (session == null || session.round != game.round() || session.owner != owner
                || !session.gameId.equals(game.memoryId()) || session.board.get() != sim) {
            session = new Session(game.memoryId(), game.round(), owner, sim);
            SESSIONS.put(player, session);
        }
        if (request.owner() != owner) {
            refuse(player, request, null, "owner_changed", "本国身份已变更，请重新选择。");
            return;
        }
        if (request.requestId() <= session.lastRequest) {
            // 同一序号可能已成功执行，拒绝回包也会误终结原请求。
            logRequest(request, null, "stale");
            return;
        }
        session.lastRequest = request.requestId();

        PlayerToolService.Command command = null;
        PlayerToolService.Reply result;
        try {
            command = PlayerToolService.parse(sim.size(), request.kind(), request.mode(), request.cityId(),
                    request.id(), request.x0(), request.z0(), request.x1(), request.z1(), request.option());
            boolean readOnly = command.readOnly();
            if (!readOnly && !RealmCommandAccess.canIssue(player)) {
                refuse(player, request, command, "spectator", "观战期间只能查看。");
                return;
            }
            long now = System.nanoTime();
            long next = readOnly ? session.nextQuery : session.nextChange;
            if (next != 0 && now - next < 0) {
                refuse(player, request, command, "throttled", "操作太频繁，请稍后重试。");
                return;
            }
            if (readOnly) session.nextQuery = now + REQUEST_INTERVAL;
            else session.nextChange = now + REQUEST_INTERVAL;
            result = PlayerToolService.execute(player.serverLevel(), sim, owner, command, session.previews, request.token());
        } catch (IllegalArgumentException rejected) {
            refuse(player, request, command, command == null ? "invalid" : "refused", rejected.getMessage());
            return;
        }
        logRequest(request, command, result.ok() ? "accepted" : "refused");
        reply(player, request, result.ok(), result.message(), result.token(), result.jobs(), result.preview());
    }

    private static void refuse(ServerPlayer player, Request request, PlayerToolService.Command command, String outcome, String message) {
        logRequest(request, command, outcome);
        reply(player, request, false, message, "", List.of(), null);
    }

    private static void logRequest(Request request, PlayerToolService.Command command, String outcome) {
        String option = command == null ? request.option() : command.option();
        LOGGER.info("[worldbox] player_tool request={} round={} owner={} kind={} option={} mode={} "
                        + "city={} target={} x0={} z0={} x1={} z1={} readOnly={} outcome={}",
                request.requestId(), request.round(), request.owner(), auditValue(request.kind()), auditValue(option),
                auditValue(request.mode()), request.cityId(), request.id(), request.x0(), request.z0(), request.x1(),
                request.z1(), command == null ? null : command.readOnly(), outcome);
    }

    private static String auditValue(String value) {
        return value.replaceAll("[^A-Za-z0-9:_-]", "?");
    }

    private static void reply(ServerPlayer player, Request request, boolean ok, String message, String token,
                              List<WorkItem> jobs, PreviewInfo preview) {
        String text = message == null ? "无法执行这项工具操作。" : message;
        PacketDistributor.sendToPlayer(player, new Response(request.gameId(), request.round(), request.owner(),
                new Result(request.requestId(), request.kind(), ok, text, token, jobs, preview)));
    }

    private static String trim(String value, int limit) {
        if (value.length() <= limit) return value;
        int end = limit - 1;
        if (Character.isHighSurrogate(value.charAt(end - 1))) end--;
        return value.substring(0, end) + "…";
    }

    private record Request(UUID gameId, int round, int owner, long requestId, String kind, String mode, int cityId, int id,
                           int x0, int z0, int x1, int z1, String option, String token) implements CustomPacketPayload {
        private static final Type<Request> TYPE = new Type<>(PlayerToolsNetwork.id("player_tool_request"));
        private static final StreamCodec<RegistryFriendlyByteBuf, Request> CODEC = StreamCodec.of(Request::write, Request::read);

        private static void write(RegistryFriendlyByteBuf buf, Request request) {
            buf.writeUUID(request.gameId());
            buf.writeVarInt(request.round());
            buf.writeVarInt(request.owner());
            buf.writeVarLong(request.requestId());
            buf.writeUtf(request.kind(), 16);
            buf.writeUtf(request.mode(), 8);
            buf.writeVarInt(request.cityId());
            buf.writeVarInt(request.id());
            buf.writeVarInt(request.x0());
            buf.writeVarInt(request.z0());
            buf.writeVarInt(request.x1());
            buf.writeVarInt(request.z1());
            buf.writeUtf(request.option(), 24);
            buf.writeUtf(request.token(), 40);
        }

        private static Request read(RegistryFriendlyByteBuf buf) {
            return new Request(buf.readUUID(), buf.readVarInt(), buf.readVarInt(), buf.readVarLong(), buf.readUtf(16), buf.readUtf(8),
                    buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readVarInt(),
                    buf.readVarInt(), buf.readUtf(24), buf.readUtf(40));
        }

        @Override public Type<Request> type() { return TYPE; }
    }

    private record Response(UUID gameId, int round, int owner, Result result) implements CustomPacketPayload {
        private static final Type<Response> TYPE = new Type<>(id("player_tool_result"));
        private static final StreamCodec<RegistryFriendlyByteBuf, Response> CODEC = StreamCodec.of(Response::write, Response::read);

        private static void write(RegistryFriendlyByteBuf buf, Response response) {
            Result result = response.result();
            buf.writeUUID(response.gameId());
            buf.writeVarInt(response.round());
            buf.writeVarInt(response.owner());
            buf.writeVarLong(result.requestId());
            buf.writeUtf(result.kind(), 16);
            buf.writeBoolean(result.ok());
            buf.writeUtf(trim(result.message(), 4096), 4096);
            buf.writeUtf(result.token(), 40);
            int count = Math.min(result.jobs().size(), JOB_LIMIT);
            buf.writeVarInt(count);
            for (int i = 0; i < count; i++) {
                WorkItem job = result.jobs().get(i);
                buf.writeVarInt(job.id());
                buf.writeUtf(trim(job.label(), 256), 256);
            }
            writePreview(buf, result.preview());
        }

        private static Response read(RegistryFriendlyByteBuf buf) {
            UUID gameId = buf.readUUID();
            int round = buf.readVarInt();
            int owner = buf.readVarInt();
            long request = buf.readVarLong();
            String kind = buf.readUtf(16);
            boolean ok = buf.readBoolean();
            String message = buf.readUtf(4096);
            String token = buf.readUtf(40);
            int count = buf.readVarInt();
            if (count < 0 || count > JOB_LIMIT) throw new DecoderException("Invalid work item count");
            var jobs = new ArrayList<WorkItem>(count);
            for (int i = 0; i < count; i++) jobs.add(new WorkItem(buf.readVarInt(), buf.readUtf(256)));
            return new Response(gameId, round, owner, new Result(request, kind, ok, message, token, jobs, readPreview(buf)));
        }

        private static void writePreview(RegistryFriendlyByteBuf buf, PreviewInfo preview) {
            buf.writeBoolean(preview != null);
            if (preview == null) return;
            buf.writeUtf(trim(preview.summary(), PreviewInfo.SUMMARY_LIMIT), PreviewInfo.SUMMARY_LIMIT);
            buf.writeVarInt(preview.costs().size());
            for (var cost : preview.costs()) {
                buf.writeUtf(cost.resource(), PreviewInfo.RESOURCE_LIMIT);
                buf.writeVarInt(cost.amount());
            }
        }

        private static PreviewInfo readPreview(RegistryFriendlyByteBuf buf) {
            if (!buf.readBoolean()) return null;
            String summary = buf.readUtf(PreviewInfo.SUMMARY_LIMIT);
            int count = buf.readVarInt();
            if (count < 0 || count > PreviewInfo.COST_LIMIT) throw new DecoderException("Invalid preview cost count");
            var costs = new ArrayList<PreviewInfo.Cost>(count);
            for (int i = 0; i < count; i++) {
                String resource = buf.readUtf(PreviewInfo.RESOURCE_LIMIT);
                int amount = buf.readVarInt();
                if (resource.isBlank() || amount < 0) throw new DecoderException("Invalid preview cost");
                costs.add(new PreviewInfo.Cost(resource, amount));
            }
            return new PreviewInfo(summary, costs);
        }

        @Override public Type<Response> type() { return TYPE; }
    }

    private static final class Client {
        private static long nextRequest;
        private static Consumer<Result> listener;

        static long send(String kind, String mode, int cityId, int id, int x0, int z0, int x1, int z1,
                         String option, String token) {
            var minecraft = Minecraft.getInstance();
            var connection = minecraft.getConnection();
            var game = GameUiClientState.snapshot();
            if (game == null || game.phase() != GameUiStatePayload.PHASE_RUNNING || connection == null
                    || !SandboxDimension.isSandbox(minecraft.level)
                    || !connection.getConnection().isConnected() || !connection.hasChannel(Request.TYPE)
                    || !connection.hasChannel(Response.TYPE)) return 0;
            int owner = EventLogPanel.myPolityId();
            if (owner <= 0) return 0;
            long request = ++nextRequest;
            PacketDistributor.sendToServer(new Request(game.memoryId(), game.round(), owner, request, kind, mode, cityId, id,
                    x0, z0, x1, z1, option == null ? "" : option, token == null ? "" : token));
            return request;
        }

        static void receive(Response response, Connection connection) {
            var minecraft = Minecraft.getInstance();
            var current = minecraft.getConnection();
            var game = GameUiClientState.snapshot();
            if (listener != null && current != null && current.getConnection() == connection && game != null
                    && SandboxDimension.isSandbox(minecraft.level) && game.phase() == GameUiStatePayload.PHASE_RUNNING
                    && game.round() == response.round() && game.memoryId().equals(response.gameId())
                    && EventLogPanel.myPolityId() == response.owner()) {
                listener.accept(response.result());
            }
        }
    }

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID, path);
    }
}
