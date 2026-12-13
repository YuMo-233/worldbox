package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sim.AlliancePalette;
import com.yumo233.worldbox.sim.PolityPalette;
import com.yumo233.worldbox.sim.Stance;

/**
 * 地图图层（Item 218）：联盟 / 战争两套图层的<b>取色选择</b>与「默认档不动」。
 *
 * <p>只测数据不测渲染：图层算法在 {@link MapLayerColors} 里，渲染（几何重建、上传、画）另外在
 * {@code TerritoryArtLayer} 里，普通 JUnit 跑不动 GL。这里钉的是这些事：</p>
 *
 * <ol>
 *   <li>联盟图层：同联盟同色（A=B）、异盟异色（A≠C、A≠D），落单政体仍是自己的王国色；</li>
 *   <li>联盟色<b>按联盟编号从独立色板取</b>（{@code AlliancePalette}），不抄快照里那条
 *       {@code AllianceInfo.colorArgb}、更不借成员国的王国色；4 个不同编号的盟必定 4 种色，不来回绕；</li>
 *   <li>战争图层：交战两方各自一种战争色（C≠D），且战争色不落在联盟色上（两套图层不互相污染）；</li>
 *   <li>默认（王国色）图层：逐政体读数与 {@code snapshot.polityColor} 一致；</li>
 *   <li>默认档的<b>疆域宣称图逐格一致</b>：带王国色图层的 {@code TerritoryClaim} 与改前的
 *       老口径（不传图层）逐格同色 —— 这是「不改变现在的默认观感」的可执行证据。</li>
 * </ol>
 *
 * <p>色板间距分两处钉：联盟色在 {@code AlliancePaletteTest}，这张表只管战争色 ——
 * 它不得与王国色 {@link PolityPalette#COLORS} 或彼此撞色，否则图上「敌国」会认错。</p>
 */
class MapLayerColorsTest {

    private static final int A = 1;
    private static final int B = 2;
    private static final int C = 3;
    private static final int D = 4;

    /** 7 号盟：色板第 1 槽（{@link AlliancePalette#colorOf(int)}）刚好就是宝蓝。 */
    private static final int ALLY_ID = 7;
    private static final int ALLY_COLOR = 0xFF2A6BFF;
    /**
     * 快照里故意写一个“错误”的盟色，用来钉“图上到底听色板的还是听快照字段的”（Item 248）——
     * 图上应该只看色板，这个值一律不许上屏。
     */
    private static final int WRONG_SNAPSHOT_COLOR = 0xFF101010;
    /** 服务端给这个盟起的名字（v11 快照带过来的真名）。 */
    private static final String ALLY_NAME = "甲乙同盟";

    /** 造局：A、B 在 7 号盟里（盟色是服务端定下的）；C、D 没入盟、彼此交战。王国色取旗色板前四槽。 */
    private static SimSnapshot staged() {
        return staged(List.of(new SimSnapshot.AllianceInfo(ALLY_ID, ALLY_NAME, ALLY_COLOR)));
    }

    /** 同上一局，只换快照里的联盟取色表（空表 = 快照里根本没有这个盟的颜色）。 */
    private static SimSnapshot staged(List<SimSnapshot.AllianceInfo> alliances) {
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
        List<SimSnapshot.WarInfo> wars = List.of(new SimSnapshot.WarInfo(C, D));
        return snapshot(polities, cities, stances, wars, alliances);
    }

