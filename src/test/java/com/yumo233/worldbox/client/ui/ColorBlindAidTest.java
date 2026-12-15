package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.HashSet;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.far.FarGeometry;
import com.yumo233.worldbox.sim.PolityPalette;

/**
 * Item 308 色盲辅助的线型规则：不靠色相，只靠线型就能把邻接疆域分开。
 *
 * <p>钉四件事：①独立王国 = 双线；②同联盟成员共用同一种线型；③不同联盟线型不同；
 * ④开关关掉后全部回到「无」（纯色块），且图例也跟着回到「无」。</p>
 */
class ColorBlindAidTest {

    private static final int ALLY_A = 7;
    private static final int ALLY_B = 9;

    @AfterEach
    void resetSwitch() {
        ColorBlindAid.setEnabled(true);
    }

    /** 造局：#1#2 在 7 号盟、#3#4 在 9 号盟、#5 独立。 */
    private static SimSnapshot staged() {
        List<SimSnapshot.PolityInfo> polities = List.of(
                polity(1, "甲国", 0, ALLY_A),
                polity(2, "乙国", 0, ALLY_A),
                polity(3, "丙国", 0, ALLY_B),
                polity(4, "丁国", 0, ALLY_B),
                polity(5, "戊国", 0, 0));
        List<SimSnapshot.CityInfo> cities = List.of(
                city(1, 1, 32, 32), city(2, 2, 96, 32), city(3, 3, 32, 96),
                city(4, 4, 96, 96), city(5, 5, 64, 64));
        List<SimSnapshot.AllianceInfo> alliances = List.of(
                new SimSnapshot.AllianceInfo(ALLY_A, "甲乙同盟", 0xFF2A6BFF),
                new SimSnapshot.AllianceInfo(ALLY_B, "丙丁同盟", 0xFF2ABF6B));
        return new SimSnapshot(8L, 1, 128, 0L,
                SimSnapshot.SELECT_NONE, 0,
                false, false, true, false, true, false, false, false,
                5, polities, cities, List.of(), List.of(), SimSnapshot.PHASE_RUNNING,
                List.of(), List.of(), List.of(), true, alliances);
    }

    private static SimSnapshot.PolityInfo polity(int id, String name, int color, int allianceId) {
        return new SimSnapshot.PolityInfo(id, name, color, id, 1, 10, "human", "",
                List.of(), allianceId > 0 ? 1 : 0, 0, allianceId);
    }

    private static SimSnapshot.CityInfo city(int id, int polityId, int x, int z) {
        return new SimSnapshot.CityInfo(id, polityId, "城" + id, x, z, 100, 50, 10, 60, 0,
                2, 0, 60);
    }

    /**
     * 几何侧：开着必须多出一层线型几何——近白 / 近黑两种线色，抬在边界之上；关掉这两种颜色就没了。
     * 这是「不靠色相」在几何上的硬证据：色相怎么变，这两种线色的亮度不变。
     */
    @Test
    void aidLayerDrawsLuminousLinesOnBorders() {
        SimSnapshot snapshot = staged();
        // 线型是 build 那一刻按开关写进每格的，所以关 / 开各要重新 build 一张，再出几何。
        ColorBlindAid.setEnabled(false);
        TerritoryClaim claimOff = TerritoryClaim.build(snapshot, (x, z) -> 100, 128, 66);
        FarGeometry aidOff = claimOff.buildGeometry(TerritoryClaim.Mode.FILL, TerritoryClaim.ALPHA);
        ColorBlindAid.setEnabled(true);
        TerritoryClaim claimOn = TerritoryClaim.build(snapshot, (x, z) -> 100, 128, 66);
        assertTrue(claimOn.claimedCells() > 0, "得有疆域才谈得上边界线型");
        FarGeometry aidOn = claimOn.buildGeometry(TerritoryClaim.Mode.FILL, TerritoryClaim.ALPHA);

        assertTrue(aidOn.quadCount() > aidOff.quadCount(),
                "开着必须多出线型几何：关 " + aidOff.quadCount() + " 片，开 " + aidOn.quadCount() + " 片");

        Set<Integer> aidColors = new HashSet<>();
        int aidVertices = 0;
        for (int i = 0; i < aidOn.vertexCount(); i++) {
            int color = aidOn.colors[i];
            if (color != TerritoryClaim.AID_LIGHT && color != TerritoryClaim.AID_DARK) {
                continue;
            }
            aidColors.add(color);
            aidVertices++;
            float y = aidOn.positions[i * 3 + 1];
            assertTrue(Math.abs(y - (100.0F + TerritoryClaim.AID_LIFT)) < 0.02F,
                    "线型必须贴在边界之上再抬 AID_LIFT，实测 y=" + y);
        }
        assertEquals(2, aidColors.size(), "线型只许用近白与近黑两种亮度：" + aidColors);
        assertTrue(aidVertices >= 8, "线型顶点太少，等于没画：" + aidVertices);

        for (int i = 0; i < aidOff.vertexCount(); i++) {
            assertNotEquals(TerritoryClaim.AID_LIGHT, aidOff.colors[i], "关掉后不许还有近白线型顶点");
            assertNotEquals(TerritoryClaim.AID_DARK, aidOff.colors[i], "关掉后不许还有近黑线型顶点");
        }
    }

