package com.yumo233.worldbox.net;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.sim.internal.SandboxSim;
import com.yumo233.worldbox.sim.SimEnding;
import com.yumo233.worldbox.sim.CreatureSpecies;
import com.yumo233.worldbox.sim.CreatureState;
import com.yumo233.worldbox.sim.ResidentActivity;
import com.yumo233.worldbox.sim.ResidentAppearance;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.ResidentJob;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.SimTerrain;
import com.yumo233.worldbox.sim.Stance;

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

        assertEquals(-1, decoded.trialTime());
        assertEquals(479, SimSnapshot.decode(snapshot.withTrialTime(479).encode()).trialTime());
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

    // ------------------------------------------------------------------ item 104：快照 v7 交战对

    @Test
    void warsAreSortedDedupedAndRoundTrip() {
        List<SimSnapshot.WarInfo> raw = List.of(
                new SimSnapshot.WarInfo(9, 4),
                new SimSnapshot.WarInfo(2, 7),
                new SimSnapshot.WarInfo(7, 2));
        SimSnapshot snapshot = new SimSnapshot(5L, 1, 512, 10L,
                SimSnapshot.SELECT_NONE, 0, true, true, true, true, true, true, true, true, 1,
                List.of(), List.of(), List.of(), List.of(), 0, List.of(), raw, List.of());
        assertEquals(List.of(new SimSnapshot.WarInfo(2, 7), new SimSnapshot.WarInfo(4, 9)),
                snapshot.wars(), "交战对必须保证 polityA<polityB、去重、按 (a,b) 升序");
        assertTrue(snapshot.atWar(2, 7));
        assertTrue(snapshot.atWar(7, 2), "atWar 两个方向都要成立");
        assertFalse(snapshot.atWar(2, 4));

        SimSnapshot decoded = SimSnapshot.decode(snapshot.encode());
        assertEquals(snapshot.wars(), decoded.wars(), "交战对必须原样往返");
        assertTrue(decoded.atWar(4, 9));
    }

    @Test
    void signatureChangesWithWars() {
        SimSnapshot peace = new SimSnapshot(5L, 1, 512, 10L,
                SimSnapshot.SELECT_NONE, 0, true, true, true, true,
                List.of(), List.of(), List.of());
        SimSnapshot war = new SimSnapshot(5L, 1, 512, 10L,
                SimSnapshot.SELECT_NONE, 0, true, true, true, true, true, true, true, true, 1,
                List.of(), List.of(), List.of(), List.of(), 0, List.of(),
                List.of(new SimSnapshot.WarInfo(2, 7)), List.of());
        assertTrue(peace.signature() != war.signature(), "开战必须改变快照签名，客户端才会重建战线");
    }

    /**
     * 版本号只要不是 {@link SimSnapshot#VERSION} 就明确拒绝，绝不「按老格式猜着读」。
     *
     * <p>v10 在政体块里多写了一个联盟 id，老快照照新格式读会<b>错位</b>，还会读出一个假的 0
     * （「这个国没入盟」），客户端于是把它画成王国色 —— 这比直接报错难查得多。所以一律拒绝。</p>
     */
    @Test
    void oldSnapshotVersionsAreRejectedOutright() {
        SimSnapshot snapshot = new SimSnapshot(7L, 1, 512, 10L,
                SimSnapshot.SELECT_NONE, 0, true, true, true, true,
                List.of(), List.of(), List.of());
        byte[] bytes = snapshot.encode();
        int versionByte = 4; // MAGIC 后面是单字节 varint 版本号。
        assertEquals(SimSnapshot.VERSION, bytes[versionByte]);

        for (int old = 6; old < SimSnapshot.VERSION; old++) {
            byte[] tampered = bytes.clone();
            tampered[versionByte] = (byte) old;
            int version = old;
            IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                    () -> SimSnapshot.decode(tampered), "v" + version + " 老快照必须明确拒绝");
            assertTrue(error.getMessage().contains("worldbox 快照版本不支持: " + version),
                    "报错要带上实际版本号：" + error.getMessage());
        }
    }

    /**
     * 政体块里的联盟 id（v10 新增）要写得出、读得回、且参与签名。
     *
     * <p>客户端完全靠这个 id 去查服务端分配的真色（{@code PolityInfo.allianceId()} → 盟色），
     * 所以「写进去 / 读出来 / 签名跟着变」三处必须一致：写漏了读不出来，读漏了会错位，
     * 不进签名则改了联盟客户端的配色不重建。</p>
     */
    @Test
    void allianceIdSurvivesRoundTripAndChangesSignature() {
        SimSnapshot joined = twoPolities(9);
        SimSnapshot loners = twoPolities(0);

        SimSnapshot decoded = SimSnapshot.decode(joined.encode());
        assertEquals(9, decoded.polities().get(0).allianceId(), "联盟 id 必须原样过线（甲国）");
        assertEquals(9, decoded.polities().get(1).allianceId(), "联盟 id 必须原样过线（乙国）");
        assertEquals(joined.polities(), decoded.polities(), "整个政体块（含联盟 id）要原样往返");

        assertEquals(0, SimSnapshot.decode(loners.encode()).polities().get(0).allianceId(),
                "没入盟的政体读回来必须是 0");
        assertNotEquals(joined.signature(), loners.signature(),
                "联盟 id 变了必须换签名，否则客户端会拿旧配色一直画");
        assertEquals(0, new SimSnapshot.PolityInfo(1, "甲国", 0xFF4FA3FF, 1, 1, 10, "human", "",
                List.of(), 0, 0, -3).allianceId(), "负数按没入盟（0）处理，不把垃圾值传给客户端");
    }

    /**
     * 联盟名册（v10 加色、v11 加真名）要写得出、读得回、且按 allianceId 升序（同一局两次快照指纹一致）。
     *
     * <p>地图的联盟图层查这张表的颜色，图例查这张表的名字：缺一条客户端只能画王国色，
     * 名字丢了图例就是空的。顺序不稳则同一局两份快照指纹会抖，图层每帧重建。</p>
     */
    @Test
    void allianceNamesAndColorsSurviveRoundTripInAscendingOrderAndJoinSignature() {
        SimSnapshot snapshot = withAlliances(List.of(
                new SimSnapshot.AllianceInfo(12, "丙盟", 0xFF00FF88),
                new SimSnapshot.AllianceInfo(7, "甲盟", 0xFF2A6BFF)));
        SimSnapshot decoded = SimSnapshot.decode(snapshot.encode());

        assertEquals(List.of(new SimSnapshot.AllianceInfo(7, "甲盟", 0xFF2A6BFF),
                        new SimSnapshot.AllianceInfo(12, "丙盟", 0xFF00FF88)), decoded.alliances(),
                "联盟名和盟色都要原样过线，且按 allianceId 升序");
        assertEquals(snapshot.signature(), decoded.signature(), "同一份快照解回来指纹必须一致");
        assertEquals(snapshot.signature(), withAlliances(List.of(
                        new SimSnapshot.AllianceInfo(7, "甲盟", 0xFF2A6BFF),
                        new SimSnapshot.AllianceInfo(12, "丙盟", 0xFF00FF88))).signature(),
                "只是入参顺序不同，指纹不能变（否则同一局两次快照会白重发）");
        assertNotEquals(snapshot.signature(),
                withAlliances(List.of(new SimSnapshot.AllianceInfo(7, "甲盟", 0xFF00FF88))).signature(),
                "盟色变了必须换签名，否则客户端拿着旧色一直画");
        assertNotEquals(snapshot.signature(), withAlliances(List.of(
                        new SimSnapshot.AllianceInfo(7, "改过的名字", 0xFF2A6BFF),
                        new SimSnapshot.AllianceInfo(12, "丙盟", 0xFF00FF88))).signature(),
                "只改联盟名也得换签名，否则图例上一直是旧名字");
    }

    /**
     * v16 的版本字节紧跟在 4 字节魔数后面，旧版本按瞬态协议拒收。
     */
    @Test
    void versionSixteenIsAcceptedAndFifteenIsRejected() {
        byte[] encoded = withAlliances(List.of(new SimSnapshot.AllianceInfo(7, "甲盟", 0xFF2A6BFF))).encode();
        assertEquals(16, SimSnapshot.VERSION);
        assertEquals(16, encoded[4]);
        assertEquals("甲盟", SimSnapshot.decode(encoded).alliances().get(0).name());

        encoded[4] = 15;
        assertThrows(IllegalArgumentException.class, () -> SimSnapshot.decode(encoded));
    }

    @Test
    void selectedCityStockRoundTripsAndStaysWithItsSelection() {
        SimSnapshot base = new SimSnapshot(7L, 1, 512, 10L,
                SimSnapshot.SELECT_CITY, 1, true, true, true, true,
                List.of(), List.of(new SimSnapshot.CityInfo(1, 2, "甲城", 3, 4, 5, 6, 7, 8, 9, 1, 0, 0)),
                List.of());
        assertNull(SimSnapshot.decode(base.encode()).selectedCityStock(1));

        var empty = new SimSnapshot.CityStock(0, 0, 0, 0, 0);
        SimSnapshot zeroStock = base.withSelectedCityStock(empty);
        assertEquals(empty, SimSnapshot.decode(zeroStock.encode()).selectedCityStock(1));
        assertNotEquals(base.signature(), zeroStock.signature());

        var stock = new SimSnapshot.CityStock(1, 128, 300, 4096, Integer.MAX_VALUE);
        SimSnapshot withStock = base.withSelectedCityStock(stock);
        SimSnapshot decoded = SimSnapshot.decode(withStock.encode());
        assertEquals(stock, decoded.selectedCityStock(1));
        assertEquals(withStock.signature(), decoded.signature());
        assertNull(decoded.selectedCityStock(2));
        assertEquals(stock, decoded.withGodAllowed(true).selectedCityStock(1));
        assertNull(decoded.withView(SimSnapshot.SELECT_CITY, 2, true, true, true, false,
                true, true, true, true).selectedCityStock(2));
        assertNull(decoded.withView(SimSnapshot.SELECT_ARMY, 1, true, true, true, false,
                true, true, true, true).selectedCityStock(1));
    }

    @Test
    void endingSurvivesRoundTrip() {
        SandboxSim sim = new SandboxSim(20261206L, 256);
        sim.setSettleMinDistance(16);
        sim.foundCityForce(sim.foundPolity("甲", 0xFFFF0000), 20, 20, 500, "甲城");
        sim.foundCityForce(sim.foundPolity("乙", 0xFF0000FF), 180, 180, 300, "乙城");
        sim.setMaxGameDays(2);
        sim.setSpeed(1);
        sim.tick();
        sim.tick();
        assertNotNull(sim.ending(), "前置条件不成立：该世界该走到天数上限了");

        SimSnapshot snapshot = SimSnapshot.from(sim, SimSnapshot.SELECT_NONE, 0,
                true, true, true, false, false, true, true, true);
        assertEquals(SimEnding.Kind.TIME_UP, snapshot.ending().kind(), "from 要把终局读出来");

        SimSnapshot decoded = SimSnapshot.decode(snapshot.encode());
        assertEquals(snapshot.ending(), decoded.ending(), "终局过一遍编解码要逐项一致");
        assertEquals(snapshot.signature(), decoded.signature(), "快照签名应在往返后保持一致");
        assertEquals(snapshot.ending().scoreboard().size(), decoded.ending().scoreboard().size(),
                "排行榜行数要一致");
    }

    @Test
    void frozenSimulationSnapshotCarriesTruceDaysToTheClient() {
        SandboxSim sim = new SandboxSim(20261206L, 256, SimTerrain.allLand());
        int a = sim.foundPolity("甲", 0xFFFF0000);
        int b = sim.foundPolity("乙", 0xFF0000FF);
        sim.foundCityForce(a, 20, 20, 500, "甲城");
        sim.foundCityForce(b, 180, 180, 300, "乙城");
        sim.setStance(a, b, Stance.TRUCE);
        sim.diplomacy().startTruce(a, b, sim.day());

        var frozen = sim.snapshot();
        int remaining = SimRules.PEACE_COOLDOWN_DAYS;
        sim.setSpeed(1);
        sim.tick();
        assertEquals(remaining - 1, sim.snapshot().truceDaysLeft(a, b));
        sim.diplomacy().startTruce(a, b, sim.day());

        assertEquals(remaining, frozen.truceDaysLeft(b, a));
        assertEquals(0, frozen.truceDaysLeft(a, a));
        var encoded = SimSnapshot.from(frozen, SimSnapshot.SELECT_NONE, 0, true, true, true, true).encode();
        assertEquals(List.of(new SimSnapshot.StanceInfo(a, b, Stance.TRUCE.ordinal(), remaining)),
                SimSnapshot.decode(encoded).stances());
    }

    private static SimSnapshot withAlliances(List<SimSnapshot.AllianceInfo> alliances) {
        return new SimSnapshot(42L, 2, 1024, 1234L,
                SimSnapshot.SELECT_NONE, 0,
                true, true, true, false, false, false, false, false, 4,
                List.of(), List.of(), List.of(), List.of(), SimSnapshot.PHASE_RUNNING,
                List.of(), List.of(), List.of(), false, alliances);
    }

    private static SimSnapshot twoPolities(int allianceId) {
        List<SimSnapshot.PolityInfo> polities = List.of(
                new SimSnapshot.PolityInfo(1, "甲国", 0xFF4FA3FF, 1, 1, 10, "human", "",
                        List.of(2), 1, 0, allianceId),
                new SimSnapshot.PolityInfo(2, "乙国", 0xFF00A693, 2, 1, 10, "human", "",
                        List.of(1), 1, 0, allianceId));
        return new SimSnapshot(42L, 2, 1024, 1234L,
                SimSnapshot.SELECT_NONE, 0, true, true, true, false,
                polities, List.of(), List.of());
    }

    @Test
    void godAllowedSurvivesRoundTrip() {
        List<SimSnapshot.CityInfo> cities = List.of(
                new SimSnapshot.CityInfo(3, 7, "首府", 500, 510, 1234, 567, 89, 72, 4, 2, 1, 60));
        SimSnapshot base = new SimSnapshot(9L, 1, 512, 10L,
                SimSnapshot.SELECT_CITY, 3, true, true, true, false,
                true, true, true, true, 48, List.of(), cities, List.of(), List.of(), 2,
                List.of(), List.of(), List.of());
        assertFalse(base.godAllowed(), "不显式给值时默认没权限");

        SimSnapshot withGod = base.withGodAllowed(true);
        assertTrue(withGod.godAllowed());
        assertSame(withGod, withGod.withGodAllowed(true), "值没变就该原样返回，别白拷");
        assertFalse(withGod.withGodAllowed(false).godAllowed());

        assertTrue(SimSnapshot.decode(withGod.encode()).godAllowed(), "上帝工具权限位要能过线");
        assertFalse(SimSnapshot.decode(base.encode()).godAllowed());
        assertEquals(base.cities(), SimSnapshot.decode(withGod.encode()).cities(),
                "多带一位不影响别的字段");
        assertNotEquals(base.signature(), withGod.signature(),
                "权限位变了必须换签名，否则面板开关不重发");
    }

    @Test
    void creaturePositionsRoundTripAndChangeSignature() {
        SimSnapshot base = new SimSnapshot(5L, 1, 512, 10L,
                SimSnapshot.SELECT_NONE, 0, true, true, true, true,
                List.of(), List.of(), List.of());
        assertTrue(base.creatures().isEmpty(), "没显式挂野兽时就是空表");

        SimSnapshot withCreatures = base.withCreatures(List.of(
                new SimSnapshot.CreatureInfo(true, 12.5f, -3.25f),
                new SimSnapshot.CreatureInfo(false, 0.0f, 7.0f)));
        assertEquals(2, withCreatures.creatures().size());

        SimSnapshot decoded = SimSnapshot.decode(withCreatures.encode());
        assertEquals(withCreatures.creatures(), decoded.creatures(), "野兽位置要原样过线");
        assertNotEquals(base.signature(), withCreatures.signature(),
                "野兽表变了必须换签名，否则客户端拿着旧位置一直画");
    }

    /** 测试用 varint 读取（和小工具一样：低 7 位 + 续位）。 */
    private static int readVarInt(byte[] data, int[] cursor) {
        int value = 0;
        int position = 0;
        while (true) {
            int b = data[cursor[0]++] & 0xFF;
            value |= (b & 0x7F) << position;
            if ((b & 0x80) == 0) {
                return value;
            }
            position += 7;
        }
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
                polities, cities, List.of(), List.of(), SimSnapshot.PHASE_RUNNING, List.of(), List.of(), residents);
    }

    @Test
    void roundTripResidents() {
        List<SimSnapshot.ResidentInfo> residents = List.of(
                new SimSnapshot.ResidentInfo(1, 3, (byte) 0, 501.25f, 509.5f, ResidentJob.CHILD),
                new SimSnapshot.ResidentInfo(2, 3, (byte) 1, 505.75f, 512.125f, ResidentJob.HUNTER),
                new SimSnapshot.ResidentInfo(3, 4, (byte) 0, 798.5f, 201.0f),
                new SimSnapshot.ResidentInfo(4, 4, (byte) 1, 801.5f, 199.0f),
                new SimSnapshot.ResidentInfo(5, 5, (byte) ResidentDuty.KING.ordinal(), 640.0f, 380.0f, ResidentJob.FARMER),
                new SimSnapshot.ResidentInfo(6, 5, (byte) 0, 641.0f, 381.0f));
        SimSnapshot snapshot = withResidents(residents);
        SimSnapshot decoded = SimSnapshot.decode(snapshot.encode());

        assertEquals(residents, decoded.residents(), "人数 / id / cityId / 职责 / 职业 / 坐标必须逐条一致");
        assertEquals(6, decoded.residents().size());
        assertFalse(decoded.residents().get(0).soldier(), "duty=0 是平民");
        assertTrue(decoded.residents().get(1).soldier(), "duty=1 是士兵");
        assertEquals(3, decoded.residents().get(0).cityId());
        assertEquals(ResidentJob.CHILD, decoded.residents().get(0).job());
        assertEquals(ResidentJob.WARRIOR, decoded.residents().get(1).job());
        assertEquals(ResidentJob.NONE, decoded.residents().get(4).job());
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

        List<String> recents = List.of("x");
        byte[] empty = withResidents(List.of()).withGodRecents(recents).encode();
        byte[] payload256 = withResidents(full).withGodRecents(recents).encode();
        byte[] payload255 = withResidents(fewer).withGodRecents(recents).encode();
        int footerLength = 5; // 快捷栏占 3 字节，野兽数、终局标记各 1 字节。
        int countOffset = empty.length - footerLength - 1;
        int footerStart = payload256.length - footerLength;
        byte[] record = java.util.Arrays.copyOfRange(payload256, payload255.length - footerLength, footerStart);

        // 造一个「声明 300 人、实际跟了 300 条记录」的流：解码必须只取前 256 条，且不报错
        byte[] stream = new byte[payload256.length + 44 * record.length];
        System.arraycopy(payload256, 0, stream, 0, footerStart);
        stream[countOffset] = (byte) 0xAC; // 300
        stream[countOffset + 1] = 0x02;
        int cursor = footerStart;
        for (int i = 0; i < 44; i++) {
            System.arraycopy(record, 0, stream, cursor, record.length);
            cursor += record.length;
        }
        System.arraycopy(payload256, footerStart, stream, cursor, footerLength);

        SimSnapshot decoded = SimSnapshot.decode(stream);
        assertEquals(SimSnapshot.MAX_RESIDENTS_IN_SNAPSHOT, decoded.residents().size(),
                "解码对人数做同样的硬上限，超了直接截断不报错");
        assertEquals(full, decoded.residents());
        assertEquals(recents, decoded.godRecents());
    }

    @Test
    void emptyResidentsRoundTrip() {
        SimSnapshot decoded = SimSnapshot.decode(withResidents(List.of()).encode());
        assertTrue(decoded.residents().isEmpty(), "没有玩家在沙盘里时活跃集为空，不该退回全图全量");
    }
    /**
     * 手写 encode 在 day=3 / speed=2 / size=1024 / nextTick=300 / 没选中 / 全开关关 /
     * marchSpeed=7、一个幼儿居民、其余数据块为空时的字节。
     *
     * <p>这份字节是格式的基准点：解出来再编回去必须一模一样，字段顺序、版本号、
     * 哪个字段用 varint 哪个用定长，全在这条用例里看着。</p>
     */
    @Test
    void roundTripV16Bytes() {
        byte[] v16 = {
                0x57, 0x42, 0x53, 0x31,       // MAGIC = 0x57425331（"WBS1"）
                0x10,                         // VERSION = 16
                0x03,                         // day = 3
                0x02,                         // speed = 2
                (byte) 0x80, 0x08,            // size = 1024
                (byte) 0xAC, 0x02,            // nextTickInMillis = 300
                0x00,                         // selectedKind = SELECT_NONE
                0x00,                         // selectedId = 0
                0x00,                         // flags：所有开关关、phase=0、没上帝工具
                0x07,                         // marchSpeed = 7
                0x00,                         // polities
                0x00,                         // cities
                0x00,                         // armies
                0x00,                         // events
                0x00,                         // stances
                0x00,                         // wars
                0x00,                         // alliances
                0x01,                         // residents
                0x01, 0x01, 0x10,             // id = 1, cityId = 1, CHILD + CITIZEN
                0x3F, (byte) 0x80, 0x00, 0x00, // x = 1
                0x40, 0x00, 0x00, 0x00,        // z = 2
                0x00,                         // godRecents
                0x00,                         // creatures（v12：野兽位置表，空表）
                0x00                          // 没有终局（hasEnding = false）
        };

        SimSnapshot decoded = SimSnapshot.decode(v16);

        assertEquals(3L, decoded.day());
        assertEquals(2, decoded.speed());
        assertEquals(1024, decoded.size());
        assertEquals(300L, decoded.nextTickInMillis());
        assertEquals(SimSnapshot.SELECT_NONE, decoded.selectedKind());
        assertEquals(7, decoded.marchSpeed());
        assertFalse(decoded.hud());
        assertTrue(decoded.polities().isEmpty());
        assertNull(decoded.ending());
        assertTrue(decoded.creatures().isEmpty(), "没有野兽时野兽表为空");
        assertEquals(List.of(new SimSnapshot.ResidentInfo(1, 1, (byte) 0, 1, 2, ResidentJob.CHILD)), decoded.residents());
        assertArrayEquals(v16, decoded.encode(), "居民职责与职业共用一个字节");
    }

    /**
     * v11 及更早的旧包必须被明确拒绝：快照是逐帧重发的瞬态包，不做老版本兼容 —— 版本不对就报错，
     * 绝不允许「按别的布局强行读、联盟 id / 终局读成 0」。（验收：unit 用例钉死）
     */
    @Test
    void rejectsV11LegacyBytes() {
        byte[] v11 = {
                0x57, 0x42, 0x53, 0x31,
                0x0B,
                0x03, 0x02,
                (byte) 0x80, 0x08,
                (byte) 0xAC, 0x02,
                0x00, 0x00, 0x00,
                0x07,
                0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
                0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
                0x00, 0x00, 0x00
        };

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> SimSnapshot.decode(v11));
        assertTrue(e.getMessage().contains("版本不支持"), "应说明是版本不对：" + e.getMessage());
    }

    @Test
    void trialTimeAppearanceActivityAndCreatureDetailsCoexist() {
        var appearance = ResidentAppearance.of(ResidentAppearance.HairStyle.CURLY, ResidentAppearance.HairColor.COPPER);
        int id = 1;
        while (ResidentAppearance.founder(id) == appearance) id++;
        var resident = new SimSnapshot.ResidentInfo(id, 1, (byte) 0, 3, 4,
                ResidentJob.FARMER, appearance, ResidentActivity.FARMING);
        var animal = new SimSnapshot.CreatureInfo(137, CreatureSpecies.BOAR, CreatureState.FLEE, 3.5f, 4, 5);
        var board = withResidents(List.of(resident)).withCreatures(List.of(animal)).withTrialTime(300);
        var decoded = SimSnapshot.decode(board.encode());
        assertEquals(300, decoded.trialTime());
        assertEquals(List.of(resident), decoded.residents());
        assertEquals(List.of(animal), decoded.creatures());
        assertArrayEquals(board.encode(), decoded.encode());
    }

    @Test
    void residentActivityRoundTripsAndChangesSignature() {
        var resting = new SimSnapshot.ResidentInfo(1, 1, (byte) 0, 1, 2, ResidentJob.CHILD, null, ResidentActivity.RESTING);
        var playing = new SimSnapshot.ResidentInfo(1, 1, (byte) 0, 1, 2, ResidentJob.CHILD, null, ResidentActivity.PLAYING);
        var unknown = new SimSnapshot.ResidentInfo(2, 1, (byte) 0, 3, 4, ResidentJob.FARMER);
        SimSnapshot snapshot = withResidents(List.of(playing, unknown));
        assertEquals(List.of(playing, unknown), SimSnapshot.decode(snapshot.encode()).residents());
        assertNotEquals(withResidents(List.of(resting, unknown)).signature(), snapshot.signature());
    }

    /**
     * 同上，但带一个王国（UTF-8 名字 / 定长颜色 / 空盟友集）和一条快捷栏，
     * 盖住「定长 int 与 varint 混排、字符串先写长度再写字节」这几条。
     */
    @Test
    void roundTripV16BytesWithPolity() {
        byte[] v16 = {
                0x57, 0x42, 0x53, 0x31, 0x10,
                0x03, 0x02,
                (byte) 0x80, 0x08,
                (byte) 0xAC, 0x02,
                0x00, 0x00, 0x00,
                0x07,
                0x01,                               // polities = 1
                0x01,                               // id = 1
                0x03, (byte) 0xE5, (byte) 0xB2, (byte) 0xA9, // name = "岩"（3 字节 UTF-8）
                (byte) 0xFF, 0x11, 0x22, 0x33,      // colorArgb = 0xFF112233（定长 int）
                0x02,                               // capitalCityId = 2
                0x03,                               // cityCount = 3
                0x04,                               // totalTroops = 4
                0x05, 0x68, 0x75, 0x6D, 0x61, 0x6E, // race = "human"（默认种族，空串会被构造器回填）
                0x00,                               // playerUuid = ""
                0x00,                               // allyPolityIds 为空
                0x00,                               // allianceLevel = 0
                0x00,                               // vassalOf = 0
                0x00,                               // allianceId = 0
                0x00, 0x00, 0x00, 0x00,             // cities / armies / events / stances
                0x00, 0x00, 0x00,                   // wars / alliances / residents
                0x01, 0x01, 0x78,                   // godRecents = ["x"]
                0x00,                               // creatures（v12：野兽位置表，空表）
                0x00                                // 没有终局（hasEnding = false）
        };

        SimSnapshot decoded = SimSnapshot.decode(v16);

        assertEquals(1, decoded.polities().size());
        assertEquals("岩", decoded.polities().get(0).name());
        assertEquals(0xFF112233, decoded.polities().get(0).colorArgb());
        assertEquals(List.of("x"), decoded.godRecents());
        assertNull(decoded.ending());
        assertTrue(decoded.creatures().isEmpty(), "没有野兽时野兽表为空");
        assertArrayEquals(v16, decoded.encode(), "带王国与快捷栏的 v16 字节必须原样编回去");
    }
}
