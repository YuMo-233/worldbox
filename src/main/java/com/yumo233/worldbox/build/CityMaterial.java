package com.yumo233.worldbox.build;

import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.core.Direction;

/**
 * 城市材质族：每个 tier 一套调色板，布局代码只从这里取方块，方便 M4 换皮染色时集中改。
 *
 * <p>工单 M3b-look 定案：tier1 原始部落（木质棚屋 + 原木柱 + 干草坡顶 + 木栅栏围墙）；tier2 橡木（木板墙 + 原木角柱 + 圆石地基 + 木台阶瓦顶 + 低矮石墙）；
 * tier3 普通石砖 + 石砖楼梯瓦 + 玻璃窗；tier4 石砖 + 石英提亮（石英壁柱/窗框 + 平滑石头路）。
 * 全部深板岩系已删除（ADR 0007）。</p>
 */
public final class CityMaterial {

    /**
     * 一套材质。{@code wallAccent} 是墙面上零星换色的方块（原木柱、錾制砖），{@code floorB}/{@code plazaAccent}
     * 是棋盘/花纹用的第二种地面。
     *
     * <p>M3b-look 追加五个地面/宫殿字段：{@code groundTop} 是平台顶面盖的草，{@code retaining} 是挡土墙，
     * {@code slope} 是外缘斜坡碎石，{@code palaceWall}/{@code palaceAccent} 是宫殿主体与点缀。</p>
     *
     * <p>Item 533 追加 {@code alley}：房周 1 格巷用土路色，与砾石主路错开，俯视图里主路才读得成连续线。</p>
     */
    public record Palette(BlockState foundation, BlockState floorA, BlockState floorB,
                          BlockState wall, BlockState wallAccent, BlockState post,
                          BlockState road, BlockState alley, BlockState plazaAccent,
                          BlockState roofFull, BlockState roofStair,
                          BlockState door, BlockState window, BlockState fence, BlockState light,
                          BlockState groundTop, BlockState retaining, BlockState slope,
                          BlockState palaceWall, BlockState palaceAccent) {}

    private static final BlockState OAK_LOG_Y = Blocks.OAK_LOG.defaultBlockState()
            .setValue(RotatedPillarBlock.AXIS, Direction.Axis.Y);

    /** tier1 原始部落：橡木木板棚屋 + 原木柱 + 干草坡顶 + 土路，暖色木/草/土黄。 */
    public static final Palette TIER1 = new Palette(
            Blocks.DIRT.defaultBlockState(),
            Blocks.OAK_PLANKS.defaultBlockState(),
            Blocks.DIRT.defaultBlockState(),
            Blocks.OAK_PLANKS.defaultBlockState(),
            Blocks.STRIPPED_OAK_LOG.defaultBlockState(),
            OAK_LOG_Y,
            Blocks.GRAVEL.defaultBlockState(),
            Blocks.DIRT_PATH.defaultBlockState(),
            Blocks.COARSE_DIRT.defaultBlockState(),
            Blocks.HAY_BLOCK.defaultBlockState(),
            Blocks.OAK_STAIRS.defaultBlockState(),
            Blocks.OAK_DOOR.defaultBlockState(),
            Blocks.GLASS_PANE.defaultBlockState(),
            Blocks.OAK_FENCE.defaultBlockState(),
            Blocks.TORCH.defaultBlockState(),
            Blocks.GRASS_BLOCK.defaultBlockState(),
            Blocks.DIRT.defaultBlockState(),
            Blocks.GRAVEL.defaultBlockState(),
            Blocks.DIRT.defaultBlockState(),
            Blocks.COARSE_DIRT.defaultBlockState());

