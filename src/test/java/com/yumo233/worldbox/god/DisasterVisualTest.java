package com.yumo233.worldbox.god;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.god.DisasterVisuals.DisasterTile;
import com.yumo233.worldbox.god.DisasterVisuals.Grid;
import com.yumo233.worldbox.god.DisasterVisuals.Result;

/**
 * Item 217 的纯逻辑单测：三灾放完之后，<b>受影响区域的大面积表现</b>到底落了多少格方块。
 *
 * <p>判据全在 {@link DisasterVisuals} 这一层（不引用 {@code net.minecraft}，不起服务端）：
 * 喂一块假平地（可以挖水、插植被、盖房子），跑完数格子。真世界的适配在
 * {@code DisasterService}，两边共用同一份改写逻辑。</p>
 *
 * <p><b>阈值取值理由</b>：半径 24 的圆在整数网格上正好 1793 列（πr² = 1809.6 的 99%，
 * 见 {@link #DISC_24}）。一条「成片」的表现至少要盖住圆内八成列，
 * 所以阈值取 <b>1500 格</b>（1793 的 83.6%）：留出水面 / 悬空列的余量，又不允许只有零星几格
 * 就混过去。植被层另有 700 格阈值（棋盘格种一半植被时圆内约 897 格，要盖住七成以上）。</p>
 */
class DisasterVisualTest {

    private static final int SIZE = 64;
    private static final int CENTER = 32;
    private static final int RADIUS = 24;
    /** 半径 24 的圆在整数网格上的列数。 */
    private static final int DISC_24 = 1793;
    private static final int GROUND_Y = 64;

    /** 火：半径内焦黑格下限（见类注释的取值理由）。 */
    private static final int MIN_BURNT = 1500;
    /** 瘟疫：半径内病斑格下限。 */
    private static final int MIN_BLIGHTED = 1500;
    /** 瘟疫：其中植被层（枯死）格下限。 */
    private static final int MIN_DEAD_PLANT = 700;

    /** 假地表：一块平地，可挖水、插植被、盖建筑。 */
    private static final class FakeGround implements Grid {
        private final Set<Integer> water = new HashSet<>();
        private final Set<Integer> plants = new HashSet<>();
        private final Set<Integer> buildings = new HashSet<>();
        private final Set<Integer> deadPlants = new HashSet<>();
        private final java.util.Map<Integer, DisasterTile> groundTiles = new java.util.HashMap<>();

        FakeGround water(int minX, int minZ, int maxX, int maxZ) {
            for (int z = minZ; z <= maxZ; z++) {
                for (int x = minX; x <= maxX; x++) {
                    this.water.add(cell(x, z));
                }
            }
            return this;
        }

        /** 每格 (x+z) 为偶数的列在地表之上长一格植被。 */
        FakeGround plantsEveryOther() {
            for (int z = 0; z < SIZE; z++) {
                for (int x = 0; x < SIZE; x++) {
                    if (((x + z) & 1) == 0) {
                        this.plants.add(cell(x, z));
                    }
                }
            }
            return this;
        }

        /** 这一列地表之上 {@code from..to}（相对地表的偏移）全是建筑。 */
        FakeGround building(int x, int z, int from, int to) {
            for (int offset = from; offset <= to; offset++) {
                this.buildings.add(layered(x, z, offset));
            }
            return this;
        }

        int buildingCount() {
            return this.buildings.size();
        }

        int deadPlantCount() {
            return this.deadPlants.size();
        }

        /** 这一列地表现在的痕迹种类（没有痕迹就是 GROUND）。 */
        DisasterTile groundTile(int x, int z) {
            return this.groundTiles.getOrDefault(cell(x, z), DisasterTile.GROUND);
        }

        @Override
        public int size() {
            return SIZE;
        }

        @Override
        public int surfaceY(int x, int z) {
            return this.water.contains(cell(x, z)) ? -1 : GROUND_Y;
        }

        @Override
        public DisasterTile surfaceTile(int x, int z) {
            return this.water.contains(cell(x, z)) ? DisasterTile.LIQUID : groundTile(x, z);
        }

        @Override
        public DisasterTile aboveTile(int x, int z, int y) {
            int offset = y - GROUND_Y;
            if (offset <= 0) {
                return DisasterTile.AIR;
            }
            int key = layered(x, z, offset);
            if (this.buildings.contains(key)) {
                return DisasterTile.BUILDING;
            }
            if (this.deadPlants.contains(key)) {
                return DisasterTile.DEAD_PLANT;
            }
            if (offset == 1 && this.plants.contains(cell(x, z))) {
                return DisasterTile.PLANT;
            }
            return DisasterTile.AIR;
        }

