package com.yumo233.worldbox.build;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import com.yumo233.worldbox.build.CityBuilder.Stage;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FarmBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.WallTorchBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.Half;

import com.yumo233.worldbox.plan.CityPlan;
import com.yumo233.worldbox.plan.CityPlanner;
import com.yumo233.worldbox.sandbox.SandboxHeightmap;
import com.yumo233.worldbox.sandbox.TerrainPalette;
import com.yumo233.worldbox.sim.CivicArea;
import com.yumo233.worldbox.sim.SimRules;

/**
 * 城市建造器（M3）的纯布局：只吃 {@code (seed, cityId, x, z, tier, population, food)} 和一张地形高度表，
 * 吐出一整座城的方块清单，不碰任何 {@code Level}/{@code Random}。
 *
 * <p>同一个 seed、同一个城、同一个等级/人口，两次调用逐格相同；和 Minecraft 的 {@code Math.random}
 * 完全无关，随机数全部来自 {@link SimRules#mix(long, long, int, int)}。</p>
 *
 * <p>坐标口径：{@code cityX/cityZ} 是 M2 城址的方块坐标（城中心），{@code x/z} 是绝对方块坐标；
 * 返回的 {@link Plan#blocks} 的 key 是 {@link BlockPos#asLong(int, int, int)}。</p>
 */
public final class CityLayout {

    /** 一格 = 一个方块，房子边长下限/上限（按 tier），tier1 3–5、tier2 5–7、tier3 9–13、tier4 11–15。 */
    private static final int[] HOUSE_MIN = CityPlots.HOUSE_MIN;
    private static final int[] HOUSE_MAX = CityPlots.HOUSE_MAX;
    /** 每座城的宅基地槽位总数（按 tier）。 */
    private static final int[] HOUSE_CAP = CityPlots.HOUSE_CAP;
    /** 建成区半径（没墙时的最外沿）。 */
    private static final int[] BUILD_RADIUS = CityPlots.BUILD_RADIUS;
    /** 广场半宽。 */
    private static final int[] PLAZA_HALF = CityPlots.PLAZA_HALF;
    /** 城墙圈间距。 */
    private static final int WALL_RING_GAP = CityPlots.WALL_RING_GAP;

    public static final int MIN_Y = CityPlots.MIN_Y;
    public static final int MAX_Y = CityPlots.MAX_Y;

    private static final Direction[] HORIZONTAL = {Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST};
    private static final int[] DIR8_X = {0, 1, 1, 1, 0, -1, -1, -1};
    private static final int[] DIR8_Z = {-1, -1, 0, 1, 1, 1, 0, -1};

    private static final BlockState AIR = Blocks.AIR.defaultBlockState();
    private static final BlockState DIRT = Blocks.DIRT.defaultBlockState();
    private static final BlockState GRAVEL = Blocks.GRAVEL.defaultBlockState();
    private static final BlockState DIRT_PATH = Blocks.DIRT_PATH.defaultBlockState();
    private static final BlockState OAK_PLANKS = Blocks.OAK_PLANKS.defaultBlockState();
    private static final BlockState SPRUCE_PLANKS = Blocks.SPRUCE_PLANKS.defaultBlockState();
    private static final BlockState OAK_LOG = Blocks.OAK_LOG.defaultBlockState()
            .setValue(RotatedPillarBlock.AXIS, Direction.Axis.Y);
    private static final BlockState SPRUCE_LOG = Blocks.SPRUCE_LOG.defaultBlockState()
            .setValue(RotatedPillarBlock.AXIS, Direction.Axis.Y);
    private static final BlockState OAK_STAIRS = Blocks.OAK_STAIRS.defaultBlockState();
    private static final BlockState SPRUCE_STAIRS = Blocks.SPRUCE_STAIRS.defaultBlockState();
    private static final BlockState STONE_BRICKS = Blocks.STONE_BRICKS.defaultBlockState();
    private static final BlockState CHISELED_STONE_BRICKS = Blocks.CHISELED_STONE_BRICKS.defaultBlockState();
    private static final BlockState STONE_BRICK_STAIRS = Blocks.STONE_BRICK_STAIRS.defaultBlockState();
    private static final BlockState GLASS = Blocks.GLASS.defaultBlockState();
    private static final BlockState GLASS_PANE = Blocks.GLASS_PANE.defaultBlockState();
    private static final BlockState COBBLESTONE = Blocks.COBBLESTONE.defaultBlockState();
    private static final BlockState OAK_FENCE = Blocks.OAK_FENCE.defaultBlockState();
    private static final BlockState RED_WOOL = Blocks.RED_WOOL.defaultBlockState();
    private static final BlockState RED_CARPET = Blocks.RED_CARPET.defaultBlockState();
    private static final BlockState CRAFTING_TABLE = Blocks.CRAFTING_TABLE.defaultBlockState();
    private static final BlockState FURNACE = Blocks.FURNACE.defaultBlockState();
    private static final BlockState TORCH = Blocks.TORCH.defaultBlockState();
    private static final BlockState WALL_TORCH = Blocks.WALL_TORCH.defaultBlockState();
    private static final BlockState LANTERN = Blocks.LANTERN.defaultBlockState();
    private static final BlockState FARMLAND = Blocks.FARMLAND.defaultBlockState().setValue(FarmBlock.MOISTURE, 7);
    private static final BlockState WHEAT = Blocks.WHEAT.defaultBlockState();
    private static final BlockState WATER = Blocks.WATER.defaultBlockState();
    private static final BlockState RED_BED = Blocks.RED_BED.defaultBlockState();
    /** M3b 附属建筑与荒田用的方块。 */
    private static final BlockState OAK_SLAB = Blocks.OAK_SLAB.defaultBlockState();
    private static final BlockState RAIL = Blocks.RAIL.defaultBlockState();
    private static final BlockState CAMPFIRE = Blocks.CAMPFIRE.defaultBlockState();
    private static final BlockState CARVED_PUMPKIN = Blocks.CARVED_PUMPKIN.defaultBlockState();
    private static final BlockState BONE_BLOCK = Blocks.BONE_BLOCK.defaultBlockState();
    private static final BlockState WHITE_WOOL = Blocks.WHITE_WOOL.defaultBlockState();
    private static final BlockState HAY_BLOCK = Blocks.HAY_BLOCK.defaultBlockState();
    private static final BlockState SPRUCE_PLANK = Blocks.SPRUCE_PLANKS.defaultBlockState();

    private CityLayout() {}

    // ---------------------------------------------------------------- 对外查询

    public static int clampTier(int tier) {
        return CityPlots.clampTier(tier);
    }

    /** 人口决定填前几个宅基地槽（M3b 起替代原来的 {@code houseCount}）。 */
    public static int filledPlots(int tier, int population) {
        return CityPlots.filledPlots(tier, population);
    }

    public static int houseMinSide(int tier) {
        return HOUSE_MIN[clampTier(tier)];
    }

    public static int houseMaxSide(int tier) {
        return HOUSE_MAX[clampTier(tier)];
    }

    public static int buildRadius(int tier) {
        return BUILD_RADIUS[clampTier(tier)];
    }

    public static int wallRadius(int tier) {
        return buildRadius(tier) + 1;
    }

    static int extraFarmReach(int tier) {
        return Math.min(82, wallRadius(tier) + 42);
    }

    public static int wallRingCount(int tier) {
        return SimRules.wallsForTier(clampTier(tier));
    }

    /** 房子能摆到的最大切比雪夫半径（城墙内再留 2 格）。 */
    public static int innerRadius(int tier) {
        return CityPlots.innerRadius(tier);
    }

    public static int plazaHalf(int tier) {
        return PLAZA_HALF[clampTier(tier)];
    }

    /** 主路要修到的切比雪夫半径：有城墙就修到最外那圈墙。 */
    public static int roadReach(int tier) {
        return wallRingCount(tier) > 0 ? wallRadius(tier) : buildRadius(tier);
    }

    /** 库存变化不触发重新播种或重新施工。 */
    public static long fingerprint(int tier, int population) {
        return fingerprint(tier, population, 0);
    }

    static long fingerprint(int tier, int population, int extraFields) {
        int t = clampTier(tier);
        return ((long) t << 40) | ((long) CityPlots.filledPlots(t, population) << 20) | extraFields;
    }

    // ---------------------------------------------------------------- 对外布局入口

    /** 地形高度表：给 (x,z) 返回「第一格空气」的 y（和 {@code Heightmap.OCEAN_FLOOR} 同口径）。 */
    @FunctionalInterface
    public interface TerrainHeight {
        int groundY(int x, int z);

        default boolean farmSoil(int x, int z) {
            return true;
        }

        default HouseFinish houseFinish(int x, int z) {
            return HouseFinish.WARM;
        }
    }

    public record House(int index, int minX, int minZ, int size, int floorY,
                        int doorX, int doorZ, Direction doorFacing) {
        public int maxX() {
            return minX + size - 1;
        }

        public int maxZ() {
            return minZ + size - 1;
        }

        public int centerX() {
            return minX + size / 2;
        }

        public int centerZ() {
            return minZ + size / 2;
        }
    }

    public record WallRing(int radius, int height, int baseY, int gates, int towers) {}

    /** 实际施工的田框，以及灌溉所引用的自然水源。 */
    public record FarmSlot(int index, int minX, int minZ, int width, int depth, int cropY, BlockPos waterSource) {
        public int cropCapacity() {
            return (width - 2) * (depth - 3);
        }

        boolean contains(int x, int z) {
            return x >= minX && x <= maxX() && z >= minZ && z <= maxZ();
        }

        boolean overlaps(FarmSlot other) {
            return minX <= other.maxX() && other.minX <= maxX()
                    && minZ <= other.maxZ() && other.minZ <= maxZ();
        }

        public int maxX() {
            return minX + width - 1;
        }

        public int maxZ() {
            return minZ + depth - 1;
        }
    }

    /**
     * 垫平平台：{@code columnDelta[dx][dz]} 是相对 {@code baseY} 的填削量（正填负削，0 不动）。
     * 只有 tier3/tier4 有平台，tier1/tier2 为 {@code null}。
     */
    public record Platform(int baseY, int[][] columnDelta) {}

    /** 附属建筑：高差超 12 格、垫不平的宅基地改建成码头或矿洞。不占宅基地编号。 */
    public record Annex(CityPlots.AnnexKind kind, int index, int minX, int minZ, int size, int floorY) {
        public int maxX() {
            return minX + size - 1;
        }

        public int maxZ() {
            return minZ + size - 1;
        }
    }

    public record Plan(int cityId, int tier, int population, int plotsTotal, int filledPlots,
                       int gates, int towers, int farms, boolean planted, int clippedBlocks, int blockCount,
                       long fingerprint, Platform platform, List<Annex> annexes, List<FarmSlot> farmSlots,
                       Map<Long, BlockState> blocks, List<House> houses, List<WallRing> rings,
                       CityPlan cityPlan, Map<Long, Placement> placements) {
        public BlockState at(int x, int y, int z) {
            return blocks.get(BlockPos.asLong(x, y, z));
        }

        public House house(int index) {
            return index >= 0 && index < houses.size() ? houses.get(index) : null;
        }

        /** 兼容旧调用点：这一版想填几个宅基地槽（M3b-look 起就等于当前人口算出的 {@code filledPlots}）。 */
        public int housesRequested() {
            return filledPlots;
        }

        /** 兼容旧调用点：实际盖了几栋房。 */
        public int housesPlaced() {
            return houses.size();
        }

        /** 住宅分栋保留所有实际实体部件，空位不计入完工条件。 */
        List<long[]> homeStructures() {
            return HousingSurvey.groupHomes(placements, placement -> placement.stage() == Stage.HOUSE,
                    Placement::structure, position -> !blocks.get(position).isAir());
        }
    }

