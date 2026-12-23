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

    /** 房子边长下限/上限（按 tier）。Item 448 返工：ArchiGenX 原生房实测足迹 9~18 × 9~17
     * （云端 bench 32 个种子），宅基地固定 18×18 整栋 1:1 放下、不再缩尺；Item 297 的
     * 5-9 格小宅基地是缩尺压出来的毛坯观感，已废弃。 */
    public static final int[] HOUSE_MIN = {0, 18, 18, 18, 18};
    public static final int[] HOUSE_MAX = {0, 18, 18, 18, 18};
    /**
     * 每座城的宅基地槽位总数（按 tier）。生产排布器 CityPlanner 在对应 BUILD_RADIUS 下能确定排满。
     * Item 448 返工：容量按生产 CityPlanner 实测重定（种子 0x51EDL，GameTest city_plan_lots_do_not_overlap
     * 四档都恰好等于这些数）：tier1=4、tier2=6、tier3=12、tier4=14。旧值 {6,8,20,32} 是按已废弃的
     * 离线 ringCell 模拟标定的，生产排布器在临街路网上根本排不满。tier2 半径受 M6-4 三城间距 ≥100
     * 限制只能到 44，对应容量 6；tier1=4 是视觉门禁与 city_houses_grow 的 ≥3 栋下限之上的余量。
     */
    public static final int[] HOUSE_CAP = {0, 4, 6, 12, 14};
    /**
     * 建城半径：按 {@code HOUSE_CAP} 个 18×18 原生宅基地（含 1 格巷）在建成区内能确定排满来定。
     * 生产排布器是 {@code CityPlanner}（临街宅基地 + 环/放射路 + WFC 补位），容量以 GameTest
     * {@code city_plan_lots_do_not_overlap}（种子 0x51EDL，四档都等于 {@code HOUSE_CAP}）为准；
     * tier2 半径 41→44 是为了让 tier2 容量 3 提到 6、把 HOUSE_CAP 拉回严格递增（tier1=4<tier2=6）。
     * 旧半径与旧槽位容量都按废弃的离线 ringCell 模拟标定，与生产排布器对不上，已废弃。
     */
    public static final int[] BUILD_RADIUS = {0, 36, 44, 66, 82};
    /** 广场半宽。 */
    public static final int[] PLAZA_HALF = {0, 3, 3, 7, 9};
    /** 农田固定槽位数（按 tier）：tier1 没有田。 */
    public static final int[] FARM_SLOTS = {0, 1, 2, 4, 6};

    public static final int WALL_RING_GAP = 4;
    public static final int FARM_GAP = 6;
    /** 平台半径相对城墙外扩的余量：平台要把城墙和农田都包进来（ADR 0007）。 */
    public static final int PLATFORM_MARGIN = 6;
    /** 平台外缘做几圈下坡接回原始地形。 */
    public static final int PLATFORM_RAMP_RINGS = 3;
    /** 垫平每列最多填/削多少格（M3b-look 从 12 放宽到 20，超出的列改挡土墙）。 */
    public static final int PLATFORM_DELTA_CAP = 20;

    /** Item 537：台地每级之间最多差这么多格；平台按地势分成若干级，而不是一刀削平。 */
    public static final int TERRACE_RISE = 6;
    /** 一座城最多分几级台地（再陡也不切成梯田迷宫）。 */
    public static final int MAX_TERRACES = 5;
    /** 相邻两列顶面最多差几格。1 = 45° 自然坡，坡面上不会出现竖直立面。 */
    public static final int MAX_TOP_STEP = 1;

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
     * 一张垫平方块表：{@code delta[dx][dz]} 是相对<strong>原始地面</strong>的填削量（正填负削），
     * 顶面 = 原始地面 + delta。
     * 表格覆盖 {@code [minX, minX+size)} × {@code [minZ, minZ+size)}。
     */
    public record PlatformSpec(int baseY, int[][] delta, boolean[][] clamped, int minX, int minZ, int size,
                               boolean[][] ramp, int[] levels) {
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

        /** 这座城的平台分了几级台地（1 = 没分级，整块平台一个标高）。 */
        public int terraces() {
            return levels.length;
        }

        /** 第 k 级台地的标高。 */
        public int terraceLevel(int k) {
            return levels[k];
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
     * 生成垫平平台：只有 tier3/tier4 有，范围是半径 {@link #platformRadius(int)} 的方形。
     *
     * <p>Item 537：不再一刀削平。先按地势上升轴把平台投影切成 1~{@link #MAX_TERRACES} 级台地，
     * 每级取该级原地面的中位数当标高（级内完全平），再用坡度限幅把级间高差摊成多圈缓坡——
     * 相邻列顶面最多差 {@link #MAX_TOP_STEP} 格，所以看不到竖直的削山立面。填削仍夹在
     * ±{@link #PLATFORM_DELTA_CAP} 格内，夹到边界的列在 {@code clamped} 里记 true（归挡土墙/
     * 附属建筑管）。最外 {@link #PLATFORM_RAMP_RINGS} 圈照样是斜坡，接到原始地形为止。</p>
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

        // 1) 分级台地：沿地势上升方向把平台投影切成若干段，每段取该段原地面的中位数当台地标高。
        //    高差不足一级时退化成原来的「一刀削平到中位高」，平地城的观感不变。
        int terraces = terraceCount(sorted);
        int[] want = new int[size * size];
        int[] levels;
        if (terraces <= 1) {
            levels = new int[] {baseY};
            Arrays.fill(want, baseY);
        } else {
            int[] band = terraceBands(heights, size, r, terraces);
            levels = terraceLevels(heights, band, terraces, baseY);
            for (int i = 0; i < want.length; i++) {
                want[i] = levels[band[i]];
            }
        }
        // 2) 先按 ±CAP 夹一次：夹不住的列本来归挡土墙/附属建筑管，台地救不了那种地形。
        boolean[] capped = new boolean[size * size];
        for (int i = 0; i < want.length; i++) {
            int lo = heights[i] - PLATFORM_DELTA_CAP;
            int hi = heights[i] + PLATFORM_DELTA_CAP;
            if (want[i] < lo) {
                want[i] = lo;
                capped[i] = true;
            } else if (want[i] > hi) {
                want[i] = hi;
                capped[i] = true;
            }
        }
        // 3) 坡度限幅：相邻列顶面最多差 MAX_TOP_STEP 格。级间高差在这一步摊成多圈缓坡
        //    （过渡带宽度 = 高差），削山切口的边缘也顺着同一套约束渐变接回地形。
        int[] top = limitSlope(want, terrain, seaLevel, minX, minZ, size);

        int maxRing = Math.max(1, r - PLATFORM_RAMP_RINGS);
        int[][] delta = new int[size][size];
        boolean[][] clamped = new boolean[size][size];
        boolean[][] ramp = new boolean[size][size];
        for (int dz = 0; dz < size; dz++) {
            for (int dx = 0; dx < size; dx++) {
                int i = dz * size + dx;
                int d = top[i] - heights[i];
                boolean hitCap = capped[i];
                if (d > PLATFORM_DELTA_CAP) {
                    d = PLATFORM_DELTA_CAP;
                    hitCap = true;
                } else if (d < -PLATFORM_DELTA_CAP) {
                    d = -PLATFORM_DELTA_CAP;
                    hitCap = true;
                }
                int cheb = Math.max(Math.abs(dx - r), Math.abs(dz - r));
                delta[dx][dz] = d;
                clamped[dx][dz] = hitCap;
                // 级间缓坡和外缘斜坡都铺碎石：既不是平台草地，也不是裸露立面。
                ramp[dx][dz] = top[i] != want[i] || cheb > maxRing;
            }
        }
        return new PlatformSpec(baseY, delta, clamped, minX, minZ, size, ramp, levels);
    }

    /** 台地级数：5%~95% 分位的高差除以 {@link #TERRACE_RISE} 向上取整，夹在 [1, MAX_TERRACES]。 */
    private static int terraceCount(int[] sorted) {
        int n = sorted.length;
        int lo = sorted[n / 20];
        int hi = sorted[n - 1 - n / 20];
        return Math.min(MAX_TERRACES, Math.max(1, (hi - lo + TERRACE_RISE - 1) / TERRACE_RISE));
    }

    /**
     * 每列属于第几级：先在 8 个方向里找出地势上升最明显的那根轴，把平台投影到轴上，
     * 再按等频分位切段。段号越大越靠地势上方，所以台地是「顺着山坡一级级往上」的条带。
     */
    private static int[] terraceBands(int[] heights, int size, int r, int terraces) {
        int n = heights.length;
        int[] axis = riseAxis(heights, size);
        int[] proj = new int[n];
        for (int dz = 0; dz < size; dz++) {
            for (int dx = 0; dx < size; dx++) {
                proj[dz * size + dx] = (dx - r) * axis[0] + (dz - r) * axis[1];
            }
        }
        int[] sortedProj = proj.clone();
        Arrays.sort(sortedProj);
        int[] bounds = new int[terraces];
        bounds[0] = Integer.MIN_VALUE;
        for (int k = 1; k < terraces; k++) {
            bounds[k] = sortedProj[(int) ((long) k * n / terraces)];
        }
        int[] band = new int[n];
        for (int i = 0; i < n; i++) {
            int k = 0;
            for (int j = 1; j < terraces; j++) {
                if (proj[i] >= bounds[j]) {
                    k = j;
                }
            }
            band[i] = k;
        }
        return band;
    }

    /** 每级台地标高 = 该级所有列原地面的中位数：级内完全平，级与级之间逐级抬高。 */
    private static int[] terraceLevels(int[] heights, int[] band, int terraces, int fallback) {
        int n = heights.length;
        int[] counts = new int[terraces];
        for (int i = 0; i < n; i++) {
            counts[band[i]]++;
        }
        int[][] buckets = new int[terraces][];
        for (int k = 0; k < terraces; k++) {
            buckets[k] = new int[counts[k]];
        }
        int[] fill = new int[terraces];
        for (int i = 0; i < n; i++) {
            int k = band[i];
            buckets[k][fill[k]++] = heights[i];
        }
        int[] level = new int[terraces];
        for (int k = 0; k < terraces; k++) {
            if (buckets[k].length == 0) {
                level[k] = k == 0 ? fallback : level[k - 1];
                continue;
            }
            Arrays.sort(buckets[k]);
            level[k] = buckets[k][buckets[k].length / 2];
        }
        // 分位切段按投影切，噪声可能让高一段的中位数反而低：单调化一下，保证「往上走」。
        for (int k = 1; k < terraces; k++) {
            level[k] = Math.max(level[k], level[k - 1] + 1);
        }
        return level;
    }

    /** 地势往哪边升：8 个方向里挑「沿它走高度净增最多」的那个（并列取先枚举到的，确定性）。 */
    private static int[] riseAxis(int[] heights, int size) {
        int bestX = 0;
        int bestZ = 1;
        long best = Long.MIN_VALUE;
        for (int ax = -1; ax <= 1; ax++) {
            for (int az = -1; az <= 1; az++) {
                if (ax == 0 && az == 0) {
                    continue;
                }
                long sum = 0;
                for (int dz = 0; dz < size; dz++) {
                    int nz = dz + az;
                    if (nz < 0 || nz >= size) {
                        continue;
                    }
                    for (int dx = 0; dx < size; dx++) {
                        int nx = dx + ax;
                        if (nx < 0 || nx >= size) {
                            continue;
                        }
                        sum += heights[nz * size + nx] - heights[dz * size + dx];
                    }
                }
                if (sum > best || (sum == best && isCardinal(ax, az) && !isCardinal(bestX, bestZ))) {
                    // 并列时优先取正轴：坡向走正轴，台地才是顺着山坡横切，斜着的条带会让垂直方向也出现高差。
                    // 不然斜着的条带会让垂直方向也出现高差。
                    best = sum;
                    bestX = ax;
                    bestZ = az;
                }
            }
        }
        return new int[] {bestX, bestZ};
    }

    /** 正轴方向（只有一个分量非零）：台地条带沿着正轴横切，斜向会让相邻列多出高差。 */
    private static boolean isCardinal(int dx, int dz) {
        return (dx == 0) != (dz == 0);
    }

    /**
     * 坡度限幅：把台地跳变摊成坡、让平台边接回原始地形。
     * <p>做法是两个曼哈顿距离包络，各用一遍正向 + 一遍反向扫描（见 {@link #envelopeLow}、
     * {@link #envelopeHigh}），不迭代、无轮数参数：</p>
     * <ul>
     * <li>{@code low = max over 所有锚点 (v[c] - 曼哈顿距离)}——锚点 = 平台内每列的目标标高，
     * 把每级台地向四周摊成坡，级间高差越大过渡带越宽，正是「多圈渐进削填」；</li>
     * <li>{@code hi/lo} 由边界锚点（原始地形）做上/下包络，边界天然接得住地形。</li>
     * </ul>
     * <p>包络是相邻差不超过 {@link #MAX_TOP_STEP} 的函数，取 {@code clamp(low, lo, hi)} 之后
     * 平台内相邻列高差天然不超过 {@link #MAX_TOP_STEP}，边界钉死故边沿不留台阶。</p>
     * @param want 平台内每列的目标标高（size*size，行主序）
     * @return 限幅后的每列顶面标高（size*size，行主序）
     */
    private static int[] limitSlope(int[] want, Height terrain, int seaLevel, int minX, int minZ, int size) {
        int w = size + 2;
        int cells = w * w;
        int[] grid = new int[cells];
        int[] raw = new int[cells];
        boolean[] border = new boolean[cells];
        for (int i = 0; i < w; i++) {
            for (int j = 0; j < w; j++) {
                int k = i * w + j;
                boolean edge = i == 0 || j == 0 || i == w - 1 || j == w - 1;
                border[k] = edge;
                if (edge) {
                    // 边界：原始地形钉死，平台必须接回这里。
                    raw[k] = clampGround(terrain.groundY(minX + j - 1, minZ + i - 1), seaLevel);
                    grid[k] = raw[k];
                } else {
                    grid[k] = want[(i - 1) * size + (j - 1)];
                }
            }
        }
        int[] low = envelopeLow(grid, w);
        int[] hiSeed = new int[cells];
        int[] loSeed = new int[cells];
        Arrays.fill(hiSeed, Integer.MAX_VALUE / 4);
        Arrays.fill(loSeed, Integer.MIN_VALUE / 4);
        for (int k = 0; k < cells; k++) {
            if (border[k]) {
                hiSeed[k] = raw[k];
                loSeed[k] = raw[k];
            }
        }
        int[] hi = envelopeHigh(hiSeed, w);
        int[] lo = envelopeLow(loSeed, w);
        int[] top = new int[size * size];
        for (int i = 0; i < size; i++) {
            for (int j = 0; j < size; j++) {
                int k = (i + 1) * w + (j + 1);
                int v = low[k];
                if (v > hi[k]) {
                    v = hi[k];
                }
                if (v < lo[k]) {
                    v = lo[k];
                }
                top[i * size + j] = v;
            }
        }
        return top;
    }

    /** 下包络：每格取所有锚点「值减去曼哈顿距离」的最大值，正扫 + 反扫两遍即为精确值。 */
    private static int[] envelopeLow(int[] vals, int w) {
        int[] out = vals.clone();
        for (int i = 1; i < w - 1; i++) {
            for (int j = 1; j < w - 1; j++) {
                int k = i * w + j;
                if (out[k - 1] - MAX_TOP_STEP > out[k]) {
                    out[k] = out[k - 1] - 1;
                }
                if (out[k - w] - MAX_TOP_STEP > out[k]) {
                    out[k] = out[k - w] - 1;
                }
            }
        }
        for (int i = w - 2; i >= 1; i--) {
            for (int j = w - 2; j >= 1; j--) {
                int k = i * w + j;
                if (out[k + 1] - MAX_TOP_STEP > out[k]) {
                    out[k] = out[k + 1] - 1;
                }
                if (out[k + w] - MAX_TOP_STEP > out[k]) {
                    out[k] = out[k + w] - 1;
                }
            }
        }
        return out;
    }

    /** 上包络：每格取所有锚点「值加上曼哈顿距离」的最小值，正扫 + 反扫两遍即为精确值。 */
    private static int[] envelopeHigh(int[] vals, int w) {
        int[] out = vals.clone();
        for (int i = 1; i < w - 1; i++) {
            for (int j = 1; j < w - 1; j++) {
                int k = i * w + j;
                if (out[k - 1] + MAX_TOP_STEP < out[k]) {
                    out[k] = out[k - 1] + 1;
                }
                if (out[k - w] + MAX_TOP_STEP < out[k]) {
                    out[k] = out[k - w] + 1;
                }
            }
        }
        for (int i = w - 2; i >= 1; i--) {
            for (int j = w - 2; j >= 1; j--) {
                int k = i * w + j;
                if (out[k + 1] + MAX_TOP_STEP < out[k]) {
                    out[k] = out[k + 1] + 1;
                }
                if (out[k + w] + MAX_TOP_STEP < out[k]) {
                    out[k] = out[k + w] + 1;
                }
            }
        }
        return out;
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

