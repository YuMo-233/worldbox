package com.yumo233.worldbox.far;

/**
 * 远景网格的实时状态快照，纯静态字段，客户端每帧刷新，指令与调试 HUD 直接读。
 *
 * <p>放在 {@code far/} 而不是客户端包里，是因为 {@code /worldbox far lod|info} 在通用代码里
 * （服务端线程），不能引用 {@code @OnlyIn(Dist.CLIENT)} 的类。专用服务器上这些字段永远是初始值，
 * 读了只会打印「没有网格」。
 */
public final class FarDebugStats {
    /** 当前真正在用的体素格宽（-1 = 还没建）。 */
    public static volatile int lod = -1;
    /** LOD 逻辑算出来的目标格宽（滞回前）。 */
    public static volatile int targetLod = -1;
    /** 视角状态机这一帧的派生值（客户端每帧写，{@code /worldbox view info} 直接读）。 */
    public static volatile String viewPhase = "-";
    public static volatile float viewProgress;
    public static volatile boolean viewTransitioning;
    public static volatile long viewDwellMillis;
    public static volatile int viewGridWidth = -1;
    public static volatile int viewPixelScale = -1;
    public static volatile float viewQuantize;
    public static volatile float viewSeamStart;
    public static volatile float viewSinkDepth;
    public static volatile boolean viewHideRealBlocks;
    public static volatile long viewHiddenCalls;
    public static volatile float viewSeamRadius;
    public static volatile float viewCameraY;
    public static volatile long viewFadeMillis;
    public static volatile long viewDwellTargetMillis;
    /** 相机高度（格）。 */
    public static volatile float cameraY;

    /** 临时探针：drawMeshes 调用计数。 */
    public static volatile long drawCalls;
    /** 实际使用的远裁剪面（格）。 */
    public static volatile float farPlane;
    /** 细层窗口：起点 x/z 与边长。 */
    public static volatile int fineX0;
    public static volatile int fineZ0;
    public static volatile int fineSpan;
    /** 几何计数。 */
    public static volatile int cells;
    public static volatile int topQuads;
    public static volatile int wallQuads;
    public static volatile int waterQuads;
    public static volatile int quadCount;
    public static volatile int vertexCount;
    /** 建网格耗时（毫秒）与几何占用（字节）。 */
    public static volatile long buildMillis;
    public static volatile long bytes;
    /** 每帧 drawMeshes 耗时（微秒）。 */
    public static volatile long drawMicros;
    /** 累计整盘重建次数（LOD 切换 + 细层窗口漂移 + 新高度图）。 */
    public static volatile int rebuildCount;
    /** 画远景期间雾起点（G32：应为 1.0E7F）。 */
    public static volatile float fogStartDuringDraw = -1.0f;
    /** 画远景期间雾终点。 */
    public static volatile float fogEndDuringDraw = -1.0f;
    /** 排障：远景实际用的投影 m11（事件给的 base / 换过的 wide）与宽高比。 */
    public static volatile float projectionBaseM11;
    public static volatile float projectionWideM11;
    public static volatile float projectionAspect;
    /** 是否有网格画在屏幕上。 */
    public static volatile boolean hasMesh;
    /**
     * 接缝抽样里「同一格、同一距离档、啃不啃却变了」的次数（G38：来回移动 20 秒应为 0）。
     *
     * <p>判定只看格子自己的固定伪随机值和到相机的距离，两者都没变结论就该一样；
     * 这个计数一旦非 0，说明判定链路上混进了随机源或帧间状态。
     */
    public static volatile int seamFlipCount;

    // ---------------------------------------------------------------- 像素精灵层（Item 69 / G58）

    /** 精灵层这一帧有没有画东西。 */
    public static volatile boolean spriteHasMesh;
    /** 精灵层每帧 CPU 耗时（微秒）：算 LOD + 必要时重建顶点 + 出 draw call，G58 要求 ≤ 3 ms。 */
    public static volatile long spriteDrawMicros;
    /** 在画的四边形总数 / 树 / 小房子堆 / 散房。 */
    public static volatile int spriteQuads;
    public static volatile int spriteTreeQuads;
    public static volatile int spritePileQuads;
    public static volatile int spriteHouseQuads;
    /** DOT 档：树点 / 城点各多少个（G61「点生效」的读数）。 */
    public static volatile int spriteTreeDots;
    public static volatile int spriteCityDots;
    /** 有精灵的城数。 */
    public static volatile int spriteCityCount;
    /** 这次是俯瞰段还是近景段。 */
    public static volatile boolean spriteOverview;
    /** 每格摊多少像素、近景剔除半径（格，≤0 = 不剔）。 */
    public static volatile float spritePixelsPerBlock;
    public static volatile float spriteNearCullRadius;
    /** 累计重建次数（拉开一次树 / 一次城就 +1）与最近一次重建耗时。 */
    public static volatile int spriteRebuilds;
    public static volatile long spriteBuildMillis;

    private FarDebugStats() {
    }

    /** 一句话精灵层报告（/worldbox sprite info）。 */
    public static String spriteReport() {
        if (!spriteHasMesh && spriteQuads == 0) {
            return "像素精灵：这一帧没画（没有高度图 / 精灵层关着 / 不在沙盘）。";
        }
        return String.format(
                "像素精灵：%s；四边形 %d（树 %d / 小房子堆 %d / 散房 %d），点 %d（树 %d / 城 %d），城 %d 座；"
                        + "每帧 CPU %.3f ms（G58 上限 3 ms），每格 %.1f px，近景剔除 %.0f 格；重建 %d 次",
                spriteOverview ? "俯瞰段（全画）" : "近景段（只画视距外）",
                spriteQuads, spriteTreeQuads, spritePileQuads, spriteHouseQuads,
                spriteTreeDots + spriteCityDots, spriteTreeDots, spriteCityDots, spriteCityCount,
                spriteDrawMicros / 1000.0, (double) spritePixelsPerBlock, (double) spriteNearCullRadius,
                spriteRebuilds);
    }

    /** 一句话 LOD 报告（/worldbox far lod）。 */
    public static String lodReport() {
        if (lod < 0) {
            return "远景：还没有网格。";
        }
        return String.format(
                "远景 LOD：V=%d（状态 %s 给的格宽，目标 %d）相机高度=%.1f；细层 %d×%d @ (%d,%d)（原点 %d 格对齐）；重建 %d 次",
                lod, viewPhase, targetLod, cameraY, fineSpan, fineSpan, fineX0, fineZ0,
                lod >= 4 ? 0 : VoxelLod.WINDOW_ALIGN, rebuildCount);
    }

    /** 一句话资源报告（/worldbox far info）。 */
    public static String infoReport() {
        if (lod < 0) {
            return "远景：还没有网格。";
        }
        return String.format(
                "远景：远裁剪面 %.0f 格；四边形 %d（平顶 %d / 侧壁 %d / 水面 %d），顶点 %d，采样格 %d；"
                        + "建网格 %.1f ms，每帧绘制 %.3f ms，占用 %.1f MB；雾起 %.0f；接缝翻转 %d 次",
                farPlane, quadCount, topQuads, wallQuads, waterQuads, vertexCount, cells,
                buildMillis / 1.0, drawMicros / 1000.0, bytes / 1048576.0, (double) fogStartDuringDraw,
                seamFlipCount);
    }
}
