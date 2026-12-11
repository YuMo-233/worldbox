package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sim.PolityPalette;
import com.yumo233.worldbox.sim.Stance;

/**
 * 地图图层（Item 218）：联盟 / 战争两套图层的<b>取色选择</b>与「默认档不动」。
 *
 * <p>只测数据不测渲染：图层算法在 {@link MapLayerColors} 里，渲染（几何重建、上传、画）另外在
 * {@code TerritoryArtLayer} 里，普通 JUnit 跑不动 GL。所以这里钉的是四件事：</p>
 *
 * <ol>
 *   <li>联盟图层：同联盟同色（A=B），异盟异色（A≠C、A≠D），且落单政体仍是自己的王国色；</li>
 *   <li>战争图层：交战两方各自一种战争色（C≠D），且战争色不落在联盟色上（两套图层不互相污染）；</li>
 *   <li>默认（王国色）图层：逐政体读数与 {@code snapshot.polityColor} 一致；</li>
 *   <li>默认档的<b>疆域宣称图逐格一致</b>：带王国色图层的 {@code TerritoryClaim} 与改前的
 *       老口径（不传图层）逐格同色 —— 这是「不改变现在的默认观感」的可执行证据。</li>
 * </ol>
 *
 * <p>色板间距单独一条：联盟色 / 战争色都不得与王国色 {@link PolityPalette#COLORS} 或彼此撞色，
 * 否则图上「盟友」和「敌国」会认错。</p>
 */
class MapLayerColorsTest {

    private static final int A = 1;
    private static final int B = 2;
    private static final int C = 3;
    private static final int D = 4;

    /** 造局：A、B 结盟；C、D 交战。颜色取王国旗色板前四槽（和 {@code AI_COLORS} 同序）。 */
    private static SimSnapshot staged() {
        List<SimSnapshot.PolityInfo> polities = List.of(
                polity(A, "甲国", PolityPalette.COLORS[0], List.of(B)),
                polity(B, "乙国", PolityPalette.COLORS[1], List.of(A)),
                polity(C, "丙国", PolityPalette.COLORS[2], List.of()),
                polity(D, "丁国", PolityPalette.COLORS[3], List.of()));
        List<SimSnapshot.CityInfo> cities = List.of(
                city(1, A, 32, 32), city(2, B, 96, 32), city(3, C, 32, 96), city(4, D, 96, 96));
        List<SimSnapshot.StanceInfo> stances = List.of(
                new SimSnapshot.StanceInfo(A, B, Stance.ALLIANCE.ordinal(), 0),
                new SimSnapshot.StanceInfo(C, D, Stance.WAR.ordinal(), 0));
        List<SimSnapshot.WarInfo> wars = List.of(new SimSnapshot.WarInfo(C, D));
        return new SimSnapshot(8L, 1, 128, 0L,
                SimSnapshot.SELECT_NONE, 0,
                false, false, true, false, true, false, false, false,
                4, polities, cities, List.of(), List.of(), SimSnapshot.PHASE_RUNNING,
                stances, wars, List.of(), true);
    }

    private static SimSnapshot.PolityInfo polity(int id, String name, int color, List<Integer> allies) {
        return new SimSnapshot.PolityInfo(id, name, color, id, 1, 10, "human", "", allies,
                allies.isEmpty() ? 0 : 1);
    }

    private static SimSnapshot.CityInfo city(int id, int polityId, int x, int z) {
        return new SimSnapshot.CityInfo(id, polityId, "城" + id, x, z, 100, 50, 10, 60, 0,
                2, 0, 60);
    }

    /** 1) 联盟图层：A 与 B 同色，与 C、D 都不同色（C、D 各留自己的王国色，所以彼此也不同色）。 */
    @Test
    void allianceLayerPaintsAlliesTheSameAndStrangersApart() {
        MapLayerColors colors = MapLayerColors.of(staged(), MapLayerMode.ALLIANCE);

        assertEquals(colors.colorOf(A), colors.colorOf(B), "同联盟的两个政体必须同色");
        assertNotEquals(colors.colorOf(A), colors.colorOf(C), "没结盟的政体不能拿到联盟色");
        assertNotEquals(colors.colorOf(A), colors.colorOf(D), "没结盟的政体不能拿到联盟色");
        assertNotEquals(colors.colorOf(C), colors.colorOf(D), "两个落单政体仍保留各自的王国色，不该同色");
        // 落单政体不许被涂上联盟色（只换联盟成员，不改别人的地）
        for (int allianceColor : MapLayerColors.ALLIANCE_COLORS) {
            assertNotEquals(allianceColor, colors.colorOf(C));
            assertNotEquals(allianceColor, colors.colorOf(D));
        }
        assertEquals(1, colors.groups().size(), "只该有一个联盟分组");
        assertEquals(2, colors.groups().get(0).length, "A、B 两个人");
    }

