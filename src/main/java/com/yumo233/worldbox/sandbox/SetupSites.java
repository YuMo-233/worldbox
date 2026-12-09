package com.yumo233.worldbox.sandbox;

/**
 * 选点合法性：纯逻辑，不碰任何 MC 类型，可以单独单测（512/1024 都跑同一套）。
 *
 * <p>工单 §二.1 的五条原因码：出界 / 水 / 坡太陡 / 离别的城太近 / 合法。
 * 这里给的是 <b>建议格</b> 而不是最终落点：客户端在 8 格步长的采样格上用它画绿/红网格，
 * 鼠标在格内移动时服务端再按精确坐标复核一次（同一套规则）。
 *
 * <p>坡度口径：四邻高差 <b>严格大于</b> {@link com.yumo233.worldbox.sim.SimRules#MAX_SLOPE_STEP}
 * 才算陡。差正好等于 3 是合法平地（工单 M6-3 的边界值用例钉的就是这条）。
 * 注意模拟核心自带的 {@code HeightmapTerrain} 用的是 {@code >=}（更严），那一套语义 M5 已过门禁，
 * 这里不改它；选点走本类，两边只共用 {@code MAX_SLOPE_STEP} 这个常量。
 */
public final class SetupSites {

    /** 采样格边长：1024 盘 → 128×128 格。 */
    public static final int SAMPLE_STEP = 8;

    /** 工单 §二.1 的五条原因码 + 合法。 */
    public enum Reason {
        OK,
        OUT_OF_BOUNDS,
        WATER,
        TOO_STEEP,
        TOO_NEAR
    }

    /** 合法性栅格：每格一个 {@link Reason} 的序号，行优先。 */
    public record Grid(byte[] cells, int size, int step, int settleMinDistance) {
        public int width() {
            return (size + step - 1) / step;
        }

        /** 世界坐标 → 格下标，越界返回 -1。 */
        public int indexOf(int x, int z) {
            if (x < 0 || z < 0 || x >= size || z >= size) {
                return -1;
            }
            return (z / step) * width() + (x / step);
        }

        public Reason reasonAt(int x, int z) {
            int index = indexOf(x, z);
            return index < 0 ? Reason.OUT_OF_BOUNDS : Reason.values()[cells[index]];
        }

        /** 合法格占比，给客户端画进度条/日志用。 */
        public double legalFraction() {
            if (cells.length == 0) {
                return 0.0D;
            }
            int legal = 0;
            for (byte cell : cells) {
                if (cell == Reason.OK.ordinal()) {
                    legal++;
                }
            }
            return (double) legal / cells.length;
        }
    }

    /** 一个建议落点：格中心（对齐采样格）+ 这一格为什么合法/不合法。 */
    public record Site(int x, int z, Reason reason) {
        public boolean isLegal() {
            return reason == Reason.OK;
        }
    }

    private SetupSites() {
    }

    // ---------------------------------------------------------------- 单格判定

    /**
     * 单格合法性。{@code height.at(x,z)} 给「地面柱顶实心方块的 y」（越界或没有实心方块时
     * 实现应该返回 -1，等价水很深）。{@code cities} 是当前所有城的平面坐标。
     */
    public static Reason classify(int x, int z, int size, int seaLevel, int settleMinDistance,
                                  Height height, int[] cities) {
        if (x < 0 || z < 0 || x >= size || z >= size) {
            return Reason.OUT_OF_BOUNDS;
        }
        int here = height.at(x, z);
        if (here < seaLevel) {
            return Reason.WATER;
        }
        for (int[] neighbour : NEIGHBOURS) {
            int nx = x + neighbour[0];
            int nz = z + neighbour[1];
            if (nx < 0 || nz < 0 || nx >= size || nz >= size) {
                // 棋盘边上的格子没有那个方向的邻格，不算坡（沙盘外本来就不是「平地」）。
                // 这里必须先挡再问 height.at：生产用的 Height（高度图顶层实心）越界会抛，不像测试桩那样返回 -1。
                continue;
            }
            int other = height.at(nx, nz);
            if (other < 0) {
                // 邻格没有地面（别的维度的边界外）：不算坡，按平地处理
                continue;
            }
            int delta = Math.abs(here - other);
            if (delta > com.yumo233.worldbox.sim.SimRules.MAX_SLOPE_STEP) {
                return Reason.TOO_STEEP;
            }
        }
        if (tooNear(x, z, cities, settleMinDistance)) {
            return Reason.TOO_NEAR;
        }
        return Reason.OK;
    }