    /**
     * 规划一座城。{@code terrain} 必须是「建城前的原始地形」，同一座城后续重规划要一直用同一份缓存，
     * 不能每 tick 重新读被我们自己改过的世界。
     */
    /**
     * 规划一座城。M3b-look 起语义是「按当前 tier + 人口全量重算」：人口跌了就少盖几栋，
     * 由 {@link CityBuilder} 拿新旧两份 Plan 做 diff 去拆（ADR 0007 作废了 ADR 0005
     * 「人口跌不拆房」的单调机制）。
     */
    /** 规划规格：把既有 CityPlots/CityLayout 常量打包给纯 Java 的 {@link CityPlanner}。 */
    public static CityPlanner.Spec plannerSpec(int tier) {
        int t = clampTier(tier);
        return new CityPlanner.Spec(HOUSE_MIN[t], HOUSE_MAX[t], plazaHalf(t), innerRadius(t),
                wallRadius(t), wallRingCount(t), CityPlots.palaceHalfWidth(t), CityPlots.palaceHalfDepth(t));
    }

    public static Plan plan(long seed, int cityId, int cityX, int cityZ, int tier, int population, int food,
                            int boardSize, int seaLevel, TerrainHeight terrain) {
        return plan(seed, cityId, cityX, cityZ, tier, population, boardSize, seaLevel, terrain, 0, List.of(), field -> true);
    }

    static Plan plan(long seed, int cityId, int cityX, int cityZ, int tier, int population, int boardSize,
                     int seaLevel, TerrainHeight terrain, int extraFields, List<FarmSlot> previous,
                     Predicate<FarmSlot> allowed) {
        return plan(seed, cityId, cityX, cityZ, tier, population, boardSize, seaLevel, terrain, extraFields,
                previous, allowed, false, false);
    }

    static Plan plan(long seed, int cityId, int cityX, int cityZ, int tier, int population, int boardSize,
                     int seaLevel, TerrainHeight terrain, int extraFields, List<FarmSlot> previous,
                     Predicate<FarmSlot> allowed, boolean physicalTrial, boolean compactHomes) {
        return plan(seed, cityId, cityX, cityZ, tier, population, boardSize, seaLevel, terrain, extraFields,
                previous, allowed, physicalTrial, compactHomes, Map.of());
    }

    static Plan plan(long seed, int cityId, int cityX, int cityZ, int tier, int population, int boardSize,
                     int seaLevel, TerrainHeight terrain, int extraFields, List<FarmSlot> previous,
                     Predicate<FarmSlot> allowed, boolean physicalTrial, boolean compactHomes,
                     Map<Integer, FarmSlot> fixedFarms) {
        Builder builder = new Builder(seed, cityId, cityX, cityZ, clampTier(tier), Math.max(1, population),
                boardSize, seaLevel, terrain, physicalTrial);
        builder.fixedFarms = fixedFarms;
        return builder.build(extraFields, previous, allowed, compactHomes);
    }

    static FarmSlot nextFarmSite(Plan plan, int boardSize, int seaLevel, TerrainHeight terrain, int index,
                                 Predicate<FarmSlot> allowed) {
        return nextFarmSite(plan, boardSize, seaLevel, terrain, index, null, allowed);
    }

    static FarmSlot nextFarmSite(Plan plan, int boardSize, int seaLevel, TerrainHeight terrain, int index,
                                 CivicArea area, Predicate<FarmSlot> allowed) {
        var layout = plan.cityPlan();
        var builder = new Builder(layout.seed(), layout.cityId(), layout.cityX(), layout.cityZ(), layout.tier(),
                layout.population(), boardSize, seaLevel, terrain);
        builder.farmSlots.addAll(plan.farmSlots());
        Set<Long> occupied = occupiedColumns(plan.blocks());
        return area == null ? builder.findExtraFarm(index, occupied, allowed)
                : builder.findSelectedFarm(index, occupied, area, allowed);
    }

    private static Set<Long> occupiedColumns(Map<Long, BlockState> blocks) {
        Set<Long> columns = new HashSet<>();
        for (long pos : blocks.keySet()) columns.add(BlockPos.asLong(BlockPos.getX(pos), 0, BlockPos.getZ(pos)));
        return columns;
    }

    record Placement(Stage stage, int structure, boolean groundwork) {}

    record Center(Map<Long, BlockState> blocks, Map<Long, Placement> placements, List<FarmSlot> farmSlots) {}

    /** 落脚点和首批农田先施工，住宅模型留给常规帧。 */
    static Center capitalCenter(long seed, int id, int x, int z, int tier, int population,
                                int size, int seaLevel, TerrainHeight terrain, boolean physicalTrial) {
        Builder builder = new Builder(seed, id, x, z, clampTier(tier), population, size, seaLevel, terrain, physicalTrial);
        builder.planStreets(physicalTrial ? CityPlots.HOUSE_CAP[builder.tier] : 0);
        builder.buildCenter(true);
        if (physicalTrial) builder.reserveFarmLanes(2);
        builder.stage = Stage.FARM;
        builder.buildFarms(2);
        return new Center(builder.blocks, builder.placements, List.copyOf(
                builder.farmSlots.subList(0, Math.min(2, builder.farmSlots.size()))));
    }

    /** 按正式布局预估可铺的小麦格数。 */
    public static int starterFarmCapacity(long seed, int cityId, int x, int z, SandboxHeightmap map) {
        return starterFarmCapacity(seed, cityId, x, z, 1, map);
    }

    public static int starterFarmCapacity(long seed, int cityId, int x, int z, int tier, SandboxHeightmap map) {
        Builder builder = new Builder(seed, cityId, x, z, clampTier(tier), 1, map.size(), map.seaLevel(), mapTerrain(map));
        builder.planStreets(0);
        return builder.farmSlots.stream().limit(2).mapToInt(FarmSlot::cropCapacity).sum();
    }

    public record TrialSite(int cropCapacity, int oneDayCropCapacity, int homePlots) {}

    /** 首田与正式施工共用选田、宅地与道路计算，预览不向世界放置方块。 */
    public static TrialSite trialSite(long seed, int cityId, int x, int z, int tier, int population,
                                      int dayTicks, SandboxHeightmap map) {
        Builder builder = new Builder(seed, cityId, x, z, clampTier(tier), population,
                map.size(), map.seaLevel(), mapTerrain(map), true);
        builder.planStreets(HOUSE_CAP[builder.tier]);
        builder.reserveFarmLanes(2);
        int accessible = 0;
        int withinDay = 0;
        for (var field : builder.farmSlots.stream().limit(2).toList()) {
            var lane = builder.farmLanes.get(field);
            if (lane == null) continue;
            accessible += field.cropCapacity();
            // 农路已计到广场。田内沿半圈田埂便能到达离入口最远的作业侧。
            if (FarmLaneProfile.roundTripTicks(lane.distance(), field.width(), field.depth()) <= dayTicks) {
                withinDay += field.cropCapacity();
            }
        }
        return new TrialSite(accessible, withinDay, builder.usableTrialHomes());
    }

    private static TerrainHeight mapTerrain(SandboxHeightmap map) {
        return new TerrainHeight() {
            @Override
            public int groundY(int x, int z) {
                if (x < 0 || z < 0 || x >= map.size() || z >= map.size()) return map.seaLevel();
                return map.surfaceY(x, z);
            }

            @Override
            public boolean farmSoil(int x, int z) {
                return soilColor(map.colorAt(x, z));
            }
        };
    }

    static boolean soilColor(int color) {
        return color == TerrainPalette.GRASS || color == TerrainPalette.FOREST;
    }

    // ---------------------------------------------------------------- 具体搭建

    private static final class Builder {
        final long seed;
        final int cityId;
        final int cx;
        final int cz;
        final int tier;
        final int population;
        final int boardSize;
        final int seaLevel;
        final TerrainHeight terrain;

        final Map<Long, BlockState> blocks = new LinkedHashMap<>();
        final Map<Long, Placement> placements = new HashMap<>();
        Stage stage;
        int structure;
        final List<House> houses = new ArrayList<>();
        final List<WallRing> rings = new ArrayList<>();
        final List<Annex> annexes = new ArrayList<>();
        final List<FarmSlot> farmSlots = new ArrayList<>();
        Map<Integer, FarmSlot> fixedFarms = Map.of();
        final Set<Long> reservedFarmColumns = new HashSet<>();
        final Set<Long> houseCells = new HashSet<>();
        final Set<Long> doorApproaches = new HashSet<>();
        final Set<Long> farmPassage = new HashSet<>();
        final Set<Long> farmObstacles = new HashSet<>();
        final Map<Long, LaneEnd> farmLaneFloors = new HashMap<>();
        final Map<FarmSlot, FarmLane> farmLanes = new HashMap<>();
        final Set<Long> clipped = new HashSet<>();
        Platform platform;
       CityPlots.PlatformSpec platformSpec;
        CityPlan cityPlan;
        int gates;
        int towers;
        final boolean physicalTrial;

        Builder(long seed, int cityId, int cx, int cz, int tier, int population,
                int boardSize, int seaLevel, TerrainHeight terrain) {
            this(seed, cityId, cx, cz, tier, population, boardSize, seaLevel, terrain, false);
        }

        Builder(long seed, int cityId, int cx, int cz, int tier, int population,
                int boardSize, int seaLevel, TerrainHeight terrain, boolean physicalTrial) {
            this.seed = seed;
            this.cityId = cityId;
            this.cx = cx;
            this.cz = cz;
            this.tier = tier;
            this.population = population;
            this.boardSize = boardSize;
            this.seaLevel = seaLevel;
            this.terrain = terrain;
            this.physicalTrial = physicalTrial;
        }

        private void buildCenter(boolean plazaOnly) {
            stage = Stage.PLATFORM;
            buildPlatform(plazaOnly);
            int floor = buildPlaza();
            stage = Stage.ANNEX;
            structure++;
            buildPalace(floor);
            stage = Stage.CAMPFIRE;
            // 篝火及脚下这一列先铺，大城市外围填土可以随后再做。
            for (long key : blocks.keySet()) {
                if (BlockPos.getX(key) == cx && BlockPos.getZ(key) == cz && BlockPos.getY(key) <= floor) {
                    placements.put(key, new Placement(stage, structure, true));
                }
            }
            put(cx, floor + 1, cz, CAMPFIRE);
        }

        private void planStreets(int houseCapacity) {
            cityPlan = CityPlanner.plan(seed, cityId, cx, cz, tier, population, houseCapacity, plannerSpec(tier),
                    terrain::groundY, field -> {
                        var site = farmSite(field);
                        return site != null && fixedFarms.values().stream().noneMatch(site::overlaps);
                    });
            for (CityPlan.FarmZone field : cityPlan.farms()) farmSlots.add(farmSite(field));
        }