    /** tier2：橡木木板墙 + 橡木原木角柱 + 圆石地基 + 砾石路 + 橡木楼梯瓦顶。 */
    public static final Palette TIER2 = new Palette(
            Blocks.COBBLESTONE.defaultBlockState(),
            Blocks.OAK_PLANKS.defaultBlockState(),
            Blocks.OAK_PLANKS.defaultBlockState(),
            Blocks.OAK_PLANKS.defaultBlockState(),
            Blocks.STRIPPED_OAK_LOG.defaultBlockState(),
            OAK_LOG_Y,
            Blocks.GRAVEL.defaultBlockState(),
            Blocks.DIRT_PATH.defaultBlockState(),
            Blocks.COBBLESTONE.defaultBlockState(),
            Blocks.OAK_PLANKS.defaultBlockState(),
            Blocks.OAK_STAIRS.defaultBlockState(),
            Blocks.OAK_DOOR.defaultBlockState(),
            Blocks.GLASS_PANE.defaultBlockState(),
            Blocks.OAK_FENCE.defaultBlockState(),
            Blocks.LANTERN.defaultBlockState(),
            Blocks.GRASS_BLOCK.defaultBlockState(),
            Blocks.COBBLESTONE.defaultBlockState(),
            Blocks.GRAVEL.defaultBlockState(),
            Blocks.OAK_PLANKS.defaultBlockState(),
            Blocks.STRIPPED_OAK_LOG.defaultBlockState());

    /** tier3：普通石砖墙 + 錾制石砖点缀 + 石砖楼梯当瓦 + 玻璃窗。 */
    public static final Palette TIER3 = new Palette(
            Blocks.STONE_BRICKS.defaultBlockState(),
            Blocks.STONE_BRICKS.defaultBlockState(),
            Blocks.SMOOTH_STONE.defaultBlockState(),
            Blocks.STONE_BRICKS.defaultBlockState(),
            Blocks.CHISELED_STONE_BRICKS.defaultBlockState(),
            OAK_LOG_Y,
            Blocks.GRAVEL.defaultBlockState(),
            Blocks.DIRT_PATH.defaultBlockState(),
            Blocks.CHISELED_STONE_BRICKS.defaultBlockState(),
            Blocks.STONE_BRICKS.defaultBlockState(),
            Blocks.STONE_BRICK_STAIRS.defaultBlockState(),
            Blocks.OAK_DOOR.defaultBlockState(),
            Blocks.GLASS.defaultBlockState(),
            Blocks.OAK_FENCE.defaultBlockState(),
            Blocks.LANTERN.defaultBlockState(),
            Blocks.GRASS_BLOCK.defaultBlockState(),
            Blocks.STONE_BRICKS.defaultBlockState(),
            Blocks.GRAVEL.defaultBlockState(),
            Blocks.STONE_BRICKS.defaultBlockState(),
            Blocks.CHISELED_STONE_BRICKS.defaultBlockState());

    /** tier4：石砖 + 石英提亮（石英壁柱/窗框、平滑石头路、石英宫殿、錾制石英点缀）。 */
    public static final Palette TIER4 = new Palette(
            Blocks.STONE_BRICKS.defaultBlockState(),
            Blocks.STONE_BRICKS.defaultBlockState(),
            Blocks.SMOOTH_STONE.defaultBlockState(),
            Blocks.STONE_BRICKS.defaultBlockState(),
            Blocks.QUARTZ_BLOCK.defaultBlockState(),
            Blocks.QUARTZ_PILLAR.defaultBlockState(),
            Blocks.GRAVEL.defaultBlockState(),
            Blocks.DIRT_PATH.defaultBlockState(),
            Blocks.QUARTZ_BLOCK.defaultBlockState(),
            Blocks.STONE_BRICKS.defaultBlockState(),
            Blocks.STONE_BRICK_STAIRS.defaultBlockState(),
            Blocks.OAK_DOOR.defaultBlockState(),
            Blocks.GLASS.defaultBlockState(),
            Blocks.OAK_FENCE.defaultBlockState(),
            Blocks.LANTERN.defaultBlockState(),
            Blocks.GRASS_BLOCK.defaultBlockState(),
            Blocks.STONE_BRICKS.defaultBlockState(),
            Blocks.GRAVEL.defaultBlockState(),
            Blocks.QUARTZ_BLOCK.defaultBlockState(),
            Blocks.CHISELED_QUARTZ_BLOCK.defaultBlockState());

    private CityMaterial() {}

    public static Palette of(int tier) {
        return switch (CityLayout.clampTier(tier)) {
            case 1 -> TIER1;
            case 2 -> TIER2;
            case 3 -> TIER3;
            default -> TIER4;
        };
    }
}