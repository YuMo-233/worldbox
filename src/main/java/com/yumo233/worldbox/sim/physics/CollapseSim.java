package com.yumo233.worldbox.sim.physics;

import com.yumo233.worldbox.sim.element.Element;
import com.yumo233.worldbox.sim.element.ElementField;

/**
 * 重力与塌落（Item 694 bucket：683 无重力与塌落）。
 *
 * <p>两档物理：</p>
 * <ul>
 *   <li>{@link #collapseHeights}：地形高度图塌落。捏出悬崖时，高出邻居的柱体按
 *       {@code drop} 阈值向下削，反复到稳定，得到「悬崖会崩落、沙会塌」的地形。</li>
 *   <li>{@link #fallDown}：元素场里的沙 / 草向低处塌（掉进下方空洞），模拟方块受重力。</li>
 * </ul>
 *
 * <p>纯逻辑、确定性、不碰原版方块。</p>
 */
public final class CollapseSim {

    /** 默认悬崖落差阈值（格）。 */
    public static final int DEFAULT_DROP = 4;

    private CollapseSim() {
    }

    /**
     * 高度图塌落。对每个格子，若它的高度高出任一邻居超过 {@code drop}，
     * 就削到「邻居最高值 + 1」。原地改写 {@code heights}，直到稳定或达到 {@code maxPasses}。
     *
     * @return 被削平的格子数
     */
    public static int collapseHeights(int[][] heights, int drop, int maxPasses) {
        int h = heights.length;
        int w = heights.length > 0 ? heights[0].length : 0;
        int changed = 0;
        for (int pass = 0; pass < maxPasses; pass++) {
            boolean moved = false;
            int[][] next = new int[h][w];
            for (int z = 0; z < h; z++) {
                for (int x = 0; x < w; x++) {
                    next[z][x] = heights[z][x];
                }
            }
            for (int z = 0; z < h; z++) {
                for (int x = 0; x < w; x++) {
                    int cur = heights[z][x];
                    if (cur <= 0) {
                        continue;
                    }
                    int low = cur - 1;
                    for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                        int nx = x + d[0];
                        int nz = z + d[1];
                        if (nx < 0 || nx >= w || nz < 0 || nz >= h) {
                            continue;
                        }
                        int n = heights[nz][nx];
                        if (n < low) {
                            low = n;
                        }
                    }
                    int target = low + 1;
                    if (cur - target >= drop) {
                        next[z][x] = target;
                        changed++;
                        moved = true;
                    }
                }
            }
            for (int z = 0; z < h; z++) {
                System.arraycopy(next[z], 0, heights[z], 0, w);
            }
            if (!moved) {
                break;
            }
        }
        return changed;
    }

    /**
     * 元素场里的沙 / 草向下塌：若某格下方（z+1 方向，高度更低一侧）是空的，
     * 就整体掉下去。原地改写 {@code field}，直到稳定或达到 {@code maxPasses}。
     *
     * @return 发生塌落的格数
     */
    public static int fallDown(ElementField field, int maxPasses) {
        int w = field.width();
        int h = field.height();
        int total = 0;
        for (int pass = 0; pass < maxPasses; pass++) {
            Element[] cur = new Element[w * h];
            int idx = 0;
            for (int z = 0; z < h; z++) {
                for (int x = 0; x < w; x++, idx++) {
                    cur[idx] = field.get(x, z);
                }
            }
            Element[] next = cur.clone();
            boolean moved = false;
            for (int z = 0; z < h - 1; z++) {
                for (int x = 0; x < w; x++) {
                    int i = z * w + x;
                    Element e = cur[i];
                    if (e != Element.SAND && e != Element.GRASS) {
                        continue;
                    }
                    int below = (z + 1) * w + x;
                    if (cur[below] == Element.NONE) {
                        next[i] = Element.NONE;
                        next[below] = e;
                        total++;
                        moved = true;
                    }
                }
            }
            if (!moved) {
                break;
            }
            idx = 0;
            for (int z = 0; z < h; z++) {
                for (int x = 0; x < w; x++, idx++) {
                    field.set(x, z, next[idx]);
                }
            }
        }
        return total;
    }
}