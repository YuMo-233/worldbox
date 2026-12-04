package com.yumo233.worldbox.build;

import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.core.Direction;

/**
 * 城市材质族：每个 tier 一套调色板，布局代码只从这里取方块，方便 M4 换皮染色时集中改。
 *
 * <p>工单定案：tier1 泥土/砂土 + 茅草顶；tier2 橡木/云杉 + 圆石 + 木台阶；
 * tier3 石砖 + 深色瓦（石砖楼梯）+ 玻璃窗；tier4 深板岩砖 + 錾制石砖 + 玻璃 + 少量点缀。</p>
 */
public final class CityMaterial {

    /**
     * 一套材质。{@code wallAccent} 是墙面上零星换色的方块（原木柱、錾制砖），{@code floorB}/{@code plazaAccent}
     * 是棋盘/花纹用的第二种地面。
     */
    public record Palette(BlockState foundation, BlockState floorA, BlockState floorB,
                          BlockState wall, BlockState wallAccent, BlockState post,
                          BlockState road, BlockState plazaAccent,
                          BlockState roofFull, BlockState roofStair,
                          BlockState door, BlockState window, BlockState fence, BlockState light) {}

    private static final BlockState OAK_LOG_Y = Blocks.OAK_LOG.defaultBlockState()
            .setValue(RotatedPillarBlock.AXIS, Direction.Axis.Y);
    private static final BlockState SPRUCE_LOG_Y = Blocks.SPRUCE_LOG.defaultBlockState()
            .setValue(RotatedPillarBlock.AXIS, Direction.Axis.Y);

    /** tier1：泥土墙 + 砂土点缀 + 干草顶，门用橡木。 */
    public static final Palette TIER1 = new Palette(
            Blocks.DIRT.defaultBlockState(),
            Blocks.DIRT.defaultBlockState(),
            Blocks.DIRT.defaultBlockState(),
            Blocks.DIRT.defaultBlockState(),
            Blocks.COARSE_DIRT.defaultBlockState(),
            OAK_LOG_Y,
            Blocks.DIRT_PATH.defaultBlockState(),
            Blocks.GRAVEL.defaultBlockState(),
            Blocks.HAY_BLOCK.defaultBlockState(),
            Blocks.OAK_STAIRS.defaultBlockState(),
            Blocks.OAK_DOOR.defaultBlockState(),
            Blocks.GLASS_PANE.defaultBlockState(),
            Blocks.OAK_FENCE.defaultBlockState(),
            Blocks.TORCH.defaultBlockState());

    /** tier2：云杉木墙 + 原木角柱 + 圆石地基 + 云杉木瓦顶。 */
    public static final Palette TIER2 = new Palette(
            Blocks.COBBLESTONE.defaultBlockState(),
            Blocks.OAK_PLANKS.defaultBlockState(),
            Blocks.SPRUCE_PLANKS.defaultBlockState(),
            Blocks.SPRUCE_PLANKS.defaultBlockState(),
            Blocks.COBBLESTONE.defaultBlockState(),
            SPRUCE_LOG_Y,
            Blocks.GRAVEL.defaultBlockState(),
            Blocks.COBBLESTONE.defaultBlockState(),
            Blocks.SPRUCE_PLANKS.defaultBlockState(),
            Blocks.SPRUCE_STAIRS.defaultBlockState(),
            Blocks.OAK_DOOR.defaultBlockState(),
            Blocks.GLASS_PANE.defaultBlockState(),
            Blocks.SPRUCE_FENCE.defaultBlockState(),
            Blocks.LANTERN.defaultBlockState());

    /** tier3：石砖墙 + 錾制石砖点缀 + 石砖楼梯当瓦 + 玻璃窗。 */
    public static final Palette TIER3 = new Palette(
            Blocks.STONE_BRICKS.defaultBlockState(),
            Blocks.STONE_BRICKS.defaultBlockState(),
            Blocks.POLISHED_DEEPSLATE.defaultBlockState(),
            Blocks.STONE_BRICKS.defaultBlockState(),
            Blocks.CHISELED_STONE_BRICKS.defaultBlockState(),
            OAK_LOG_Y,
            Blocks.STONE_BRICKS.defaultBlockState(),
            Blocks.CHISELED_STONE_BRICKS.defaultBlockState(),
            Blocks.STONE_BRICKS.defaultBlockState(),
            Blocks.STONE_BRICK_STAIRS.defaultBlockState(),
            Blocks.OAK_DOOR.defaultBlockState(),
            Blocks.GLASS.defaultBlockState(),
            Blocks.OAK_FENCE.defaultBlockState(),
            Blocks.LANTERN.defaultBlockState());

    /** tier4：深板岩砖 + 錾制深板岩 + 深板岩瓦楼梯顶 + 玻璃。 */
    public static final Palette TIER4 = new Palette(
            Blocks.DEEPSLATE_BRICKS.defaultBlockState(),
            Blocks.DEEPSLATE_TILES.defaultBlockState(),
            Blocks.POLISHED_DEEPSLATE.defaultBlockState(),
            Blocks.DEEPSLATE_BRICKS.defaultBlockState(),
            Blocks.CHISELED_DEEPSLATE.defaultBlockState(),
            Blocks.DARK_OAK_LOG.defaultBlockState(),
            Blocks.POLISHED_DEEPSLATE.defaultBlockState(),
            Blocks.DEEPSLATE_TILES.defaultBlockState(),
            Blocks.DEEPSLATE_TILES.defaultBlockState(),
            Blocks.DEEPSLATE_TILE_STAIRS.defaultBlockState(),
            Blocks.DARK_OAK_DOOR.defaultBlockState(),
            Blocks.GLASS.defaultBlockState(),
            Blocks.DARK_OAK_FENCE.defaultBlockState(),
            Blocks.LANTERN.defaultBlockState());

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
