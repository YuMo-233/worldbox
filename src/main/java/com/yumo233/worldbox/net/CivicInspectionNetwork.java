package com.yumo233.worldbox.net;

import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.client.ui.CivicInspectionClient;
import com.yumo233.worldbox.entity.FarmProduction;
import com.yumo233.worldbox.entity.ResidentDeaths;
import com.yumo233.worldbox.game.GamePhase;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.game.GameState;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CivicBook;
import com.yumo233.worldbox.sim.CivicJob;
import com.yumo233.worldbox.sim.HousingCapacity;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** 只读取玩家当前查看的一个目标，不为观察加载区块或推进施工。 */
public final class CivicInspectionNetwork {
    private static final Map<MinecraftServer, DeathSession> DEATHS = new IdentityHashMap<>();
    private static final Map<ServerPlayer, Integer> LAST_QUERY = new WeakHashMap<>();

    private CivicInspectionNetwork() {}

    static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1").optional()
                .playToServer(Request.TYPE, Request.CODEC, (request, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof ServerPlayer player && player.connection != null
                            && player.connection.getConnection() == context.connection()) reply(player, request);
                }))
                .playToClient(Response.TYPE, Response.CODEC, (response, context) -> {
                    var connection = context.connection();
                    context.enqueueWork(() -> CivicInspectionClient.receive(response, connection));
                });
    }

    static void observe(MinecraftServer server, GameState game, SimControl sim) {
        if (sim == null || game.phase() != GamePhase.RUNNING) {
            DEATHS.remove(server);
            return;
        }
        DeathSession previous = DEATHS.get(server);
        if (previous != null && previous.sim() == sim && previous.round() == game.round()
                && previous.gameId().equals(game.memoryId())) return;
        // 旧存档的账本按整数编号存储，跨局复用编号，不能把开局前的记录归到眼前居民。
        Map<Integer, ResidentDeaths.Death> before = new HashMap<>();
        for (var death : ResidentDeaths.get(server).all()) before.put(death.residentId(), death);
        DEATHS.put(server, new DeathSession(sim, game.memoryId(), game.round(), before));
    }

    static void stopped(MinecraftServer server) {
        DEATHS.remove(server);
    }

    private static void reply(ServerPlayer player, Request request) {
        MinecraftServer server = player.getServer();
        ServerLevel level = player.serverLevel();
        if (server == null || !SandboxDimension.isSandbox(level) || !player.connection.hasChannel(Response.TYPE)
                || request.serial() <= 0 || request.cityId() <= 0 || request.residentId() < 0) return;
        var game = GameService.state(server);
        if (game.phase() != GamePhase.RUNNING || game.round() != request.round()
                || !game.memoryId().equals(request.gameId())) return;
        SimControl sim = SimHost.peek(server);
        if (sim == null) return;
        int tick = server.getTickCount();
        Integer last = LAST_QUERY.get(player);
        if (last != null && tick - last < 5) return;
        LAST_QUERY.put(player, tick);

        City city = sim.city(request.cityId());
        CityReading reading = null;
        DeathReading death = null;
        if (request.residentId() == 0) {
            if (city != null) reading = cityReading(level, sim, city);
        } else if (sim.resident(request.residentId()) == null) {
            observe(server, game, sim);
            var known = ResidentDeaths.get(server).get(request.residentId());
            if (known != null && known.cityId() == request.cityId()
                    && known != DEATHS.get(server).before().get(request.residentId())) {
                death = new DeathReading(known.cause(), known.killer());
            }
        }
        PacketDistributor.sendToPlayer(player, new Response(request.serial(), reading, death));
    }

    private static CityReading cityReading(ServerLevel level, SimControl sim, City city) {
        var server = level.getServer();
        if (sim.relocating(city.id)) return new CityReading(-1, -1, null, 0, 0, Site.MOVING, -1, 0);
        var plan = CityBuilder.planOf(server, city.id);
        int homes = plan == null ? -1 : CityBuilder.finishedHomes(server, city.id);
        int unhoused = homes < 0 ? -1 : (int) Math.max(0, city.population - (long) homes * HousingCapacity.PER_HOME);
        int crops = sim.usesPhysicalFood()
                ? FarmProduction.effectiveCropCount(level, city, CityBuilder.farmSlotsOf(server, city.id)).orElse(-1) : -1;
        var stage = CityBuilder.constructionStage(server, city.id);
        var demand = CityBuilder.materialDemand(server, city.id);
        int wood = Math.max(0, demand.wood() - city.wood);
        int stone = Math.max(0, demand.stone() - city.stone);
        Site site = plan == null && stage == null ? Site.SURVEY : Site.NORMAL;
        if (wood == 0 && stone == 0) {
            var target = CityBuilder.nextConstruction(server, city.id);
            if (target != null) {
                var pos = target.pos();
                if (sim.usesPhysicalFood() && sim.civic().reserved(pos.getX(), pos.getZ())) {
                    site = Site.RESERVED;
                } else if (level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4) == null) {
                    site = Site.UNLOADED;
                }
            }
        }
        int grain = -1, reapers = 0;
        if (sim.usesPhysicalFood()) {
            grain = 0;
            for (var job : sim.civic().jobs()) {
                if (job.cityId != city.id || job.owner != city.polityId || !job.active() || job.verifySource) continue;
                if (job.hasCargo() && "GRAIN".equals(job.item)) grain += job.amount;
                else if (CivicBook.harvest(job) && job.assigned()
                        && (job.stage == CivicJob.Stage.OUTBOUND || job.stage == CivicJob.Stage.WORKING)) reapers++;
            }
        }
        return new CityReading(unhoused, crops, stage, wood, stone, site, grain, reapers);
    }

    private record DeathSession(SimControl sim, UUID gameId, int round, Map<Integer, ResidentDeaths.Death> before) {}

    public enum Site { NORMAL, SURVEY, MOVING, RESERVED, UNLOADED }
    public record CityReading(int unhoused, int crops, CityBuilder.Stage stage, int wood, int stone, Site site,
                              int fieldCargo, int reapers) {}
    public record DeathReading(String cause, String killer) {}

    public record Request(UUID gameId, int round, long serial, int cityId, int residentId) implements CustomPacketPayload {
        public static final Type<Request> TYPE = new Type<>(id("civic_inspection"));
        private static final StreamCodec<RegistryFriendlyByteBuf, Request> CODEC = StreamCodec.of((buf, value) -> {
            buf.writeUUID(value.gameId());
            buf.writeVarInt(value.round());
            buf.writeVarLong(value.serial());
            buf.writeVarInt(value.cityId());
            buf.writeVarInt(value.residentId());
        }, buf -> new Request(buf.readUUID(), buf.readVarInt(), buf.readVarLong(), buf.readVarInt(), buf.readVarInt()));

        @Override public Type<Request> type() { return TYPE; }
    }

    public record Response(long serial, CityReading city, DeathReading death) implements CustomPacketPayload {
        public static final Type<Response> TYPE = new Type<>(id("civic_inspection_result"));
        private static final StreamCodec<RegistryFriendlyByteBuf, Response> CODEC = StreamCodec.of(Response::write, Response::read);

        private static void write(RegistryFriendlyByteBuf buf, Response value) {
            buf.writeVarLong(value.serial());
            var city = value.city();
            buf.writeBoolean(city != null);
            if (city != null) {
                buf.writeVarInt(city.unhoused());
                buf.writeVarInt(city.crops());
                buf.writeBoolean(city.stage() != null);
                if (city.stage() != null) buf.writeEnum(city.stage());
                buf.writeVarInt(city.wood());
                buf.writeVarInt(city.stone());
                buf.writeEnum(city.site());
                buf.writeVarInt(city.fieldCargo());
                buf.writeVarInt(city.reapers());
            }
            var death = value.death();
            buf.writeBoolean(death != null);
            if (death != null) {
                buf.writeUtf(death.cause());
                buf.writeUtf(death.killer());
            }
        }

        private static Response read(RegistryFriendlyByteBuf buf) {
            long serial = buf.readVarLong();
            CityReading city = null;
            if (buf.readBoolean()) {
                city = new CityReading(buf.readVarInt(), buf.readVarInt(),
                        buf.readBoolean() ? buf.readEnum(CityBuilder.Stage.class) : null,
                        buf.readVarInt(), buf.readVarInt(), buf.readEnum(Site.class), buf.readVarInt(), buf.readVarInt());
            }
            DeathReading death = buf.readBoolean() ? new DeathReading(buf.readUtf(), buf.readUtf()) : null;
            return new Response(serial, city, death);
        }

        @Override public Type<Response> type() { return TYPE; }
    }

    private static ResourceLocation id(String key) {
        return ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID, key);
    }
}
