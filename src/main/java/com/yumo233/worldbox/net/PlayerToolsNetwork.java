package com.yumo233.worldbox.net;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.function.Consumer;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.client.ui.GameUiClientState;
import com.yumo233.worldbox.game.GamePhase;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sim.SimHost;

import net.minecraft.client.Minecraft;
import net.minecraft.network.Connection;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** 地图上的民生指令只以服务端确认的本国身份执行。 */
public final class PlayerToolsNetwork {
    private static final Map<ServerPlayer, Session> SESSIONS = new WeakHashMap<>();
    private static final long REQUEST_INTERVAL = 250_000_000L;
    static final int JOB_LIMIT = 24;

    private PlayerToolsNetwork() {}

    public static void onRegisterPayloads(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar("1").optional();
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

    public record Result(long requestId, String kind, boolean ok, String message, String token, List<WorkItem> jobs) {
        public Result { jobs = List.copyOf(jobs); }

        public Result(long requestId, String kind, boolean ok, String message, String token) {
            this(requestId, kind, ok, message, token, List.of());
        }
    }

    private static final class Session {
        final UUID gameId;
        final int round;
        final int owner;
        final PlayerToolService.Previews previews = new PlayerToolService.Previews();
        long lastRequest;
        long nextQuery;
        long nextChange;

        Session(UUID gameId, int round, int owner) {
            this.gameId = gameId;
            this.round = round;
            this.owner = owner;
        }
    }

    private static void handle(ServerPlayer player, Request request) {
        var server = player.getServer();
        if (server == null || server.getPlayerList().getPlayer(player.getUUID()) != player) return;
        var game = GameService.state(server);
        var sim = SimHost.peek(server);
        int owner = sim == null ? 0 : sim.playerPolityId(player.getUUID().toString());
        if (!game.memoryId().equals(request.gameId()) || game.round() != request.round()) {
            reply(player, request, false, "对局已变更，请重新选择。", "");
            return;
        }
        if (game.phase() != GamePhase.RUNNING || !SandboxDimension.isSandbox(player.level())
                || !game.participants().contains(player.getUUID().toString()) || sim == null || owner <= 0
                || sim.polity(owner) == null || sim.polity(owner).cityIds.isEmpty()) {
            reply(player, request, false, "需要进行中对局的本国参战身份。", "");
            return;
        }
        try {
            var command = PlayerToolService.parse(sim.size(), request.kind(), request.mode(), request.cityId(),
                    request.id(), request.x0(), request.z0(), request.x1(), request.z1(), request.option());
            if (player.isSpectator() && !command.readOnly()) {
                reply(player, request, false, "观战期间只能查看。", "");
                return;
            }
            Session session = SESSIONS.get(player);
            if (session == null || session.round != game.round() || session.owner != owner
                    || !session.gameId.equals(game.memoryId())) {
                session = new Session(game.memoryId(), game.round(), owner);
                SESSIONS.put(player, session);
            }
            if (request.requestId() <= session.lastRequest) return;
            session.lastRequest = request.requestId();
            long now = System.nanoTime();
            long next = command.readOnly() ? session.nextQuery : session.nextChange;
            if (next != 0 && now - next < 0) {
                reply(player, request, false, "操作太频繁，请稍后重试。", "");
                return;
            }
            if (command.readOnly()) session.nextQuery = now + REQUEST_INTERVAL;
            else session.nextChange = now + REQUEST_INTERVAL;
            var result = PlayerToolService.execute(player.serverLevel(), sim, owner, command, session.previews, request.token());
            reply(player, request, result.ok(), result.message(), result.token(), result.jobs());
        } catch (IllegalArgumentException rejected) {
            reply(player, request, false, rejected.getMessage(), "");
        }
    }

    private static void reply(ServerPlayer player, Request request, boolean ok, String message, String token) {
        reply(player, request, ok, message, token, List.of());
    }

    private static void reply(ServerPlayer player, Request request, boolean ok, String message, String token, List<WorkItem> jobs) {
        String text = message == null ? "无法执行这项工具操作。" : message;
        PacketDistributor.sendToPlayer(player, new Response(request.gameId(), request.round(),
                new Result(request.requestId(), request.kind(), ok, trim(text, 4096), token, jobs)));
    }

    private static String trim(String value, int limit) {
        return value.length() <= limit ? value : value.substring(0, limit - 1) + "…";
    }

    private record Request(UUID gameId, int round, long requestId, String kind, String mode, int cityId, int id,
                           int x0, int z0, int x1, int z1, String option, String token) implements CustomPacketPayload {
        private static final Type<Request> TYPE = new Type<>(PlayerToolsNetwork.id("player_tool_request"));
        private static final StreamCodec<RegistryFriendlyByteBuf, Request> CODEC = StreamCodec.of(Request::write, Request::read);

        private static void write(RegistryFriendlyByteBuf buf, Request request) {
            buf.writeUUID(request.gameId());
            buf.writeVarInt(request.round());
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
            return new Request(buf.readUUID(), buf.readVarInt(), buf.readVarLong(), buf.readUtf(16), buf.readUtf(8),
                    buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readVarInt(),
                    buf.readVarInt(), buf.readUtf(24), buf.readUtf(40));
        }

        @Override public Type<Request> type() { return TYPE; }
    }

    private record Response(UUID gameId, int round, Result result) implements CustomPacketPayload {
        private static final Type<Response> TYPE = new Type<>(id("player_tool_result"));
        private static final StreamCodec<RegistryFriendlyByteBuf, Response> CODEC = StreamCodec.of(Response::write, Response::read);

        private static void write(RegistryFriendlyByteBuf buf, Response response) {
            Result result = response.result();
            buf.writeUUID(response.gameId());
            buf.writeVarInt(response.round());
            buf.writeVarLong(result.requestId());
            buf.writeUtf(result.kind(), 16);
            buf.writeBoolean(result.ok());
            buf.writeUtf(result.message(), 4096);
            buf.writeUtf(result.token(), 40);
            buf.writeVarInt(result.jobs().size());
            for (WorkItem job : result.jobs()) {
                buf.writeVarInt(job.id());
                buf.writeUtf(trim(job.label(), 256), 256);
            }
        }

        private static Response read(RegistryFriendlyByteBuf buf) {
            UUID gameId = buf.readUUID();
            int round = buf.readVarInt();
            long request = buf.readVarLong();
            String kind = buf.readUtf(16);
            boolean ok = buf.readBoolean();
            String message = buf.readUtf(4096);
            String token = buf.readUtf(40);
            int count = buf.readVarInt();
            if (count < 0 || count > JOB_LIMIT) throw new io.netty.handler.codec.DecoderException("Invalid work item count");
            var jobs = new ArrayList<WorkItem>(count);
            for (int i = 0; i < count; i++) jobs.add(new WorkItem(buf.readVarInt(), buf.readUtf(256)));
            return new Response(gameId, round, new Result(request, kind, ok, message, token, jobs));
        }

        @Override public Type<Response> type() { return TYPE; }
    }

    private static final class Client {
        private static long nextRequest;
        private static Consumer<Result> listener;

        static long send(String kind, String mode, int cityId, int id, int x0, int z0, int x1, int z1,
                         String option, String token) {
            var connection = Minecraft.getInstance().getConnection();
            var game = GameUiClientState.snapshot();
            if (game == null || game.phase() != GameUiStatePayload.PHASE_RUNNING || connection == null
                    || !connection.getConnection().isConnected() || !connection.hasChannel(Request.TYPE)
                    || !connection.hasChannel(Response.TYPE)) return 0;
            long request = ++nextRequest;
            PacketDistributor.sendToServer(new Request(game.memoryId(), game.round(), request, kind, mode, cityId, id,
                    x0, z0, x1, z1, option == null ? "" : option, token == null ? "" : token));
            return request;
        }

        static void receive(Response response, Connection connection) {
            var current = Minecraft.getInstance().getConnection();
            var game = GameUiClientState.snapshot();
            if (listener != null && current != null && current.getConnection() == connection && game != null
                    && game.round() == response.round() && game.memoryId().equals(response.gameId())) {
                listener.accept(response.result());
            }
        }
    }

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID, path);
    }
}
