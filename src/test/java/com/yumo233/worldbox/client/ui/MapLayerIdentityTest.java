package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sim.PolityPalette;
import com.yumo233.worldbox.sim.Stance;

/**
 * 图层身份三件套（Item 256，门禁 G261 / G262）。
 *
 * <p><b>G261</b>：名牌主体/顶栏、名牌文字层、图例、地面色现在都走 {@link MapLayerColors} 的同三个出口。
 * 三个出口在同一个图层下必须给出同一个 ARGB —— 只要有一个调用点自己另算一套，图上就会出现
 * 「地面是这个色、名牌是那个色」的分身，这条门禁就是拦那个的。</p>
 *
 * <p><b>G262</b>：战争色 6 槽，第 n 场战争取槽 {@code 2n} 与 {@code 2n+1}；
 * 任意两场战争（i ≠ j）的两侧不许撞色，否则「谁在打谁」就糊成一团。</p>
 *
 * <p>纯 JUnit，不起 MC、不碰 GL。</p>
 */
class MapLayerIdentityTest {

    private static final int A = 1;
    private static final int B = 2;
    private static final int C = 3;
    private static final int D = 4;

    private static final int ALLY_ID = 7;
    private static final int ALLY_COLOR = 0xFF2A6BFF;

    @AfterEach
    void resetLayer() {
        // MapLayerMode.current() 是进程内的全局开关，测完必须放回默认档。
        MapLayerMode.setCurrent(MapLayerMode.KINGDOM);
    }

