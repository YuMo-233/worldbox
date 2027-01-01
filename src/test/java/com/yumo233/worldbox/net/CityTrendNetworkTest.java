package com.yumo233.worldbox.net;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import com.yumo233.worldbox.net.CityTrendPayload.Result;
import com.yumo233.worldbox.net.CityTrendPayload.Status;
import com.yumo233.worldbox.sim.CityTrend;

import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import org.junit.jupiter.api.Test;

class CityTrendNetworkTest {
    private static final UUID GAME = new UUID(1, 2);
    private static final int ROUND = 4;

    @Test
    void rejectsPreviousGamePreviousRoundAndNonRunningPhase() {
        var request = request(0, 7);
        assertTrue(CityTrendServer.currentRound(request, GAME, ROUND, true));
        assertFalse(CityTrendServer.currentRound(request, new UUID(1, 3), ROUND, true));
        assertFalse(CityTrendServer.currentRound(request, GAME, ROUND + 1, true));
        assertFalse(CityTrendServer.currentRound(request, GAME, ROUND, false));
    }

    @Test
    void readsOnlyAuthenticatedNationAndRequestedCalendarDays() {
        var history = List.of(city(8, day(2, 60), day(6, 50), day(7, 40), day(10, 20), day(11, 10)));
        Result result = CityTrendServer.query(request(8, 4), 3, 10, polity -> {
            assertEquals(3, polity);
            return history;
        });
        assertTrue(result.ok());
        assertEquals(3, result.polityId());
        assertEquals(List.of(7L, 10L), result.cities().getFirst().days().stream().map(CityTrend.Day::day).toList());
        assertEquals(Result.empty(Status.NO_ACCESS),
                CityTrendServer.query(request(9, 4), 3, 10, polity -> history));
        assertEquals(Result.empty(Status.NO_ACCESS), CityTrendServer.query(request(0, 4), 0, 10, polity -> {
            throw new AssertionError("未获授权不应读取历史");
        }));
        assertEquals(Result.empty(Status.INVALID_QUERY),
                CityTrendServer.query(request(0, CityTrend.HISTORY_DAYS + 1), 3, 10, polity -> {
                    throw new AssertionError("无效请求不应读取历史");
                }));
    }

    @Test
    void boundsWholeNationRepliesWithoutLimitingSingleCityQueries() {
        List<CityTrend> cities = IntStream.rangeClosed(1, CityTrendPayload.MAX_CITIES + 1)
                .mapToObj(id -> city(id, day(1, 50))).toList();
        Result all = CityTrendServer.query(request(0, 1), 3, 1, polity -> cities);
        assertEquals(CityTrendPayload.MAX_CITIES, all.cities().size());
        assertTrue(all.truncated());
        int last = CityTrendPayload.MAX_CITIES + 1;
        Result single = CityTrendServer.query(request(last, 1), 3, 1, polity -> cities);
        assertEquals(List.of(cities.getLast()), single.cities());
        assertFalse(single.truncated());
        assertEquals(Status.NO_HISTORY, CityTrendServer.query(request(1, 1), 3, 10, polity -> cities).status());
    }

    @Test
    void codecsPreserveCorrelationSignedStockAndReasons() {
        var reasons = List.of(CityTrend.Cause.FAMINE, CityTrend.Cause.GRAIN_RELIEF);
        var shortage = new CityTrend.Day(42, 8, -12, 4, 2, 7, reasons);
        var result = new Result(Status.OK, 3, List.of(city(8, shortage)), false);
        roundTrip(CityTrendRequest.STREAM_CODEC, request(8, CityTrend.HISTORY_DAYS));
        roundTrip(CityTrendPayload.STREAM_CODEC, new CityTrendPayload(GAME, ROUND, 1L << 40, result));
        roundTrip(CityTrendPayload.STREAM_CODEC, new CityTrendPayload(GAME, ROUND, 2, Result.empty(Status.NO_ACCESS)));
    }

    @Test
    void codecRejectsOversizedCityListsBeforeReadingEntries() {
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            buffer.writeUUID(GAME);
            buffer.writeVarInt(ROUND);
            buffer.writeVarLong(1);
            buffer.writeEnum(Status.OK);
            buffer.writeVarInt(3);
            buffer.writeBoolean(false);
            buffer.writeVarInt(CityTrendPayload.MAX_CITIES + 1);
            assertThrows(DecoderException.class, () -> CityTrendPayload.STREAM_CODEC.decode(buffer));
        } finally {
            buffer.release();
        }
    }

    @Test
    void briefShowsDatesChangesReasonsAndFoodEstimate() {
        CityTrend.Day next = new CityTrend.Day(7, 11, 20, 4, 1, 11, List.of(CityTrend.Cause.FAMINE));
        Result result = new Result(Status.OK, 3, List.of(city(8, day(4, 60), next)), false);
        String brief = result.describe();
        assertTrue(brief.contains("第 4—7 天"));
        assertTrue(brief.contains("人口 8→11，粮食 60→20，驻军 2→4"));
        assertTrue(brief.contains("最新日结产粮 1、耗粮 11"));
        assertTrue(brief.contains("缺粮"));
        assertTrue(brief.contains("约 2.0 天"));
        assertTrue(brief.contains("优先补充粮食并暂缓扩军"));
    }

    @Test
    void briefAvoidsInferringTrendFromOneDayAndHandlesNegativeStock() {
        Result oneDay = new Result(Status.OK, 3, List.of(city(8, day(1, 50))), false);
        assertTrue(oneDay.describe().contains("数据不足，暂无趋势"));
        Result shortage = new Result(Status.OK, 3, List.of(city(8, day(1, 50), day(2, -1))), false);
        assertTrue(shortage.describe().contains("粮食 50→缺口 1"));
        assertTrue(shortage.describe().contains("预计可用 0 天"));
        Result emptyStock = new Result(Status.OK, 3, List.of(city(8, day(1, 50), day(2, 0))), false);
        assertTrue(emptyStock.describe().contains("库存见底"));
        assertFalse(emptyStock.describe().contains("口粮未供足"));
    }

    @Test void aHarvestCoversSeveralDays() {
        var harvest = new CityTrend.Day(1, 80, 300, 8, 336, 64, List.of(CityTrend.Cause.CROP_HARVEST));
        var lean = java.util.stream.LongStream.rangeClosed(2, 4)
                .mapToObj(d -> new CityTrend.Day(d, 80, 200, 8, 0, 64, List.of())).toList();
        String brief = new Result(Status.OK, 1, List.of(city(1, harvest, lean.getFirst(), lean.get(1), lean.getLast())), false).describe();
        assertTrue(brief.contains("近四天共收 336、耗 256"));
        assertFalse(brief.contains("暂缓扩军"));
    }

    private static CityTrendRequest request(int cityId, int days) {
        return new CityTrendRequest(GAME, ROUND, 1L << 40, cityId, days);
    }

    private static CityTrend city(int id, CityTrend.Day... days) {
        return new CityTrend(id, "洛阳", List.of(days));
    }

    private static CityTrend.Day day(long day, int food) {
        return new CityTrend.Day(day, 8, food, 2, 4, 5, List.of());
    }

    private static <T> void roundTrip(StreamCodec<FriendlyByteBuf, T> codec, T expected) {
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            codec.encode(buffer, expected);
            assertEquals(expected, codec.decode(buffer));
            assertFalse(buffer.isReadable());
        } finally {
            buffer.release();
        }
    }
}