    /** 2) 战争图层：交战两方各不相同（看得出「互相交战」），且不借用联盟色。 */
    @Test
    void warLayerSeparatesTheTwoSidesAndDoesNotBorrowAllianceColors() {
        MapLayerColors colors = MapLayerColors.of(staged(), MapLayerMode.WAR);

        assertNotEquals(colors.colorOf(C), colors.colorOf(D), "交战两方必须是两种颜色，否则看不出谁在打谁");
        for (int allianceColor : MapLayerColors.ALLIANCE_COLORS) {
            assertNotEquals(allianceColor, colors.colorOf(C), "战争色不许落在联盟色上（两套图层会互相污染）");
            assertNotEquals(allianceColor, colors.colorOf(D), "战争色不许落在联盟色上（两套图层会互相污染）");
        }
        // 没在打的政体保留王国色：A、B 的读数应等于旗色
        assertEquals(PolityPalette.COLORS[0], colors.colorOf(A));
        assertEquals(PolityPalette.COLORS[1], colors.colorOf(B));
        assertEquals(1, colors.wars().size(), "该有一场战争");
    }

    /** 3) 默认图层：逐政体读数就是旗色，和加图层之前一致。 */
    @Test
    void kingdomLayerKeepsKingdomColors() {
        SimSnapshot snapshot = staged();
        MapLayerColors colors = MapLayerColors.of(snapshot, MapLayerMode.KINGDOM);

        assertEquals(MapLayerMode.KINGDOM, colors.mode());
        for (SimSnapshot.PolityInfo polity : snapshot.polities()) {
            assertEquals(snapshot.polityColor(polity.id()), colors.colorOf(polity.id()),
                    "默认档必须逐政体等于王国色（#" + polity.id() + "）");
        }
        assertTrue(colors.groups().isEmpty(), "王国色图层没有联盟分组");
    }

    /**
     * 4) 「不改变现在的默认观感」的可执行证据：王国色图层建出来的疆域宣称图，
     *    与改前老口径（{@code build(...)} 不传图层）<b>逐格同色</b>。
     */
    @Test
    void kingdomLayerClaimIsCellForCellIdenticalToLegacyBuild() {
        SimSnapshot snapshot = staged();
        TerritoryClaim.Height flat = (x, z) -> 100;
        TerritoryClaim legacy = TerritoryClaim.build(snapshot, flat, snapshot.size(), 62);
        TerritoryClaim layered = TerritoryClaim.build(snapshot, flat, snapshot.size(), 62,
                MapLayerColors.of(snapshot, MapLayerMode.KINGDOM));

        assertEquals(legacy.claimedCells(), layered.claimedCells(), "宣称格数必须一致");
        assertTrue(legacy.claimedCells() > 0, "这局四座城应该有地，否则这条测试什么都没证明");
        for (int z = 0; z < legacy.gridHeight(); z++) {
            for (int x = 0; x < legacy.gridWidth(); x++) {
                assertEquals(legacy.fillColorAt(x, z), layered.fillColorAt(x, z),
                        "默认档第 (" + x + "," + z + ") 格的填充色必须和改前一致");
            }
        }
    }

    /** 联盟 / 战争图层确实换了色（不是「切了跟没切一样」）。 */
    @Test
    void allianceAndWarLayersActuallyChangeTheClaimColors() {
        SimSnapshot snapshot = staged();
        TerritoryClaim.Height flat = (x, z) -> 100;
        TerritoryClaim kingdom = TerritoryClaim.build(snapshot, flat, snapshot.size(), 62,
                MapLayerColors.of(snapshot, MapLayerMode.KINGDOM));
        TerritoryClaim alliance = TerritoryClaim.build(snapshot, flat, snapshot.size(), 62,
                MapLayerColors.of(snapshot, MapLayerMode.ALLIANCE));

        int different = 0;
        for (int z = 0; z < kingdom.gridHeight(); z++) {
            for (int x = 0; x < kingdom.gridWidth(); x++) {
                if (kingdom.fillColorAt(x, z) != alliance.fillColorAt(x, z)) {
                    different++;
                }
            }
        }
        assertTrue(different > 0, "切到联盟图层后，至少要有格子换了颜色（A、B 的疆域被涂成联盟色）");
    }