    /** 造局：A、B 结盟，C、D 交战。 */
    private static SimSnapshot staged() {
        List<SimSnapshot.PolityInfo> polities = List.of(
                polity(A, "甲国", PolityPalette.COLORS[0], List.of(B), ALLY_ID),
                polity(B, "乙国", PolityPalette.COLORS[1], List.of(A), ALLY_ID),
                polity(C, "丙国", PolityPalette.COLORS[2], List.of(), 0),
                polity(D, "丁国", PolityPalette.COLORS[3], List.of(), 0));
        List<SimSnapshot.CityInfo> cities = List.of(
                city(1, A, 32, 32), city(2, B, 96, 32), city(3, C, 32, 96), city(4, D, 96, 96));
        List<SimSnapshot.StanceInfo> stances = List.of(
                new SimSnapshot.StanceInfo(A, B, Stance.ALLIANCE.ordinal(), 0),
                new SimSnapshot.StanceInfo(C, D, Stance.WAR.ordinal(), 0));
        return new SimSnapshot(8L, 1, 128, 0L,
                SimSnapshot.SELECT_NONE, 0,
                false, false, true, false, true, false, false, false,
                4, polities, cities, List.of(), List.of(), SimSnapshot.PHASE_RUNNING,
                stances, List.of(new SimSnapshot.WarInfo(C, D)), List.of(), true,
                List.of(new SimSnapshot.AllianceInfo(ALLY_ID, "甲乙同盟", ALLY_COLOR)));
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

    /** G261：三个图层下，三个出口给出的是同一个 ARGB。 */
    @Test
    void allThreeOutletsAgreeOnTheSameLayer() {
        SimSnapshot snapshot = staged();
        for (MapLayerMode mode : MapLayerMode.values()) {
            MapLayerMode.setCurrent(mode);
            MapLayerColors colors = MapLayerColors.current(snapshot);
            for (int polityId = 1; polityId <= 4; polityId++) {
                int nameplate = MapLayerColors.nameplateColor(snapshot, polityId);
                int legend = MapLayerColors.legendColor(snapshot, polityId);
                int ground = MapLayerColors.groundColor(snapshot, polityId);
                assertEquals(nameplate, legend, mode + " 档下名牌色与图例色必须同色");
                assertEquals(nameplate, ground, mode + " 档下名牌色与地面色必须同色");
                assertEquals(colors.colorOf(polityId), nameplate,
                        mode + " 档下三个出口必须与取色表本身同色");
            }
        }
    }

    /** 带表重载与快照重载也要一致（图例、疆域填充传的是表）。 */
    @Test
    void tableOverloadsMatchTheSnapshotOutlets() {
        SimSnapshot snapshot = staged();
        for (MapLayerMode mode : MapLayerMode.values()) {
            MapLayerMode.setCurrent(mode);
            MapLayerColors colors = MapLayerColors.current(snapshot);
            for (int polityId = 1; polityId <= 4; polityId++) {
                assertEquals(MapLayerColors.nameplateColor(snapshot, polityId),
                        MapLayerColors.legendColor(colors, polityId), "图例走带表重载");
                assertEquals(MapLayerColors.nameplateColor(snapshot, polityId),
                        MapLayerColors.groundColor(colors, polityId), "地面走带表重载");
            }
        }
    }

    /** 默认档不许变：王国色档下名牌色 = {@code snapshot.polityColor}。 */
    @Test
    void defaultLayerKeepsTheKingdomColor() {
        SimSnapshot snapshot = staged();
        MapLayerMode.setCurrent(MapLayerMode.KINGDOM);
        for (int polityId = 1; polityId <= 4; polityId++) {
            assertEquals(snapshot.polityColor(polityId),
                    MapLayerColors.nameplateColor(snapshot, polityId), "默认档必须还是王国色");
        }
        assertNotEquals(MapLayerColors.nameplateColor(snapshot, A),
                MapLayerColors.nameplateColor(snapshot, C), "两个王国仍该是两种色");
    }

    /** 切档必须真的换色（否则出口只是在原地读王国色）。 */
    @Test
    void switchingLayerActuallyChangesTheColor() {
        SimSnapshot snapshot = staged();
        MapLayerMode.setCurrent(MapLayerMode.KINGDOM);
        int kingdom = MapLayerColors.nameplateColor(snapshot, C);
        MapLayerMode.setCurrent(MapLayerMode.ALLIANCE);
        int alliance = MapLayerColors.nameplateColor(snapshot, C);
        assertEquals(ALLY_COLOR, MapLayerColors.legendColor(snapshot, A), "联盟档下 A 是盟色，不是它的王国色");
        MapLayerMode.setCurrent(MapLayerMode.WAR);
        int war = MapLayerColors.nameplateColor(snapshot, C);
        assertNotEquals(kingdom, war, "战争档必须给 C 换一种战争色");
        assertNotEquals(kingdom, alliance, "联盟档必须给入盟的国换色，不能原地读王国色");
        assertNotEquals(alliance, war, "联盟档与战争档下 C 不该同色");
    }

    /** G262：6 个战争色，彼此不撞，也不挤在王国色上。 */
    @Test
    void warPaletteHasSixDistinctSlots() {
        assertEquals(6, MapLayerColors.WAR_COLORS.length, "战争色 6 槽，两场战争就能各占一对");
        for (int i = 0; i < MapLayerColors.WAR_COLORS.length; i++) {
            for (int j = i + 1; j < MapLayerColors.WAR_COLORS.length; j++) {
                assertNotEquals(MapLayerColors.WAR_COLORS[i], MapLayerColors.WAR_COLORS[j],
                        "战争色 " + i + " 与 " + j + " 撞了");
            }
        }
    }

    /** G262：任意两场战争（i ≠ j）的两块色都不撞。 */
    @Test
    void warPairingsDoNotOverlap() {
        for (int i = 0; i < 3; i++) {
            for (int j = i + 1; j < 3; j++) {
                for (int sideI = 0; sideI < 2; sideI++) {
                    for (int sideJ = 0; sideJ < 2; sideJ++) {
                        assertNotEquals(MapLayerColors.warColorFor(i, sideI == 1),
                                MapLayerColors.warColorFor(j, sideJ == 1),
                                "第 " + i + " 场与第 " + j + " 场战争的色撞了");
                    }
                }
            }
        }
    }

    /** G262 配套：战争档下交战两方拿到的是各自那一对色，且与王国色不同。 */
    @Test
    void warLayerPaintsTheTwoSidesApart() {
        SimSnapshot snapshot = staged();
        MapLayerMode.setCurrent(MapLayerMode.WAR);
        MapLayerColors colors = MapLayerColors.current(snapshot);
        assertEquals(MapLayerColors.warColorFor(0, false), colors.colorOf(C), "C 是战争的 a 侧");
        assertEquals(MapLayerColors.warColorFor(0, true), colors.colorOf(D), "D 是战争的 b 侧");
        assertNotEquals(colors.colorOf(C), colors.colorOf(D), "交战两方必须两种色");
        assertNotEquals(snapshot.polityColor(C), colors.colorOf(C), "战争档不许沿用王国色");
        assertTrue(MapLayerColors.current(snapshot).size() > 0, "取色表得有内容");
        // 没参战的政体仍是自己的王国色，不许被战争图层顺手涂了。
        assertEquals(PolityPalette.COLORS[0], colors.colorOf(A), "没参战的 A 还是王国色");
        assertEquals(PolityPalette.COLORS[1], colors.colorOf(B), "没参战的 B 还是王国色");
    }

    /** 战争档的图例行：「战争 n：甲国 vs 丁国」，两个色块与地面同色。 */
    @Test
    void warLegendListsEachWarWithBothSides() {
        SimSnapshot snapshot = staged();
        MapLayerMode.setCurrent(MapLayerMode.WAR);
        MapLayerColors colors = MapLayerColors.current(snapshot);
        List<MapLayerLegend.Row> rows = new ArrayList<>(MapLayerLegend.rows(snapshot, colors));
        assertEquals(1, rows.size(), "一场战争一行图例");
        MapLayerLegend.Row row = rows.get(0);
        assertTrue(row.name().contains("丙国"), "图例名字里要有参战国：" + row.name());
        assertTrue(row.name().contains("丁国"), "图例名字里要有参战国：" + row.name());
        assertTrue(row.name().startsWith("战争 1"), "战争档图例要带序号：" + row.name());
        assertEquals(colors.colorOf(C), row.colorArgb(), "图例第一个色块 = 丙国在图上的色");
        assertEquals(colors.colorOf(D), row.colorArgbB(), "图例第二个色块 = 丁国在图上的色");
        assertNotEquals(row.colorArgb(), row.colorArgbB(), "两个色块不该同色");
    }
}
