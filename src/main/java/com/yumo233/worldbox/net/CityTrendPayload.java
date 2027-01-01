package com.yumo233.worldbox.net;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.sim.CityTrend;

import io.netty.handler.codec.DecoderException;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** 由请求触发的私有城市历史，仅回给该请求的发起人。 */
public record CityTrendPayload(UUID gameId, int round, long requestId, Result result)
        implements CustomPacketPayload {
    public enum Status { OK, NO_HISTORY, NO_ACCESS, STALE_GAME, UNAVAILABLE, INVALID_QUERY, BUSY }

    public record Result(Status status, int polityId, List<CityTrend> cities, boolean truncated) {
        public Result {
            cities = List.copyOf(cities);
        }

        static Result empty(Status status) {
            return new Result(status, 0, List.of(), false);
        }

        public boolean ok() {
            return status == Status.OK;
        }

        /** 面向问策和本地问答的结算简报。 */
        public String describe() {
            return CityTrendBrief.describe(this);
        }
    }

    static final int MAX_CITIES = 64;
    private static final int MAX_NAME = 128;
    public static final Type<CityTrendPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID, "city_trend_result"));
    public static final StreamCodec<FriendlyByteBuf, CityTrendPayload> STREAM_CODEC =
            StreamCodec.of(CityTrendPayload::write, CityTrendPayload::read);

    @Override public Type<CityTrendPayload> type() { return TYPE; }

    private static void write(FriendlyByteBuf buf, CityTrendPayload payload) {
        buf.writeUUID(payload.gameId);
        buf.writeVarInt(payload.round);
        buf.writeVarLong(payload.requestId);
        Result result = payload.result;
        buf.writeEnum(result.status);
        buf.writeVarInt(result.polityId);
        buf.writeBoolean(result.truncated);
        buf.writeVarInt(result.cities.size());
        for (CityTrend city : result.cities) {
            buf.writeVarInt(city.cityId());
            String name = city.cityName();
            if (name.length() > MAX_NAME) {
                int end = Character.isHighSurrogate(name.charAt(MAX_NAME - 1)) ? MAX_NAME - 1 : MAX_NAME;
                name = name.substring(0, end);
            }
            buf.writeUtf(name, MAX_NAME);
            buf.writeVarInt(city.days().size());
            for (CityTrend.Day day : city.days()) {
                buf.writeVarLong(day.day());
                buf.writeVarInt(day.population());
                buf.writeVarInt(day.food());
                buf.writeVarInt(day.garrison());
                buf.writeVarInt(day.foodProduced());
                buf.writeVarInt(day.foodConsumed());
                buf.writeVarInt(day.causes().size());
                for (CityTrend.Cause cause : day.causes()) {
                    buf.writeEnum(cause);
                }
            }
        }
    }

    private static CityTrendPayload read(FriendlyByteBuf buf) {
        UUID gameId = buf.readUUID();
        int round = buf.readVarInt();
        long requestId = buf.readVarLong();
        Status status = readEnum(buf, Status.values());
        int polityId = buf.readVarInt();
        boolean truncated = buf.readBoolean();
        int cityCount = readCount(buf, MAX_CITIES);
        if (status != Status.OK && cityCount != 0 || status == Status.OK && (cityCount == 0 || polityId <= 0)) {
            throw new DecoderException("无效的城市趋势结果");
        }
        List<CityTrend> cities = new ArrayList<>(cityCount);
        for (int i = 0; i < cityCount; i++) {
            int cityId = buf.readVarInt();
            String name = buf.readUtf(MAX_NAME);
            int dayCount = readCount(buf, CityTrend.HISTORY_DAYS);
            List<CityTrend.Day> days = new ArrayList<>(dayCount);
            for (int j = 0; j < dayCount; j++) {
                days.add(readDay(buf));
            }
            cities.add(new CityTrend(cityId, name, days));
        }
        return new CityTrendPayload(gameId, round, requestId, new Result(status, polityId, cities, truncated));
    }

    private static CityTrend.Day readDay(FriendlyByteBuf buf) {
        long day = buf.readVarLong();
        int population = buf.readVarInt();
        int food = buf.readVarInt();
        int garrison = buf.readVarInt();
        int produced = buf.readVarInt();
        int consumed = buf.readVarInt();
        CityTrend.Cause[] values = CityTrend.Cause.values();
        int count = readCount(buf, values.length);
        List<CityTrend.Cause> causes = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            causes.add(readEnum(buf, values));
        }
        return new CityTrend.Day(day, population, food, garrison, produced, consumed, causes);
    }

    private static int readCount(FriendlyByteBuf buf, int max) {
        int count = buf.readVarInt();
        if (count < 0 || count > max) {
            throw new DecoderException("无效的城市趋势列表长度");
        }
        return count;
    }

    private static <E> E readEnum(FriendlyByteBuf buf, E[] values) {
        int id = buf.readVarInt();
        if (id < 0 || id >= values.length) {
            throw new DecoderException("未知的城市趋势枚举");
        }
        return values[id];
    }
}
