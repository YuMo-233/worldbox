package com.yumo233.worldbox.net;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * {@link SimSnapshot} 的纯 Java 编解码测试（M4-3 门禁的一部分）。
 *
 * <p>不碰 Minecraft：快照是纯数据，直接 new 出来 encode / decode 对着比。</p>
 */
class SimSnapshotTest {

    @Test
    void roundTripEmptyLists() {
        SimSnapshot snapshot = new SimSnapshot(0L, 0, 1024, Long.MAX_VALUE,
                SimSnapshot.SELECT_NONE, 0, true, true, true, true,
                List.of(), List.of(), List.of());
        SimSnapshot decoded = SimSnapshot.decode(snapshot.encode());

        assertEquals(0L, decoded.day());
        assertEquals(0, decoded.speed());
        assertEquals(1024, decoded.size());
        assertEquals(Long.MAX_VALUE, decoded.nextTickInMillis(), "暂停时的 Long.MAX_VALUE 必须原样往返");
        assertEquals(SimSnapshot.SELECT_NONE, decoded.selectedKind());
        assertTrue(decoded.hud());
        assertTrue(decoded.labels());
        assertTrue(decoded.territory());
        assertTrue(decoded.armiesOn());
        assertTrue(decoded.cities().isEmpty());
        assertTrue(decoded.armies().isEmpty());
        assertTrue(decoded.polities().isEmpty());
    }

    @Test
    void roundTripAllFields() {
        List<SimSnapshot.PolityInfo> polities = List.of(
                new SimSnapshot.PolityInfo(7, "玩家部落", 0xFF4FA3FF, 3, 2, 480));
        List<SimSnapshot.CityInfo> cities = List.of(
                new SimSnapshot.CityInfo(3, 7, "首府", 500, 510, 1234, 567, 89, 72, 4, 2, 1, 60),
                new SimSnapshot.CityInfo(4, 7, "边境哨所", 800, 200, 300, 120, 20, 55, 1, 1, 0, 40));
        List<SimSnapshot.ArmyInfo> armies = List.of(
                new SimSnapshot.ArmyInfo(2, 7, 3, 640, 380, 66, 4, true));

        SimSnapshot snapshot = new SimSnapshot(42L, 2, 1024, 1234L,
                SimSnapshot.SELECT_CITY, 3, true, false, true, false,
                polities, cities, armies);
        SimSnapshot decoded = SimSnapshot.decode(snapshot.encode());

        assertEquals(42L, decoded.day());
        assertEquals(2, decoded.speed());
        assertEquals(1234L, decoded.nextTickInMillis());
        assertEquals(SimSnapshot.SELECT_CITY, decoded.selectedKind());
        assertEquals(3, decoded.selectedId());
        assertTrue(decoded.hud());
        assertFalse(decoded.labels());
        assertTrue(decoded.territory());
        assertFalse(decoded.armiesOn());
        assertEquals(polities, decoded.polities());
        assertEquals(cities, decoded.cities());
        assertEquals(armies, decoded.armies());
        assertEquals(0xFF4FA3FF, decoded.polityColor(7));
    }

    @Test
    void roundTripFiveHundredCities() {
        List<SimSnapshot.CityInfo> cities = new ArrayList<>();
        for (int i = 0; i < 500; i++) {
            cities.add(new SimSnapshot.CityInfo(i, i % 8, "城" + i, i * 3, i * 5,
                    100 + i, 50 + i, 10 + i % 40, 50 + i % 50, i % 5, 1 + i % 4, i % 3,
                    40 + (i % 4) * 30));
        }
        SimSnapshot snapshot = new SimSnapshot(999L, 4, 1024, 500L,
                SimSnapshot.SELECT_ARMY, 12, true, true, true, true,
                List.of(), cities, List.of());
        byte[] data = snapshot.encode();
        assertTrue(data.length < SimSnapshot.MAX_BYTES, "500 城的快照必须远小于 2MB 上限：" + data.length);

        SimSnapshot decoded = SimSnapshot.decode(data);
        assertEquals(500, decoded.cities().size());
        assertEquals(cities.get(0), decoded.cities().get(0));
        assertEquals(cities.get(499), decoded.cities().get(499));
        assertEquals(SimSnapshot.SELECT_ARMY, decoded.selectedKind());
        assertEquals(12, decoded.selectedId());
    }

    @Test
    void longNameGetsTruncatedNotBroken() {
        StringBuilder name = new StringBuilder();
        for (int i = 0; i < 100; i++) {
            name.append("郁");
        }
        SimSnapshot snapshot = new SimSnapshot(1L, 1, 512, 10L,
                SimSnapshot.SELECT_NONE, 0, true, true, true, true,
                List.of(new SimSnapshot.PolityInfo(1, name.toString(), 0xFFFFFFFF, 0, 0, 0)),
                List.of(), List.of());
        SimSnapshot decoded = SimSnapshot.decode(snapshot.encode());
        String decodedName = decoded.polities().get(0).name();
        assertTrue(decodedName.getBytes(java.nio.charset.StandardCharsets.UTF_8).length <= SimSnapshot.MAX_NAME_BYTES,
                "名字必须按 UTF-8 字节截断，不能超上限");
        assertTrue(decodedName.length() > 0, "截断后不该变成空串");
        assertTrue(decodedName.matches("郁+"), "截断后每个字符都该是完整的「郁」，不能出现半个字符");
    }

    @Test
    void rejectsBadMagicAndTruncatedData() {
        SimSnapshot snapshot = new SimSnapshot(1L, 1, 512, 10L,
                SimSnapshot.SELECT_NONE, 0, true, true, true, true,
                List.of(), List.of(), List.of());
        byte[] data = snapshot.encode();
        byte[] badMagic = data.clone();
        badMagic[0] ^= 0x7F;
        assertThrows(IllegalArgumentException.class, () -> SimSnapshot.decode(badMagic));

        byte[] truncated = new byte[data.length - 2];
        System.arraycopy(data, 0, truncated, 0, truncated.length);
        assertThrows(IllegalArgumentException.class, () -> SimSnapshot.decode(truncated));

        assertThrows(IllegalArgumentException.class, () -> SimSnapshot.decode(new byte[0]));
    }

    @Test
    void signatureChangesWithState() {
        SimSnapshot a = new SimSnapshot(1L, 1, 512, 10L,
                SimSnapshot.SELECT_NONE, 0, true, true, true, true,
                List.of(), List.of(), List.of());
        SimSnapshot b = new SimSnapshot(2L, 1, 512, 10L,
                SimSnapshot.SELECT_NONE, 0, true, true, true, true,
                List.of(), List.of(), List.of());
        assertTrue(a.signature() != b.signature(), "天数变了签名必须变");
    }
}