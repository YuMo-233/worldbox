package com.yumo233.worldbox.build;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import com.yumo233.worldbox.sim.SimRules;

/**
 * 城市重做（M3b）的纯几何内核：宅基地表、垫平平台、附属建筑、农田槽，以及施工顺序排序。
 *
 * <p>这个类<strong>不引用任何 Minecraft 类型</strong>（只有 {@link SimRules#mix} 这一个纯函数），
 * 所以能被普通 JUnit 直接测。方块怎么落地由 {@link CityLayout} 负责。</p>
 *
 * <p>不变量：同一个 {@code (seed, cityId, tier)} 生成的宅基地表逐格相同，和人口/粮食/地形都无关；
 * 人口只决定「填前几个槽」，槽位顺序固定（按到中心距离升序，再按极角升序）。</p>
 */
public final class CityPlots {

    public static final int MIN_Y = 1;
    public static final int MAX_Y = 250;

    /** 房子边长下限/上限（按 tier）。 */
    public static final int[] HOUSE_MIN = {0, 3, 5, 9, 11};
    public static final int[] HOUSE_MAX = {0, 5, 7, 13, 15};
    /** 每座城的宅基地槽位总数（按 tier）。 */
    public static final int[] HOUSE_CAP = {0, 6, 8, 20, 32};
    /** 建成区半径。 */
    public static final int[] BUILD_RADIUS = {0, 10, 16, 42, 62};
    /** 广场半宽。 */
    public static final int[] PLAZA_HALF = {0, 3, 3, 7, 9};
    /** 农田固定槽位数（按 tier）：tier1 没有田。 */
    public static final int[] FARM_SLOTS = {0, 0, 4, 6, 8};

    public static final int WALL_RING_GAP = 4;
    public static final int FARM_GAP = 6;
    /** 平台半径相对城墙外扩的余量：平台要把城墙和农田都包进来（ADR 0007）。 */
    public static final int PLATFORM_MARGIN = 6;
    /** 平台外缘做几圈下坡接回原始地形。 */
    public static final int PLATFORM_RAMP_RINGS = 3;
    /** 垫平每列最多填/削多少格（M3b-look 从 12 放宽到 20，超出的列改挡土墙）。 */
    public static final int PLATFORM_DELTA_CAP = 20;
    /** 水位（{@code SandboxParams.SEA_LEVEL}）。临水的宅基地改 DOCK。 */
    public static final int WATER_LEVEL = 66;
    /** 一座城最多几座附属建筑。 */
    public static final int MAX_ANNEXES = 6;

    private CityPlots() {}

    // ---------------------------------------------------------------- 对外查询

    public static int clampTier(int tier) {
        return Math.max(1, Math.min(4, tier));
    }

