package com.yumo233.worldbox.net;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.client.ui.CouncilMap;
import com.yumo233.worldbox.game.GamePhase;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sim.ColonySurvey;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;

import io.netty.handler.codec.DecoderException;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/** 地图勘察请求和只读回执，权限与路径均由服务端核定。 */
public final class ColonySurveyNetwork {
    private static final Map<ServerPlayer, Long> NEXT_ALLOWED = new WeakHashMap<>();
    private static final long QUERY_INTERVAL_NANOS = 250_000_000L;

    private ColonySurveyNetwork() {}

    public static void onRegisterPayloads(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar("1").optional();
        registrar.playToServer(Request.TYPE, Request.CODEC,
                (request, context) -> context.enqueueWork(() -> handle(request, context)));
        registrar.playToClient(Response.TYPE, Response.CODEC,
                (response, context) -> context.enqueueWork(() -> CouncilMap.acceptSurvey(response.id(), response.survey())));
    }

    private static void handle(Request request, IPayloadContext context) {
        if (!(context.player() instanceof ServerPlayer player)
                || player.connection == null || !player.connection.hasChannel(Response.TYPE)) return;
        var server = player.getServer();
        if (server == null || !SandboxDimension.isSandbox(player.level())) return;
        SimControl sim = SimHost.peek(server);
        if (sim == null || GameService.state(server).phase() != GamePhase.RUNNING
                || GameService.isTrial(server) && !GameService.trialCommander(player)) {
            reply(player, request, ColonySurvey.refused("只有进行中的对局参战者可以勘察城址"));
            return;
        }
        int polityId = sim.playerPolityId(player.getUUID().toString());
        if (polityId <= 0) {
            reply(player, request, ColonySurvey.refused("没有可勘察城址的本国领地"));
            return;
        }
        long now = System.nanoTime();
        Long next = NEXT_ALLOWED.get(player);
        if (next != null && now - next < 0) {
            reply(player, request, ColonySurvey.refused("勘察太频繁，请稍后重试"));
            return;
        }
        NEXT_ALLOWED.put(player, now + QUERY_INTERVAL_NANOS);
        ColonySurvey result = request.point()
                ? sim.surveyColonySite(polityId, request.x(), request.z())
                : sim.surveyColonyCandidates(polityId, request.cityId(), request.preference());
        reply(player, request, result);
    }

    private static void reply(ServerPlayer player, Request request, ColonySurvey survey) {
        PacketDistributor.sendToPlayer(player, new Response(request.id(), survey));
    }

    public record Request(long id, boolean point, int cityId, int x, int z, ColonySurvey.Preference preference)
            implements CustomPacketPayload {
        public static final Type<Request> TYPE = new Type<>(ColonySurveyNetwork.id("colony_survey"));
        private static final StreamCodec<RegistryFriendlyByteBuf, Request> CODEC =
                StreamCodec.of(Request::write, Request::read);

        private static void write(RegistryFriendlyByteBuf buf, Request request) {
            buf.writeVarLong(request.id());
            buf.writeBoolean(request.point());
            if (request.point()) {
                buf.writeVarInt(request.x());
                buf.writeVarInt(request.z());
            } else {
                buf.writeVarInt(request.cityId());
                buf.writeEnum(request.preference());
            }
        }

        private static Request read(RegistryFriendlyByteBuf buf) {
            long id = buf.readVarLong();
            if (buf.readBoolean()) {
                return new Request(id, true, 0, buf.readVarInt(), buf.readVarInt(), ColonySurvey.Preference.ANY);
            }
            return new Request(id, false, buf.readVarInt(), 0, 0, buf.readEnum(ColonySurvey.Preference.class));
        }

        @Override public Type<Request> type() { return TYPE; }
    }

    private record Response(long id, ColonySurvey survey) implements CustomPacketPayload {
        private static final Type<Response> TYPE = new Type<>(ColonySurveyNetwork.id("colony_survey_result"));
        private static final StreamCodec<RegistryFriendlyByteBuf, Response> CODEC =
                StreamCodec.of(Response::write, Response::read);

        private static void write(RegistryFriendlyByteBuf buf, Response response) {
            buf.writeVarLong(response.id());
            buf.writeUtf(response.survey().reason());
            buf.writeVarInt(response.survey().candidates().size());
            for (var candidate : response.survey().candidates()) {
                buf.writeVarInt(candidate.cityId());
                buf.writeUtf(candidate.cityName());
                writePoint(buf, candidate.landing());
                buf.writeVarInt(candidate.woodlandPercent());
                buf.writeVarInt(candidate.migrants());
                buf.writeVarInt(candidate.food());
                buf.writeVarInt(candidate.escort());
                buf.writeVarInt(candidate.garrisonLeft());
                buf.writeVarInt(candidate.steps());
                buf.writeVarInt(candidate.route().size());
                candidate.route().forEach(point -> writePoint(buf, point));
            }
        }

        private static Response read(RegistryFriendlyByteBuf buf) {
            long id = buf.readVarLong();
            String reason = buf.readUtf();
            int count = readLength(buf, ColonySurvey.CANDIDATE_LIMIT);
            List<ColonySurvey.Candidate> candidates = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                int city = buf.readVarInt();
                String name = buf.readUtf();
                var landing = readPoint(buf);
                int woodland = buf.readVarInt();
                int migrants = buf.readVarInt();
                int food = buf.readVarInt();
                int escort = buf.readVarInt();
                int garrison = buf.readVarInt();
                int steps = buf.readVarInt();
                int length = readLength(buf, SandboxParams.MAX_SIZE + 1);
                List<ColonySurvey.Point> route = new ArrayList<>(length);
                for (int j = 0; j < length; j++) route.add(readPoint(buf));
                candidates.add(new ColonySurvey.Candidate(city, name, landing, route, woodland,
                        migrants, food, escort, garrison, steps));
            }
            return new Response(id, new ColonySurvey(candidates, reason));
        }

        @Override public Type<Response> type() { return TYPE; }
    }

    private static int readLength(RegistryFriendlyByteBuf buf, int limit) {
        int size = buf.readVarInt();
        if (size < 0 || size > limit) throw new DecoderException("Invalid colony survey length: " + size);
        return size;
    }

    private static void writePoint(RegistryFriendlyByteBuf buf, ColonySurvey.Point point) {
        buf.writeVarInt(point.x());
        buf.writeVarInt(point.z());
    }

    private static ColonySurvey.Point readPoint(RegistryFriendlyByteBuf buf) {
        return new ColonySurvey.Point(buf.readVarInt(), buf.readVarInt());
    }

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID, path);
    }
}
