package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sim.PolityPalette;
import com.yumo233.worldbox.sim.Stance;

/**
 * 联盟图例名册（Item 242）：名字是<b>快照里那条联盟的真名</b>，色块是**这一刻画在疆域上的颜色**，
 * 且只在联盟图层出现。
 *
 * <p>门禁的第三条（图例带联盟名）最要紧，这里钉它的前提：名字取 {@code AllianceInfo.name()}
 * 本体（服务端结盟时定下、可改名的那个），不拿政体名拼、不拼 {@code ?}、也不留空；
 * 色块与地图同源（同一个 {@link MapLayerColors#colorOf(int)}），图例和疆域不会各说各话。</p>
 */
class MapLayerLegendTest {

    private static final int A = 1;
    private static final int B = 2;
    private static final int C = 3;
    private static final int D = 4;

    private static final int ALLY_ID = 7;
    private static final int ALLY_COLOR = 0xFF2A6BFF;
    private static final String ALLY_NAME = "甲乙同盟";

    /** 造局：A、B 在 7 号盟里；C、D 没入盟。 */
    private static SimSnapshot staged(List<SimSnapshot.AllianceInfo> alliances) {
        List<SimSnapshot.PolityInfo> polities = List.of(
                polity(A, "甲国", PolityPalette.COLORS[0], List.of(B), ALLY_ID),
                polity(B, "乙国", PolityPalette.COLORS[1], List.of(A), ALLY_ID),
                polity(C, "丙国", PolityPalette.COLORS[2], List.of(), 0),
                polity(D, "丁国", PolityPalette.COLORS[3], List.of(), 0));
        List<SimSnapshot.CityInfo> cities = List.of(
                city(1, A, 32, 32), city(2, B, 96, 32), city(3, C, 32, 96), city(4, D, 96, 96));
        List<SimSnapshot.StanceInfo> stances = List.of(
                new SimSnapshot.StanceInfo(A, B, Stance.ALLIANCE.ordinal(), 0));
        List<SimSnapshot.WarInfo> wars = List.of();
        return new SimSnapshot(8L, 1, 128, 0L,
                SimSnapshot.SELECT_NONE, 0,
                false, false, true, false, true, false, false, false,
                4, polities, cities, List.of(), List.of(), SimSnapshot.PHASE_RUNNING,
                stances, wars, List.of(), true, alliances);
    }

    private static SimSnapshot.PolityInfo polity(int id, String name, int color, List<Integer> allies,
                                                 int allianceId) {
        return new SimSnapshot.PolityInfo(id, name, color, id, 1, 10, "human", "", allies,
                allies.isEmpty() ? 0 : 1, 0, allianceId);
    }

    private static SimSnapshot.CityInfo city(int id, int polityId, int x, int z) {
        return new SimSnapshot.CityInfo(id, polityId, "城" + id, x, z, 100, 50, 10, 60, 0,
                2, 0, 60);
    }

    /**
     * 图例的一行 = 服务端的联盟名 + 该联盟成员此刻的疆域色。
     *
     * <p>名字那条单独钉「不是政体名」：图例是按联盟认人，不是按某个国家认人。</p>
     */
    @Test
    void legendRowCarriesServerNameAndTheTerritoryColorOfTheMember() {
        SimSnapshot snapshot = staged(List.of(new SimSnapshot.AllianceInfo(ALLY_ID, ALLY_NAME, ALLY_COLOR)));
        MapLayerColors colors = MapLayerColors.of(snapshot, MapLayerMode.ALLIANCE);

        List<MapLayerLegend.Row> rows = MapLayerLegend.rows(snapshot, colors);

        assertEquals(1, rows.size(), "只有一个联盟，图例就该一行");
        MapLayerLegend.Row row = rows.get(0);
        assertEquals(ALLY_ID, row.id());
        assertEquals(ALLY_NAME, row.name(), "名字必须是快照里那条联盟的真名");
        for (SimSnapshot.PolityInfo polity : snapshot.polities()) {
            assertNotEquals(polity.name(), row.name(), "图例名不许用政体名顶替");
        }
        assertEquals(colors.colorOf(A), row.colorArgb(), "色块必须等于该联盟成员的疆域填充色");
        assertEquals(colors.colorOf(B), row.colorArgb(), "同联盟两个成员该是同一个色块");
        assertEquals(ALLY_COLOR, row.colorArgb(), "色块就是服务端给的联盟色，客户端不另编");
    }

    /** 名册按联盟编号升序（联盟在快照里的先后不参与排序），同一帧的图例顺序稳定。 */
    @Test
    void legendIsOrderedByAllianceIdRegardlessOfSnapshotOrder() {
        List<SimSnapshot.PolityInfo> polities = new ArrayList<>();
        // 快照里先写 5 号盟、后写 3 号盟，图例仍须按编号升序排
        polities.add(polity(A, "甲国", PolityPalette.COLORS[0], List.of(B), 5));
        polities.add(polity(B, "乙国", PolityPalette.COLORS[1], List.of(A), 5));
        polities.add(polity(C, "丙国", PolityPalette.COLORS[2], List.of(D), 3));
        polities.add(polity(D, "丁国", PolityPalette.COLORS[3], List.of(C), 3));
        SimSnapshot snapshot = new SimSnapshot(8L, 1, 128, 0L,
                SimSnapshot.SELECT_NONE, 0,
                false, false, true, false, true, false, false, false,
                4, polities, List.of(), List.of(), List.of(), SimSnapshot.PHASE_RUNNING,
                List.of(), List.of(), List.of(), true,
                List.of(new SimSnapshot.AllianceInfo(5, "五号盟", 0xFFFF7BD5),
                        new SimSnapshot.AllianceInfo(3, "三号盟", 0xFF00FFC8)));
        MapLayerColors colors = MapLayerColors.of(snapshot, MapLayerMode.ALLIANCE);

        List<MapLayerLegend.Row> rows = MapLayerLegend.rows(snapshot, colors);

        assertEquals(2, rows.size());
        assertEquals(3, rows.get(0).id(), "编号小的联盟排前面");
        assertEquals("三号盟", rows.get(0).name());
        assertEquals(3, rows.get(0).name().length(), "名字是全名，不截断");
        assertEquals(5, rows.get(1).id());
        assertEquals(colors.colorOf(C), rows.get(0).colorArgb(), "3 号盟的色块 = 它的成员色");
        assertEquals(colors.colorOf(A), rows.get(1).colorArgb(), "5 号盟的色块 = 它的成员色");
        // 两个盟色不同，图例上不会混成一行
        assertNotEquals(rows.get(0).colorArgb(), rows.get(1).colorArgb());
    }