    /**
     * Item 308 评审：跨坡格的线型带整条取四角最高 —— 必须越过高侧，不能跟着坡面
     * 逐角插值沉进下坡的地形里。
     */
    @Test
    void aidStripClearsDownhillSteps() {
        SimSnapshot snapshot = staged();
        ColorBlindAid.setEnabled(true);
        // x<70 一侧高 100、另一侧 96：跨 x=70 这条坡的格子，线型带必须整条站在 100 上。
        TerritoryClaim claim = TerritoryClaim.build(snapshot, (x, z) -> x < 70 ? 100 : 96, 128, 66);
        FarGeometry geometry = claim.buildGeometry(TerritoryClaim.Mode.FILL, TerritoryClaim.ALPHA);
        int cell = TerritoryClaim.CELL;
        int straddling = 0;
        for (int i = 0; i < geometry.vertexCount(); i++) {
            int color = geometry.colors[i];
            if (color != TerritoryClaim.AID_LIGHT && color != TerritoryClaim.AID_DARK) {
                continue;
            }
            float x = geometry.positions[i * 3];
            float y = geometry.positions[i * 3 + 1];
            int cellX = (int) Math.floor(x / cell) * cell;
            if (cellX < 70 && 70 < cellX + cell) {
                straddling++;
                assertTrue(y >= 100.0F + TerritoryClaim.AID_LIFT - 0.02F,
                        "跨坡格必须取最高角，否则线型带沉进下坡侧，实测 y=" + y);
            }
        }
        assertTrue(straddling > 0, "需要存在跨坡格，否则这条测试没有意义");
    }

    /** 同联盟共用一种线型，不同联盟不同，独立王国固定双线。 */
    @Test
    void sameAllianceSharesOneStyleAndDifferentAlliancesDiffer() {
        SimSnapshot snapshot = staged();

        assertEquals(ColorBlindAid.styleOf(1, snapshot), ColorBlindAid.styleOf(2, snapshot),
                "同联盟两个成员必须共用一种线型");
        assertEquals(ColorBlindAid.styleOf(3, snapshot), ColorBlindAid.styleOf(4, snapshot),
                "同联盟两个成员必须共用一种线型");
        assertNotEquals(ColorBlindAid.styleOf(1, snapshot), ColorBlindAid.styleOf(3, snapshot),
                "两个不同联盟的线型必须能分开");
        assertEquals(ColorBlindAid.INDEPENDENT_STYLE, ColorBlindAid.styleOf(5, snapshot),
                "独立王国固定用双线");
        for (int id = 1; id <= 5; id++) {
            assertNotEquals(ColorBlindAid.LineStyle.NONE, ColorBlindAid.styleOf(id, snapshot),
                    "默认开着时每个政体都要有线型");
        }
    }

    /** 关掉开关 = 全部回到「无」，图例也跟着回到「无」。 */
    @Test
    void disablingFallsBackToPlainColorBlocks() {
        SimSnapshot snapshot = staged();
        ColorBlindAid.setEnabled(false);

        for (int id = 1; id <= 5; id++) {
            assertEquals(ColorBlindAid.LineStyle.NONE, ColorBlindAid.styleOf(id, snapshot),
                    "开关关掉后不该再有线型");
        }
        MapLayerColors colors = MapLayerColors.of(snapshot, MapLayerMode.ALLIANCE);
        List<MapLayerLegend.Row> rows = MapLayerLegend.rows(snapshot, colors);
        assertEquals(2, rows.size(), "两个联盟各一行");
        for (MapLayerLegend.Row row : rows) {
            assertEquals(ColorBlindAid.LineStyle.NONE, row.lineStyle(), "图例行也要跟着回到「无」");
        }
    }

    /** 图例每行带该联盟的线型；读数字段（id / label）都不是空。 */
    @Test
    void legendRowsCarryTheAllianceLineStyle() {
        SimSnapshot snapshot = staged();
        MapLayerColors colors = MapLayerColors.of(snapshot, MapLayerMode.ALLIANCE);

        List<MapLayerLegend.Row> rows = MapLayerLegend.rows(snapshot, colors);
        assertEquals(2, rows.size());
        for (MapLayerLegend.Row row : rows) {
            assertNotEquals(ColorBlindAid.LineStyle.NONE, row.lineStyle(), "联盟行必须带线型");
            assertTrue(row.lineStyle().id() != null && !row.lineStyle().id().isEmpty(),
                    "线型要有可读的 id");
            assertTrue(row.lineStyle().label() != null && !row.lineStyle().label().isEmpty(),
                    "线型要有可读的中文名");
        }
    }

