package com.yumo233.worldbox.far;

import com.yumo233.worldbox.sandbox.TerrainPalette;

/**
 * 远景与真方块交界处的「毛边」判定（§3.10）：过渡带里按每格固定的伪随机值随机啃掉一部分远景格，
 * 露出底下已加载的真方块地面，于是接缝是一圈麻点而不是一条直线。
 *
 * <p>判定只看距离、只看每格自己的值：{@code d} 是格子中心到相机的水平距离，
 * {@code R} 是视距（格），{@code p(d) = clamp((d - 0.6R) / (0.4R), 0, 1)}，
 * 格子被啃掉的概率是 {@code 1 - p(d)}：相机脚下全给真方块，越往外啃得越少，视距线上一个不啃
 * （视距线以外区块没加载，远景体素必须顶上，不然漏出天空）。因为 hash 只跟格子坐标有关，
 * 镜头来回移动时同一格啃不啃不会翻转。
 *
 * <p>生成时把格子中心与 hash 写进顶点属性，判定本身在顶点着色器里做（{@code far_voxel.vsh}），
 * CPU 一个网格只建一次，不做定期重建。这个类只是把同一套算式留给单测与源码审计。
 *
 * <p><b>纯 Java</b>：不引用任何 {@code net.minecraft} 类型。
 */
public final class SeamMask {
    /** 过渡带从视距的几分之几开始。 */
    public static final float FADE_START = 0.6f;
    /** 过渡带占视距的几分之几（0.6 → 1.0）。 */
    public static final float FADE_SPAN = 0.4f;
    /** 过渡带里远景整体下压多少格（让同高度的真方块在深度上稳赢）。 */
    public static final float SINK_DEPTH = 0.15f;
    /** 「永不啃、永不下压」的伪随机哨兵：海面、岩壁、底锥用。 */
    public static final float NEVER_CULL = -1.0f;
    /**
     * 「不参与接缝判定」的伪随机哨兵：疆域宣称这类<b>注记</b>网格用。顶点照样带格心，
     * 但既不当海面、也不在过渡带里被啃掉、也不下压——注记是贴在地上的信息，相机脚下必须看得见。
     */
    public static final float ANNOTATION = 2.0f;

    /**
     * 水格的伪随机哨兵（1.5）：既不是海面（{@code < 0}）、也不是注记（{@code >= 2}），
     * 但接缝带的啃除只会拿它跟 {@code eat}（0..1）比，{@code eat > 1.5} 恒不成立，
     * 所以近景过渡带里水格永不被啃掉。1.5 落在 0..2 内，着色器的水格外扩
     * （{@code WaterPadClip}）判据照常成立，近景直边水带不会被啃出断口。
     * 中/远档接缝本身关断（{@code SeamStart = SEAM_OFF}，{@code eat = 0}），此哨兵不改变中/远结果。
     */
    public static final float WATER = 1.5f;

    private SeamMask() {
    }

    /** 视距（格）：{@code max(2, 视距区块数) * 16}。 */
    public static float radiusInBlocks(int renderDistanceChunks) {
        return Math.max(2, renderDistanceChunks) * 16.0f;
    }

    /** 过渡带起点（格）。 */
    public static float fadeStart(float radius) {
        return FADE_START * radius;
    }

    /** 过渡带终点（格），到这里远景被啃光。 */
    public static float fadeEnd(float radius) {
        return (FADE_START + FADE_SPAN) * radius;
    }

    /** 过渡进度 {@code p(d)}：带内 0→1，带外夹住。 */
    public static float progress(double distance, float radius) {
        float start = fadeStart(radius);
        float span = fadeEnd(radius) - start;
        if (span <= 0.0f) {
            return 0.0f;
        }
        float p = (float) ((distance - start) / span);
        return p < 0.0f ? 0.0f : (p > 1.0f ? 1.0f : p);
    }

    /** 这一格自己的、固定的伪随机值（0..1）。只跟格子原点有关，与相机无关。 */
    public static float cellHash(int cellX, int cellZ) {
        return (float) TerrainPalette.hash01(cellX * 71 + 19, cellZ * 47 + 11);
    }

    /**
     * 这一格在 {@code distance} 处被啃掉的比例：{@code 1 - p(d)}，相机脚下是 1（整格让给真方块），
     * 视距线及以外是 0（远景体素顶上，不漏风）。
     */
    public static float eaten(double distance, float radius) {
        return 1.0f - progress(distance, radius);
    }

    /** 这一格在 {@code distance} 处是否被啃掉（着色器里算的是同一件事）。 */
    public static boolean culled(int cellX, int cellZ, double distance, float radius) {
        return eaten(distance, radius) > cellHash(cellX, cellZ);
    }
}
