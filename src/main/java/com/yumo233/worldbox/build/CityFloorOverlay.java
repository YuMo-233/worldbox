package com.yumo233.worldbox.build;

import java.util.List;

/**
 * 「城市地坪」栅格：整块棋盘每列该被远景高度图写成多高，{@code -1} = 这列不归城市管。
 *
 * <p>为什么不是逐城逐列判：远景高度图一次要问 1024×1024 = 104 万列，按城列表挨个判
 * 是「列 × 城数」的乘法；这里先摊成一张和棋盘一样大的表，之后每列 O(1) 查。</p>
 *
 * <p>不可变：城市布局一变就整张重建、换引用（{@code volatile} 发布），后台线程拿着旧快照
 * 也不会读到写一半的数据。</p>
 *
 * <p>纯计算，不碰世界、不碰客户端（服务端侧共用）。</p>
 */
public final class CityFloorOverlay {
    /** 棋盘外/没城的高度。 */
    public static final int NONE = -1;

    /** 一座城的平坦地坪：以 (centerX, centerZ) 为中心、切比雪夫半径 {@code half} 的方形。 */
    public record Rect(int cityId, int centerX, int centerZ, int half, int topY) {
        public boolean contains(int x, int z) {
            return Math.abs(x - centerX) <= half && Math.abs(z - centerZ) <= half;
        }
    }

    private static final CityFloorOverlay EMPTY = new CityFloorOverlay(0, new int[0]);

    private final int size;
    private final int[] tops;

    private CityFloorOverlay(int size, int[] tops) {
        this.size = size;
        this.tops = tops;
    }

    public static CityFloorOverlay empty() {
        return EMPTY;
    }

    /**
     * 把一组城摊成栅格。两座城重叠时<strong>先来的（列表里靠前的）赢</strong>，和
     * {@code CityBuilder} 的方块归属口径一致（先规划的那座城占着格子，后来的让开）。
     *
     * @param size  棋盘边长；{@code rects} 里超出棋盘的部分自动裁掉
     * @param rects 城地坪，调用方负责按 cityId 升序排好
     */
    public static CityFloorOverlay of(int size, List<Rect> rects) {
        if (size <= 0 || rects == null || rects.isEmpty()) {
            return EMPTY;
        }
        int[] tops = new int[size * size];
        java.util.Arrays.fill(tops, NONE);
        for (Rect rect : rects) {
            int minX = Math.max(0, rect.centerX() - rect.half());
            int maxX = Math.min(size - 1, rect.centerX() + rect.half());
            int minZ = Math.max(0, rect.centerZ() - rect.half());
            int maxZ = Math.min(size - 1, rect.centerZ() + rect.half());
            for (int z = minZ; z <= maxZ; z++) {
                int row = z * size;
                for (int x = minX; x <= maxX; x++) {
                    int index = row + x;
                    if (tops[index] == NONE) {
                        tops[index] = rect.topY();
                    }
                }
            }
        }
        return new CityFloorOverlay(size, tops);
    }

    /** 这一列的城市地坪高度；不在任何城的地坪里返回 {@link #NONE}。 */
    public int topAt(int x, int z) {
        if (x < 0 || z < 0 || x >= size || z >= size) {
            return NONE;
        }
        return tops[z * size + x];
    }

    public int size() {
        return size;
    }

    /** 一共盖住了多少列（调试 / 日志用）。 */
    public int coveredColumns() {
        int covered = 0;
        for (int top : tops) {
            if (top != NONE) {
                covered++;
            }
        }
        return covered;
    }
}