    /** 色板间距：三套颜色互不撞色（图上「盟友」不会被认成「敌国」，也不会被认成别的王国）。 */
    @Test
    void palettesDoNotCollide() {
        for (int allianceColor : MapLayerColors.ALLIANCE_COLORS) {
            for (int kingdomColor : PolityPalette.COLORS) {
                assertTrue(distance(allianceColor, kingdomColor) >= MapLayerColors.MIN_PALETTE_DISTANCE,
                        "联盟色 #" + hex(allianceColor) + " 与王国色 #" + hex(kingdomColor) + " 太近");
            }
        }
        for (int warColor : MapLayerColors.WAR_COLORS) {
            for (int kingdomColor : PolityPalette.COLORS) {
                assertTrue(distance(warColor, kingdomColor) >= MapLayerColors.MIN_PALETTE_DISTANCE,
                        "战争色 #" + hex(warColor) + " 与王国色 #" + hex(kingdomColor) + " 太近");
            }
            for (int allianceColor : MapLayerColors.ALLIANCE_COLORS) {
                assertTrue(distance(warColor, allianceColor) >= MapLayerColors.MIN_PALETTE_DISTANCE,
                        "战争色 #" + hex(warColor) + " 与联盟色 #" + hex(allianceColor) + " 太近");
            }
        }
        for (int i = 0; i < MapLayerColors.ALLIANCE_COLORS.length; i++) {
            for (int j = i + 1; j < MapLayerColors.ALLIANCE_COLORS.length; j++) {
                assertTrue(distance(MapLayerColors.ALLIANCE_COLORS[i], MapLayerColors.ALLIANCE_COLORS[j])
                                >= MapLayerColors.MIN_PALETTE_DISTANCE,
                        "两个联盟色之间太近：分不出两个联盟");
            }
        }
        assertTrue(distance(MapLayerColors.WAR_COLORS[0], MapLayerColors.WAR_COLORS[1])
                        >= MapLayerColors.MIN_PALETTE_DISTANCE,
                "交战两方的战争色太近：看不出谁在打谁");
    }

    /** 诊断行格式（云端门禁抓的就是这一行）：mode / colors / groups / wars 四个字段都在。 */
    @Test
    void diagnosticLineCarriesMachineReadableColors() {
        String alliance = MapLayerColors.of(staged(), MapLayerMode.ALLIANCE).diagnosticLine();
        assertTrue(alliance.startsWith("[map-layer] mode=alliance "), "前缀与模式固定：" + alliance);
        assertTrue(alliance.contains("colors=" + A + ":#" + hex(MapLayerColors.ALLIANCE_COLORS[0])),
                "A 的颜色要写在诊断行里：" + alliance);
        assertTrue(alliance.contains("groups=" + A + "," + B), "同联盟成员表要在诊断行里：" + alliance);
        assertTrue(alliance.contains("wars=" + C + "-" + D), "交战对要在诊断行里：" + alliance);

        String war = MapLayerColors.of(staged(), MapLayerMode.WAR).diagnosticLine();
        assertTrue(war.startsWith("[map-layer] mode=war "), "前缀与模式固定：" + war);
        // 战争档里 C、D 不是第一、第二个政体，所以只能按 `<id>:#RRGGBB` 匹配，不能带 colors= 前缀。
        assertTrue(war.contains(C + ":#" + hex(MapLayerColors.WAR_COLORS[0])), war);
        assertTrue(war.contains(D + ":#" + hex(MapLayerColors.WAR_COLORS[1])), war);

        String kingdom = MapLayerColors.of(staged(), MapLayerMode.KINGDOM).diagnosticLine();
        assertTrue(kingdom.startsWith("[map-layer] mode=kingdom "), kingdom);
        assertTrue(kingdom.contains("groups= "), "没有联盟时该字段留空（不写「无」）：" + kingdom);
    }

    /** 空快照不出岔子（刚进世界还没有王国时每帧都会算一遍）。 */
    @Test
    void emptySnapshotIsSafe() {
        MapLayerColors colors = MapLayerColors.of(null, MapLayerMode.ALLIANCE);
        assertEquals(0, colors.size());
        assertEquals(MapLayerColors.UNKNOWN, colors.colorOf(A));
        assertTrue(colors.diagnosticLine().startsWith("[map-layer] mode=alliance "));
    }

    /** 两色 RGB 逐通道绝对差之和（0..765）。 */
    private static int distance(int left, int right) {
        int sum = 0;
        for (int shift = 0; shift <= 16; shift += 8) {
            sum += Math.abs(((left >> shift) & 0xFF) - ((right >> shift) & 0xFF));
        }
        return sum;
    }

    private static String hex(int argb) {
        return String.format(java.util.Locale.ROOT, "%06X", argb & 0xFFFFFF);
    }
}