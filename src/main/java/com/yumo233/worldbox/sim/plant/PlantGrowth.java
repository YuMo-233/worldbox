package com.yumo233.worldbox.sim.plant;

import com.yumo233.worldbox.sim.element.Element;
import com.yumo233.worldbox.sim.element.ElementField;
import com.yumo233.worldbox.sim.internal.SimRandom;

/**
 * 植物生长（Item 694 bucket：557 烧光永久焦土；685 焦土无交互）。
 *
 * <p>确定性规则，吃 {@link SimRandom}（世界种子 + 格 + 天），不吃帧率：</p>
 * <ul>
 *   <li>草 + 相邻水 → 概率长出树苗（{@link Element#PLANT}）。</li>
 *   <li>树苗 + 相邻水 → 概率长成草（森林恢复）。</li>
 *   <li>灰烬 / 煤（烧过的焦土）+ 相邻水 → 概率化成土（{@link Element#DIRT}，肥力回归），
 *       土再遇水概率长草 —— 烧光的地方能长回来。</li>
 * </ul>
 *
 * <p>{@code bonus} 是天气加成（雨为正、热浪为负），加在概率上。</p>
 */
public final class PlantGrowth {

    private static final int[] DX = {1, 0, -1, 0};
    private static final int[] DZ = {0, 1, 0, -1};

    private static final int PURPOSE = 0x557;

    private PlantGrowth() {
    }

    /**
     * 跑一轮生长。原地改写 {@code field}。
     *
     * @return 发生的变化数
     */
    public static int grow(ElementField field, long seed, int day, float bonus) {
        int w = field.width();
        int h = field.height();
        Element[] cur = new Element[w * h];
        int idx = 0;
        for (int z = 0; z < h; z++) {
            for (int x = 0; x < w; x++, idx++) {
                cur[idx] = field.get(x, z);
            }
        }
        Element[] next = cur.clone();
        int changed = 0;
        for (int z = 0; z < h; z++) {
            for (int x = 0; x < w; x++) {
                int i = z * w + x;
                Element e = cur[i];
                double roll = SimRandom.unit(seed, i, PURPOSE, day);
                boolean wet = hasAdjacentWater(field, cur, w, x, z);
                if (e == Element.GRASS && wet && roll < 0.20d + bonus) {
                    next[i] = Element.PLANT;
                    changed++;
                } else if (e == Element.PLANT && wet && roll < 0.35d + bonus) {
                    next[i] = Element.GRASS;
                    changed++;
                } else if ((e == Element.COAL || e == Element.ASH) && wet && roll < 0.30d + bonus) {
                    next[i] = Element.DIRT;
                    changed++;
                } else if (e == Element.DIRT && wet && roll < 0.30d + bonus) {
                    next[i] = Element.GRASS;
                    changed++;
                }
            }
        }
        idx = 0;
        for (int z = 0; z < h; z++) {
            for (int x = 0; x < w; x++, idx++) {
                field.set(x, z, next[idx]);
            }
        }
        return changed;
    }

    private static boolean hasAdjacentWater(ElementField field, Element[] cur, int w, int x, int z) {
        for (int d = 0; d < 4; d++) {
            int nx = x + DX[d];
            int nz = z + DZ[d];
            if (!field.inBounds(nx, nz)) {
                continue;
            }
            if (cur[nz * w + nx] == Element.WATER) {
                return true;
            }
        }
        return false;
    }
}
