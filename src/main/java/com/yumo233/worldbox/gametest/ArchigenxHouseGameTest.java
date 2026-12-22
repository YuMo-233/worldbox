package com.yumo233.worldbox.gametest;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.build.ArchigenxHouses;

/**
 * Item 442 P2：ArchiGenX 房屋生成接入 worldbox 建筑管线的语义判据。
 *
 * <p>模板同 {@link ArchigenxOnnxProbeGameTest}（{@code @PrefixGameTestTemplate(false)}），
 * 但探针只证「能不能跑」，本用例按字面量断语义结果：</p>
 * <ul>
 * <li>判据1：同 tier 两栋（不同 seed）的方块位置集合必须不同（每栋不同）；</li>
 * <li>判据2：tier3 与 tier4 房屋的材料集合必须不同（区域材料因地制宜）；</li>
 * <li>判据3：房屋全部落在宅基地内、且在地坪之上（不越雕塑列/不越界）；</li>
 * <li>判据4：真跑链路产出非空、且至少有一块高于地坪（墙/顶真生成）。</li>
 * </ul>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class ArchigenxHouseGameTest {

    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-gametest");

    private static void log(String line) {
        System.out.println("[ArchigenxHouse] " + line);
        System.out.flush();
        LOGGER.info("[ArchigenxHouse] {}", line);
    }

    /** 用 sink 收集 (x,y,z) -> BlockState，返回生成方块数。 */
    private static int collect(int x0, int z0, int size, int floorY, int tier, long layoutSeed, int cityId,
                              int index, Map<Long, BlockState> out) {
        ArchigenxHouses.BlockSink sink = (x, y, z, s) -> {
            if (s != null) {
                // 记相对宅基地原点的坐标：同 tier 不同 seed 的几何对比不受落点影响。
                out.put(BlockPos.asLong(x - x0, y - floorY, z - z0), s);
            }
        };
        BlockState floor = Blocks.OAK_PLANKS.defaultBlockState();
        return ArchigenxHouses.place(x0, z0, size, floorY, tier, layoutSeed, cityId, index, floor, sink);
    }

    /**
     * Item 442 P2 语义判据：每栋不同 / 区域材料因地制宜 / 落位合法 / 真跑产出。
     */
    @GameTest(template = "empty", timeoutTicks = 3600, batch = "archigenxhouse")
    public static void archigenx_house_semantics(GameTestHelper helper) {
        final int floorY = 100;

        // 判据4：tier3 第一栋真跑产出非空。尺寸 18 是 Item 448 返工后的宅基地（原生房 1:1 落房）。
        Map<Long, BlockState> a = new LinkedHashMap<>();
        int nA = collect(64, 64, 18, floorY, 3, 0x1234L, 1, 0, a);
        helper.assertTrue(nA > 0, "tier3 第一栋应真产出方块（生成失败=硬依赖回退，CI 必红）");
        helper.assertTrue(!a.isEmpty(), "tier3 第一栋账本应非空");

        // 判据3：全部落在宅基地 [x0,x0+size) × [z0,z0+size) × y>=floorY，且至少一块高于地坪。
        // 原生落房后尺寸参数是宅基地边长（18），房屋不再等比缩放，判据口径不变。
        boolean above = false;
        for (long key : a.keySet()) {
            BlockPos p = BlockPos.of(key);
            helper.assertTrue(p.getX() >= 0 && p.getX() < 18, "房屋越出宅基地 x: " + p);
            helper.assertTrue(p.getZ() >= 0 && p.getZ() < 18, "房屋越出宅基地 z: " + p);
            helper.assertTrue(p.getY() >= 0, "房屋方块低于地坪: " + p);
            if (p.getY() > 0) {
                above = true;
            }
        }
        // 原生足迹万一超出宅基地（防御路径）：收缩后仍不得越界。
        Map<Long, BlockState> shrunk = new LinkedHashMap<>();
        collect(100, 100, 5, floorY, 4, 0x5555L, 1, 0, shrunk);
        for (long key : shrunk.keySet()) {
            BlockPos p = BlockPos.of(key);
            helper.assertTrue(p.getX() >= 0 && p.getX() < 5, "收缩房越出宅基地 x: " + p);
            helper.assertTrue(p.getZ() >= 0 && p.getZ() < 5, "收缩房越出宅基地 z: " + p);
        }
        helper.assertTrue(above, "tier3 房屋应至少有一块高于地坪（墙/顶真生成）");

        // 判据1：同 tier 第二栋（不同 seed）的方块位置集合必须不同。
        Map<Long, BlockState> b = new LinkedHashMap<>();
        int nB = collect(80, 80, 18, floorY, 3, 0x1234L, 1, 1, b);
        helper.assertTrue(nB > 0, "tier3 第二栋应真产出方块");
        Set<Long> pa = a.keySet();
        Set<Long> pb = b.keySet();
        helper.assertTrue(!pa.equals(pb), "同 tier 两栋房的方块位置集合应不同（每栋不同）");

        // 判据2：tier3 与 tier4 房屋的材料集合必须不同（区域材料因地制宜）。
        Map<Long, BlockState> t3 = new LinkedHashMap<>();
        Map<Long, BlockState> t4 = new LinkedHashMap<>();
        collect(96, 96, 18, floorY, 3, 0x1234L, 1, 0, t3);
        collect(96, 96, 18, floorY, 4, 0x1234L, 1, 0, t4);
        Set<BlockState> m3 = new HashSet<>(t3.values());
        Set<BlockState> m4 = new HashSet<>(t4.values());
        helper.assertTrue(!m3.equals(m4), "tier3 与 tier4 房屋的材料集合应不同（区域材料因地制宜）");

        log("PASS tier3 栋A " + nA + " 块 / 栋B " + nB + " 块；tier3 材料 " + m3.size() + " 种，tier4 材料 " + m4.size() + " 种");
        helper.succeed();
    }
}