        Plan build(int extraFields, List<FarmSlot> previous, Predicate<FarmSlot> allowed, boolean compactHomes) {
            int wanted = Math.min(CityPlots.HOUSE_CAP[tier], CityPlots.filledPlots(tier, population));
            for (FarmSlot field : fixedFarms.values()) {
                for (int x = field.minX(); x <= field.maxX(); x++) {
                    for (int z = field.minZ(); z <= field.maxZ(); z++) reservedFarmColumns.add(columnKey(x, z));
                }
                reservedFarmColumns.add(columnKey(field.waterSource().getX(), field.waterSource().getZ()));
            }
            // 规划按 HOUSE_CAP 填满，人口只决定多摆前几栋。
            planStreets(CityPlots.HOUSE_CAP[tier]);
            buildCenter(false);
            if (physicalTrial) reserveFarmLanes(farmSlots.size());
            stage = Stage.ANNEX;
            structure++;
            buildTownHall();
            structure++;
            buildGranary();
            stage = Stage.HOUSE;
            buildHouses(wanted, compactHomes);
            stage = Stage.ROAD;
            structure++;
            buildRoads();
            stage = Stage.WALL;
            buildWalls();
            stage = Stage.FARM;
            buildFarms(cityPlan.farms().size());
            if (!physicalTrial) buildFarmPaths();
            stage = Stage.ANNEX;
            buildAnnexes();
            if (extraFields > 0) buildExtraFarms(extraFields, previous, allowed);
            long fp = fingerprint(tier, population, extraFields);
            return new Plan(cityId, tier, population, CityPlots.HOUSE_CAP[tier], wanted,
                    gates, towers, farmSlots.size(), !farmSlots.isEmpty(), clipped.size(), blocks.size(),
                    fp, platform, List.copyOf(annexes), List.copyOf(farmSlots),
                    Map.copyOf(blocks), List.copyOf(houses), List.copyOf(rings), cityPlan, Map.copyOf(placements));
        }

        // ------------------------------------------------------------ 平台（垫平）

        /**
         * 垫平平台（ADR 0007）：tier3/tier4 把城墙 + 农田整片垫成同一高度。
         *
         * <ul>
         *   <li>半径是 {@link CityPlots#platformRadius(int)}（把城墙和农田都包进来），不再只是 BUILD_RADIUS；</li>
         *   <li>{@code d == 0} 的列也铺顶面，避免「填出来的石砖 + 原始草地」补丁布；</li>
         *   <li>填方体同色不分层（删掉了原来每三夹一块深板岩的横条）；</li>
         *   <li>顶面一律盖草，主路/广场/房巷由后面的建造步骤盖石；</li>
         *   <li>±{@link CityPlots#PLATFORM_DELTA_CAP} 之外卡住的列，落差面立挡土墙；</li>
         *   <li>水底下的列照常填到平台顶（堤岸直立）。</li>
         * </ul>
         */
        private void buildPlatform(boolean plazaOnly) {
            CityPlots.PlatformSpec spec = CityPlots.platform(tier, cx, cz, terrain::groundY, seaLevel);
            if (spec == null) {
                return;
            }
            platformSpec = spec;
            int size = spec.size();
            int[][] delta = new int[size][size];
            int[][] topY = new int[size][size];
            CityMaterial.Palette palette = CityMaterial.of(tier);
            BlockState fill = palette.foundation();
            BlockState slope = palette.slope();
            BlockState grassTop = palette.groundTop();
            // 整城的中位高度要一致，先建时只落广场范围内的方块。
            int inset = plazaOnly ? size / 2 - plazaHalf(tier) : 0;
            for (int dz = inset; dz < size - inset; dz++) {
                for (int dx = inset; dx < size - inset; dx++) {
                    int x = spec.minX() + dx;
                    int z = spec.minZ() + dz;
                    int d = spec.deltaAt(x, z);
                    delta[dx][dz] = d;
                    // delta 的口径是「相对原始地面加多少」，不是相对 baseY
                    int raw = rawGround(x, z);
                    int top = raw + d;
                    topY[dx][dz] = top;
                    if (!inBoard(x, z) || isFarmColumn(x, z)) {
                        continue;
                    }
                    if (d > 0) {
                        // 低处填起来：整根同色，不分层
                        for (int y = raw; y < top; y++) {
                            put(x, y, z, fill);
                        }
                    } else if (d < 0) {
                        // 高处削掉
                        for (int y = top + 1; y <= raw; y++) {
                            clear(x, y, z);
                        }
                    }
                    put(x, top, z, spec.rampAt(x, z) ? slope : grassTop);
                }
            }
            if (!plazaOnly) buildRetainingWalls(spec, topY, palette.retaining());
            platform = new Platform(spec.baseY(), delta);
        }

        /** 建城之前的原始地面标高（不含平台 delta），和 {@link CityPlots#platform} 用同一口径。 */
        private int rawGround(int x, int z) {
            if (x < 0 || z < 0 || x >= boardSize || z >= boardSize) {
                return seaLevel;
            }
            int y = terrain.groundY(x, z);
            int base = y <= 0 ? seaLevel : y;
            return Math.max(MIN_Y, Math.min(MAX_Y - 1, base));
        }

        /**
         * 挡土墙：被 ±CAP 夹住的列填削不到平台高度，落差面上立墙收边，
         * 不让玩家看到裸露的石砖断崖（ADR 0007「卡住的用挡土墙」）。
         */
        private void buildRetainingWalls(CityPlots.PlatformSpec spec, int[][] topY, BlockState retaining) {
            int size = spec.size();
            for (int dz = 1; dz < size - 1; dz++) {
                for (int dx = 1; dx < size - 1; dx++) {
                    if (!inBoard(spec.minX() + dx, spec.minZ() + dz)) {
                        continue;
                    }
                    int t = topY[dx][dz];
                    int[][] neighbours = {{dx + 1, dz}, {dx - 1, dz}, {dx, dz + 1}, {dx, dz - 1}};
                    for (int[] nb : neighbours) {
                        int nx = spec.minX() + nb[0];
                        int nz = spec.minZ() + nb[1];
                        if (!inBoard(nx, nz) || isFarmColumn(nx, nz)) {
                            continue;
                        }
                        int nt = topY[nb[0]][nb[1]];
                        if (t - nt <= 1) {
                            // 只差一格是自然台阶（草方块侧面本来就是土），不用砌墙
                            continue;
                        }
                        // 把落差面（nt 之上、t 之下）用挡土墙包起来，不给玩家看裸露的悬崖侧面
                        for (int y = nt + 1; y <= t - 1; y++) {
                            put(nx, y, nz, retaining);
                        }
                    }
                }
            }
        }

        // ------------------------------------------------------------ 基础工具

        /**
         * 「第一格空气」的 y。tier3/tier4 在平台范围内返回<strong>垫平之后</strong>的高度，
         * 这样道路/城墙/房屋地面才会落在同一层上；平台外还是原始地形。
         */
        private int ground(int x, int z) {
            int raw = rawGround(x, z);
            if (platform == null) {
                return raw;
            }
            int dx = x - platformX();
            int dz = z - platformZ();
            int[][] delta = platform.columnDelta();
            if (dx < 0 || dz < 0 || dx >= delta.length || dz >= delta.length) {
                // 平台只管城墙内那一圈，城墙/农田/附属建筑还在平台外，那里照旧是原始地形。
                return raw;
            }
            return raw + delta[dx][dz];
        }

        private int platformX() {
            return cx - platform.columnDelta().length / 2;
        }

        private int platformZ() {
            return cz - platform.columnDelta().length / 2;
        }

        private void put(int x, int y, int z, BlockState state) {
            put(x, y, z, state, false);
        }

        private void put(int x, int y, int z, BlockState state, boolean groundwork) {
            if (y < MIN_Y || y > MAX_Y) {
                clipped.add(columnKey(x, z));
                return;
            }
            if (x < 0 || z < 0 || x >= boardSize || z >= boardSize) {
                clipped.add(columnKey(x, z));
                return;
            }
            if (!state.getFluidState().isEmpty() && isBoardEdge(x, z)) {
                // 棋盘边就是世界边，再往外一格是虚空。水（井、农田）摆在这一圈会顺着边往外淌，
                // 在棋盘外留下一片方块（GameTest city_border_does_not_leave_board 会当场抓到），
                // 所以贴边这一圈的水一律换成石头——井沿本来就是石头，看着不突兀。
                state = COBBLESTONE;
            }
            long key = BlockPos.asLong(x, y, z);
            if (stage != Stage.FARM && (farmPassage.contains(key)
                    || reservedFarmColumns.contains(columnKey(x, z)))) return;
            blocks.put(key, state);
            placements.put(key, new Placement(stage, structure, groundwork || state.isAir() || stage == Stage.PLATFORM));
        }

        /** 这一格是不是棋盘最外圈。 */
        private boolean isBoardEdge(int x, int z) {
            return x == 0 || z == 0 || x == boardSize - 1 || z == boardSize - 1;
        }

        private void putIfAbsent(int x, int y, int z, BlockState state) {
            long key = BlockPos.asLong(x, y, z);
            if (!blocks.containsKey(key)) {
                put(x, y, z, state);
            }
        }

        private void clear(int x, int y, int z) {
            put(x, y, z, AIR);
        }

        private boolean inBoard(int x, int z) {
            return x >= 0 && z >= 0 && x < boardSize && z < boardSize;
        }

        private int chebyshev(int x, int z) {
            return Math.max(Math.abs(x - cx), Math.abs(z - cz));
        }

        private int floorFor(int minX, int minZ, int size) {
            int best = Integer.MIN_VALUE;
            for (int z = minZ; z < minZ + size; z++) {
                for (int x = minX; x < minX + size; x++) {
                    if (!inBoard(x, z)) {
                        continue;
                    }
                    best = Math.max(best, ground(x, z));
                }
            }
            if (best == Integer.MIN_VALUE) {
                return -1;
            }
            return Math.max(MIN_Y, Math.min(MAX_Y - 6, best));
        }

        private long randomAt(int a, int b) {
            return SimRules.mix(seed, cityId, a, b);
        }

        // ------------------------------------------------------------ 广场与宫殿

        private int buildPlaza() {
            int half = plazaHalf(tier);
            int floor = Integer.MIN_VALUE;
            for (int z = cz - half; z <= cz + half; z++) {
                for (int x = cx - half; x <= cx + half; x++) {
                    if (inBoard(x, z)) {
                        floor = Math.max(floor, ground(x, z));
                    }
                }
            }
            if (floor == Integer.MIN_VALUE) {
                floor = seaLevel;
            }
            floor = Math.max(MIN_Y, Math.min(MAX_Y - 8, floor));
            for (int z = cz - half; z <= cz + half; z++) {
                for (int x = cx - half; x <= cx + half; x++) {
                    buildFoundationColumn(x, z, floor);
                    boolean accent = Math.floorMod(x + z, 5) == 0;
                    CityMaterial.Palette palette = CityMaterial.of(tier);
                    BlockState state = accent ? palette.plazaAccent() : palette.road();
                    put(x, floor, z, state);
                }
            }
            stage = Stage.ANNEX;
            structure++;
            if (tier >= 3) {
                buildWell(cx - half + 2, cz + half - 2, floor);
            }
            // 广场四角灯笼柱（tier2 起）
            if (tier >= 2) {
                int postTop = floor + 2;
                for (int dx = -half; dx <= half; dx += Math.max(1, half)) {
                    for (int dz = -half; dz <= half; dz += Math.max(1, half)) {
                        int px = cx + dx;
                        int pz = cz + dz;
                        put(px, floor + 1, pz, tier >= 3 ? CityMaterial.of(tier).wall() : OAK_FENCE);
                        put(px, postTop, pz, LANTERN);
                    }
                }
            }
            buildPlazaProps(floor);
            stage = Stage.PLATFORM;
            // 给恢复生存模式的玩家留一格实心地砖及两格净空，补齐全城时仍是同一落点。
            int entry = CityPlots.entranceZ(tier, cz);
            buildFoundationColumn(cx, entry, floor);
            put(cx, floor, entry, CityMaterial.of(tier).plazaAccent());
            clear(cx, floor + 1, entry);
            clear(cx, floor + 2, entry);
            return floor;
        }