    /** 距离用平方比，避免开方；正好等于 settleMinDistance 不算太近。 */
    public static boolean tooNear(int x, int z, int[] cities, int settleMinDistance) {
        long minSq = (long) settleMinDistance * settleMinDistance;
        for (int i = 0; i + 1 < cities.length; i += 2) {
            long dx = (long) cities[i] - x;
            long dz = (long) cities[i + 1] - z;
            if (dx * dx + dz * dz < minSq) {
                return true;
            }
        }
        return false;
    }

    // ---------------------------------------------------------------- 建议落点

    /** 离最近的一座城的平方距离（没有城就返回超大值）。 */
    public static long clearance(int x, int z, int[] cities) {
        long best = Long.MAX_VALUE;
        for (int i = 0; i + 1 < cities.length; i += 2) {
            long dx = (long) cities[i] - x;
            long dz = (long) cities[i + 1] - z;
            long dist = dx * dx + dz * dz;
            if (dist < best) {
                best = dist;
            }
        }
        return best == Long.MAX_VALUE ? 1_000_000L : best;
    }

    /**
     * 三国开局的选址：{@code count} 个两两相隔 ≥ {@code settleMinDistance} 的合法格。
     *
     * <p>做法：先用 seed 派生一个起始方向，从中心往外挑第一个合法格作锚点；
     * 之后每次挑「离已选点最远」的合法格（最远点采样），自然铺成三角。
     * 全程只用 {@link com.yumo233.worldbox.sim.SimRules#mix} 和整数比较，
     * 同 seed + 同地形 → 同一组坐标，跟系统时间和机器无关。
     *
     * @return {@code count} 个 {@code {x,z}}（世界坐标，已对齐采样格）；合法格不够就返回 null
     */
    public static int[][] planTriangle(long seed, Grid grid, int count, int settleMinDistance) {
        return planTriangle(seed, grid, count, settleMinDistance, 0);
    }

    /**
     * 同上，但落点离棋盘边至少 {@code margin} 格 —— 城是 33×33 见方的一大东西，
     * 锚在棋盘边上会被切掉一半。占位朝向不定，所以四条边一起留。
     */
    public static int[][] planTriangle(long seed, Grid grid, int count, int settleMinDistance, int margin) {
        int width = grid.width();
        int step = grid.step();
        int limit = grid.size() - Math.max(0, margin);
        int from = Math.max(0, margin);
        java.util.List<int[]> legal = new java.util.ArrayList<>();
        for (int gz = 0; gz < width; gz++) {
            for (int gx = 0; gx < width; gx++) {
                int x = gx * step;
                int z = gz * step;
                if (x < from || z < from || x >= limit || z >= limit) {
                    continue;
                }
                if (grid.reasonAt(x, z) == Reason.OK) {
                    legal.add(new int[]{x, z});
                }
            }
        }
        if (legal.size() < count) {
            return null;
        }
        int[][] chosen = new int[count][2];
        boolean[] used = new boolean[legal.size()];

        // 第一座：朝着 seed 派生的方向、离中心四分之一盘面的那个合法格（最近的）
        int center = grid.size() / 2;
        long angleBits = com.yumo233.worldbox.sim.SimRules.mix(seed, 0x7A11A9L, 0, 0) >>> 11;
        double angle = (angleBits % 3600L) / 3600.0D * Math.PI * 2.0D;
        double targetX = center + Math.cos(angle) * grid.size() * 0.25D;
        double targetZ = center + Math.sin(angle) * grid.size() * 0.25D;
        int firstIndex = -1;
        double firstBest = Double.MAX_VALUE;
        for (int i = 0; i < legal.size(); i++) {
            int[] cell = legal.get(i);
            double dx = cell[0] - targetX;
            double dz = cell[1] - targetZ;
            double score = dx * dx + dz * dz;
            if (score < firstBest) {
                firstBest = score;
                firstIndex = i;
            }
        }
        chosen[0] = legal.get(firstIndex);
        used[firstIndex] = true;

        // 之后每座都挑「离已选点都最远」的合法格（最远点采样 → 近似三角分布）
        for (int k = 1; k < count; k++) {
            int pick = -1;
            long pickScore = -1L;
            for (int i = 0; i < legal.size(); i++) {
                if (used[i]) {
                    continue;
                }
                int[] cell = legal.get(i);
                long nearest = Long.MAX_VALUE;
                for (int j = 0; j < k; j++) {
                    long dx = (long) chosen[j][0] - cell[0];
                    long dz = (long) chosen[j][1] - cell[1];
                    long dist = dx * dx + dz * dz;
                    if (dist < nearest) {
                        nearest = dist;
                    }
                }
                if (nearest > pickScore) {
                    pickScore = nearest;
                    pick = i;
                }
            }
            if (pick < 0 || pickScore < (long) settleMinDistance * settleMinDistance) {
                return null;
            }
            chosen[k] = legal.get(pick);
            used[pick] = true;
        }
        return chosen;
    }

