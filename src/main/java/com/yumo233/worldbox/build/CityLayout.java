package com.yumo233.worldbox.build;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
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
    private static final int[] HOUSE_MIN = {0, 3, 5, 9, 11};
    private static final int[] HOUSE_MAX = {0, 5, 7, 13, 15};
    /** 每座城的房子上限（按 tier）。 */
    private static final int[] HOUSE_CAP = {0, 6, 8, 20, 32};
    /** 建成区半径（没墙时的最外沿）。 */
    private static final int[] BUILD_RADIUS = {0, 10, 16, 42, 62};
    /** 广场半宽。 */
    private static final int[] PLAZA_HALF = {0, 3, 3, 7, 9};
    /** 城墙圈间距。 */
    private static final int WALL_RING_GAP = 4;
    /** 城外农田离城墙的起步距离。 */
    private static final int FARM_GAP = 6;

    public static final int MIN_Y = 1;
    public static final int MAX_Y = 250;

    private static final Direction[] HORIZONTAL = {Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST};
    private static final int[] DIR8_X = {0, 1, 1, 1, 0, -1, -1, -1};
    private static final int[] DIR8_Z = {-1, -1, 0, 1, 1, 1, 0, -1};

    private static final BlockState AIR = Blocks.AIR.defaultBlockState();
    private static final BlockState DIRT = Blocks.DIRT.defaultBlockState();
    private static final BlockState COARSE_DIRT = Blocks.COARSE_DIRT.defaultBlockState();
    private static final BlockState GRAVEL = Blocks.GRAVEL.defaultBlockState();
    private static final BlockState DIRT_PATH = Blocks.DIRT_PATH.defaultBlockState();
    private static final BlockState HAY = Blocks.HAY_BLOCK.defaultBlockState();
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
    private static final BlockState DEEPSLATE_BRICKS = Blocks.DEEPSLATE_BRICKS.defaultBlockState();
    private static final BlockState CHISELED_DEEPSLATE = Blocks.CHISELED_DEEPSLATE.defaultBlockState();
    private static final BlockState POLISHED_DEEPSLATE = Blocks.POLISHED_DEEPSLATE.defaultBlockState();
    private static final BlockState DEEPSLATE_TILES = Blocks.DEEPSLATE_TILES.defaultBlockState();
    private static final BlockState DEEPSLATE_TILE_STAIRS = Blocks.DEEPSLATE_TILE_STAIRS.defaultBlockState();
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
    private static final BlockState WHEAT = Blocks.WHEAT.defaultBlockState().setValue(CropBlock.AGE, 7);
    private static final BlockState WATER = Blocks.WATER.defaultBlockState();
    private static final BlockState RED_BED = Blocks.RED_BED.defaultBlockState();

    private CityLayout() {}

    // ---------------------------------------------------------------- 对外查询

    public static int clampTier(int tier) {
        return Math.max(1, Math.min(4, tier));
    }

    public static int houseCount(int tier, int population) {
        int t = clampTier(tier);
        int raw = 3 + Math.max(0, population) / 30;
        return Math.min(HOUSE_CAP[t], Math.max(3, raw));
    }

    public static int farmCount(int tier, int population, int food) {
        int t = clampTier(tier);
        int max = switch (t) {
            case 1 -> 2;
            case 2 -> 4;
            case 3 -> 6;
            default -> 8;
        };
        if (food <= 0) {
            return 0;
        }
        return Math.min(max, Math.max(1, food / Math.max(1, population)));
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

    public static int wallRingCount(int tier) {
        return SimRules.wallsForTier(clampTier(tier));
    }

    /** 房子能摆到的最大切比雪夫半径（城墙内再留 2 格）。 */
    public static int innerRadius(int tier) {
        int t = clampTier(tier);
        int rings = wallRingCount(t);
        if (rings == 0) {
            return buildRadius(t) - 1;
        }
        return wallRadius(t) - (rings - 1) * WALL_RING_GAP - 2;
    }

    public static int plazaHalf(int tier) {
        return PLAZA_HALF[clampTier(tier)];
    }

    /** 主路要修到的切比雪夫半径：有城墙就修到最外那圈墙。 */
    public static int roadReach(int tier) {
        return wallRingCount(tier) > 0 ? wallRadius(tier) : buildRadius(tier);
    }

    /** 布局指纹：只由 tier/人口/粮食决定是否要重铺。 */
    public static long fingerprint(int tier, int population, int food) {
        int t = clampTier(tier);
        long hc = houseCount(t, population);
        long fc = farmCount(t, population, food);
        return ((long) t << 40) | (hc << 20) | (fc << 8) | (food > 0 ? 1 : 0);
    }

    // ---------------------------------------------------------------- 对外布局入口

    /** 地形高度表：给 (x,z) 返回「第一格空气」的 y（和 {@code Heightmap.OCEAN_FLOOR} 同口径）。 */
    @FunctionalInterface
    public interface TerrainHeight {
        int groundY(int x, int z);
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

    public record Farm(int minX, int minZ, int width, int depth, int groundY) {}

    public record Plan(int cityId, int tier, int population, int housesRequested, int housesPlaced,
                       int gates, int towers, int farms, int clippedBlocks, int blockCount,
                       long fingerprint, Map<Long, BlockState> blocks, List<House> houses,
                       List<WallRing> rings) {
        public BlockState at(int x, int y, int z) {
            return blocks.get(BlockPos.asLong(x, y, z));
        }

        public House house(int index) {
            return index >= 0 && index < houses.size() ? houses.get(index) : null;
        }

    }

    /**
     * 规划一座城。{@code terrain} 必须是「建城前的原始地形」，同一座城后续重规划要一直用同一份缓存，
     * 不能每 tick 重新读被我们自己改过的世界。
     */
    public static Plan plan(long seed, int cityId, int cityX, int cityZ, int tier, int population, int food,
                            int boardSize, int seaLevel, TerrainHeight terrain) {
        Builder builder = new Builder(seed, cityId, cityX, cityZ, clampTier(tier), Math.max(1, population),
                food, boardSize, seaLevel, terrain);
        return builder.build();
    }

    // ---------------------------------------------------------------- 具体搭建

    private static final class Builder {
        final long seed;
        final int cityId;
        final int cx;
        final int cz;
        final int tier;
        final int population;
        final int food;
        final int boardSize;
        final int seaLevel;
        final TerrainHeight terrain;

        final Map<Long, BlockState> blocks = new LinkedHashMap<>();
        final List<House> houses = new ArrayList<>();
        final List<WallRing> rings = new ArrayList<>();
        final Set<Long> houseCells = new HashSet<>();
        final Set<Long> clipped = new HashSet<>();
        int gates;
        int towers;

        Builder(long seed, int cityId, int cx, int cz, int tier, int population, int food,
                int boardSize, int seaLevel, TerrainHeight terrain) {
            this.seed = seed;
            this.cityId = cityId;
            this.cx = cx;
            this.cz = cz;
            this.tier = tier;
            this.population = population;
            this.food = food;
            this.boardSize = boardSize;
            this.seaLevel = seaLevel;
            this.terrain = terrain;
        }

        Plan build() {
            int plazaFloor = buildPlaza();
            buildPalace(plazaFloor);
            buildHouses();
            buildRoads();
            buildWalls();
            buildFarms();
            long fp = fingerprint(tier, population, food);
            return new Plan(cityId, tier, population, houseCount(tier, population), houses.size(),
                    gates, towers, farmCount(tier, population, food), clipped.size(), blocks.size(),
                    fp, Map.copyOf(blocks), List.copyOf(houses), List.copyOf(rings));
        }

        // ------------------------------------------------------------ 基础工具

        private int ground(int x, int z) {
            if (x < 0 || z < 0 || x >= boardSize || z >= boardSize) {
                return seaLevel;
            }
            return Math.max(MIN_Y, Math.min(MAX_Y - 1, terrain.groundY(x, z)));
        }

        private void put(int x, int y, int z, BlockState state) {
            if (y < MIN_Y || y > MAX_Y) {
                clipped.add(columnKey(x, z));
                return;
            }
            if (x < 0 || z < 0 || x >= boardSize || z >= boardSize) {
                clipped.add(columnKey(x, z));
                return;
            }
            blocks.put(BlockPos.asLong(x, y, z), state);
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
                        put(px, floor + 1, pz, tier >= 3 ? STONE_BRICKS : OAK_FENCE);
                        put(px, postTop, pz, LANTERN);
                    }
                }
            }
            return floor;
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
            for (int z = minZ; z < minZ + depth; z++) {
                for (int x = minX; x < minX + width; x++) {
                    boolean edge = x == minX || x == minX + width - 1 || z == minZ || z == minZ + depth - 1;
                    if (!edge) {
                        continue;
                    }
                    boolean corner = (x == minX || x == minX + width - 1) && (z == minZ || z == minZ + depth - 1);
                    for (int y = floor + 1; y <= wallTop; y++) {
                        BlockState state = corner || y == wallTop
                                ? (tier == 3 ? CHISELED_STONE_BRICKS : CHISELED_DEEPSLATE)
                                : (tier == 3 ? STONE_BRICKS : DEEPSLATE_BRICKS);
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
            buildGableRoof(minX, minZ, width, depth, floor + 5, tier == 3 ? STONE_BRICK_STAIRS : DEEPSLATE_TILE_STAIRS,
                    tier == 3 ? STONE_BRICKS : DEEPSLATE_TILES);
            // 殿内：红毯 + 王座 + 灯
            for (int z = minZ + 2; z <= minZ + depth - 3; z++) {
                for (int x = cx - 1; x <= cx + 1; x++) {
                    put(x, floor + 1, z, RED_CARPET);
                }
            }
            put(cx, floor + 1, minZ + 2, stairState(tier == 3 ? STONE_BRICK_STAIRS : DEEPSLATE_TILE_STAIRS, Direction.SOUTH));
            put(cx - 2, floor + 1, minZ + 2, LANTERN);
            put(cx + 2, floor + 1, minZ + 2, LANTERN);
        }

        private void buildWell(int wx, int wz, int floor) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    put(wx + dx, floor + 1, wz + dz, (dx == 0 || dz == 0) ? WATER : COBBLESTONE);
                }
            }
            put(wx - 1, floor + 2, wz - 1, OAK_FENCE);
            put(wx + 1, floor + 2, wz - 1, OAK_FENCE);
            put(wx - 1, floor + 2, wz + 1, OAK_FENCE);
            put(wx + 1, floor + 2, wz + 1, OAK_FENCE);
            put(wx, floor + 3, wz, LANTERN);
        }

        // ------------------------------------------------------------ 房屋

        private void buildHouses() {
            int wanted = houseCount(tier, population);
            int[] perQuadrant = split(wanted);
            for (int q = 0; q < 4; q++) {
                buildQuadrant(q, perQuadrant[q]);
            }
        }

        private static int[] split(int total) {
            int[] out = new int[4];
            int base = total / 4;
            int rest = total % 4;
            for (int i = 0; i < 4; i++) {
                out[i] = base + (i < rest ? 1 : 0);
            }
            return out;
        }

        /**
         * 一个象限里行式排房：行高 = 本行最高的房子，房子之间留 1 格巷；行与行之间也留 1 格巷。
         * 每个象限从外角往广场方向排，保证人口增长时先占满外圈、再往中心补。
         */
        private void buildQuadrant(int q, int wanted) {
            if (wanted <= 0) {
                return;
            }
            int inner = innerRadius(tier);
            // 从四个外角往中心排：西/南用 +1 方向，东/北用 -1 方向
            int originX = (q == 0 || q == 2) ? cx - inner : cx + inner;
            int originZ = (q == 0 || q == 1) ? cz - inner : cz + inner;
            int xDir = (q == 0 || q == 2) ? 1 : -1;
            int zDir = (q == 0 || q == 1) ? 1 : -1;
            int span = inner - 1; // local 0..span-1
            int minSide = houseMinSide(tier);
            int maxSide = houseMaxSide(tier);
            int placed = 0;
            int row = 0;
            int v = 0;
            while (v < span && placed < wanted) {
                int u = 0;
                int rowDepth = 0;
                boolean any = false;
                int guard = 0;
                while (u < span && placed < wanted && guard++ < 256) {
                    int maxFit = span - u;
                    if (maxFit < minSide) {
                        break;
                    }
                    int side = minSide + Math.floorMod((int) randomAt(row * 131 + u, placed * 17 + q), maxSide - minSide + 1);
                    side = Math.min(side, maxFit);
                    if (side < minSide) {
                        break;
                    }
                    int x0 = originX + u * xDir;
                    int z0 = originZ + v * zDir;
                    int minX = Math.min(x0, x0 + (side - 1) * xDir);
                    int minZ = Math.min(z0, z0 + (side - 1) * zDir);
                    if (intersectsPlaza(minX, minZ, side)) {
                        u++;
                        continue;
                    }
                    boolean placedHouse = tryPlaceHouse(minX, minZ, side);
                    if (placedHouse) {
                        placed++;
                        any = true;
                        rowDepth = Math.max(rowDepth, side);
                        u += side + 1;
                    } else {
                        u++;
                    }
                }
                row++;
                v += any ? Math.max(minSide, rowDepth) + 1 : 1;
            }
        }

        private boolean intersectsPlaza(int minX, int minZ, int size) {
            int half = plazaHalf(tier) + 1;
            int maxX = minX + size - 1;
            int maxZ = minZ + size - 1;
            return maxX >= cx - half && minX <= cx + half && maxZ >= cz - half && minZ <= cz + half;
        }

        private boolean tryPlaceHouse(int minX, int minZ, int size) {
            int floor = floorFor(minX, minZ, size);
            if (floor < 0) {
                return false;
            }
            int index = houses.size();
            Direction door = HORIZONTAL[Math.floorMod((int) randomAt(index, 211), 4)];
            int along = size <= 3 ? 1 : 1 + Math.floorMod((int) randomAt(index, 223), size - 2);
            int doorX;
            int doorZ;
            switch (door) {
                case NORTH -> {
                    doorX = minX + along;
                    doorZ = minZ;
                }
                case SOUTH -> {
                    doorX = minX + along;
                    doorZ = minZ + size - 1;
                }
                case WEST -> {
                    doorX = minX;
                    doorZ = minZ + along;
                }
                default -> {
                    doorX = minX + size - 1;
                    doorZ = minZ + along;
                }
            }
            House house = new House(index, minX, minZ, size, floor, doorX, doorZ, door);
            houses.add(house);
            for (int z = minZ; z < minZ + size; z++) {
                for (int x = minX; x < minX + size; x++) {
                    if (inBoard(x, z)) {
                        houseCells.add(BlockPos.asLong(x, 0, z));
                    }
                }
            }
            buildHouse(house);
            return true;
        }

        private void buildHouse(House house) {
            int minX = house.minX();
            int minZ = house.minZ();
            int size = house.size();
            int floor = house.floorY();
            int maxX = house.maxX();
            int maxZ = house.maxZ();
            BlockState wall = wallState(minX, minZ);
            BlockState floorState = floorState(minX, minZ);
            BlockState foundation = foundationState();

            // 地基 + 地板
            for (int z = minZ; z <= maxZ; z++) {
                for (int x = minX; x <= maxX; x++) {
                    buildFoundationColumn(x, z, floor);
                    put(x, floor, z, floorState);
                }
            }

            // 四面墙，高 3 格
            for (int y = floor + 1; y <= floor + 3; y++) {
                for (int x = minX; x <= maxX; x++) {
                    put(x, y, minZ, wall);
                    put(x, y, maxZ, wall);
                }
                for (int z = minZ + 1; z < maxZ; z++) {
                    put(minX, y, z, wall);
                    put(maxX, y, z, wall);
                }
            }

            // 角柱（tier2 起用原木，更像木屋）
            if (tier >= 2) {
                BlockState log = tier == 2 ? SPRUCE_LOG : OAK_LOG;
                for (int y = floor + 1; y <= floor + 3; y++) {
                    put(minX, y, minZ, log);
                    put(maxX, y, minZ, log);
                    put(minX, y, maxZ, log);
                    put(maxX, y, maxZ, log);
                }
            }

            // 窗（tier3 起，每 3 格一扇）
            if (tier >= 3) {
                for (int x = minX + 2; x <= maxX - 2; x += 3) {
                    if (x != house.doorX()) {
                        put(x, floor + 2, minZ, GLASS);
                        put(x, floor + 2, maxZ, GLASS);
                    }
                }
                for (int z = minZ + 2; z <= maxZ - 2; z += 3) {
                    if (z != house.doorZ()) {
                        put(minX, floor + 2, z, GLASS);
                        put(maxX, floor + 2, z, GLASS);
                    }
                }
            }

            // 门（1×2，活门），清出门洞
            for (int y = floor + 1; y <= floor + 2; y++) {
                put(house.doorX(), y, house.doorZ(), AIR);
            }
            put(house.doorX(), floor + 1, house.doorZ(), doorState(house.doorFacing(), DoubleBlockHalf.LOWER));
            put(house.doorX(), floor + 2, house.doorZ(), doorState(house.doorFacing(), DoubleBlockHalf.UPPER));

            // 门外台阶（1~3 格）
            buildDoorSteps(house);

            // 室内清空 + 家具
            for (int z = minZ + 1; z <= maxZ - 1; z++) {
                for (int x = minX + 1; x <= maxX - 1; x++) {
                    for (int y = floor + 1; y <= floor + 3; y++) {
                        clear(x, y, z);
                    }
                }
            }
            furnish(house);

            // 屋顶
            if (tier == 1) {
                for (int layer = 0; layer < 2; layer++) {
                    int inset = layer;
                    for (int z = minZ + inset; z <= maxZ - inset; z++) {
                        for (int x = minX + inset; x <= maxX - inset; x++) {
                            put(x, floor + 4 + layer, z, HAY);
                        }
                    }
                }
            } else {
                CityMaterial.Palette palette = CityMaterial.of(tier);
                buildGableRoof(minX, minZ, size, size, floor + 4, palette.roofStair(), palette.roofFull());
            }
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
            int drop = house.floorY() - ground(stepX, stepZ);
            if (drop <= 0) {
                return;
            }
            int steps = Math.min(3, drop);
            for (int i = 0; i < steps; i++) {
                int px = stepX + out.getStepX() * i;
                int pz = stepZ + out.getStepZ() * i;
                int top = house.floorY() - 1 - i;
                for (int y = ground(px, pz); y <= top; y++) {
                    put(px, y, pz, foundationState());
                }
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
            if (tier < 2) {
                return;
            }
            int inner = innerRadius(tier);
            int outer = Math.max(inner + 2, wallRadius(tier));
            // 十字主路：从广场一直铺到城门（穿墙处是门洞）
            for (int d = -outer; d <= outer; d++) {
                for (int w = -1; w <= 1; w++) {
                    roadAt(cx + d, cz + w);
                    roadAt(cx + w, cz + d);
                }
            }
            if (tier >= 3) {
                for (int d = -inner; d <= inner; d += 12) {
                    for (int w : new int[] {-2, 2}) {
                        if (houseCells.contains(BlockPos.asLong(cx + d, 0, cz + w))
                                || houseCells.contains(BlockPos.asLong(cx + w, 0, cz + d))) {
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
            if (blocks.containsKey(BlockPos.asLong(x, y, z))) {
                return;
            }
            BlockState state = CityMaterial.of(tier).road();
            put(x, y, z, state);
        }

        // ------------------------------------------------------------ 城墙

        private void buildWalls() {
            int rings = wallRingCount(tier);
            if (rings <= 0) {
                return;
            }
            int height = switch (tier) {
                case 2 -> 3;
                case 3 -> 4;
                default -> 5;
            };
            int outer = wallRadius(tier);
            for (int i = 0; i < rings; i++) {
                buildRing(outer - i * WALL_RING_GAP, height);
            }
        }

        private void buildRing(int radius, int height) {
            int base = Integer.MIN_VALUE;
            for (int x = cx - radius; x <= cx + radius; x++) {
                base = Math.max(base, ground(x, cz - radius));
                base = Math.max(base, ground(x, cz + radius));
            }
            for (int z = cz - radius + 1; z < cz + radius; z++) {
                base = Math.max(base, ground(cx - radius, z));
                base = Math.max(base, ground(cx + radius, z));
            }
            if (base == Integer.MIN_VALUE) {
                base = seaLevel;
            }
            base = Math.max(MIN_Y, Math.min(MAX_Y - height - 3, base));
            for (int x = cx - radius; x <= cx + radius; x++) {
                buildWallCell(x, cz - radius, base, height, radius);
                buildWallCell(x, cz + radius, base, height, radius);
            }
            for (int z = cz - radius + 1; z < cz + radius; z++) {
                buildWallCell(cx - radius, z, base, height, radius);
                buildWallCell(cx + radius, z, base, height, radius);
            }
            int ringGates = 0;
            if (inBoard(cx - 1, cz - radius) && inBoard(cx + 1, cz - radius)) ringGates++;
            if (inBoard(cx - 1, cz + radius) && inBoard(cx + 1, cz + radius)) ringGates++;
            if (inBoard(cx - radius, cz - 1) && inBoard(cx - radius, cz + 1)) ringGates++;
            if (inBoard(cx + radius, cz - 1) && inBoard(cx + radius, cz + 1)) ringGates++;
            int ringTowers = 0;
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
            gates += ringGates;
            towers += ringTowers;
            rings.add(new WallRing(radius, height, base, ringGates, ringTowers));
        }

        private void buildWallCell(int x, int z, int base, int height, int radius) {
            if (!inBoard(x, z)) {
                return;
            }
            boolean gate = isGateCell(x, z, radius);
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
            for (int y = base; y < base + height; y++) {
                put(x, y, z, wallState(x, z));
            }
            if ((x + z) % 2 == 0) {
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
            buildFoundationColumn(x, z, base);
            for (int y = base; y <= base + height + 1; y++) {
                put(x, y, z, wallState(x, z));
            }
            if (((x + z) & 1) == 0) {
                put(x, base + height + 2, z, wallState(x, z));
            }
        }

        // ------------------------------------------------------------ 农田

        private void buildFarms() {
            int count = farmCount(tier, population, food);
            if (count <= 0) {
                return;
            }
            int outer = wallRadius(tier);
            for (int i = 0; i < count; i++) {
                int dir = i % 8;
                int radius = outer + FARM_GAP + (i / 8) * 9;
                int centerX = cx + DIR8_X[dir] * radius;
                int centerZ = cz + DIR8_Z[dir] * radius;
                int width = tier >= 3 ? 9 : 7;
                int depth = tier >= 2 ? 5 : 4;
                buildFarm(centerX - width / 2, centerZ - depth / 2, width, depth);
            }
        }

        private void buildFarm(int minX, int minZ, int width, int depth) {
            int floor = Integer.MIN_VALUE;
            for (int z = minZ; z < minZ + depth; z++) {
                for (int x = minX; x < minX + width; x++) {
                    if (inBoard(x, z)) {
                        floor = Math.max(floor, ground(x, z));
                    }
                }
            }
            if (floor == Integer.MIN_VALUE) {
                return;
            }
            floor = Math.max(MIN_Y, Math.min(MAX_Y - 3, floor));
            for (int z = minZ; z < minZ + depth; z++) {
                for (int x = minX; x < minX + width; x++) {
                    buildFoundationColumn(x, z, floor);
                    boolean border = x == minX || x == minX + width - 1 || z == minZ || z == minZ + depth - 1;
                    if (border) {
                        put(x, floor, z, DIRT_PATH);
                        if ((x + z) % 3 == 0) {
                            put(x, floor + 1, z, OAK_FENCE);
                        }
                    } else if ((z - minZ) == depth / 2) {
                        put(x, floor, z, WATER);
                    } else {
                        put(x, floor, z, FARMLAND);
                        put(x, floor + 1, z, WHEAT);
                    }
                }
            }
            // 角落干草垛
            put(minX + 1, floor + 1, minZ + 1, HAY);
            put(minX + width - 2, floor + 1, minZ + depth - 2, HAY);
        }

        // ------------------------------------------------------------ 材质

        private void buildFoundationColumn(int x, int z, int floor) {
            if (!inBoard(x, z)) {
                return;
            }
            int gy = ground(x, z);
            for (int y = gy; y < floor; y++) {
                put(x, y, z, foundationState());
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