    /** 切走图层图例就得消失 —— 这一条由名册兜住，不靠调用方记得清 DOM。 */
    @Test
    void legendIsEmptyOutsideAllianceMode() {
        SimSnapshot snapshot = staged(List.of(new SimSnapshot.AllianceInfo(ALLY_ID, ALLY_NAME, ALLY_COLOR)));

        assertTrue(MapLayerLegend.rows(snapshot, MapLayerColors.of(snapshot, MapLayerMode.KINGDOM)).isEmpty(),
                "王国色图层没有联盟图例");
        // 战争图层不再出联盟行，它出的是「战争 n」行（本局没有战争，所以仍是空表）。
        assertTrue(MapLayerLegend.rows(snapshot, MapLayerColors.of(snapshot, MapLayerMode.WAR)).isEmpty(),
                "没有战争时战争图层不出行");
        assertTrue(MapLayerLegend.rows(null, MapLayerColors.of(snapshot, MapLayerMode.WAR)).isEmpty(),
                "空快照在任何档都不出图例行");
    }

    /** 战争档的图例只认快照里的战争，没有战争就没有行；盟名一律不出现在战争图例里。 */
    @Test
    void warLegendDoesNotBorrowAllianceRows() {
        List<SimSnapshot.PolityInfo> polities = List.of(
                polity(A, "甲国", PolityPalette.COLORS[0], List.of(B), ALLY_ID),
                polity(B, "乙国", PolityPalette.COLORS[1], List.of(A), ALLY_ID),
                polity(C, "丙国", PolityPalette.COLORS[2], List.of(), 0),
                polity(D, "丁国", PolityPalette.COLORS[3], List.of(), 0));
        SimSnapshot snapshot = new SimSnapshot(8L, 1, 128, 0L,
                SimSnapshot.SELECT_NONE, 0,
                false, false, true, false, true, false, false, false,
                4, polities, List.of(), List.of(), List.of(), SimSnapshot.PHASE_RUNNING,
                List.of(), List.of(new SimSnapshot.WarInfo(C, D)), List.of(), true,
                List.of(new SimSnapshot.AllianceInfo(ALLY_ID, ALLY_NAME, ALLY_COLOR)));
        MapLayerColors colors = MapLayerColors.of(snapshot, MapLayerMode.WAR);

        List<MapLayerLegend.Row> rows = MapLayerLegend.rows(snapshot, colors);
        assertEquals(1, rows.size(), "一场战争一行");
        assertTrue(rows.get(0).name().contains("丙国"), "图例名字取快照里的政体名：" + rows.get(0).name());
        assertTrue(rows.get(0).name().contains("丁国"), "图例名字取快照里的政体名：" + rows.get(0).name());
        for (MapLayerLegend.Row row : rows) {
            assertNotEquals(ALLY_NAME, row.name(), "战争档不许把联盟名当行名");
            assertNotEquals(0, row.colorArgbB(), "战争行必须有两个色块");
        }
    }
    }

    /** 空输入不出岔子，也不凭空造行。 */
    @Test
    void legendIsEmptyForEmptyInputs() {
        SimSnapshot snapshot = staged(List.of(new SimSnapshot.AllianceInfo(ALLY_ID, ALLY_NAME, ALLY_COLOR)));
        MapLayerColors colors = MapLayerColors.of(snapshot, MapLayerMode.ALLIANCE);

        assertTrue(MapLayerLegend.rows(null, colors).isEmpty());
        assertTrue(MapLayerLegend.rows(snapshot, null).isEmpty());
        assertTrue(MapLayerLegend.rows(null, null).isEmpty());
    }

    /** 名册里有联盟、但它没有一个成员政体在场：不出行（图例不是「盟的花名册」，是「在场的联盟」）。 */
    @Test
    void allianceWithoutMembersIsNotListed() {
        SimSnapshot snapshot = staged(List.of(new SimSnapshot.AllianceInfo(ALLY_ID, ALLY_NAME, ALLY_COLOR),
                new SimSnapshot.AllianceInfo(99, "九十九号盟", 0xFFFF00FF)));
        MapLayerColors colors = MapLayerColors.of(snapshot, MapLayerMode.ALLIANCE);

        List<MapLayerLegend.Row> rows = MapLayerLegend.rows(snapshot, colors);

        assertEquals(1, rows.size(), "没有成员的联盟不该在图例里占一行");
        assertEquals(ALLY_ID, rows.get(0).id());
    }

    /** 色号写法与 {@link MapLayerColors#diagnosticLine()} 一致，方便门禁两边并排读。 */
    @Test
    void hexMatchesDiagnosticLineFormat() {
        assertEquals("#2A6BFF", MapLayerLegend.hex(ALLY_COLOR));
        assertEquals("#000000", MapLayerLegend.hex(0xFF000000), "只取 RGB 三通道，Alpha 不参与");
    }
}
