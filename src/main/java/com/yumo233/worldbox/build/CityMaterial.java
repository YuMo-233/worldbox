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
                          BlockState road, BlockState street, BlockState ring, BlockState alley, BlockState plazaAccent,
                          BlockState roofFull, BlockState roofStair,
                          BlockState door, BlockState window, BlockState fence, BlockState light,
                          BlockState groundTop, BlockState retaining, BlockState slope,
                          BlockState palaceWall, BlockState palaceAccent) {}

    private static final BlockState OAK_LOG_Y = Blocks.OAK_LOG.defaultBlockState()
            .setValue(RotatedPillarBlock.AXIS, Direction.Axis.Y);

    /** tier1 原始部落：橡木木板棚屋 + 原木柱 + 干草坡顶，暖色木/草/土黄；路面四级分色（砾石主路 / 石径街巷 / 粗土环城 / 土巷）。 */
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
            Blocks.DIRT.defaultBlockState(),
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
            Blocks.COBBLESTONE.defaultBlockState(),
            Blocks.GRAVEL.defaultBlockState(),
            Blocks.DIRT_PATH.defaultBlockState(),
            Blocks.DIRT.defaultBlockState(),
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
            Blocks.SMOOTH_STONE.defaultBlockState(),
            Blocks.GRAVEL.defaultBlockState(),
            Blocks.DIRT_PATH.defaultBlockState(),
            Blocks.DIRT.defaultBlockState(),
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
            Blocks.SMOOTH_STONE.defaultBlockState(),
            Blocks.GRAVEL.defaultBlockState(),
            Blocks.DIRT_PATH.defaultBlockState(),
            Blocks.DIRT.defaultBlockState(),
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

    /** Item 528：白桦原木柱（axis=y），供群系房屋调色板复用。 */
    private static final BlockState BIRCH_LOG_Y = Blocks.BIRCH_LOG.defaultBlockState()
            .setValue(RotatedPillarBlock.AXIS, Direction.Axis.Y);

    /** Item 528：丛林原木柱（axis=y），供群系房屋调色板复用。 */
    private static final BlockState JUNGLE_LOG_Y = Blocks.JUNGLE_LOG.defaultBlockState()
            .setValue(RotatedPillarBlock.AXIS, Direction.Axis.Y);

    /** Item 687：平原（橡木）原木柱（axis=y）。 */
    private static final BlockState PLAINS_LOG_Y = Blocks.OAK_LOG.defaultBlockState()
            .setValue(RotatedPillarBlock.AXIS, Direction.Axis.Y);
    /** Item 687：森林（橡木）原木柱（axis=y）。 */
    private static final BlockState FOREST_LOG_Y = Blocks.OAK_LOG.defaultBlockState()
            .setValue(RotatedPillarBlock.AXIS, Direction.Axis.Y);
    /** Item 687：针叶林（云杉）原木柱（axis=y）。 */
    private static final BlockState TAIGA_LOG_Y = Blocks.SPRUCE_LOG.defaultBlockState()
            .setValue(RotatedPillarBlock.AXIS, Direction.Axis.Y);
    /** Item 687：雪原（云杉）原木柱（axis=y）。 */
    private static final BlockState SNOWY_LOG_Y = Blocks.SPRUCE_LOG.defaultBlockState()
            .setValue(RotatedPillarBlock.AXIS, Direction.Axis.Y);
    /** Item 687：沼泽（红树木）原木柱（axis=y）。 */
    private static final BlockState SWAMP_LOG_Y = Blocks.MANGROVE_LOG.defaultBlockState()
            .setValue(RotatedPillarBlock.AXIS, Direction.Axis.Y);
    /** Item 687：樱花林（樱花木）原木柱（axis=y）。 */
    private static final BlockState CHERRY_LOG_Y = Blocks.CHERRY_LOG.defaultBlockState()
            .setValue(RotatedPillarBlock.AXIS, Direction.Axis.Y);
    /** Item 687：大型针叶林（云杉）原木柱（axis=y）。 */
    private static final BlockState OLDGROWTH_LOG_Y = Blocks.SPRUCE_LOG.defaultBlockState()
            .setValue(RotatedPillarBlock.AXIS, Direction.Axis.Y);
    /** Item 687：蘑菇空岛（红色巨型菌，用绯红菌柄）。 */
    private static final BlockState MUSHROOM_LOG_Y = Blocks.CRIMSON_STEM.defaultBlockState()
            .setValue(RotatedPillarBlock.AXIS, Direction.Axis.Y);

    public static Palette of(int tier) {
        return switch (CityLayout.clampTier(tier)) {
            case 1 -> TIER1;
            case 2 -> TIER2;
            case 3 -> TIER3;
            default -> TIER4;
        };
    }

    /**
     * Item 528：按房屋模板 id 派生调色板。
     *
     * <p>模板 id 为群系专属模板（birch/jungle 及 Item 687 新增群系）时，
     * 在 {@link #of(int)} 的 tier 调色板基础上覆盖全部木料族字段：墙面/地板/墙柱换成本群系木种，
     * 角柱用本群系原木，门窗栅栏用本群系木种，屋顶用本群系楼梯；其余（地基/道路/广场点缀/窗玻璃/照明/地面/宫殿）
     * 保持 tier 调色板不动。其余模板 id（含 null）原样返回 tier 调色板。</p>
     */
    public static Palette paletteForHouse(String templateId, int tier) {
        Palette base = of(tier);
        if (templateId == null) {
            return base;
        }
        switch (templateId) {
            case BiomeHouseStyle.BIRCH -> {
                return new Palette(base.foundation(),
                        Blocks.BIRCH_PLANKS.defaultBlockState(),
                        Blocks.BIRCH_PLANKS.defaultBlockState(),
                        Blocks.BIRCH_PLANKS.defaultBlockState(),
                        Blocks.STRIPPED_BIRCH_LOG.defaultBlockState(),
                        BIRCH_LOG_Y,
                        base.road(),
                        base.street(),
                        base.ring(),
                        base.alley(),
                        base.plazaAccent(),
                        Blocks.BIRCH_PLANKS.defaultBlockState(),
                        Blocks.BIRCH_STAIRS.defaultBlockState(),
                        Blocks.BIRCH_DOOR.defaultBlockState(),
                        base.window(),
                        Blocks.BIRCH_FENCE.defaultBlockState(),
                        base.light(),
                        base.groundTop(),
                        base.retaining(),
                        base.slope(),
                        base.palaceWall(),
                        base.palaceAccent());
            }
            case BiomeHouseStyle.JUNGLE -> {
                return new Palette(base.foundation(),
                        Blocks.JUNGLE_PLANKS.defaultBlockState(),
                        Blocks.JUNGLE_PLANKS.defaultBlockState(),
                        Blocks.JUNGLE_PLANKS.defaultBlockState(),
                        Blocks.STRIPPED_JUNGLE_LOG.defaultBlockState(),
                        JUNGLE_LOG_Y,
                        base.road(),
                        base.street(),
                        base.ring(),
                        base.alley(),
                        base.plazaAccent(),
                        Blocks.JUNGLE_PLANKS.defaultBlockState(),
                        Blocks.JUNGLE_STAIRS.defaultBlockState(),
                        Blocks.JUNGLE_DOOR.defaultBlockState(),
                        base.window(),
                        Blocks.JUNGLE_FENCE.defaultBlockState(),
                        base.light(),
                        base.groundTop(),
                        base.retaining(),
                        base.slope(),
                        base.palaceWall(),
                        base.palaceAccent());
            }
            // Item 687 全量叠加：新群系专属调色板分支。
            case BiomeHouseStyle.PLAINS -> { return wood(base, Blocks.OAK_PLANKS.defaultBlockState(), Blocks.STRIPPED_OAK_LOG.defaultBlockState(), PLAINS_LOG_Y,
                    Blocks.OAK_STAIRS.defaultBlockState(), Blocks.OAK_DOOR.defaultBlockState(),
                    Blocks.OAK_FENCE.defaultBlockState()); }
            case BiomeHouseStyle.FOREST -> { return wood(base, Blocks.OAK_PLANKS.defaultBlockState(), Blocks.STRIPPED_OAK_LOG.defaultBlockState(), FOREST_LOG_Y,
                    Blocks.OAK_STAIRS.defaultBlockState(), Blocks.OAK_DOOR.defaultBlockState(),
                    Blocks.OAK_FENCE.defaultBlockState()); }
            case BiomeHouseStyle.TAIGA -> { return wood(base, Blocks.SPRUCE_PLANKS.defaultBlockState(), Blocks.STRIPPED_SPRUCE_LOG.defaultBlockState(), TAIGA_LOG_Y,
                    Blocks.SPRUCE_STAIRS.defaultBlockState(), Blocks.SPRUCE_DOOR.defaultBlockState(),
                    Blocks.SPRUCE_FENCE.defaultBlockState()); }
            case BiomeHouseStyle.SNOWY -> { return wood(base, Blocks.SPRUCE_PLANKS.defaultBlockState(), Blocks.STRIPPED_SPRUCE_LOG.defaultBlockState(), SNOWY_LOG_Y,
                    Blocks.SPRUCE_STAIRS.defaultBlockState(), Blocks.SPRUCE_DOOR.defaultBlockState(),
                    Blocks.SPRUCE_FENCE.defaultBlockState()); }
            case BiomeHouseStyle.SWAMP -> { return wood(base, Blocks.MANGROVE_PLANKS.defaultBlockState(), Blocks.STRIPPED_MANGROVE_LOG.defaultBlockState(), SWAMP_LOG_Y,
                    Blocks.MANGROVE_STAIRS.defaultBlockState(), Blocks.MANGROVE_DOOR.defaultBlockState(),
                    Blocks.MANGROVE_FENCE.defaultBlockState()); }
            case BiomeHouseStyle.CHERRY -> { return wood(base, Blocks.CHERRY_PLANKS.defaultBlockState(), Blocks.STRIPPED_CHERRY_LOG.defaultBlockState(), CHERRY_LOG_Y,
                    Blocks.CHERRY_STAIRS.defaultBlockState(), Blocks.CHERRY_DOOR.defaultBlockState(),
                    Blocks.CHERRY_FENCE.defaultBlockState()); }
            case BiomeHouseStyle.OLDGROWTH -> { return wood(base, Blocks.SPRUCE_PLANKS.defaultBlockState(), Blocks.STRIPPED_SPRUCE_LOG.defaultBlockState(), OLDGROWTH_LOG_Y,
                    Blocks.SPRUCE_STAIRS.defaultBlockState(), Blocks.SPRUCE_DOOR.defaultBlockState(),
                    Blocks.SPRUCE_FENCE.defaultBlockState()); }
            case BiomeHouseStyle.MUSHROOM -> { return wood(base, Blocks.CRIMSON_PLANKS.defaultBlockState(), Blocks.STRIPPED_CRIMSON_STEM.defaultBlockState(), MUSHROOM_LOG_Y,
                    Blocks.CRIMSON_STAIRS.defaultBlockState(), Blocks.CRIMSON_DOOR.defaultBlockState(),
                    Blocks.CRIMSON_FENCE.defaultBlockState()); }
            // 沙漠/恶地/河/滩：不做木族覆盖（沙漠用砂岩系、恶地用陶瓦系、河/滩沿用 tier 调色板），
            // 风格差异已由各自烘焙模板（desert/badlands/river/beach.json）的屋顶/立面材料体现。
            default -> {
                return base;
            }
        }
    }

    /**
     * Item 687：群系木族调色板工厂——墙面/地板/墙柱换本群系木种，角柱用本群系原木（axis=y），
     * 楼梯/门/栅栏用本群系木种；其余字段保持 tier 调色板。
     */
    private static Palette wood(Palette base, BlockState plank, BlockState strippedLog, BlockState logY,
                                BlockState stair, BlockState door, BlockState fence) {
        return new Palette(base.foundation(),
                plank, plank, plank,
                strippedLog,
                logY,
                base.road(),
                base.street(),
                base.ring(),
                base.alley(),
                base.plazaAccent(),
                plank,
                stair,
                door,
                base.window(),
                fence,
                base.light(),
                base.groundTop(),
                base.retaining(),
                base.slope(),
                base.palaceWall(),
                base.palaceAccent());
    }
}