    // ---------------------------------------------------------------- 栅格

    /**
     * 把「每格地面高度」压成 {@code byte[]} 合法性位掩码，一次算完直接发给客户端（不发对象列表）。
     * {@code height.at(x,z)} 越界返回值随便（这里一律当作 -1，等价深水）。
     */
    public interface Height {
        int at(int x, int z);
    }

    public static Grid buildGrid(int size, int seaLevel, int settleMinDistance, Height height, int[] cities) {
        int step = SAMPLE_STEP;
        int width = (size + step - 1) / step;
        byte[] cells = new byte[width * width];
        for (int gz = 0; gz < width; gz++) {
            for (int gx = 0; gx < width; gx++) {
                Reason reason = classify(gx * step, gz * step, size, seaLevel, settleMinDistance, height, cities);
                cells[gz * width + gx] = (byte) reason.ordinal();
            }
        }
        return new Grid(cells, size, step, settleMinDistance);
    }

    /**
     * 方便单测用的实现：直接给 {@code size*size} 的数组，行优先 {@code z*size+x}。
     * 越界格当 -1。
     */
    public static Grid buildGrid(int size, int seaLevel, int settleMinDistance, int[] topSolid, int[] cities) {
        return buildGrid(size, seaLevel, settleMinDistance, (x, z) -> {
            if (x < 0 || z < 0 || x >= size || z >= size) {
                return -1;
            }
            return topSolid[z * size + x];
        }, cities);
    }

    /** 把世界坐标对齐到它所在的采样格左上角（建城落点按格对齐，和网格高亮一致）。 */
    public static int[] alignToCell(int x, int z, int step) {
        return new int[]{x / step * step, z / step * step};
    }

    /**
     * 悬停格「能不能建」那句话的<b>语言键</b>（item 175）。{@code distance} 是离最近城的距离（格），
     * 不需要精确值就传 -1。
     *
     * <p>为什么这里只给键、不直接给译文：本类在 {@code sandbox} 包里客户端服务端共用，
     * 服务端 resolve 出来的是<b>服务端语言</b>，玩家看到的就是错的那一份。译文交给客户端侧
     * （{@code client/setup/SetupHint}），服务端只拿键写日志。</p>
     */
    public static String hintKey(Reason reason) {
        return switch (reason) {
            case OK -> "worldbox.setup.hint.ok";
            case OUT_OF_BOUNDS -> "worldbox.setup.hint.out_of_bounds";
            case WATER -> "worldbox.setup.hint.water";
            case TOO_STEEP -> "worldbox.setup.hint.too_steep";
            case TOO_NEAR -> "worldbox.setup.hint.too_near";
        };
    }

    /** {@code TOO_NEAR} 那句要填的距离：调用方没量就传 -1，换成规则里的最小间距。 */
    public static int hintDistance(int distance, int settleMinDistance) {
        return distance < 0 ? settleMinDistance : distance;
    }

    // ---------------------------------------------------------------- 内部

    private static final int[][] NEIGHBOURS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
}