        /** 广场烟火气：tier1 篝火 + 图腾柱，tier2 起集市摊位。 */
        private void buildPlazaProps(int floor) {
            int half = plazaHalf(tier);
            CityMaterial.Palette palette = CityMaterial.of(tier);
            if (tier == 1) {
                // 图腾柱：广场东北角，原木柱 + 兽骨 + 雕刻南瓜
                int tx = cx + half;
                int tz = cz - half;
                put(tx, floor + 1, tz, OAK_LOG);
                put(tx, floor + 2, tz, OAK_LOG);
                put(tx, floor + 3, tz, BONE_BLOCK);
                put(tx, floor + 4, tz, CARVED_PUMPKIN);
                // 骨堆装饰：西南角
                int bx = cx - half;
                int bz = cz + half;
                put(bx, floor + 1, bz, BONE_BLOCK);
                return;
            }
            // 集市摊位：广场东/西两侧各一摊，木台 + 彩色棚顶 + 箱
            int[] zs = {cz - Math.max(1, half - 1), cz + Math.max(1, half - 1)};
            int x = cx + Math.max(1, half - 1);
            for (int i = 0; i < zs.length; i++) {
                int z = zs[i];
                int px = x - (i == 1 ? 1 : 0);
                put(px, floor + 1, z, OAK_PLANKS);
                put(px, floor + 2, z - 1, OAK_FENCE);
                put(px, floor + 2, z + 1, OAK_FENCE);
                put(px, floor + 3, z, i == 0 ? palette.plazaAccent() : WHITE_WOOL);
            }
        }

        private void buildPalace(int floor) {
            if (tier < 3) {
                return;
            }
            int width = tier == 3 ? 11 : 15;
            int depth = tier == 3 ? 9 : 11;
            int minX = cx - width / 2;
            int minZ = cz - depth / 2;
            int wallTop = floor + 4;
            CityMaterial.Palette palette = CityMaterial.of(tier);
            for (int z = minZ; z < minZ + depth; z++) {
                for (int x = minX; x < minX + width; x++) {
                    boolean edge = x == minX || x == minX + width - 1 || z == minZ || z == minZ + depth - 1;
                    if (!edge) {
                        continue;
                    }
                    boolean corner = (x == minX || x == minX + width - 1) && (z == minZ || z == minZ + depth - 1);
                    for (int y = floor + 1; y <= wallTop; y++) {
                        BlockState state = corner || y == wallTop
                                ? palette.palaceAccent()
                                : palette.palaceWall();
                        if (y == floor + 2 && !corner && (x + z) % 4 == 0) {
                            state = GLASS;
                        }
                        put(x, y, z, state);
                    }
                }
            }
            // 南门（面向广场）
            int doorX = cx;
            int doorZ = minZ;
            for (int y = floor + 1; y <= floor + 2; y++) {
                put(doorX, y, doorZ, AIR);
            }
            put(doorX, floor + 1, doorZ, doorState(Direction.SOUTH, DoubleBlockHalf.LOWER));
            put(doorX, floor + 2, doorZ, doorState(Direction.SOUTH, DoubleBlockHalf.UPPER));
            // 屋顶（人字）
            buildGableRoof(minX, minZ, width, depth, floor + 5, palette.roofStair(), palette.roofFull());
            // 殿内：红毯 + 王座 + 灯
            for (int z = minZ + 2; z <= minZ + depth - 3; z++) {
                for (int x = cx - 1; x <= cx + 1; x++) {
                    put(x, floor + 1, z, RED_CARPET);
                }
            }
            put(cx, floor + 1, minZ + 2, stairState(palette.roofStair(), Direction.SOUTH));
            put(cx - 2, floor + 1, minZ + 2, LANTERN);
            put(cx + 2, floor + 1, minZ + 2, LANTERN);
        }

        private CityPlan.Zone zone(int kind) {
            if (cityPlan == null) {
                return null;
            }
            for (CityPlan.Zone z : cityPlan.zones()) {
                if (z.kind() == kind) {
                    return z;
                }
            }
            return null;
        }

        /** 教堂/市政厅：城内除城墙外最大的一栋（tier2 起）。 */
        private void buildTownHall() {
            CityPlan.Zone civic = zone(CityPlan.ZONE_CIVIC);
            if (civic == null) {
                return;
            }
            int minX = civic.minX();
            int minZ = civic.minZ();
            int w = civic.maxX() - minX + 1;
            int d = civic.maxZ() - minZ + 1;
            for (int z = minZ; z < minZ + d; z++) {
                for (int x = minX; x < minX + w; x++) {
                    if (!inBoard(x, z)) {
                        return;
                    }
                }
            }
            int floor = floorFor(minX, minZ, Math.max(w, d));
            if (floor < 0) {
                return;
            }
            CityMaterial.Palette palette = CityMaterial.of(tier);
            for (int z = minZ; z < minZ + d; z++) {
                for (int x = minX; x < minX + w; x++) {
                    houseCells.add(BlockPos.asLong(x, 0, z));
                    buildFoundationColumn(x, z, floor);
                    put(x, floor, z, ((x + z) & 1) == 0 ? palette.floorA() : palette.floorB());
                }
            }
            int h = 5;
            for (int y = floor + 1; y <= floor + h; y++) {
                for (int x = minX; x < minX + w; x++) {
                    put(x, y, minZ, palette.wall());
                    put(x, y, minZ + d - 1, palette.wall());
                }
                for (int z = minZ + 1; z < minZ + d - 1; z++) {
                    put(minX, y, z, palette.wall());
                    put(minX + w - 1, y, z, palette.wall());
                }
            }
            for (int y = floor + 1; y <= floor + h; y++) {
                put(minX, y, minZ, palette.post());
                put(minX + w - 1, y, minZ, palette.post());
                put(minX, y, minZ + d - 1, palette.post());
                put(minX + w - 1, y, minZ + d - 1, palette.post());
            }
            for (int x = minX + 2; x < minX + w - 1; x += 3) {
                put(x, floor + 3, minZ, GLASS);
                put(x, floor + 3, minZ + d - 1, GLASS);
            }
            for (int z = minZ + 2; z < minZ + d - 1; z += 3) {
                put(minX, floor + 3, z, GLASS);
                put(minX + w - 1, floor + 3, z, GLASS);
            }
            int doorZ = minZ + d / 2;
            put(minX, floor + 1, doorZ, AIR);
            put(minX, floor + 2, doorZ, AIR);
            put(minX, floor + 1, doorZ, doorState(Direction.WEST, DoubleBlockHalf.LOWER));
            put(minX, floor + 2, doorZ, doorState(Direction.WEST, DoubleBlockHalf.UPPER));
            put(minX + 1, floor + 3, minZ + 1, LANTERN);
            put(minX + w - 2, floor + 3, minZ + d - 2, LANTERN);
            buildGableRoof(minX, minZ, w, d, floor + h + 1, palette.roofStair(), palette.roofFull());
        }

        /** 粮仓：干草顶小棚，tier2 起摆在广场西侧。 */
        private void buildGranary() {
            CityPlan.Zone g = zone(CityPlan.ZONE_GRANARY);
            if (g == null) {
                return;
            }
            int minX = g.minX();
            int minZ = g.minZ();
            int w = 5;
            int d = 5;
            for (int z = minZ; z < minZ + d; z++) {
                for (int x = minX; x < minX + w; x++) {
                    if (!inBoard(x, z)) {
                        return;
                    }
                }
            }
            int floor = floorFor(minX, minZ, 5);
            if (floor < 0) {
                return;
            }
            CityMaterial.Palette palette = CityMaterial.of(tier);
            for (int z = minZ; z < minZ + d; z++) {
                for (int x = minX; x < minX + w; x++) {
                    houseCells.add(BlockPos.asLong(x, 0, z));
                    buildFoundationColumn(x, z, floor);
                    put(x, floor, z, palette.floorA());
                }
            }
            for (int y = floor + 1; y <= floor + 3; y++) {
                for (int x = minX; x < minX + w; x++) {
                    put(x, y, minZ, OAK_PLANKS);
                    put(x, y, minZ + d - 1, OAK_PLANKS);
                }
                for (int z = minZ + 1; z < minZ + d - 1; z++) {
                    put(minX, y, z, OAK_PLANKS);
                    put(minX + w - 1, y, z, OAK_PLANKS);
                }
            }
            for (int y = floor + 1; y <= floor + 3; y++) {
                put(minX, y, minZ, OAK_LOG);
                put(minX + w - 1, y, minZ, OAK_LOG);
                put(minX, y, minZ + d - 1, OAK_LOG);
                put(minX + w - 1, y, minZ + d - 1, OAK_LOG);
            }
            put(minX + w - 1, floor + 1, minZ + d / 2, AIR);
            put(minX + w - 1, floor + 2, minZ + d / 2, AIR);
            put(minX + 2, floor + 1, minZ + 2, HAY_BLOCK);
            put(minX + 2, floor + 2, minZ + 2, HAY_BLOCK);
            buildGableRoof(minX, minZ, w, d, floor + 4, palette.roofStair(), HAY_BLOCK);
        }

