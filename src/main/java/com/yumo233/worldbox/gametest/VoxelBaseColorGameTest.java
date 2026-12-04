package com.yumo233.worldbox.gametest;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.far.VoxelBaseColors;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.material.MapColor;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * G28 的活体部分：{@link VoxelBaseColors} 里写死的常量必须与原版地图取色链路
 * （{@code BlockState#getMapColor} → {@code MapColor.Brightness.NORMAL} → {@code calculateRGBColor}）
 * 逐条相等。远景顶点色、像素后处理的基色归类都靠这张表，原版改色这里就会红。
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class VoxelBaseColorGameTest {
    private static final String TEMPLATE = "empty";

    @GameTest(template = TEMPLATE, timeoutTicks = 200)
    public void voxel_base_colors_match_map_color(GameTestHelper helper) {
        check(helper, "海床", Blocks.CLAY, VoxelBaseColors.SEABED);
        check(helper, "沙滩", Blocks.SAND, VoxelBaseColors.SAND);
        check(helper, "草地", Blocks.GRASS_BLOCK, VoxelBaseColors.GRASS);
        check(helper, "森林", Blocks.OAK_LEAVES, VoxelBaseColors.FOREST);
        check(helper, "岩石", Blocks.STONE, VoxelBaseColors.ROCK);
        // 雪档取冰块的地图色：雪块是纯白，和石头的纯灰方向完全相同，基色一多就会互相吃掉，
        // 按颜色方向归类的后处理会把三档面光压平，所以这一档用冰的蓝白。
        check(helper, "雪（冰）", Blocks.ICE, VoxelBaseColors.SNOW);
        check(helper, "水", Blocks.WATER, VoxelBaseColors.WATER);

        // 分类号顺序不能变，远景的色号就是按这个下标存的。
        if (VoxelBaseColors.color(0) != VoxelBaseColors.SEABED
                || VoxelBaseColors.color(3) != VoxelBaseColors.FOREST
                || VoxelBaseColors.color(5) != VoxelBaseColors.SNOW) {
            helper.fail("VoxelBaseColors 的分类号顺序被改了");
            return;
        }
        // NONE 不能被当作黑色画出来（MapColor.NONE 的 RGB 是 0）。
        if (VoxelBaseColors.WATER == 0 || VoxelBaseColors.ROCK == 0) {
            helper.fail("基色不能是 0（全黑）");
            return;
        }
        helper.succeed();
    }

    private static void check(GameTestHelper helper, String name, Block block, int expected) {
        MapColor mapColor = block.defaultBlockState().getMapColor(helper.getLevel(), BlockPos.ZERO);
        int actual = mapColor.calculateRGBColor(MapColor.Brightness.NORMAL);
        if (actual != expected) {
            helper.fail(String.format("%s（%s）地图色对不上：写死 %08X，实际 %08X",
                    name, block, expected, actual));
        }
    }
}