    /** 探针行把开关与每个政体的线型都写出来（门禁读这一行，不靠看图）。 */
    @Test
    void probeLineListsEveryPolityAndTheSwitch() {
        SimSnapshot snapshot = staged();
        String on = ColorBlindAid.probeLine(snapshot);
        assertTrue(on.startsWith("enabled=on"), "默认开着：" + on);
        assertTrue(on.contains("polity=1 alliance=" + ALLY_A + " line="
                + ColorBlindAid.styleOf(1, snapshot).id()), "探针要写出每个政体的线型：" + on);
        assertTrue(on.contains("polity=5 alliance=0 line=double"), "独立王国 = 双线：" + on);

        ColorBlindAid.setEnabled(false);
        String off = ColorBlindAid.probeLine(snapshot);
        assertTrue(off.startsWith("enabled=off"), "关掉后探针也要如实报：" + off);
        assertTrue(off.contains("line=none"), "关掉后每个政体的线型都是「无」：" + off);
    }

    /** 空快照不许炸（服务端刚连上、快照还没到的情况）。 */
    @Test
    void nullSnapshotIsSafe() {
        assertEquals(ColorBlindAid.INDEPENDENT_STYLE, ColorBlindAid.styleFor(1, null));
        assertTrue(ColorBlindAid.probeLine(null).startsWith("enabled="));
    }

    /** 每一种线型（含第三号联盟的点线）都得自带近白 + 近黑两种亮度，不能只有亮线。 */
    @Test
    void everyLineStyleCarriesBothBrightAndDarkInk() {
        List<SimSnapshot.AllianceInfo> alliances = List.of(
                new SimSnapshot.AllianceInfo(7, "甲乙同盟", 0xFF2A6BFF),
                new SimSnapshot.AllianceInfo(9, "丙丁同盟", 0xFF2ABF6B),
                new SimSnapshot.AllianceInfo(11, "戊己同盟", 0xFF2ABF2A));
        List<SimSnapshot.PolityInfo> polities = List.of(
                polity(1, "甲国", 0, 7), polity(2, "乙国", 0, 7),
                polity(3, "丙国", 0, 9), polity(4, "丁国", 0, 9),
                polity(5, "戊国", 0, 11), polity(6, "己国", 0, 11),
                polity(7, "庚国", 0, 0));
        SimSnapshot whole = new SimSnapshot(8L, 1, 128, 0L,
                SimSnapshot.SELECT_NONE, 0,
                false, false, true, false, true, false, false, false,
                7, polities, List.of(), List.of(), List.of(), SimSnapshot.PHASE_RUNNING,
                List.of(), List.of(), List.of(), true, alliances);

        assertEquals(ColorBlindAid.LineStyle.SOLID, ColorBlindAid.styleOf(1, whole));
        assertEquals(ColorBlindAid.LineStyle.DASHED, ColorBlindAid.styleOf(3, whole));
        assertEquals(ColorBlindAid.LineStyle.DOTTED, ColorBlindAid.styleOf(5, whole));
        assertEquals(ColorBlindAid.LineStyle.DOUBLE, ColorBlindAid.styleOf(7, whole));

        // 逐种线型单独出几何：场上只有它自己在画，两种亮度都在才算它自带。
        for (int polityId : new int[] {1, 3, 5, 7}) {
            SimSnapshot solo = new SimSnapshot(8L, 1, 128, 0L,
                    SimSnapshot.SELECT_NONE, 0,
                    false, false, true, false, true, false, false, false,
                    7, polities, List.of(city(1, polityId, 32, 32)),
                    List.of(), List.of(), SimSnapshot.PHASE_RUNNING,
                    List.of(), List.of(), List.of(), true, alliances);
            TerritoryClaim claim = TerritoryClaim.build(solo, (cx, cz) -> 100, 128, 66);
            FarGeometry geometry = claim.buildGeometry(TerritoryClaim.Mode.FILL, TerritoryClaim.ALPHA);
            Set<Integer> colors = new HashSet<>();
            for (int i = 0; i < geometry.vertexCount(); i++) {
                if (geometry.colors[i] == TerritoryClaim.AID_LIGHT
                        || geometry.colors[i] == TerritoryClaim.AID_DARK) {
                    colors.add(geometry.colors[i]);
                }
            }
            assertEquals(2, colors.size(),
                    "线型 " + ColorBlindAid.styleOf(polityId, whole).id() + " 要同时有近白与近黑：" + colors);
        }
    }
}