        @Override
        public void set(int x, int z, int y, DisasterTile tile) {
            int offset = y - GROUND_Y;
            if (offset <= 0) {
                this.water.remove(cell(x, z));
                this.groundTiles.put(cell(x, z), tile);
                return;
            }
            int key = layered(x, z, offset);
            this.buildings.remove(key);
            this.deadPlants.remove(key);
            if (tile == DisasterTile.DEAD_PLANT) {
                this.deadPlants.add(key);
            } else if (tile == DisasterTile.AIR && offset == 1) {
                this.plants.remove(cell(x, z));
            }
        }
    }

    private static int cell(int x, int z) {
        return x * SIZE + z;
    }

    private static int layered(int x, int z, int offset) {
        return (x * SIZE + z) * 64 + offset;
    }

    // ---------------------------------------------------------------- 火

    @Test
    void fireBurnsWholeDiscOfGround() {
        FakeGround ground = new FakeGround();
        Result result = DisasterVisuals.burn(ground, CENTER, CENTER, RADIUS, 0);

        assertEquals(DISC_24, result.columns(), "半径 24 的圆内应有 " + DISC_24 + " 列");
        assertEquals(DISC_24, result.burnt(), "整片平地都该被烧黑");
        assertTrue(result.burnt() >= MIN_BURNT,
                "受影响区域只烧黑 " + result.burnt() + " 格，低于阈值 " + MIN_BURNT + "（成不了片）");
        assertEquals(DISC_24, DisasterVisuals.count(ground, CENTER, CENTER, RADIUS, DisasterTile.BURNT),
                "写回网格后，圆内的焦黑格数应与读数一致");
        // 圆心 (8,8) 半径 4 的圆和这块焦黑圆盘（圆心 32、半径 24）不相交：一格都不该有
        assertEquals(0, DisasterVisuals.count(ground, 8, 8, 4, DisasterTile.BURNT),
                "没被火扫到的区域一格焦黑都不该有（对照）");
    }

    @Test
    void fireSkipsWaterColumns() {
        FakeGround ground = new FakeGround().water(CENTER - 2, CENTER - 2, CENTER + 2, CENTER + 2);
        Result result = DisasterVisuals.burn(ground, CENTER, CENTER, RADIUS, 0);
        assertEquals(DISC_24 - 25, result.burnt(), "5×5 的水面列点不着，要跳过 25 列");
        assertEquals(DISC_24, result.columns(), "列数照数（跳过的是「没烧着」，不是「没扫到」）");
    }

    // ---------------------------------------------------------------- 瘟疫

    @Test
    void plagueBlightsGroundAndKillsPlants() {
        FakeGround ground = new FakeGround().plantsEveryOther();
        int plantsInDisc = 0;
        for (int[] column : DisasterVisuals.columns(ground, CENTER, CENTER, RADIUS, 0)) {
            if (((column[0] + column[1]) & 1) == 0) {
                plantsInDisc++;
            }
        }
        Result result = DisasterVisuals.blight(ground, CENTER, CENTER, RADIUS, 0);

        assertEquals(DISC_24, result.blighted(), "半径内每一列的地表都该染上病斑");
        assertTrue(result.blighted() >= MIN_BLIGHTED,
                "受影响区域病斑 " + result.blighted() + " 格，低于阈值 " + MIN_BLIGHTED);
        assertEquals(plantsInDisc, result.plantsKilled(), "圆内的植被该全部枯死");
        assertTrue(result.plantsKilled() >= MIN_DEAD_PLANT,
                "植被层只枯死 " + result.plantsKilled() + " 格，低于阈值 " + MIN_DEAD_PLANT);
        assertEquals(plantsInDisc, ground.deadPlantCount(), "写回网格后枯死格数应与读数一致");
        for (int[] column : DisasterVisuals.columns(ground, CENTER, CENTER, RADIUS, 0)) {
            assertTrue(column[0] >= 0 && column[0] < SIZE && column[1] >= 0 && column[1] < SIZE,
                    "动作落在棋盘外：" + column[0] + "," + column[1]);
        }
    }

    @Test
    void plagueLeavesWaterAlone() {
        FakeGround ground = new FakeGround().water(CENTER - 2, CENTER - 2, CENTER + 2, CENTER + 2);
        Result result = DisasterVisuals.blight(ground, CENTER, CENTER, RADIUS, 0);
        assertEquals(DISC_24 - 25, result.blighted(), "水面染不上病斑");
    }

    // ---------------------------------------------------------------- 地震