        private void buildWell(int wx, int wz, int floor) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    // 广场井口是装饰。只有农田施工会从实存水源引水。
                    if (dx != 0 || dz != 0) put(wx + dx, floor + 1, wz + dz, COBBLESTONE);
                }
            }
            put(wx - 1, floor + 2, wz - 1, OAK_FENCE);
            put(wx + 1, floor + 2, wz - 1, OAK_FENCE);
            put(wx - 1, floor + 2, wz + 1, OAK_FENCE);
            put(wx + 1, floor + 2, wz + 1, OAK_FENCE);
            put(wx, floor + 3, wz, LANTERN);
        }

        // ------------------------------------------------------------ 房屋

        /**
         * 宅基地表是固定的：外形只由 (seed, cityId, tier) 决定，跟人口无关。
         * 人口只决定「填前几个槽」，所以人口涨了只是后面几个槽开始盖房，已有的房子一寸不动。
         */
        private void buildHouses(int wanted, boolean compactHomes) {
            List<CityPlan.Building> buildings = cityPlan.buildings();
            int limit = Math.min(wanted, buildings.size());
            if (!compactHomes && limit > 0) {
                int[] indices = new int[limit];
                for (int i = 0; i < limit; i++) {
                    indices[i] = buildings.get(i).index();
                }
                ArchigenxHouses.prewarm(tier, indices);
            }
            for (int i = 0; i < limit; i++) {
                placeHouse(buildings.get(i), compactHomes);
            }
        }

        private void placeHouse(CityPlan.Building plot, boolean compactHomes) {
            int minX = plot.minX();
            int minZ = plot.minZ();
            int size = plot.size();
            // 硬保险：CityPlan 已经避开广场/王宫/路/别的宅基地，这里再拿 houseCells 查一遍，
            // 任何一格被占了就整块放弃，绝不「挪一挪接着盖」。
            for (int z = minZ; z < minZ + size; z++) {
                for (int x = minX; x < minX + size; x++) {
                    if (!inBoard(x, z) || reservedFarmColumns.contains(columnKey(x, z))
                            || houseCells.contains(BlockPos.asLong(x, 0, z))) {
                        return;
                    }
                }
            }
            int floor = floorFor(minX, minZ, size);
            if (floor < 0) {
                return;
            }
            // 门摆在 CityPlan 给的临街面中格（doorX/doorZ），朝向 = 从房屋指向街道
            Direction door = HORIZONTAL[Math.floorMod(plot.facing(), HORIZONTAL.length)];
            int doorX = plot.doorX();
            int doorZ = plot.doorZ();
            House house = new House(plot.index(), minX, minZ, size, floor, doorX, doorZ, door);
            houses.add(house);
            structure++;
            for (int z = minZ; z < minZ + size; z++) {
                for (int x = minX; x < minX + size; x++) {
                    if (inBoard(x, z)) {
                        houseCells.add(BlockPos.asLong(x, 0, z));
                    }
                }
            }
            buildHouse(house, compactHomes);
        }

        private void buildHouse(House house, boolean compactHomes) {
            int minX = house.minX();
            int minZ = house.minZ();
            int size = house.size();
            int floor = house.floorY();
            int maxX = house.maxX();
            int maxZ = house.maxZ();
            CityMaterial.Palette palette = CityMaterial.of(tier);

            // 地基柱：从原地坪填到 floor-1（沿用旧「不越雕塑列」既有实现）。
            for (int z = minZ; z <= maxZ; z++) {
                for (int x = minX; x <= maxX; x++) {
                    buildFoundationColumn(x, z, floor);
                }
            }

            // 试玩直接装配 ArchiGenX 模板，使同一地块的住宅几何不受推理完成时间影响。
            HouseFinish finish = terrain.houseFinish(house.centerX(), house.centerZ());
            ArchigenxHouses.place(house, tier, finish, palette.floorA(), this::put, compactHomes);
            buildDoorSteps(house);
        }

        private void buildGableRoof(int minX, int minZ, int width, int depth, int baseY,
                                    BlockState stair, BlockState full) {
            boolean ridgeAlongX = width >= depth;
            for (int z = minZ; z < minZ + depth; z++) {
                for (int x = minX; x < minX + width; x++) {
                    put(x, baseY, z, full);
                    int d = ridgeAlongX
                            ? Math.min(z - minZ, minZ + depth - 1 - z)
                            : Math.min(x - minX, minX + width - 1 - x);
                    if (d >= 1) {
                        Direction dir;
                        if (ridgeAlongX) {
                            dir = (z - minZ) <= (minZ + depth - 1 - z) ? Direction.NORTH : Direction.SOUTH;
                        } else {
                            dir = (x - minX) <= (minX + width - 1 - x) ? Direction.WEST : Direction.EAST;
                        }
                        put(x, baseY + Math.min(d, 2), z, stairState(stair, dir));
                    }
                }
            }
        }

        private void buildDoorSteps(House house) {
            Direction out = house.doorFacing();
            int stepX = house.doorX() + out.getStepX();
            int stepZ = house.doorZ() + out.getStepZ();
            doorApproaches.add(BlockPos.asLong(stepX, 0, stepZ));
            int drop = house.floorY() - ground(stepX, stepZ);
            if (drop <= 0) {
                return;
            }
            int steps = Math.min(3, drop);
            for (int i = 0; i < steps; i++) {
                int px = stepX + out.getStepX() * i;
                int pz = stepZ + out.getStepZ() * i;
                long column = BlockPos.asLong(px, 0, pz);
                if (!inBoard(px, pz) || houseCells.contains(column) || (i > 0 && doorApproaches.contains(column))) return;
                for (CityPlan.Building lot : cityPlan.buildings()) {
                    if (px >= lot.minX() && px <= lot.maxX() && pz >= lot.minZ() && pz <= lot.maxZ()) return;
                    if (lot.index() != house.index()) {
                        Direction facing = HORIZONTAL[Math.floorMod(lot.facing(), 4)];
                        if (px == lot.doorX() + facing.getStepX() && pz == lot.doorZ() + facing.getStepZ()) return;
                    }
                }
                int top = house.floorY() - i;
                int base = ground(px, pz);
                if (base >= top) return;
                doorApproaches.add(column);
                for (int y = base; y < top; y++) put(px, y, pz, foundationState(), true);
                put(px, top, pz, stairState(CityMaterial.of(tier).roofStair(), out.getOpposite()));
            }
        }

        private void furnish(House house) {
            int minX = house.minX();
            int minZ = house.minZ();
            int size = house.size();
            int floor = house.floorY();
            int ix0 = minX + 1;
            int ix1 = minX + size - 2;
            int iz0 = minZ + 1;
            int iz1 = minZ + size - 2;
            if (ix1 < ix0 || iz1 < iz0) {
                return;
            }
            Set<Long> used = new HashSet<>();

            // 床（从 4 个贴墙位置里挑第一个放得下的）
            tryBed(ix0, iz0, Direction.SOUTH, ix1, iz1, floor, used);
            // 工作台 + 椅子
            int tableX = house.centerX();
            int tableZ = house.centerZ();
            if (freeCell(tableX, tableZ, ix0, ix1, iz0, iz1, floor, used)) {
                put(tableX, floor + 1, tableZ, CRAFTING_TABLE);
                used.add(key(tableX, floor + 1, tableZ));
                tryChair(tableX, tableZ, ix0, ix1, iz0, iz1, floor, used);
            }
            // 熔炉（tier2 起贴墙）
            if (tier >= 2) {
                int[][] spots = {{ix0, iz0 + 1}, {ix1, iz0 + 1}, {ix0, iz1 - 1}, {ix1, iz1 - 1}};
                for (int[] spot : spots) {
                    if (freeCell(spot[0], spot[1], ix0, ix1, iz0, iz1, floor, used)) {
                        put(spot[0], floor + 1, spot[1], FURNACE);
                        used.add(key(spot[0], floor + 1, spot[1]));
                        break;
                    }
                }
            }
            // 地毯（tier3 起）
            if (tier >= 3) {
                int[][] spots = {{ix0, iz0}, {ix1, iz0}, {ix0, iz1}, {ix1, iz1}};
                for (int[] spot : spots) {
                    if (freeCell(spot[0], spot[1], ix0, ix1, iz0, iz1, floor, used)) {
                        put(spot[0], floor + 1, spot[1], RED_CARPET);
                        used.add(key(spot[0], floor + 1, spot[1]));
                        break;
                    }
                }
            }
            // 火把：先试地面火把，放不下就挂墙上（不占地面格子）
            int[][] torches = {{ix0, iz0}, {ix1, iz0}, {ix0, iz1}, {ix1, iz1}};
            boolean lit = false;
            for (int[] spot : torches) {
                if (freeCell(spot[0], spot[1], ix0, ix1, iz0, iz1, floor, used)) {
                    put(spot[0], floor + 1, spot[1], TORCH);
                    used.add(key(spot[0], floor + 1, spot[1]));
                    lit = true;
                    break;
                }
            }
            if (!lit) {
                putWallTorch(house, floor, ix0, ix1, iz0, iz1);
            }
        }

        /** 地面没地方放火把时，挂到室内墙角：贴在墙上，朝向房间内侧。 */
        private void putWallTorch(House house, int floor, int ix0, int ix1, int iz0, int iz1) {
            if (ix0 > ix1 || iz0 > iz1) {
                return;
            }
            // (ix0,iz0) 贴着西墙/北墙，火把朝东即可（WALL_TORCH 的 FACING 是火把面朝的方向）
            put(ix0, floor + 2, iz0, WALL_TORCH.setValue(WallTorchBlock.FACING, Direction.EAST));
        }

        private void tryBed(int ix0, int iz0, Direction facing, int ix1, int iz1, int floor, Set<Long> used) {
            int[][] candidates = {
                    {ix0, iz0, 0, 1},   // 床脚在西北角，床头朝南
                    {ix1, iz0, 0, 1},
                    {ix0, iz1, 0, -1},  // 床脚在西南角，床头朝北
                    {ix0, iz0, 1, 0},   // 床脚在西北角，床头朝东
                    {ix1, iz0, -1, 0}
            };
            Direction[] facings = {Direction.SOUTH, Direction.SOUTH, Direction.NORTH, Direction.EAST, Direction.WEST};
            for (int i = 0; i < candidates.length; i++) {
                int fx = candidates[i][0];
                int fz = candidates[i][1];
                int hx = fx + candidates[i][2];
                int hz = fz + candidates[i][3];
                if (!inRange(fx, fz, ix0, ix1, iz0, iz1) || !inRange(hx, hz, ix0, ix1, iz0, iz1)) {
                    continue;
                }
                if (!freeCell(fx, fz, ix0, ix1, iz0, iz1, floor, used)
                        || !freeCell(hx, hz, ix0, ix1, iz0, iz1, floor, used)) {
                    continue;
                }
                Direction dir = facings[i];
                put(fx, floor + 1, fz, RED_BED.setValue(BedBlock.FACING, dir).setValue(BedBlock.PART, BedPart.FOOT));
                put(hx, floor + 1, hz, RED_BED.setValue(BedBlock.FACING, dir).setValue(BedBlock.PART, BedPart.HEAD));
                used.add(key(fx, floor + 1, fz));
                used.add(key(hx, floor + 1, hz));
                return;
            }
        }

        private void tryChair(int tableX, int tableZ, int ix0, int ix1, int iz0, int iz1, int floor, Set<Long> used) {
            int[][] offsets = {{0, -1, 2}, {0, 1, 0}, {-1, 0, 1}, {1, 0, 3}};
            for (int[] o : offsets) {
                int cx2 = tableX + o[0];
                int cz2 = tableZ + o[1];
                if (freeCell(cx2, cz2, ix0, ix1, iz0, iz1, floor, used)) {
                    put(cx2, floor + 1, cz2, stairState(tier == 1 ? OAK_STAIRS : SPRUCE_STAIRS,
                            HORIZONTAL[o[2]]));
                    used.add(key(cx2, floor + 1, cz2));
                    return;
                }
            }
        }

        private boolean inRange(int x, int z, int ix0, int ix1, int iz0, int iz1) {
            return x >= ix0 && x <= ix1 && z >= iz0 && z <= iz1;
        }

        private boolean freeCell(int x, int z, int ix0, int ix1, int iz0, int iz1, int floor, Set<Long> used) {
            return inRange(x, z, ix0, ix1, iz0, iz1) && !used.contains(key(x, floor + 1, z));
        }

        private static long key(int x, int y, int z) {
            return BlockPos.asLong(x, y, z);
        }

        // ------------------------------------------------------------ 道路

       private void buildRoads() {
            // 路网全部来自 CityPlan：主十字（宽 3）+ 45° 斜向放射街 + 环城路；
            // tier1 也有主十字与支路，roadAt 仍按 roadReach 裁到城内。
            for (CityPlan.RoadCell cell : cityPlan.roads()) {
                roadAt(cell.x(), cell.z());
            }
            int inner = innerRadius(tier);
            if (tier >= 3) {
                for (int d = -inner; d <= inner; d += 12) {
                    for (int w : new int[] {-2, 2}) {
                        if (houseCells.contains(BlockPos.asLong(cx + d, 0, cz + w))
                                || houseCells.contains(BlockPos.asLong(cx + w, 0, cz + d))
                                || doorApproaches.contains(BlockPos.asLong(cx + d, 0, cz + w))
                                || doorApproaches.contains(BlockPos.asLong(cx + w, 0, cz + d))) {
                            continue;
                        }
                        int y1 = ground(cx + d, cz + w);
                        int y2 = ground(cx + w, cz + d);
                        put(cx + d, y1 + 1, cz + w, OAK_FENCE);
                        put(cx + d, y1 + 2, cz + w, LANTERN);
                        put(cx + w, y2 + 1, cz + d, OAK_FENCE);
                        put(cx + w, y2 + 2, cz + d, LANTERN);
                    }
                }
            }
            // 房屋四周 1 格巷
            for (House house : houses) {
                for (int x = house.minX() - 1; x <= house.maxX() + 1; x++) {
                    roadAt(x, house.minZ() - 1);
                    roadAt(x, house.maxZ() + 1);
                }
                for (int z = house.minZ(); z <= house.maxZ(); z++) {
                    roadAt(house.minX() - 1, z);
                    roadAt(house.maxX() + 1, z);
                }
            }
        }

        private void roadAt(int x, int z) {
            if (!inBoard(x, z)) {
                return;
            }
            if (houseCells.contains(BlockPos.asLong(x, 0, z))) {
                return;
            }
            int distance = chebyshev(x, z);
            // 主路要一直通到城门（城墙半径），所以上限是外沿
            if (distance > roadReach(tier)) {
                return;
            }
            if (chebyshev(x, z) <= plazaHalf(tier)) {
                return;
            }
            int y = ground(x, z);
            CityMaterial.Palette palette = CityMaterial.of(tier);
            long pos = BlockPos.asLong(x, y, z);
            BlockState existing = blocks.get(pos);
            // 平台给每列都盖了草顶，路要能盖在自己的草顶/斜坡上；别的方块一律让开。
            if (existing != null && existing != palette.groundTop() && existing != palette.slope()) {
                return;
            }
            put(x, y, z, palette.road());
        }

        // ------------------------------------------------------------ 城墙

       private void buildWalls() {
            if (tier == 1) {
                buildPalisade();
                return;
            }
            int rings = cityPlan.wallRings();
            if (rings <= 0) {
                return;
            }
            int height = switch (tier) {
                case 2 -> 2;
                case 3 -> 4;
                default -> 5;
            };
            int outer = cityPlan.wallRadius();
            for (int i = 0; i < rings; i++) {
                // 外圈照 CityPlan 的墙线格走，内圈仍是同心的下一个半径方环
                buildRing(outer - i * WALL_RING_GAP, height, i == 0 ? cityPlan.wallLoop() : null);
            }
        }

        /** tier1 原始部落围墙：木桩（原木）与木栅栏交替，没有石砖也没有城垛。 */
        private void buildPalisade() {
            structure++;
            List<CityPlan.WallCell> loop = cityPlan.wallLoop();
            if (loop.isEmpty()) {
                return;
            }
            int base = Integer.MIN_VALUE;
            for (CityPlan.WallCell cell : loop) {
                if (inBoard(cell.x(), cell.z())) {
                    base = Math.max(base, ground(cell.x(), cell.z()));
                }
            }
            if (base == Integer.MIN_VALUE) {
                base = seaLevel;
            }
            base = Math.max(MIN_Y, Math.min(MAX_Y - 8, base));
            int height = 3;
            boolean north = false;
            boolean south = false;
            boolean east = false;
            boolean west = false;
            for (CityPlan.WallCell cell : loop) {
                int x = cell.x();
                int z = cell.z();
                if (!inBoard(x, z)) {
                    continue;
                }
                boolean gate = Math.abs(x - cx) <= 1 || Math.abs(z - cz) <= 1;
                if (gate) {
                    if (x > cx) east = true;
                    if (x < cx) west = true;
                    if (z > cz) south = true;
                    if (z < cz) north = true;
                    buildFoundationColumn(x, z, base);
                    for (int y = base; y <= base + 2; y++) {
                        clear(x, y, z);
                    }
                    put(x, base - 1, z, CityMaterial.of(tier).road());
                    continue;
                }
                buildFoundationColumn(x, z, base);
                if (((x + z) & 1) == 0) {
                    // 原木立桩
                    put(x, base + 1, z, OAK_LOG);
                    put(x, base + 2, z, OAK_LOG);
                    put(x, base + 3, z, OAK_LOG);
                } else {
                    put(x, base + 1, z, OAK_FENCE);
                    put(x, base + 2, z, OAK_FENCE);
                }
            }
            int ringGates = (north ? 1 : 0) + (south ? 1 : 0) + (east ? 1 : 0) + (west ? 1 : 0);
            gates += ringGates;
            rings.add(new WallRing(cityPlan.wallRadius(), height, base, ringGates, 0));
        }

        private void buildRing(int radius, int height, List<CityPlan.WallCell> loop) {
            structure++;
            int base = Integer.MIN_VALUE;
            if (loop != null) {
                for (CityPlan.WallCell cell : loop) {
                    if (inBoard(cell.x(), cell.z())) {
                        base = Math.max(base, ground(cell.x(), cell.z()));
                    }
                }
            } else {
                for (int x = cx - radius; x <= cx + radius; x++) {
                    base = Math.max(base, ground(x, cz - radius));
                    base = Math.max(base, ground(x, cz + radius));
                }
                for (int z = cz - radius + 1; z < cz + radius; z++) {
                    base = Math.max(base, ground(cx - radius, z));
                    base = Math.max(base, ground(cx + radius, z));
                }
            }
            if (base == Integer.MIN_VALUE) {
                base = seaLevel;
            }
            base = Math.max(MIN_Y, Math.min(MAX_Y - height - 3, base));
            int ringGates = 0;
            if (loop != null) {
                boolean north = false;
                boolean south = false;
                boolean east = false;
                boolean west = false;
                for (CityPlan.WallCell cell : loop) {
                    int x = cell.x();
                    int z = cell.z();
                    if (!inBoard(x, z)) {
                        continue;
                    }
                    if (Math.abs(x - cx) <= 1 || Math.abs(z - cz) <= 1) {
                        if (x > cx) east = true;
                        if (x < cx) west = true;
                        if (z > cz) south = true;
                        if (z < cz) north = true;
                    }
                    buildWallCell(x, z, base, height, radius, true);
                }
                ringGates = (north ? 1 : 0) + (south ? 1 : 0) + (east ? 1 : 0) + (west ? 1 : 0);
            } else {
                for (int x = cx - radius; x <= cx + radius; x++) {
                    buildWallCell(x, cz - radius, base, height, radius, false);
                    buildWallCell(x, cz + radius, base, height, radius, false);
                }
                for (int z = cz - radius + 1; z < cz + radius; z++) {
                    buildWallCell(cx - radius, z, base, height, radius, false);
                    buildWallCell(cx + radius, z, base, height, radius, false);
                }
                if (inBoard(cx - 1, cz - radius) && inBoard(cx + 1, cz - radius)) ringGates++;
                if (inBoard(cx - 1, cz + radius) && inBoard(cx + 1, cz + radius)) ringGates++;
                if (inBoard(cx - radius, cz - 1) && inBoard(cx - radius, cz + 1)) ringGates++;
                if (inBoard(cx + radius, cz - 1) && inBoard(cx + radius, cz + 1)) ringGates++;
            }
            int ringTowers = 0;
            if (loop != null) {
                // 非矩形城线：四座塔立在四个斜向最外的墙格上
                int[][] dirs = {{1, 1}, {1, -1}, {-1, 1}, {-1, -1}};
                for (int[] d : dirs) {
                    CityPlan.WallCell best = null;
                    int bestScore = Integer.MIN_VALUE;
                    for (CityPlan.WallCell cell : loop) {
                        if (!inBoard(cell.x(), cell.z())) {
                            continue;
                        }
                        int score = (cell.x() - cx) * d[0] + (cell.z() - cz) * d[1];
                        if (score > bestScore) {
                            bestScore = score;
                            best = cell;
                        }
                    }
                    if (best == null) {
                        continue;
                    }
                    for (int dx = -1; dx <= 1; dx++) {
                        for (int dz = -1; dz <= 1; dz++) {
                            buildTowerCell(best.x() + dx, best.z() + dz, base, height);
                        }
                    }
                    put(best.x(), base + height + 2, best.z(), LANTERN);
                    ringTowers++;
                }
            } else {
                // 四角塔楼
                int[][] corners = {{-1, -1}, {1, -1}, {-1, 1}, {1, 1}};
                for (int[] c : corners) {
                    int tx = cx + c[0] * radius;
                    int tz = cz + c[1] * radius;
                    for (int dx = -1; dx <= 1; dx++) {
                        for (int dz = -1; dz <= 1; dz++) {
                            buildTowerCell(tx + dx, tz + dz, base, height);
                        }
                    }
                    put(tx, base + height + 2, tz, LANTERN);
                    ringTowers++;
                }
            }
            gates += ringGates;
            towers += ringTowers;
            rings.add(new WallRing(radius, height, base, ringGates, ringTowers));
        }

        private void buildWallCell(int x, int z, int base, int height, int radius, boolean curved) {
            if (!inBoard(x, z)) {
                return;
            }
            boolean gate = curved
                    ? Math.abs(x - cx) <= 1 || Math.abs(z - cz) <= 1
                    : isGateCell(x, z, radius);
            if (gate) {
                // 门洞：先垫平到 base-1，再留出 3 格高通行净空（主路从这里穿进城里）
                buildFoundationColumn(x, z, base);
                for (int y = base; y <= base + 2; y++) {
                    clear(x, y, z);
                }
                put(x, base - 1, z, CityMaterial.of(tier).road());
                for (int y = base + 3; y < base + height; y++) {
                    put(x, y, z, wallState(x, z));
                }
                return;
            }
            buildFoundationColumn(x, z, base);
            if (tier == 2) {
                // tier2 是低矮石墙（圆石 2 格高，顶上不设城垛），木屋配石墙的过渡期
                BlockState lowStone = CityMaterial.of(tier).foundation();
                for (int y = base; y < base + height; y++) {
                    put(x, y, z, ((x + z) & 3) == 0 ? CityMaterial.of(tier).wall() : lowStone);
                }
                return;
            }
            for (int y = base; y < base + height; y++) {
                put(x, y, z, wallState(x, z));
            }
            if (((x + z) & 1) == 0) {
                put(x, base + height, z, wallState(x, z));
            }
        }

        private boolean isGateCell(int x, int z, int radius) {
            if (z == cz - radius || z == cz + radius) {
                return Math.abs(x - cx) <= 1;
            }
            if (x == cx - radius || x == cx + radius) {
                return Math.abs(z - cz) <= 1;
            }
            return false;
        }

        private void buildTowerCell(int x, int z, int base, int height) {
            if (!inBoard(x, z)) {
                return;
            }
            // 角楼比墙线宽一格，内侧边角可能压到已排好的宅地或入户台阶。
            if (doorApproaches.contains(BlockPos.asLong(x, 0, z))) return;
            for (House house : houses) {
                if (x >= house.minX() && x <= house.maxX() && z >= house.minZ() && z <= house.maxZ()) return;
            }
            buildFoundationColumn(x, z, base);
            for (int y = base; y <= base + height + 1; y++) {
                put(x, y, z, wallState(x, z));
            }
            if (((x + z) & 1) == 0) {
                put(x, base + height + 2, z, wallState(x, z));
            }
        }

        // ------------------------------------------------------------ 农田

        private static final int EXTRA_FARM_WIDTH = 13;
        private static final int EXTRA_FARM_DEPTH = 7;

        private void buildExtraFarms(int count, List<FarmSlot> previous, Predicate<FarmSlot> allowed) {
            Set<Long> occupied = occupiedColumns(blocks);
            stage = Stage.FARM;
            for (int index = 1; index <= count; index++) {
                FarmSlot field = fixedFarms.get(-index);
                if (field == null) {
                    field = previousFarm(index, occupied, previous, allowed);
                    if (field == null) field = findExtraFarm(index, occupied, allowed);
                    if (field == null) continue;
                }
                farmSlots.add(field);
                if (physicalTrial) reserveFarmLane(field);
                buildFarm(field);
            }
        }

        private FarmSlot previousFarm(int index, Set<Long> occupied, List<FarmSlot> previous,
                                      Predicate<FarmSlot> allowed) {
            for (FarmSlot field : previous) {
                if (field.index() != -index) continue;
                var checked = extraFarmAt(index, field.minX() + field.width() / 2, field.minZ() + field.depth() / 2,
                        field.width(), field.depth(), occupied, allowed);
                if (field.equals(checked)) return field;
            }
            return null;
        }

        private FarmSlot findExtraFarm(int index, Set<Long> occupied, Predicate<FarmSlot> allowed) {
            int width = EXTRA_FARM_WIDTH;
            int depth = EXTRA_FARM_DEPTH;
            int start = wallRadius(1) + 8;
            int limit = extraFarmReach(tier);
            for (int radius = start; radius <= limit; radius += 2) {
                for (int along = -radius; along <= radius; along += 2) {
                    FarmSlot site = extraFarmAt(index, cx + along, cz - radius, width, depth, occupied, allowed);
                    if (site != null) return site;
                    site = extraFarmAt(index, cx + radius, cz + along, width, depth, occupied, allowed);
                    if (site != null) return site;
                    site = extraFarmAt(index, cx - along, cz + radius, width, depth, occupied, allowed);
                    if (site != null) return site;
                    site = extraFarmAt(index, cx - radius, cz - along, width, depth, occupied, allowed);
                    if (site != null) return site;
                }
            }
            return null;
        }

        private FarmSlot findSelectedFarm(int index, Set<Long> occupied, CivicArea area, Predicate<FarmSlot> allowed) {
            int limit = extraFarmReach(tier);
            int marginX = area.point() ? 0 : EXTRA_FARM_WIDTH / 2;
            int marginZ = area.point() ? 0 : EXTRA_FARM_DEPTH / 2;
            int minX = Math.max(cx - limit, area.x0() + marginX);
            int maxX = Math.min(cx + limit, area.x1() - marginX);
            int minZ = Math.max(cz - limit, area.z0() + marginZ);
            int maxZ = Math.min(cz + limit, area.z1() - marginZ);
            for (int z = minZ; z <= maxZ; z++) {
                for (int x = minX; x <= maxX; x++) {
                    FarmSlot field = extraFarmAt(index, x, z, EXTRA_FARM_WIDTH, EXTRA_FARM_DEPTH, occupied, allowed);
                    if (field != null) return field;
                }
            }
            return null;
        }

        private FarmSlot extraFarmAt(int index, int x, int z, int width, int depth, Set<Long> occupied,
                                     Predicate<FarmSlot> allowed) {
            int minX = x - width / 2;
            int minZ = z - depth / 2;
            for (int dx = minX - 1; dx <= minX + width; dx++) {
                for (int dz = minZ - 1; dz <= minZ + depth; dz++) {
                    if (occupied.contains(BlockPos.asLong(dx, 0, dz)) || isFarmColumn(dx, dz)) return null;
                }
            }
            FarmSlot field = farmSite(new CityPlan.FarmZone(-index, minX, minZ, width, depth));
            return field != null && allowed.test(field) ? field : null;
        }

        private FarmSlot farmSite(CityPlan.FarmZone field) {
            int maxX = field.minX() + field.width() - 1;
            int maxZ = field.minZ() + field.depth() - 1;
            if (!inBoard(field.minX(), field.minZ()) || !inBoard(maxX, maxZ)
                    || isBoardEdge(field.minX(), field.minZ()) || isBoardEdge(maxX, maxZ)) return null;
            int low = MAX_Y;
            int high = MIN_Y;
            for (int z = field.minZ(); z <= maxZ; z++) {
                for (int x = field.minX(); x <= maxX; x++) {
                    int y = rawGround(x, z);
                    if (y <= seaLevel || !terrain.farmSoil(x, z)) return null;
                    low = Math.min(low, y);
                    high = Math.max(high, y);
                }
            }
            if (high - low > 4 || high >= MAX_Y - 1) return null;
            BlockPos source = nearbyWater(field.minX() + field.width() / 2, field.minZ() + field.depth() / 2);
            return source == null ? null : new FarmSlot(field.index(), field.minX(), field.minZ(),
                    field.width(), field.depth(), high + 1, source);
        }

        private BlockPos nearbyWater(int cx, int cz) {
            for (int radius = 1; radius <= 16; radius++) {
                for (int d = -radius; d <= radius; d++) {
                    if (isWaterColumn(cx + d, cz - radius)) return new BlockPos(cx + d, seaLevel - 1, cz - radius);
                    if (isWaterColumn(cx + d, cz + radius)) return new BlockPos(cx + d, seaLevel - 1, cz + radius);
                    if (isWaterColumn(cx - radius, cz + d)) return new BlockPos(cx - radius, seaLevel - 1, cz + d);
                    if (isWaterColumn(cx + radius, cz + d)) return new BlockPos(cx + radius, seaLevel - 1, cz + d);
                }
            }
            return null;
        }

        private boolean isFarmColumn(int x, int z) {
            if (reservedFarmColumns.contains(columnKey(x, z))) return true;
            for (FarmSlot field : farmSlots) {
                if (field.contains(x, z) || field.waterSource().getX() == x && field.waterSource().getZ() == z) {
                    return true;
                }
            }
            return false;
        }

        private boolean isWaterColumn(int x, int z) {
            return inBoard(x, z) && !isBoardEdge(x, z) && rawGround(x, z) < seaLevel;
        }

        private void buildFarms(int limit) {
            for (int i = 0; i < Math.min(limit, farmSlots.size()); i++) buildFarm(farmSlots.get(i));
        }

        /** 从最近城门到第一块农田踩一条土路（城外路面，不压房子/墙）。 */
        private void buildFarmPaths() {
            if (farmSlots.isEmpty() || cityPlan.wallLoop().isEmpty()) {
                return;
            }
            FarmSlot farm = farmSlots.get(0);
            int fx = farm.minX() + farm.width() / 2;
            int fz = farm.minZ() + farm.depth() / 2;
            CityPlan.WallCell bestGate = null;
            int best = Integer.MAX_VALUE;
            for (CityPlan.WallCell cell : cityPlan.wallLoop()) {
                if (Math.abs(cell.x() - cx) > 1 && Math.abs(cell.z() - cz) > 1) {
                    continue;
                }
                int d = Math.abs(cell.x() - fx) + Math.abs(cell.z() - fz);
                if (d < best) {
                    best = d;
                    bestGate = cell;
                }
            }
            if (bestGate == null) {
                return;
            }
            int gx = bestGate.x();
            int gz = bestGate.z();
            // 先沿主轴走到城外，再拐向农田
            int x = gx;
            int z = gz;
            for (int step = 0; step < 64; step++) {
                pathAt(x, z);
                if (x == fx && z == fz) {
                    return;
                }
                if (Math.abs(x - cx) <= 1 && Math.abs(z - cz) <= 1) {
                    break;
                }
                if (x != fx) {
                    x += Integer.signum(fx - x);
                } else if (z != fz) {
                    z += Integer.signum(fz - z);
                }
                if (x == gx && z == gz) {
                    break;
                }
            }
            int px = gx;
            int pz = gz;
            for (int step = 0; step < 64 && (px != fx || pz != fz); step++) {
                if (px != fx) {
                    px += Integer.signum(fx - px);
                } else if (pz != fz) {
                    pz += Integer.signum(fz - pz);
                }
                pathAt(px, pz);
            }
        }

        private void pathAt(int x, int z) {
            if (!inBoard(x, z) || isFarmColumn(x, z) || houseCells.contains(BlockPos.asLong(x, 0, z))) {
                return;
            }
            int y = ground(x, z);
            BlockState existing = blocks.get(BlockPos.asLong(x, y, z));
            CityMaterial.Palette palette = CityMaterial.of(tier);
            if (existing == null || existing == palette.groundTop() || existing == palette.slope()) {
                put(x, y, z, palette.road());
            }
        }

        private record Approach(BlockPos point, int cost, int estimate) {}
        private record LaneEnd(int floor, int distance) {}
        private record FarmLane(List<BlockPos> cells, int[] floors, int distance) {}

        /** 预留完整宅地和公共建筑，再从田边接到广场或已连通的农路。 */
        private void reserveFarmLanes(int limit) {
            for (var zone : cityPlan.zones()) {
                if (zone.kind() == CityPlan.ZONE_PLAZA || zone.kind() == CityPlan.ZONE_FARM) continue;
                for (int z = zone.minZ(); z <= zone.maxZ(); z++) {
                    for (int x = zone.minX(); x <= zone.maxX(); x++) {
                        farmObstacles.add(BlockPos.asLong(x, 0, z));
                    }
                }
            }
            int plazaFloor = trialPlazaFloor();
            int half = plazaHalf(tier);
            for (Direction side : Direction.Plane.HORIZONTAL) {
                var pos = new BlockPos(cx, 0, cz).relative(side, half);
                farmLaneFloors.put(pos.asLong(), new LaneEnd(plazaFloor, half));
            }
            for (int i = 0; i < Math.min(limit, farmSlots.size()); i++) reserveFarmLane(farmSlots.get(i));
        }

        private int trialPlazaFloor() {
            CityPlots.PlatformSpec spec = CityPlots.platform(tier, cx, cz, terrain::groundY, seaLevel);
            int half = plazaHalf(tier);
            int top = MIN_Y;
            for (int z = cz - half; z <= cz + half; z++) {
                for (int x = cx - half; x <= cx + half; x++) {
                    int delta = spec == null ? 0 : spec.deltaAt(x, z);
                    top = Math.max(top, rawGround(x, z) + delta);
                }
            }
            return Math.clamp(top, MIN_Y, MAX_Y - 8);
        }

        private int usableTrialHomes() {
            int count = 0;
            for (var home : cityPlan.buildings()) {
                int low = MAX_Y;
                int high = MIN_Y;
                for (int z = home.minZ(); z <= home.maxZ(); z++) {
                    for (int x = home.minX(); x <= home.maxX(); x++) {
                        int y = inBoard(x, z) ? rawGround(x, z) : seaLevel;
                        low = Math.min(low, y);
                        high = Math.max(high, y);
                    }
                }
                if (low > seaLevel && high - low <= CityPlots.PLATFORM_DELTA_CAP) count++;
            }
            return count;
        }

        private void reserveFarmLane(FarmSlot field) {
            var route = farmRoute(field);
            if (route.size() < 2) return;
            LaneEnd end = farmLaneFloors.get(route.getLast().asLong());
            int[] natural = route.stream().mapToInt(p -> Math.max(seaLevel, rawGround(p.getX(), p.getZ()) - 1)).toArray();
            int[] floors = FarmLaneProfile.between(natural, field.cropY() - 1, end.floor());
            if (floors.length == 0) return;
            int distance = route.size() - 1 + end.distance();
            farmLanes.put(field, new FarmLane(route, floors, distance));
            for (int i = 1; i < route.size(); i++) {
                BlockPos point = route.get(i);
                farmLaneFloors.putIfAbsent(point.asLong(), new LaneEnd(floors[i], distance - i));
                for (int y = floors[i]; y <= Math.max(floors[i] + 3, rawGround(point.getX(), point.getZ()) - 1); y++) {
                    farmPassage.add(BlockPos.asLong(point.getX(), y, point.getZ()));
                }
            }
        }

        private List<BlockPos> farmRoute(FarmSlot field) {
            int mx = field.minX() + field.width() / 2;
            int mz = field.minZ() + field.depth() / 2;
            List<BlockPos> entries = List.of(new BlockPos(mx, 0, field.minZ()), new BlockPos(mx, 0, field.maxZ()),
                    new BlockPos(field.minX(), 0, mz - 1), new BlockPos(field.maxX(), 0, mz + 1));
            var frontier = new java.util.PriorityQueue<Approach>(java.util.Comparator
                    .comparingInt(Approach::estimate).thenComparingLong(a -> a.point().asLong()));
            Map<BlockPos, Integer> costs = new HashMap<>();
            Map<BlockPos, BlockPos> previous = new HashMap<>();
            int radius = 0;
            for (var entry : entries) {
                frontier.add(new Approach(entry, 0, distanceToPlaza(entry)));
                costs.put(entry, 0);
                radius = Math.max(radius, chebyshev(entry.getX(), entry.getZ()));
            }
            radius += 8;
            Set<Long> wallCells = new HashSet<>();
            for (var cell : cityPlan.wallLoop()) wallCells.add(BlockPos.asLong(cell.x(), 0, cell.z()));
            int half = plazaHalf(tier);
            for (int i = 0; i < 4096 && !frontier.isEmpty(); i++) {
                var node = frontier.remove();
                var point = node.point();
                if (node.cost() != costs.get(point)) continue;
                if (farmLaneFloors.containsKey(point.asLong())) {
                    var path = new ArrayList<BlockPos>();
                    for (var step = point; step != null; step = previous.get(step)) path.add(step);
                    return path.reversed();
                }
                for (Direction side : Direction.Plane.HORIZONTAL) {
                    var next = point.relative(side);
                    int nx = next.getX();
                    int nz = next.getZ();
                    int range = chebyshev(nx, nz);
                    boolean end = farmLaneFloors.containsKey(next.asLong());
                    if (range > radius || !inBoard(nx, nz) || isBoardEdge(nx, nz) || isFarmColumn(nx, nz)
                            || !end && (range <= half || farmObstacles.contains(next.asLong()))) continue;
                    int raw = rawGround(nx, nz);
                    int slope = Math.abs(raw - rawGround(point.getX(), point.getZ()));
                    boolean wall = wallCells.contains(next.asLong());
                    boolean gate = Math.abs(nx - cx) <= 1 || Math.abs(nz - cz) <= 1;
                    int cost = node.cost() + 1 + Math.min(6, Math.max(0, slope - 1))
                            + (raw < seaLevel ? 2 : 0) + (wall && !gate ? 12 : 0);
                    if (cost >= costs.getOrDefault(next, Integer.MAX_VALUE)) continue;
                    costs.put(next, cost);
                    previous.put(next, point);
                    frontier.add(new Approach(next, cost, cost + distanceToPlaza(next)));
                }
            }
            return List.of();
        }

        private int distanceToPlaza(BlockPos pos) {
            return Math.max(0, Math.abs(pos.getX() - cx) + Math.abs(pos.getZ() - cz) - plazaHalf(tier));
        }

        private void buildFarmLane(FarmSlot field) {
            FarmLane lane = farmLanes.get(field);
            if (lane == null) return;
            for (int i = 1; i < lane.cells().size(); i++) {
                var p = lane.cells().get(i);
                int x = p.getX();
                int z = p.getZ();
                int floor = lane.floors()[i];
                int raw = rawGround(x, z);
                if (i == lane.cells().size() - 1) {
                    if (chebyshev(x, z) == plazaHalf(tier)) {
                        for (int y = floor + 1; y <= Math.max(floor + 3, raw - 1); y++) clear(x, y, z);
                    }
                    continue;
                }
                boolean wet = raw < seaLevel;
                if (!wet || i % 5 == 0) {
                    for (int y = raw; y < floor; y++) put(x, y, z, wet ? OAK_LOG : foundationState(), true);
                }
                put(x, floor, z, wet ? OAK_PLANKS : CityMaterial.of(tier).road(), true);
                for (int y = floor + 1; y <= Math.max(floor + 3, raw - 1); y++) clear(x, y, z);
            }
        }

        private void buildFarm(FarmSlot field) {
            structure++;
            if (physicalTrial) buildFarmLane(field);
            int floor = field.cropY() - 1;
            int canal = field.minZ() + field.depth() / 2;
            for (int z = field.minZ(); z <= field.maxZ(); z++) {
                for (int x = field.minX(); x <= field.maxX(); x++) {
                    for (int y = rawGround(x, z); y < floor; y++) {
                        put(x, y, z, foundationState(), true);
                    }
                    boolean border = x == field.minX() || x == field.maxX() || z == field.minZ() || z == field.maxZ();
                    if (border) {
                        put(x, floor, z, DIRT_PATH);
                        if (physicalTrial) {
                            // 整圈田埂连通，居民可以绕开灌溉沟到对侧收割。
                            for (int y = floor + 1; y <= floor + 3; y++) clear(x, y, z);
                        } else if ((x + z) % 3 == 0) {
                            put(x, floor + 1, z, OAK_FENCE);
                        }
                    } else if (z == canal) {
                        put(x, floor, z, WATER);
                    } else {
                        put(x, floor, z, FARMLAND);
                        put(x, field.cropY(), z, WHEAT);
                        if (physicalTrial) clear(x, field.cropY() + 1, z);
                    }
                }
            }
        }

        // ------------------------------------------------------------ 附属建筑

        /**
         * 垫不平的宅基地改附属建筑：临水盖码头，陡坡挖矿洞。纯装饰，不占宅基地编号、不进模拟数值。
         */
        private void buildAnnexes() {
            List<CityPlots.AnnexSpec> specs =
                    CityPlots.annexes(platformSpec, tier, cx, cz, terrain::groundY, seaLevel, boardSize);
            for (CityPlots.AnnexSpec spec : specs) {
                structure++;
                if (spec.kind() == CityPlots.AnnexKind.DOCK) {
                    buildDock(spec);
                } else {
                    buildMine(spec);
                }
                annexes.add(new Annex(spec.kind(), spec.index(),
                        spec.minX(), spec.minZ(), spec.size(), spec.floorY()));
            }
        }

        /** 木栈桥伸到水面外 3~5 格，桩子扎到水下，末端两个船位。 */
        private void buildDock(CityPlots.AnnexSpec spec) {
            int[] facing = CityPlots.annexFacing(cx, cz, spec.minX() + spec.size() / 2, spec.minZ() + spec.size() / 2);
            int x = spec.minX() + spec.size() / 2;
            int z = spec.minZ() + spec.size() / 2;
            int floor = spec.floorY();
            int reach = 3 + Math.floorMod((int) randomAt(spec.index(), 0xD0C7), 3);
            for (int step = 0; step <= reach; step++) {
                int px = x + facing[0] * step;
                int pz = z + facing[1] * step;
                if (!inBoard(px, pz)) {
                    break;
                }
                put(px, floor, pz, OAK_PLANKS);
                // 两侧桥沿
                if (facing[0] != 0) {
                    put(px, floor, pz - 1, OAK_PLANKS);
                    put(px, floor, pz + 1, OAK_PLANKS);
                } else {
                    put(px - 1, floor, pz, OAK_PLANKS);
                    put(px + 1, floor, pz, OAK_PLANKS);
                }
                if (step % 2 == 0) {
                    int px2 = px + facing[1];
                    int pz2 = pz + facing[0];
                    int px3 = px - facing[1];
                    int pz3 = pz - facing[0];
                    for (int y = seaLevel; y <= floor; y++) {
                        put(px2, y, pz2, OAK_FENCE);
                        put(px3, y, pz3, OAK_FENCE);
                    }
                }
            }
            // 末端两个船位
            int ex = x + facing[0] * (reach + 1);
            int ez = z + facing[1] * (reach + 1);
            int ox = facing[1];
            int oz = facing[0];
            put(ex, floor, ez, OAK_SLAB);
            put(ex + ox, floor, ez + oz, OAK_SLAB);
        }

        /** 石砌拱形洞口 3 宽 3 高，两根云杉立柱顶一根横梁，门口铺两格矿车轨道。 */
        private void buildMine(CityPlots.AnnexSpec spec) {
            int[] facing = CityPlots.annexFacing(cx, cz, spec.minX() + spec.size() / 2, spec.minZ() + spec.size() / 2);
            int x = spec.minX() + spec.size() / 2;
            int z = spec.minZ() + spec.size() / 2;
            int floor = spec.floorY();
            // 洞口朝城外
            int px = -facing[0];
            int pz = -facing[1];
            int sideX = facing[1] != 0 ? 1 : 0;
            int sideZ = facing[1] != 0 ? 0 : 1;
            for (int w = -1; w <= 1; w++) {
                int cx0 = x + sideX * w;
                int cz0 = z + sideZ * w;
                for (int y = 1; y <= 3; y++) {
                    clear(cx0, floor + y, cz0);
                }
                // 洞口外框
                put(cx0, floor + 4, cz0, COBBLESTONE);
                if (w != 0) {
                    for (int y = 1; y <= 3; y++) {
                        put(cx0 + px, floor + y, cz0 + pz, COBBLESTONE);
                    }
                }
            }
            // 两根立柱 + 一根横梁
            put(x + sideX + px, floor + 1, z + sideZ + pz, SPRUCE_LOG);
            put(x + sideX + px, floor + 2, z + sideZ + pz, SPRUCE_LOG);
            put(x - sideX + px, floor + 1, z - sideZ + pz, SPRUCE_LOG);
            put(x - sideX + px, floor + 2, z - sideZ + pz, SPRUCE_LOG);
            put(x + sideX + px, floor + 3, z + sideZ + pz, SPRUCE_PLANKS);
            put(x - sideX + px, floor + 3, z - sideZ + pz, SPRUCE_PLANKS);
            put(x + px, floor + 3, z + pz, SPRUCE_PLANKS);
            // 矿车轨道两格
            put(x + px, floor, z + pz, RAIL);
            put(x + px * 2, floor, z + pz * 2, RAIL);
        }

        // ------------------------------------------------------------ 材质

        private void buildFoundationColumn(int x, int z, int floor) {
            if (!inBoard(x, z)) {
                return;
            }
            int gy = ground(x, z);
            for (int y = gy; y < floor; y++) {
                put(x, y, z, foundationState(), true);
            }
        }

        private BlockState foundationState() {
            return CityMaterial.of(tier).foundation();
        }

        private BlockState floorState(int x, int z) {
            CityMaterial.Palette palette = CityMaterial.of(tier);
            return ((x + z) & 1) == 0 ? palette.floorA() : palette.floorB();
        }

        private BlockState wallState(int x, int z) {
            CityMaterial.Palette palette = CityMaterial.of(tier);
            int accented = Math.floorMod(x * 31 + z * 17, 11);
            return accented == 0 ? palette.wallAccent() : palette.wall();
        }

        private BlockState doorState(Direction facing, DoubleBlockHalf half) {
            return CityMaterial.of(tier).door()
                    .setValue(DoorBlock.FACING, facing)
                    .setValue(DoorBlock.OPEN, false)
                    .setValue(DoorBlock.HINGE, DoorHingeSide.LEFT)
                    .setValue(DoorBlock.HALF, half);
        }

        private BlockState stairState(BlockState base, Direction facing) {
            return base.setValue(StairBlock.FACING, facing).setValue(StairBlock.HALF, Half.BOTTOM);
        }

        private static long columnKey(int x, int z) {
            return (((long) x) << 32) ^ (z & 0xFFFFFFFFL);
        }
    }
}
