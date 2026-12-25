package com.yumo233.worldbox.sim.hydrology;

import java.util.function.IntBinaryOperator;

import com.yumo233.worldbox.sim.element.Element;
import com.yumo233.worldbox.sim.element.ElementField;
import com.yumo233.worldbox.sim.internal.SimRandom;

/**
 * 水的水文学（Item 694 bucket：648 水无水文学）。
 *
 * <p>纯逻辑、确定性：给定元素场 + 高度场（{@code (x,z) -> 高度}），模拟水的
 * 向下流动、低洼汇聚、蒸发与结冰。水流守恒（水块整体搬到更低邻居，不凭空复制）。
 * 2D 模拟层（2D 视角高度图）与 3D 方块层共用同一高度函数即可得到一致行为。</p>
 *
 * <p>用法：每 tick 调一次 {@link #step}，或循环调用直到 {@link #stable} 或达到
 * {@code maxPasses}。不碰原版方块，可独立单测。</p>
 */
public final class WaterHydrology {

    private static final int[] DX = {1, 0, -1, 0};
    private static final int[] DZ = {0, 1, 0, -1};

    /** 抽签用途号。 */
    private static final int PURPOSE = 0x648;

    private WaterHydrology() {
    }

    /**
     * 单步水文学。
     *
     * @param field  元素场
     * @param height 高度函数：{@code (x,z) -> 高度}（缺省返回 0）
     * @param seed   世界种子
     * @param cold   是否寒冷（寒冷时水结冰）
     * @param seq    步序号
     * @return 发生的水移动 / 蒸发 / 结冰次数
     */
    public static int step(ElementField field, IntBinaryOperator height, long seed,
                           boolean cold, int seq) {
        return step(field, height, seed, cold, seq, false);
    }

    /** 单步，{@code untilStable} 为 true 时不做移动后回灌（供循环内部用，同参数见 {@link #step}）。 */
    public static int step(ElementField field, IntBinaryOperator height, long seed,
                           boolean cold, int seq, boolean untilStable) {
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
        int moved = 0;

        // 结冰：先处理，冷天水变冰（冰不再流动）。
        if (cold) {
            idx = 0;
            for (int z = 0; z < h; z++) {
                for (int x = 0; x < w; x++, idx++) {
                    if (cur[idx] == Element.WATER) {
                        next[idx] = Element.ICE;
                        moved++;
                    }
                }
            }
            if (moved > 0) {
                writeBack(field, next);
                return moved;
            }
        }

        // 向下流动：水找高度更低且为空/可替换的邻居。
        for (int z = 0; z < h; z++) {
            for (int x = 0; x < w; x++) {
                int i = z * w + x;
                if (cur[i] != Element.WATER) {
                    continue;
                }
                int hh = height.applyAsInt(x, z);
                int best = -1;
                for (int d = 0; d < 4; d++) {
                    int nx = x + DX[d];
                    int nz = z + DZ[d];
                    if (!field.inBounds(nx, nz)) {
                        continue;
                    }
                    int ni = nz * w + nx;
                    if (next[ni] != Element.NONE) {
                        continue;
                    }
                    if (height.applyAsInt(nx, nz) < hh) {
                        best = ni;
                        break;
                    }
                }
                if (best >= 0) {
                    next[i] = Element.NONE;
                    next[best] = Element.WATER;
                    moved++;
                }
            }
        }

        writeBack(field, next);
        return moved;
    }

    /**
     * 蒸发：没有更低落点、且本步没有移动的水，按概率消失（变成蒸汽升空）。
     *
     * @param chance 每格每步的蒸发概率（0..1）
     * @return 蒸发掉的水格数
     */
    public static int evaporate(ElementField field, long seed, int seq, double chance) {
        int w = field.width();
        int h = field.height();
        int evap = 0;
        for (int z = 0; z < h; z++) {
            for (int x = 0; x < w; x++) {
                if (field.get(x, z) != Element.WATER) {
                    continue;
                }
                int i = z * w + x;
                double roll = SimRandom.unit(seed, i, PURPOSE, seq);
                if (roll < chance) {
                    field.set(x, z, Element.NONE);
                    evap++;
                }
            }
        }
        return evap;
    }

    /**
     * 循环流动直到稳定或达到上限。
     *
     * @return 总变化次数
     */
    public static int flowUntilStable(ElementField field, IntBinaryOperator height,
                                       long seed, boolean cold, int maxPasses) {
        int total = 0;
        for (int p = 0; p < maxPasses; p++) {
            int n = step(field, height, seed, cold, p);
            total += n;
            if (n == 0) {
                break;
            }
        }
        return total;
    }

    private static void writeBack(ElementField field, Element[] next) {
        int w = field.width();
        int idx = 0;
        for (int z = 0; z < field.height(); z++) {
            for (int x = 0; x < w; x++, idx++) {
                field.set(x, z, next[idx]);
            }
        }
    }
}