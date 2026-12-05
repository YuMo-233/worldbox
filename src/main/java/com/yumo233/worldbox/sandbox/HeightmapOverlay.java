package com.yumo233.worldbox.sandbox;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 「城市地坪」这张覆盖层的纯逻辑部分（交付 B §5）：一张棋盘大小的抬高量表，外加一条
 * 「雕塑 → 城市」的合流规则。
 *
 * <p>纯 Java，不引用任何 {@code net.minecraft} 类型，单测直接跑（{@code CityPlateTest}）；
 * 把它挂到服务端高度图上的那条链在 {@code com.yumo233.worldbox.build.CityPlateOverlay}
 * 和 {@code SandboxHeightmapSender} 里。</p>
 *
 * <p><b>口径</b>：高度图存的是「这一列最高固体方块的 y」。城市把一块地整平时，
 * 表面方块放在 {@code CityLayout.ground(x,z) = 第一格空气 + columnDelta}，
 * 所以相对生成器地表（{@code topSolid = 第一格空气 - 1}）的抬高量是 {@code 1 + columnDelta}。</p>
 */
public final class HeightmapOverlay {
    /** 这一列不归城市管。 */
    public static final int NO_PLATE = Integer.MIN_VALUE;

    private static short[] deltas = new short[0];
    private static int size = -1;
    /** cityId → 该城占的矩形 {@code {minX, minZ, maxX, maxZ}}（已裁到盘内）。 */
    private static final Map<Integer, int[]> PLATES = new LinkedHashMap<>();
    /** 待重算的矩形（重算是幂等的，所以不去重；超时续算时同一矩形会再啃一遍，代价可接受）。 */
    private static final ArrayDeque<int[]> CHANGED = new ArrayDeque<>();

    private HeightmapOverlay() {
    }

    /**
     * 一条链的最终高度：<b>雕塑先答</b>（它给绝对高度，答了就用），雕塑不答才轮到城市地坪
     * 在生成器高度上加抬高量；两个都不管返回 {@code -1}（保持生成器原值）。
     *
     * <p>顺序是死规矩：城市永远盖不掉雕塑捏过的列。</p>
     */
    public static int resolveTop(int generatorTop, int sculptTop, int plateDelta) {
        if (sculptTop >= 0) {
            return sculptTop;
        }
        if (plateDelta != NO_PLATE) {
            return generatorTop + plateDelta;
        }
        return -1;
    }

    /** 棋盘换了尺寸：整表重建，旧矩形全丢（坐标口径都变了）。 */
    public static void resize(int board) {
        if (board == size) {
            return;
        }
        deltas = new short[board * board];
        Arrays.fill(deltas, (short) Short.MIN_VALUE);
        size = board;
        PLATES.clear();
        CHANGED.clear();
    }

    /** 登记/更新一座城的地坪（{@code columnDelta} 是 CityLayout 的「相对第一格空气」的填削量）。 */
    public static void put(int cityId, int centerX, int centerZ, int[][] columnDelta) {
        if (size <= 0) {
            return;
        }
        int len = columnDelta.length;
        int half = len / 2;
        int minX = centerX - half;
        int minZ = centerZ - half;
        int maxX = minX + len - 1;
        int maxZ = minZ + len - 1;

        // 先擦掉这座城上一版占的地：重建过平台时旧矩形不能留在图上。
        int[] old = PLATES.remove(cityId);
        if (old != null) {
            clearRect(old[0], old[1], old[2], old[3]);
        }
        for (int dz = 0; dz < len; dz++) {
            int z = minZ + dz;
            if (z < 0 || z >= size) {
                continue;
            }
            for (int dx = 0; dx < len; dx++) {
                int x = minX + dx;
                if (x < 0 || x >= size) {
                    continue;
                }
                // +1：高度图存最高固体方块，delta 是相对第一格空气的差。
                deltas[z * size + x] = (short) (1 + columnDelta[dx][dz]);
            }
        }
        int[] rect = {clamp(minX), clamp(minZ), clamp(maxX), clamp(maxZ)};
        PLATES.put(cityId, rect);
        CHANGED.addLast(rect);
    }

    /** 拆城：把它占的那几列还给生成器地形。 */
    public static void remove(int cityId) {
        int[] rect = PLATES.remove(cityId);
        if (rect == null || size <= 0) {
            return;
        }
        clearRect(rect[0], rect[1], rect[2], rect[3]);
        CHANGED.addLast(rect);
    }

    /** 世界停了：全清。 */
    public static void clearAll() {
        PLATES.clear();
        CHANGED.clear();
        size = -1;
        deltas = new short[0];
    }

    /** 这一列相对生成器地表的抬高量，或 {@link #NO_PLATE}。 */
    public static int topDelta(int x, int z) {
        if (size <= 0 || x < 0 || z < 0 || x >= size || z >= size) {
            return NO_PLATE;
        }
        short value = deltas[z * size + x];
        return value == Short.MIN_VALUE ? NO_PLATE : value;
    }

    public static boolean hasPending() {
        return !CHANGED.isEmpty();
    }

    /** 待重算矩形快照（不清队列，刷新中途要看就看它）。 */
    public static List<int[]> pendingRects() {
        return List.copyOf(CHANGED);
    }

    /** 这一版重算完了：队列清掉。 */
    public static void takeChanges() {
        CHANGED.clear();
    }

    public static int cityCount() {
        return PLATES.size();
    }

    /** 当前棋盘边长（-1 = 还没 resize 过）。 */
    public static int boardSize() {
        return size;
    }

    private static void clearRect(int minX, int minZ, int maxX, int maxZ) {
        for (int z = minZ; z <= maxZ; z++) {
            Arrays.fill(deltas, z * size + minX, z * size + maxX + 1, (short) Short.MIN_VALUE);
        }
    }

    private static int clamp(int value) {
        return Math.max(0, Math.min(size - 1, value));
    }
}