    private static SimSnapshot snapshot(List<SimSnapshot.PolityInfo> polities,
                                        List<SimSnapshot.CityInfo> cities,
                                        List<SimSnapshot.StanceInfo> stances,
                                        List<SimSnapshot.WarInfo> wars,
                                        List<SimSnapshot.AllianceInfo> alliances) {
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
    /**
     * 1) 联盟图层：A 与 B 同色（= 色板按 7 号盟给的颜色），与 C、D 都不同色。
     *
     * <p>「不是客户端自己编的」这条靠色板与快照两边同源钉住：{@link #ALLY_ID} = 7，
     * 色板第 1 槽正好是 {@link #ALLY_COLOR}，所以两条路算出来的值必须一致。</p>
     */
    @Test
    void allianceLayerPaintsAlliesTheSameAndStrangersApart() {
        MapLayerColors colors = MapLayerColors.of(staged(), MapLayerMode.ALLIANCE);

        assertEquals(ALLY_COLOR, colors.colorOf(A), "A 必须拿到服务端给这个盟的颜色");
        assertEquals(ALLY_COLOR, colors.colorOf(B), "同联盟的两个政体必须同色");
        assertEquals(colors.colorOf(A), colors.colorOf(B), "同联盟的两个政体必须同色");
        assertNotEquals(colors.colorOf(A), colors.colorOf(C), "没结盟的政体不能拿到联盟色");
        assertNotEquals(colors.colorOf(A), colors.colorOf(D), "没结盟的政体不能拿到联盟色");
        assertNotEquals(colors.colorOf(C), colors.colorOf(D), "两个落单政体仍保留各自的王国色，不该同色");
        // 落单政体不许被涂上联盟色（只换联盟成员，不改别人的地）
        assertNotEquals(ALLY_COLOR, colors.colorOf(C), "没入盟的政体不能拿到联盟色");
        assertNotEquals(ALLY_COLOR, colors.colorOf(D), "没入盟的政体不能拿到联盟色");
        assertEquals(1, colors.groups().size(), "只该有一个联盟分组");
        assertEquals(2, colors.groups().get(0).length, "A、B 两个人");
    }

    /**
     * 4 个盟图上是 4 种颜色（Item 248）：颜色只跟联盟编号走，不再吸附到成员国的王国色上。
     *
     * <p>快照里那几个 {@code colorArgb} 故意全写成“错”的黑，就是要把「图上到底听谁的」执行死：
     * 客户端按编号从 {@link com.yumo233.worldbox.sim.AlliancePalette} 取色，不照抄快照那个字段。
     * 新档里两个值本来就一致（服务端用同一张表），对不上只可能是老档里那个抄来的王国色。</p>
     */
    @Test
    void fourAlliancesDoNotShareColors() {
        int[] ids = {11, 12, 13, 14};
        List<SimSnapshot.PolityInfo> polities = new ArrayList<>();
        List<SimSnapshot.AllianceInfo> allianceTable = new ArrayList<>();
        for (int i = 0; i < ids.length; i++) {
            int allianceId = ids[i];
            int first = i * 2 + 1;
            int second = first + 1;
            polities.add(polity(first, "国" + first,
                    PolityPalette.COLORS[(first - 1) % PolityPalette.COLORS.length],
                    List.of(second), allianceId));
            polities.add(polity(second, "国" + second,
                    PolityPalette.COLORS[(second - 1) % PolityPalette.COLORS.length],
                    List.of(first), allianceId));
            allianceTable.add(new SimSnapshot.AllianceInfo(allianceId, "盟" + allianceId, WRONG_SNAPSHOT_COLOR));
        }
        SimSnapshot snapshot = snapshot(polities, List.of(), List.of(), List.of(), allianceTable);

        MapLayerColors layered = MapLayerColors.of(snapshot, MapLayerMode.ALLIANCE);

        assertEquals(ids.length, layered.groups().size(), "4 个盟该分成 4 块");
        for (int i = 0; i < ids.length; i++) {
            int first = i * 2 + 1;
            assertEquals(AlliancePalette.colorOf(ids[i]), layered.colorOf(first),
                    "第 " + (i + 1) + " 个盟该用色板按编号给的颜色");
            assertEquals(layered.colorOf(first), layered.colorOf(first + 1),
                    "第 " + (i + 1) + " 个盟的两个成员必须同色");
            assertNotEquals(WRONG_SNAPSHOT_COLOR, layered.colorOf(first),
                    "图上不能照抄快照里那个旧盟色值");
            for (int j = i + 1; j < ids.length; j++) {
                assertNotEquals(layered.colorOf(first), layered.colorOf(j * 2 + 1),
                        "第 " + (i + 1) + " 个盟与第 " + (j + 1) + " 个盟不许同色");
                assertNotEquals(AlliancePalette.colorOf(ids[i]), AlliancePalette.colorOf(ids[j]),
                        ids[i] + " 号盟与 " + ids[j] + " 号盟取到了同一个色板槽");
            }
        }
    }

    /**
     * 快照里没有这个盟的取色时（老档、或服务端没填），成员按王国色画，
     * 也不该被报成「同色块」—— 否则云端门禁的「同组同色」判据会被拿去比一张混色表。
     */
    @Test
    void unknownAllianceColorFallsBackToKingdomColor() {
        MapLayerColors colors = MapLayerColors.of(staged(List.of()), MapLayerMode.ALLIANCE);

        assertEquals(PolityPalette.COLORS[0], colors.colorOf(A), "没有盟色时 A 退回自己的王国色");
        assertEquals(PolityPalette.COLORS[1], colors.colorOf(B), "没有盟色时 B 退回自己的王国色");
        assertTrue(colors.groups().isEmpty(), "颜色未知的盟不该出现在 groups= 里");
    }

    /** 2) 战争图层：交战两方各不相同（看得出「互相交战」），且不借用联盟色。 */
    @Test
    void warLayerSeparatesTheTwoSidesAndDoesNotBorrowAllianceColors() {
        MapLayerColors colors = MapLayerColors.of(staged(), MapLayerMode.WAR);

        assertNotEquals(colors.colorOf(C), colors.colorOf(D), "交战两方必须是两种颜色，否则看不出谁在打谁");
        assertNotEquals(ALLY_COLOR, colors.colorOf(C), "战争色不许落在联盟色上（两套图层会互相污染）");
        assertNotEquals(ALLY_COLOR, colors.colorOf(D), "战争色不许落在联盟色上（两套图层会互相污染）");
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

    /** 色板间距：战争色与王国色互不撞色，两张战争色之间也分得开。 */
    @Test
    void warPaletteDoesNotCollide() {
        for (int warColor : MapLayerColors.WAR_COLORS) {
            for (int kingdomColor : PolityPalette.COLORS) {
                assertTrue(distance(warColor, kingdomColor) >= MapLayerColors.MIN_PALETTE_DISTANCE,
                        "战争色 #" + hex(warColor) + " 与王国色 #" + hex(kingdomColor) + " 太近");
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
        assertTrue(alliance.contains("colors=" + A + ":#" + hex(ALLY_COLOR)),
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