    /** 人口决定填前几个宅基地槽：3 + 人口/30，夹在 [3, HOUSE_CAP]。单调不减。 */
    public static int filledPlots(int tier, int population) {
        int t = clampTier(tier);
        int raw = 3 + Math.max(0, population) / 30;
        return Math.min(HOUSE_CAP[t], Math.max(3, raw));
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

    /** 王宫的半宽/半深（tier<3 没有王宫，返回 0）。 */
    public static int palaceHalfWidth(int tier) {
        int t = clampTier(tier);
        return t < 3 ? 0 : (t == 3 ? 11 : 15) / 2;
    }

    public static int palaceHalfDepth(int tier) {
        int t = clampTier(tier);
        return t < 3 ? 0 : (t == 3 ? 9 : 11) / 2;
    }

    // ---------------------------------------------------------------- 宅基地表

    /**
     * 一个宅基地槽位。{@code door} 用 0=N / 1=E / 2=S / 3=W 表示朝向，
     * 这样整张表不依赖 Minecraft 的 {@code Direction}。
     */
    public record PlotSpec(int index, int minX, int minZ, int size, int door) {
        public int maxX() {
            return minX + size - 1;
        }

        public int maxZ() {
            return minZ + size - 1;
        }
    }

    public interface Height {
        int groundY(int x, int z);
    }

    /**
     * 生成固定宅基地表：只吃 {@code (seed, cityId, tier, 中心)}，和人口/粮食/地形都无关。
     *
     * <p>做法：从中心向外一圈圈撒候选点（每圈按极角顺时针），每个点先按 {@link SimRules#mix}
     * 抽一个边长，放不下就试小一号，再不行就跳过这一点。宅基地之间留 1 格巷，
     * 并且永远避开广场（含 1 格外扩）和王宫（含 1 格外扩）。</p>
     */
    public static List<PlotSpec> plots(long seed, int cityId, int tier, int cx, int cz) {
        int t = clampTier(tier);
        int cap = HOUSE_CAP[t];
        int inner = innerRadius(t);
        int minSide = HOUSE_MIN[t];
        int maxSide = HOUSE_MAX[t];
        int span = 2 * inner + 1;
        boolean[] used = new boolean[span * span];

        int plaza = PLAZA_HALF[t] + 1;
        blockRect(used, span, inner, cx, cz, cx - plaza, cz - plaza, cx + plaza, cz + plaza);
        int pw = palaceHalfWidth(t);
        int pd = palaceHalfDepth(t);
        if (pw > 0 && pd > 0) {
            blockRect(used, span, inner, cx, cz, cx - pw - 1, cz - pd - 1, cx + pw + 1, cz + pd + 1);
        }

        List<PlotSpec> out = new ArrayList<>(cap);
        int minRing = plaza + 1;
        for (int ring = minRing; ring <= inner && out.size() < cap; ring++) {
            int perimeter = 8 * ring;
            for (int k = 0; k < perimeter && out.size() < cap; k++) {
                int[] cell = ringCell(ring, k);
                int x0 = cx + cell[0];
                int z0 = cz + cell[1];
                int index = out.size();
                int spread = maxSide - minSide + 1;
                int preferred = minSide + (int) Math.floorMod(SimRules.mix(seed, cityId, index, 0x5EED), spread);
                int size = fit(used, span, inner, cx, cz, x0, z0, preferred, minSide, maxSide);
                if (size <= 0) {
                    continue;
                }
                int door = (int) Math.floorMod(SimRules.mix(seed, cityId, index, 0xD00D), 4);
                out.add(new PlotSpec(index, x0, z0, size, door));
                blockRect(used, span, inner, cx, cz, x0 - 1, z0 - 1, x0 + size, z0 + size);
            }
        }
        return out;
    }

    /** 优先用 {@code preferred} 边长，放不下就从大往小试一遍。返回 0 表示这个点放不下。 */
    private static int fit(boolean[] used, int span, int inner, int cx, int cz,
                           int x0, int z0, int preferred, int minSide, int maxSide) {
        if (fits(used, span, inner, cx, cz, x0, z0, preferred)) {
            return preferred;
        }
        for (int s = maxSide; s >= minSide; s--) {
            if (s != preferred && fits(used, span, inner, cx, cz, x0, z0, s)) {
                return s;
            }
        }
        return 0;
    }

    private static boolean fits(boolean[] used, int span, int inner, int cx, int cz, int x0, int z0, int size) {
        if (!insideRing(x0 - cx, z0 - cz, inner) || !insideRing(x0 + size - 1 - cx, z0 + size - 1 - cz, inner)) {
            return false;
        }
        for (int z = z0; z < z0 + size; z++) {
            for (int x = x0; x < x0 + size; x++) {
                if (used[(z - cz + inner) * span + (x - cx + inner)]) {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean insideRing(int dx, int dz, int inner) {
        return Math.abs(dx) <= inner && Math.abs(dz) <= inner;
    }

    private static void blockRect(boolean[] used, int span, int inner, int cx, int cz,
                                  int minX, int minZ, int maxX, int maxZ) {
        for (int z = minZ; z <= maxZ; z++) {
            for (int x = minX; x <= maxX; x++) {
                int dx = x - cx;
                int dz = z - cz;
                if (dx >= -inner && dx <= inner && dz >= -inner && dz <= inner) {
                    used[(dz + inner) * span + (dx + inner)] = true;
                }
            }
        }
    }

    /** 切比雪夫半径 {@code ring} 上第 {@code k} 个格子，从正北开始顺时针。 */
    private static int[] ringCell(int ring, int k) {
        int side = 2 * ring + 1;
        if (k < side) {
            return new int[] {-ring + k, -ring};
        }
        k -= side;
        if (k < side - 1) {
            return new int[] {ring, -ring + 1 + k};
        }
        k -= side - 1;
        if (k < side - 1) {
            return new int[] {ring - 1 - k, ring};
        }
        k -= side - 1;
        return new int[] {-ring, ring - 1 - k};
    }

    // ---------------------------------------------------------------- 平台（垫平）

    /**
     * 一张垫平方块表：{@code delta[dx][dz]} 是相对 {@code baseY} 的填削量（正填负削）。
     * 表格覆盖 {@code [minX, minX+size)} × {@code [minZ, minZ+size)}。
     */
    public record PlatformSpec(int baseY, int[][] delta, boolean[][] clamped, int minX, int minZ, int size,
                               boolean[][] ramp) {
        public int deltaAt(int x, int z) {
            int dx = x - minX;
            int dz = z - minZ;
            if (dx < 0 || dz < 0 || dx >= size || dz >= size) {
                return 0;
            }
            return delta[dx][dz];
        }

        public boolean covers(int x, int z) {
            return x >= minX && z >= minZ && x < minX + size && z < minZ + size;
        }

        public boolean clampedAt(int x, int z) {
            int dx = x - minX;
            int dz = z - minZ;
            if (dx < 0 || dz < 0 || dx >= size || dz >= size) {
                return false;
            }
            return clamped[dx][dz];
        }

        /** 这一列是不是外缘斜坡（斜坡用碎石铺，不是草顶）。 */
        public boolean rampAt(int x, int z) {
            int dx = x - minX;
            int dz = z - minZ;
            if (dx < 0 || dz < 0 || dx >= size || dz >= size) {
                return false;
            }
            return ramp[dx][dz];
        }

        /** 垫平之后这一列的「第一格空气」高度。 */
        public int levelAt(int x, int z, int rawGround) {
            return rawGround + deltaAt(x, z);
        }

        /** 这一列的施工单：原始地面 {@code raw} 之上填到 {@code raw + delta}。 */
        public ColumnPlan columnAt(int x, int z, int rawGround) {
            int d = deltaAt(x, z);
            return new ColumnPlan(x, z, rawGround + d, rawGround, rampAt(x, z), clampedAt(x, z));
        }

        /**
         * 平台范围内<strong>每一列</strong>的施工单，一格不漏（含 {@code delta == 0} 的列，
         * 那些列也必须盖顶面）。顺序按行优先，确定性。
         */
        public List<ColumnPlan> columns(Height terrain) {
            List<ColumnPlan> out = new ArrayList<>(size * size);
            for (int dz = 0; dz < size; dz++) {
                for (int dx = 0; dx < size; dx++) {
                    int x = minX + dx;
                    int z = minZ + dz;
                    out.add(columnAt(x, z, terrain.groundY(x, z)));
                }
            }
            return out;
        }
    }

    /**
     * 平台内一列的施工单：{@code topY} 是顶面所在层（草顶/斜坡），{@code fillFromY} 是填充起始层
     * （往下填到 {@code topY - 1}）；{@code delta == 0} 的列同样有顶面，{@code fillFromY == topY}。
     */
    public record ColumnPlan(int x, int z, int topY, int fillFromY, boolean ramp, boolean clamped) {}

    /**
     * 平台半径：把城墙（{@code wallRadius}）和农田（最远外缘 {@code wallRadius + FARM_GAP + 9}）
     * 都包进来，是方形平台的半边长（ADR 0007 定的 {@code wallRadius + FARM_GAP + 6}）。
     */
    public static int platformRadius(int tier) {
        return wallRadius(tier) + FARM_GAP + PLATFORM_MARGIN;
    }

    /**
     * 「城地坪」的半边长：远景高度图里整平成 {@code Plan.plazaFloor} 的那片方形。
     *
     * <p>有平台（tier3/tier4）时取平台的平坦核心（去掉最外 {@link #PLATFORM_RAMP_RINGS} 圈斜坡，
     * 斜坡本来就是逐级接回原始地形的，压平了反而突兀）；没平台（tier1/tier2）时只有广场是平的，
     * 取 {@link #PLAZA_HALF}。两种情况下这片方块都真的被 {@code buildPlaza} / {@code buildPlatform}
     * 铺成同一层，所以高度图照抄不会和真方块打架。</p>
     */
    public static int floorHalf(int tier, boolean hasPlatform) {
        int t = clampTier(tier);
        if (!hasPlatform) {
            return PLAZA_HALF[t];
        }
        return Math.max(1, platformRadius(t) - PLATFORM_RAMP_RINGS);
    }

    /**
     * 生成垫平平台：只有 tier3/tier4 有，范围是半径 {@link #platformRadius(int)} 的方形。
     *
     * <p>标高取范围内地面标高的<strong>中位数</strong>；每列填削都夹在 ±{@link #PLATFORM_DELTA_CAP} 格内，
     * 夹到边界的列在 {@code clamped} 里记 true（这些列改挡土墙/附属建筑处理）。
     * 最外 {@link #PLATFORM_RAMP_RINGS} 圈是斜坡：按地形落差逐级递减，接到原始地形为止。</p>
     */
    public static PlatformSpec platform(int tier, int cx, int cz, Height terrain, int seaLevel) {
        int t = clampTier(tier);
        if (t < 3) {
            return null;
        }
        int r = platformRadius(t);
        int size = 2 * r + 1;
        int minX = cx - r;
        int minZ = cz - r;
        int[] heights = new int[size * size];
        for (int dz = 0; dz < size; dz++) {
            for (int dx = 0; dx < size; dx++) {
                heights[dz * size + dx] = clampGround(terrain.groundY(minX + dx, minZ + dz), seaLevel);
            }
        }
        int[] sorted = heights.clone();
        Arrays.sort(sorted);
        int baseY = sorted[sorted.length / 2];

        int maxRing = Math.max(1, r - PLATFORM_RAMP_RINGS);
        int[][] delta = new int[size][size];
        boolean[][] clamped = new boolean[size][size];
        boolean[][] ramp = new boolean[size][size];
        for (int dz = 0; dz < size; dz++) {
            for (int dx = 0; dx < size; dx++) {
                int raw = heights[dz * size + dx];
                int want = baseY - raw;
                int cheb = Math.max(Math.abs(dx - r), Math.abs(dz - r));
                if (cheb > maxRing) {
                    // 外缘斜坡：最外一圈完全不动，往里每圈补一段，形成逐级下沉的碎石坡接回地形。
                    int depth = r - cheb;                       // 0..PLATFORM_RAMP_RINGS-1
                    int span = PLATFORM_RAMP_RINGS + 1;
                    int step = want * depth / span;
                    // 斜坡也不许超 ±CAP，否则「逐级」变成断崖。
                    delta[dx][dz] = Math.max(-PLATFORM_DELTA_CAP, Math.min(PLATFORM_DELTA_CAP, step));
                    ramp[dx][dz] = true;
                    continue;
                }
                if (want > PLATFORM_DELTA_CAP) {
                    want = PLATFORM_DELTA_CAP;
                    clamped[dx][dz] = true;
                } else if (want < -PLATFORM_DELTA_CAP) {
                    want = -PLATFORM_DELTA_CAP;
                    clamped[dx][dz] = true;
                }
                delta[dx][dz] = want;
            }
        }
        return new PlatformSpec(baseY, delta, clamped, minX, minZ, size, ramp);
    }

    private static int clampGround(int y, int seaLevel) {
        int base = y <= 0 ? seaLevel : y;
        return Math.max(MIN_Y, Math.min(MAX_Y - 1, base));
    }

    // ---------------------------------------------------------------- 附属建筑

    /** 附属建筑种类：临水改码头，陡坡改矿洞。只做装饰，不进模拟数值。 */
    public enum AnnexKind { DOCK, MINE }

    public record AnnexSpec(AnnexKind kind, int index, int minX, int minZ, int size, int floorY) {}

    /**
     * 平台垫不平（被夹到 ±12）的列改建成附属建筑：旁边就是水 → 码头，否则 → 矿洞。
     * 附属建筑不占宅基地编号，也不进 {@code filledPlots}。
     */
    public static List<AnnexSpec> annexes(PlatformSpec platform, int tier, int cx, int cz,
                                          Height terrain, int seaLevel, int boardSize) {
        List<AnnexSpec> out = new ArrayList<>();
        if (platform == null) {
            return out;
        }
        int r = platform.size() / 2;
        for (int ring = 1; ring <= r && out.size() < MAX_ANNEXES; ring++) {
            int perimeter = 8 * ring;
            for (int k = 0; k < perimeter && out.size() < MAX_ANNEXES; k++) {
                int[] cell = ringCell(ring, k);
                int x = cx + cell[0];
                int z = cz + cell[1];
                if (!platform.clampedAt(x, z)) {
                    continue;
                }
                if (!farEnough(out, x, z)) {
                    continue;
                }
                int size = 3;
                int minX = x - 1;
                int minZ = z - 1;
                if (boardSize > 0 && (minX < 0 || minZ < 0 || minX + size > boardSize || minZ + size > boardSize)) {
                    continue;
                }
                boolean water = touchesWater(terrain, seaLevel, x, z, 6);
                AnnexKind kind = water ? AnnexKind.DOCK : AnnexKind.MINE;
                int floorY = platform.baseY() + platform.deltaAt(x, z);
                out.add(new AnnexSpec(kind, out.size(), minX, minZ, size, floorY));
            }
        }
        return out;
    }

    private static boolean farEnough(List<AnnexSpec> existing, int x, int z) {
        for (AnnexSpec a : existing) {
            int ax = a.minX() + a.size() / 2;
            int az = a.minZ() + a.size() / 2;
            if (Math.max(Math.abs(ax - x), Math.abs(az - z)) < 8) {
                return false;
            }
        }
        return true;
    }

    private static boolean touchesWater(Height terrain, int seaLevel, int x, int z, int reach) {
        for (int d = 1; d <= reach; d++) {
            for (int k = 0; k < 8; k++) {
                int[] dir = DIR8[k];
                int gx = x + dir[0] * d;
                int gz = z + dir[1] * d;
                if (terrain.groundY(gx, gz) <= seaLevel) {
                    return true;
                }
            }
        }
        return false;
    }

    private static final int[][] DIR8 = {
            {0, -1}, {1, -1}, {1, 0}, {1, 1}, {0, 1}, {-1, 1}, {-1, 0}, {-1, -1}
    };

    /** 附属建筑朝向：从中心指向它自己，用来决定洞口/栈桥往哪边伸。 */
    public static int[] annexFacing(int cx, int cz, int x, int z) {
        int dx = x - cx;
        int dz = z - cz;
        int ax = Math.abs(dx);
        int az = Math.abs(dz);
        if (ax >= az) {
            return new int[] {dx >= 0 ? 1 : -1, 0};
        }
        return new int[] {0, dz >= 0 ? 1 : -1};
    }

    // ---------------------------------------------------------------- 农田槽

    public record FarmSlot(int index, int minX, int minZ, int width, int depth) {
        public int maxX() {
            return minX + width - 1;
        }

        public int maxZ() {
            return minZ + depth - 1;
        }
    }

    /** 农田槽位固定：只由 tier 决定，粮食只决定种不种，田本身不增不减。 */
    public static List<FarmSlot> farmSlots(int tier, int cx, int cz) {
        int t = clampTier(tier);
        int count = FARM_SLOTS[t];
        List<FarmSlot> out = new ArrayList<>(count);
        int outer = wallRadius(t);
        int width = t >= 3 ? 9 : 7;
        int depth = t >= 2 ? 5 : 4;
        for (int i = 0; i < count; i++) {
            int dir = i % 8;
            int radius = outer + FARM_GAP + (i / 8) * 9;
            int centerX = cx + DIR8[dir][0] * radius;
            int centerZ = cz + DIR8[dir][1] * radius;
            out.add(new FarmSlot(i, centerX - width / 2, centerZ - depth / 2, width, depth));
        }
        return out;
    }

    /** 粮食够不够种：粮食 ≥ 人口 × 2 才种，不够田就荒着（不拆）。 */
    public static boolean planted(int population, int food) {
        return food >= Math.max(1, population) * 2;
    }

    // ---------------------------------------------------------------- 施工顺序

    /**
     * 方块坐标（{@code BlockPos.asLong} 口径）里取 y。
     *
     * <p>Minecraft 的打包是 {@code x:26 | z:26 | y:12}，y 落在<strong>最低</strong> 12 位
     * （{@code Y_OFFSET = 0}，{@code PACKED_Y_LENGTH = 12}），要按有符号 12 位展开。
     * 这里只用位运算，不引 MC 类型，方便普通 JUnit 测。</p>
     */
    public static int packedY(long packed) {
        return (int) (packed << 52 >> 52);
    }

    /** 新增方块：y 升序（自下而上），同一层按坐标定序，保证两遍顺序一模一样。 */
    public static void sortBottomUp(long[] positions, int count) {
        countingSortRange(positions, 0, count, true);
    }

    /** 拆除方块：y 降序（自上而下，先屋顶后地基）。 */
    public static void sortTopDown(long[] positions, int count) {
        countingSortRange(positions, 0, count, false);
    }

    /** 打包坐标里取 x（{@code x:26 | z:26 | y:12}，x 在最高 26 位且带符号）。 */
    public static int packedX(long packed) {
        return (int) (packed >> 38);
    }

    /** 打包坐标里取 z（中间 26 位，带符号）。 */
    public static int packedZ(long packed) {
        return (int) (packed << 26 >> 38);
    }

    /** 到城市中心的切比雪夫距离（方形环号），施工按这个从小往大扫。 */
    public static int ring(long packed, int cx, int cz) {
        return Math.max(Math.abs(packedX(packed) - cx), Math.abs(packedZ(packed) - cz));
    }

    /**
     * 新增方块排序：按到中心的切比雪夫距离升序，同一环内 y 升序。
     *
     * <p>这是 M3b-look 定的施工观感：从城市中心往外一圈圈长出来，而不是按 x 横扫
     * （后者在实机里看着像「水平打印」）。</p>
     */
    public static void sortByRingBottomUp(long[] positions, int count, int cx, int cz) {
        sortByRing(positions, count, cx, cz, true);
    }

    /** 拆除方块排序：按到中心的切比雪夫距离升序，同一环内 y 降序（先屋顶后地基）。 */
    public static void sortByRingTopDown(long[] positions, int count, int cx, int cz) {
        sortByRing(positions, count, cx, cz, false);
    }

    private static void sortByRing(long[] positions, int count, int cx, int cz, boolean bottomUp) {
        if (count <= 1) {
            return;
        }
        int maxRing = 0;
        int[] rings = new int[count];
        for (int i = 0; i < count; i++) {
            int r = ring(positions[i], cx, cz);
            rings[i] = r;
            if (r > maxRing) {
                maxRing = r;
            }
        }
        int[] counts = new int[maxRing + 1];
        for (int i = 0; i < count; i++) {
            counts[rings[i]]++;
        }
        int[] starts = new int[maxRing + 1];
        int acc = 0;
        for (int r = 0; r <= maxRing; r++) {
            starts[r] = acc;
            acc += counts[r];
        }
        int[] cursor = starts.clone();
        long[] out = new long[count];
        for (int i = 0; i < count; i++) {
            out[cursor[rings[i]]++] = positions[i];
        }
        System.arraycopy(out, 0, positions, 0, count);
        for (int r = 0; r <= maxRing; r++) {
            int from = starts[r];
            int to = from + counts[r];
            if (to - from > 1) {
                countingSortRange(positions, from, to, bottomUp);
            }
        }
    }

    private static void countingSortRange(long[] positions, int from, int to, boolean ascending) {
        int count = to - from;
        if (count <= 1) {
            return;
        }
        int[] counts = new int[256];
        for (int i = from; i < to; i++) {
            counts[packedY(positions[i]) & 0xFF]++;
        }
        int[] starts = new int[256];
        int acc = 0;
        for (int y = 0; y < 256; y++) {
            starts[y] = acc;
            acc += counts[y];
        }
        long[] out = new long[count];
        for (int i = from; i < to; i++) {
            int y = packedY(positions[i]) & 0xFF;
            out[starts[y]++] = positions[i];
        }
        int cursor = 0;
        for (int y = 0; y < 256; y++) {
            int end = cursor + counts[y];
            if (end - cursor > 1) {
                Arrays.sort(out, cursor, end);
            }
            cursor = end;
        }
        if (ascending) {
            System.arraycopy(out, 0, positions, from, count);
            return;
        }
        for (int i = 0; i < count; i++) {
            positions[from + i] = out[count - 1 - i];
        }
    }

    /**
     * 队列里这条变更该不该丢。
     *
     * <p>新增：城没了或者版本对不上就丢（旧布局的活不干了）。</p>
     *
     * <p>拆除：<strong>从来不丢</strong>。拆除任务在入列那一刻就把「原来的方块」抓在手里了，
     * 自己就能把地还原回去，不需要依赖当前的建造记录；而城被整个删掉时记录已经先移出表，
     * 这时候丢就等于永远不还原（M3b-2 修的就是这个：旧版本拆到一半的墙、升级后要清掉的老房子
     * 会永久留在世界上）。</p>
     */
    public static boolean dropFromQueue(boolean addition, boolean recordExists, long recordVersion,
                                        long changeVersion) {
        if (addition) {
            return !recordExists || recordVersion != changeVersion;
        }
        return false;
    }
}
