package com.yumo233.worldbox.far;

import java.util.HashMap;
import java.util.Map;

/**
 * G38 的「同一格啃不啃不翻转」探针。
 *
 * <p>判定只依赖两样东西：格子自己的固定伪随机值（与相机无关），和格子到相机的距离。
 * 而啃掉的概率 {@code 1 - p(d)} 随距离单调不增，所以对同一格必然存在一个「松开点」——
 * 距离越过它之后就该永远不啃（远景体素顶住，不漏风），再也回不去。镜头来回移动时，
 * 若某格在更远处又被啃了，那就是翻转，说明判定链路上混进了随机源或帧间状态，
 * 玩家看到的就是远景格在脚边闪。
 *
 * <p>纯 Java，不引用任何 {@code net.minecraft} 类型，单测可直接跑。
 */
public final class SeamStability {
    /** 每格的「松开点」：第一次判为不啃时的距离；之后更远处必须一直不啃。 */
    private final Map<Long, Double> releasedAt = new HashMap<>();
    private int flips;
    private int samples;

    /**
     * 抽样一批格子并比对结论。
     *
     * @param cameraX 相机水平 X
     * @param cameraZ 相机水平 Z
     * @param radius  视距（格）
     * @param stride  抽样步长（格），越大越快
     */
    public void sample(double cameraX, double cameraZ, float radius, int stride) {
        int step = Math.max(1, stride);
        for (int cellX = 0; cellX <= 4096; cellX += step) {
            for (int cellZ = 0; cellZ <= 4096; cellZ += step) {
                double dx = cellX + 0.5 - cameraX;
                double dz = cellZ + 0.5 - cameraZ;
                double distance = Math.sqrt(dx * dx + dz * dz);
                boolean culled = SeamMask.culled(cellX, cellZ, distance, radius);
                long key = ((long) cellX << 32) | (cellZ & 0xFFFFFFFFL);
                samples++;
                Double released = releasedAt.get(key);
                if (!culled) {
                    // 这一格从这个距离起松开了，记最早的一次
                    if (released == null || distance < released) {
                        releasedAt.put(key, distance);
                    }
                } else if (released != null && distance > released) {
                    // 更远处又被啃了 —— 翻脸
                    flips++;
                }
            }
        }
    }

    /** 累计翻转次数（G38 要求为 0）。 */
    public int flips() {
        return flips;
    }

    /** 已比对的样本数，用来判断探针真的跑过。 */
    public int samples() {
        return samples;
    }

    /** 已记下松开点的格子数。 */
    public int releasedCells() {
        return releasedAt.size();
    }

    /** 清空累计值。 */
    public void reset() {
        releasedAt.clear();
        flips = 0;
        samples = 0;
    }
}
