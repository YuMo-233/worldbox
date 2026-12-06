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

    // ------------------------------------------------------------------ A2：居民活跃集（G210-5）

    private static SimSnapshot withResidents(List<SimSnapshot.ResidentInfo> residents) {
        List<SimSnapshot.PolityInfo> polities = List.of(
                new SimSnapshot.PolityInfo(7, "玩家部落", 0xFF4FA3FF, 3, 3, 480));
        List<SimSnapshot.CityInfo> cities = List.of(
                new SimSnapshot.CityInfo(3, 7, "首府", 500, 510, 120, 567, 30, 72, 4, 2, 1, 60),
                new SimSnapshot.CityInfo(4, 7, "边境哨所", 800, 200, 60, 120, 12, 55, 1, 1, 0, 40),
                new SimSnapshot.CityInfo(5, 7, "牧场", 640, 380, 40, 200, 5, 60, 1, 1, 0, 40));
        return new SimSnapshot(42L, 2, 1024, 1234L,
                SimSnapshot.SELECT_NONE, 0, true, true, true, false,
                true, true, true, true, 100,
                polities, cities, List.of(), List.of(), residents);
    }

    @Test
    void roundTripResidents() {
        List<SimSnapshot.ResidentInfo> residents = List.of(
                new SimSnapshot.ResidentInfo(1, 3, (byte) 0, 501.25f, 509.5f),
                new SimSnapshot.ResidentInfo(2, 3, (byte) 1, 505.75f, 512.125f),
                new SimSnapshot.ResidentInfo(3, 4, (byte) 0, 798.5f, 201.0f),
                new SimSnapshot.ResidentInfo(4, 4, (byte) 1, 801.5f, 199.0f),
                new SimSnapshot.ResidentInfo(5, 5, (byte) 0, 640.0f, 380.0f),
                new SimSnapshot.ResidentInfo(6, 5, (byte) 0, 641.0f, 381.0f));
        SimSnapshot snapshot = withResidents(residents);
        SimSnapshot decoded = SimSnapshot.decode(snapshot.encode());

        assertEquals(residents, decoded.residents(), "人数 / id / cityId / duty / 坐标必须逐条一致");
        assertEquals(6, decoded.residents().size());
        assertFalse(decoded.residents().get(0).soldier(), "duty=0 是平民");
        assertTrue(decoded.residents().get(1).soldier(), "duty=1 是士兵");
        assertEquals(3, decoded.residents().get(0).cityId());
    }

    @Test
    void clipsResidentsToHardLimit() {
        List<SimSnapshot.ResidentInfo> many = new ArrayList<>();
        // 故意倒序塞，验证截断按 id 升序挑前 256 个
        for (int i = 400; i >= 1; i--) {
            many.add(new SimSnapshot.ResidentInfo(i, 3, (byte) (i % 2), 500.0f + i * 0.25f, 510.0f));
        }
        SimSnapshot snapshot = withResidents(many);
        assertEquals(SimSnapshot.MAX_RESIDENTS_IN_SNAPSHOT, snapshot.residents().size());
        assertEquals(1, snapshot.residents().get(0).id(), "截断后必须从最小的 id 开始");
        assertEquals(256, snapshot.residents().get(255).id());

        SimSnapshot decoded = SimSnapshot.decode(snapshot.encode());
        assertEquals(SimSnapshot.MAX_RESIDENTS_IN_SNAPSHOT, decoded.residents().size());
        assertEquals(snapshot.residents(), decoded.residents());
    }

    @Test
    void decodeTruncatesOversizedResidentBlock() {
        List<SimSnapshot.ResidentInfo> full = new ArrayList<>();
        for (int i = 1; i <= SimSnapshot.MAX_RESIDENTS_IN_SNAPSHOT; i++) {
            full.add(new SimSnapshot.ResidentInfo(i, 3, (byte) 0, 500.0f, 510.0f));
        }
        List<SimSnapshot.ResidentInfo> fewer = new ArrayList<>(
                full.subList(0, SimSnapshot.MAX_RESIDENTS_IN_SNAPSHOT - 1));

        byte[] empty = withResidents(List.of()).encode();
        byte[] payload256 = withResidents(full).encode();
        byte[] payload255 = withResidents(fewer).encode();
        int countOffset = empty.length - 1;
        // 编码是确定性的：255 / 256 两版只有最后一条记录不同、count varint 都是 2 字节，
        // 所以第 256 条记录 = 256 版尾巴那一截。
        byte[] record = java.util.Arrays.copyOfRange(payload256, payload255.length, payload256.length);

        // 造一个「声明 300 人、实际跟了 300 条记录」的流：解码必须只取前 256 条，且不报错
        byte[] stream = new byte[payload255.length + 45 * record.length];
        System.arraycopy(payload256, 0, stream, 0, payload255.length);
        stream[countOffset] = (byte) 0xAC; // 300
        stream[countOffset + 1] = 0x02;
        int cursor = payload255.length;
        for (int i = 0; i < 45; i++) {
            System.arraycopy(record, 0, stream, cursor, record.length);
            cursor += record.length;
        }

        SimSnapshot decoded = SimSnapshot.decode(stream);
        assertEquals(SimSnapshot.MAX_RESIDENTS_IN_SNAPSHOT, decoded.residents().size(),
                "解码对人数做同样的硬上限，超了直接截断不报错");
    }

    @Test
    void emptyResidentsRoundTrip() {
        SimSnapshot decoded = SimSnapshot.decode(withResidents(List.of()).encode());
        assertTrue(decoded.residents().isEmpty(), "没有玩家在沙盘里时活跃集为空，不该退回全图全量");
    }
}