    @Test
    void quakeClearsEveryBuildingInsideAndKeepsOutside() {
        FakeGround ground = new FakeGround();
        // 城内 3 列，每列 4 格墙（地表 +1..+4）
        int[][] inside = {{CENTER, CENTER}, {CENTER + 5, CENTER}, {CENTER, CENTER - 6}};
        for (int[] column : inside) {
            ground.building(column[0], column[1], 1, 4);
        }
        // 城外 2 列（半径 24 之外），一格都不该动
        int[][] outside = {{CENTER + 30, CENTER}, {CENTER, CENTER - 30}};
        for (int[] column : outside) {
            ground.building(column[0], column[1], 1, 2);
        }
        int insideBlocks = inside.length * 4;
        int outsideBlocks = outside.length * 2;
        assertEquals(insideBlocks + outsideBlocks, ground.buildingCount(), "假世界的建筑总数对不上");

        Result result = DisasterVisuals.quake(ground, CENTER, CENTER, RADIUS, 0);

        assertEquals(insideBlocks, result.cleared(), "受影响区域内的建筑方块要全部移除");
        assertEquals(0, DisasterVisuals.count(ground, CENTER, CENTER, RADIUS, DisasterTile.BUILDING),
                "受影响区域内的建筑格必须清零");
        assertEquals(outsideBlocks, ground.buildingCount(),
                "非受影响区域的建筑一格都不能少（对照：区域外不该变）");
        assertTrue(result.columns() >= DISC_24, "列数照数，地形升降另算");
    }

    @Test
    void quakeOnEmptyGroundRemovesNothing() {
        FakeGround ground = new FakeGround();
        Result result = DisasterVisuals.quake(ground, CENTER, CENTER, RADIUS, 0);
        assertEquals(0, result.cleared(), "空地上震不掉任何建筑");
        assertEquals(0, DisasterVisuals.count(ground, CENTER, CENTER, RADIUS, DisasterTile.BUILDING));
    }

    // ---------------------------------------------------------------- 对照：区域外不该变

    @Test
    void nothingOutsideTheRadiusIsTouched() {
        FakeGround ground = new FakeGround().plantsEveryOther();
        // 半径 24 之外（dz = 28）盖一格建筑，三种灾放完它都该原样在
        ground.building(CENTER, CENTER + 28, 1, 1);
        int before = ground.buildingCount();
        assertEquals(1, before);

        DisasterVisuals.quake(ground, CENTER, CENTER, RADIUS, 0);
        DisasterVisuals.burn(ground, CENTER, CENTER, RADIUS, 0);
        DisasterVisuals.blight(ground, CENTER, CENTER, RADIUS, 0);

        assertEquals(before, ground.buildingCount(), "半径外的建筑不该被碰");
        assertEquals(0, DisasterVisuals.count(ground, 8, 8, 4, DisasterTile.DEAD_PLANT),
                "半径外的植被不该被枯死（对照）");
        for (int[] column : DisasterVisuals.columns(ground, CENTER, CENTER, RADIUS, 0)) {
            int dx = column[0] - CENTER;
            int dz = column[1] - CENTER;
            assertTrue(dx * dx + dz * dz <= RADIUS * RADIUS, "列落在半径外：" + column[0] + "," + column[1]);
        }
    }

    @Test
    void budgetKeepsTheCoreOfAHugeRadius() {
        // 半径 24 的圆盘 1793 列，预算 500 列：只染中央 500 列，且必须全在圆心附近
        FakeGround ground = new FakeGround();
        Result result = DisasterVisuals.burn(ground, CENTER, CENTER, RADIUS, 500);

        assertEquals(500, result.columns(), "预算 500 就只扫 500 列");
        assertEquals(500, result.burnt());
        for (int[] column : DisasterVisuals.columns(ground, CENTER, CENTER, RADIUS, 0)) {
            int dx = column[0] - CENTER;
            int dz = column[1] - CENTER;
            assertTrue(dx * dx + dz * dz <= RADIUS * RADIUS, "列落在半径外");
        }
        // 被留下的外圈：半径 24 的圆盘里离圆心最远的那几列（距离 > 20）应当一格焦黑都没有
        for (int[] column : DisasterVisuals.columns(ground, CENTER, CENTER, RADIUS, 0)) {
            int dx = column[0] - CENTER;
            int dz = column[1] - CENTER;
            int d2 = dx * dx + dz * dz;
            if (d2 > 21 * 21) {
                assertEquals(DisasterTile.GROUND, ground.groundTile(column[0], column[1]),
                        "预算切在圆心附近，外圈不该被先染：" + column[0] + "," + column[1]);
            }
        }
    }

    @Test
    void badArgumentsAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> DisasterVisuals.burn(null, 0, 0, 4, 0));
        assertThrows(IllegalArgumentException.class, () -> DisasterVisuals.blight(null, 0, 0, 4, 0));
        assertThrows(IllegalArgumentException.class, () -> DisasterVisuals.quake(null, 0, 0, 4, 0));
        assertThrows(IllegalArgumentException.class, () -> DisasterVisuals.burn(new FakeGround(), 8, 8, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> DisasterVisuals.blight(new FakeGround(), 8, 8, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> DisasterVisuals.quake(new FakeGround(), 8, 8, 0, 0));
    }
}
