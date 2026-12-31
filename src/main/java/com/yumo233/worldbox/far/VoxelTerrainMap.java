package com.yumo233.worldbox.far;

import com.yumo233.worldbox.sandbox.SandboxHeightmap;
import com.yumo233.worldbox.sandbox.TerrainPalette;
import com.yumo233.worldbox.far.VoxelFarColors;

/**
 * 体素远景：把沙盘高度图折成一格一格的平顶方块，只画看得见的面。
 *
 * <p>跟旧的平滑斜面网格的区别就在这：每格的顶面是水平的、高度取该格地表，
 * 侧壁只在邻居比自己矮的那一侧出现（只看正四邻）。于是一段 45° 的坡会被画成一串台阶，
 * 而不是被平滑成一整片斜塑料。
 *
 * <p>两层：相机附近用 LOD 格宽 V∈{1,2,4,8} 的细层，其余地方固定 8×8 的粗层。
 * 粗层格高取整个足迹里最高的地表，贴细层那一圈还外扩 2 格采样。粗格的边与多个细格相接时，
 * 侧壁按各细格的顶高分段落底。
 */
public final class VoxelTerrainMap {
    /** 粗层格宽。 */
    public static final int COARSE = VoxelSurface.COARSE;
    /** 水面高度偏移：比 seaLevel 低一点，免得跟水下方块顶面打架。 */
    public static final float WATER_DROP = 0.125f;

    /**
     * 水面顶点 alpha 编码：144 + 档位×32 + 岸线 16。远景程序按 alpha 识别水格，
     * 以维持水面覆盖和画布合成标记。
     */
    public static final int WATER_ALPHA_BASE = 144;
    public static final int WATER_ALPHA_TIER = 32;
    public static final int WATER_ALPHA_SHORE = 16;
    /** 细层边界向下多拉的侧裙深度（格）。 */
    public static final int SKIRT_DEPTH = 16;
    /** 棋盘外围岩壁总深度。 */
    public static final float WALL_DEPTH = 24.0f;
    /** 水面颜色。 */
    public static final int WATER_COLOR = VoxelBaseColors.WATER;

    /** 侧壁顺序：0=+X、1=-X、2=+Z、3=-Z。 */
    public static final int SIDE_X_POS = 0;
    public static final int SIDE_X_NEG = 1;
    public static final int SIDE_Z_POS = 2;
    public static final int SIDE_Z_NEG = 3;

    private VoxelTerrainMap() {
    }

    /** 建好的结果，附带各项计数供门禁与报告使用。 */
    public record Built(
            FarRegionMesh[] regions,
            FarGeometry solid,
            FarGeometry ocean,
            VoxelSurface surface,
            int lod,
            int fineX0,
            int fineZ0,
            int fineSpan,
            int cellCount,
            int topQuads,
            int wallQuads,
            int waterQuads,
            int lowestY,
            long buildNanos) {

        public int quadCount() {
            int total = solid.quadCount() + ocean.quadCount();
            for (FarRegionMesh region : regions) {
                total += region.quadCount();
            }
            return total;
        }

        public int vertexCount() {
            int total = solid.vertexCount() + ocean.vertexCount();
            for (FarRegionMesh region : regions) {
                total += region.vertexCount();
            }
            return total;
        }
    }

    /**
     * 四种侧壁是否需要画：邻居比自己矮才画。
     *
     * @return 长度 4 的布尔数组，顺序 +X、-X、+Z、-Z
     */
    public static boolean[] walls(int self, int xPos, int xNeg, int zPos, int zNeg) {
        return new boolean[]{xPos < self, xNeg < self, zPos < self, zNeg < self};
    }

    /** 从给定边段起点跨过边界后，邻格实际画出的地表顶高（棋盘外按 seaLevel）。 */
    public static int neighborHeight(VoxelSurface surface, int x, int z, int w, int d, int side) {
        return surface.renderedTopY(neighborX(x, w, side), neighborZ(z, d, side));
    }

    /**
     * 这一格该立哪几面侧壁 —— 生成与门禁共用同一段判定（G26/G27 直接调它）。
     * 粗格贴着多个细格时，这一侧只要有一个边段需要墙就返回 true。
     *
     * @param fine 这一格属于细层还是粗层
     */
    public static boolean[] wallsAt(VoxelSurface surface, int x, int z, int w, int d, boolean fine) {
        int self = fine ? surface.fineHeight(x, z) : surface.coarseHeight(x, z);
        boolean[] sides = new boolean[4];
        for (int side = 0; side < sides.length; side++) {
            boolean xSide = side <= SIDE_X_NEG;
            int span = xSide ? d : w;
            int step = wallStep(surface, fine, onFineBoundary(surface, x, z, w, d, side), span);
            for (int offset = 0; offset < span; offset += step) {
                int edgeX = xSide ? x : x + offset;
                int edgeZ = xSide ? z + offset : z;
                if (neighborHeight(surface, edgeX, edgeZ, w, d, side) < self) {
                    sides[side] = true;
                    break;
                }
            }
        }
        return sides;
    }

    /** 按 LOD 和相机位置建整盘几何。 */
    public static Built build(SandboxHeightmap map, int lod, double cameraX, double cameraZ) {
        long start = System.nanoTime();
        VoxelSurface surface = VoxelSurface.create(map, lod, cameraX, cameraZ);
        VoxelMeshBuilder builder = new VoxelMeshBuilder(map.size());
        Counters counters = new Counters();

        emitLayer(builder, surface, map, true, cameraX, cameraZ, counters);
        emitLayer(builder, surface, map, false, cameraX, cameraZ, counters);
        counters.walls += builder.alignWallEdges();
        buildSolidSkirt(builder, surface);
        FarGeometry solid = builder.solid();
        // 盘外不是黑虚空了，是棋盘外围一圈回字形的海（§3.9）：高度只跟 seaLevel 有关，
        // 几何直接建在世界坐标上、中间挖掉棋盘那块，客户端不再每帧平移它。
        FarGeometry ocean = OceanPlane.build(surface.seaLevel(), map.size());

        long nanos = System.nanoTime() - start;
        return new Built(
                builder.regions(), solid, ocean, surface,
                surface.lod(), surface.fineX0(), surface.fineZ0(), surface.fineSpan(),
                counters.cells, counters.tops, counters.walls, counters.water,
                surface.lowestCoarseHeight(), nanos);
    }

    /** 建整盘几何，LOD 与相机位置取沙盘中心（离线光栅器与单测用）。 */
    public static Built build(SandboxHeightmap map) {
        return build(map, 4, map.size() * 0.5, map.size() * 0.5);
    }

    /** 一层（细或粗）的顶面 / 水面 / 侧壁。 */
    private static void emitLayer(VoxelMeshBuilder builder, VoxelSurface surface, SandboxHeightmap map,
                                  boolean fine, double cameraX, double cameraZ, Counters counters) {
        int size = surface.size();
        int seaLevel = surface.seaLevel();
        int cell = fine ? surface.lod() : COARSE;
        int x0 = fine ? surface.fineX0() : 0;
        int z0 = fine ? surface.fineZ0() : 0;
        int x1 = fine ? surface.fineX1() : size;
        int z1 = fine ? surface.fineZ1() : size;
        float waterY = seaLevel - WATER_DROP;
        // 水面基色走运行时活动调色板（客户端可换成贴图平均色 + 原版水色）。
        int waterBase = VoxelFarColors.packed(VoxelFarColors.water());

        for (int z = z0; z < z1; z += cell) {
            VoxelMeshBuilder.checkCancelled();
            int d = Math.min(cell, z1 - z);
            for (int x = x0; x < x1; x += cell) {
                int w = Math.min(cell, x1 - x);
                if (fine) {
                    if (!fineCovers(surface, x, z)) {
                        continue;
                    }
                } else if (fullyInsideFine(surface, x, z, w, d)) {
                    continue;
                }
                int h = fine ? surface.fineHeight(x, z) : surface.coarseHeight(x, z);
                int base = surface.colorIndex(x, z);
                // 群系 tint：草/森林档按这一列的群系草色/叶色乘贴图平均色还原实际渲染色。
                int baseRgb = VoxelBiomeTint.resolveBase(base, map.biomeGrassAt(x, z), map.biomeFoliageAt(x, z));
                float sun = VoxelStyle.sun(x, z);
                float fx1 = x + w;
                float fz1 = z + d;
                // 接缝毛边（§3.10）：这一格自己的中心和固定伪随机，交给顶点着色器算距离与啃除。
                float centerX = x + w * 0.5f;
                float centerZ = z + d * 0.5f;
                float hash = SeamMask.cellHash(x, z);
                // 地表方块覆盖色（Item 225）：这一列地表被灾害换过料（coal_block / sculk）就用覆盖色，
                // 否则走原调色板。**只改顶面那一层**，侧壁 / 水面 / 侧裙照旧按地形基色画，
                // 不改地形高度、不改其他区域。
                int override = surface.overrideIndex(x, z);
                int topColor = VoxelSurfaceOverride.hasOverride(override)
                        ? VoxelStyle.raw(VoxelSurfaceOverride.color(override), VoxelStyle.TOP * sun)
                        : VoxelStyle.ofRgb(baseRgb, VoxelStyle.TOP * sun);
                builder.quad(x, z, topFace(x, h, z, fx1, fz1), topColor, topColor, topColor, topColor,
                        centerX, centerZ, hash);
                counters.cells++;
                counters.tops++;

                if (h < seaLevel) {
                    // Item 297 ③-3：盘内湖面与盘外海环必须同一种风格。盘外海环是一条大四边形，
                    // 顶点色只能是水基色的**单一**受光系数（没有逐格太阳因子、没有按深度分档），
                    // 盘内再乘 TOP×太阳×深度档就等于多出两级明暗，同一条水平带上盘内忽明忽暗、
                    // 盘外整片一样，抖动占比比盘外高约 6.5 倍。这里让盘内也走同一个基色直出，
                    // 两边逐像素同色、同抖动，风格对齐（判据、阈值未动）。
                    // Item 384 Phase A：RGB 仍是同一个水基色；深度档与岸线标记只编码进 alpha
                    // （默认关闭时着色器不看 alpha，画面与旧版逐像素相同）。
                    int depth = seaLevel - h;
                    boolean edgeCell = x == 0 || z == 0 || x + w >= size || z + d >= size;
                    int tier = edgeCell ? 0 : (depth <= 2 ? 0 : (depth <= 6 ? 1 : 2));
                    // 岸线材质仍按原始列高判断。
                    boolean shore = depth <= 1 || surface.height(x + w, z) >= seaLevel
                            || surface.height(x - 1, z) >= seaLevel || surface.height(x, z + d) >= seaLevel
                            || surface.height(x, z - 1) >= seaLevel;
                    int alpha = WATER_ALPHA_BASE + tier * WATER_ALPHA_TIER
                            + (shore ? WATER_ALPHA_SHORE : 0);
                    int water = (waterBase & 0x00FFFFFF) | (alpha << 24);
                    // WATER 保留完整水面与格边外扩，着色器按本帧深度交给已画出的真地表。
                    builder.quad(x, z, topFace(x, waterY, z, fx1, fz1), water, water, water, water,
                            centerX, centerZ, SeamMask.WATER);
                    counters.water++;
                }

                for (int s = 0; s < 4; s++) {
                    boolean xSide = s <= SIDE_X_NEG;
                    int span = xSide ? d : w;
                    boolean outsideFine = onFineBoundary(surface, x, z, w, d, s);
                    int step = wallStep(surface, fine, outsideFine, span);
                    for (int offset = 0; offset < span; offset += step) {
                        int edgeX = xSide ? x : x + offset;
                        int edgeZ = xSide ? z + offset : z;
                        int neighbor = neighborHeight(surface, edgeX, edgeZ, w, d, s);
                        if (neighbor >= h) {
                            continue;
                        }
                        int end = Math.min(offset + step, span);
                        float edgeX1 = xSide ? fx1 : x + end;
                        float edgeZ1 = xSide ? z + end : fz1;
                        float tone = (xSide ? VoxelStyle.SIDE_X : VoxelStyle.SIDE_Z) * sun;
                        int color = VoxelStyle.ofRgb(baseRgb, tone);
                        builder.wall(x, z, wallFace(s, edgeX, edgeZ, edgeX1, edgeZ1, h, neighbor),
                                color, centerX, centerZ, hash);
                        counters.walls++;
                        if (fine && outsideFine) {
                            // 细层边界再往下多拉一截侧裙，把细/粗落差整个遮住。
                            int skirt = VoxelStyle.of(base, VoxelStyle.SKIRT * sun);
                            builder.quad(x, z, wallFace(s, x, z, fx1, fz1, neighbor, neighbor - SKIRT_DEPTH),
                                    skirt, skirt, skirt, skirt, centerX, centerZ, hash);
                            counters.walls++;
                            counters.skirts++;
                        }
                    }
                }

            }
        }
    }

    /** 细层这一格是否整格落在细层窗口里。 */
    private static boolean fineCovers(VoxelSurface surface, int x, int z) {
        int cell = surface.lod();
        return x + cell <= surface.fineX1() && z + cell <= surface.fineZ1();
    }

    private static boolean fullyInsideFine(VoxelSurface surface, int x, int z, int w, int d) {
        return x >= surface.fineX0() && x + w <= surface.fineX1()
                && z >= surface.fineZ0() && z + d <= surface.fineZ1();
    }

    /** 粗格接细层时，同一条边按相邻细格的宽度各自落底。 */
    private static int wallStep(VoxelSurface surface, boolean fine, boolean outsideFine, int span) {
        return !fine && !outsideFine ? surface.lod() : span;
    }

    /** 这一侧的第一个邻居是否落在细层窗口外。 */
    private static boolean onFineBoundary(VoxelSurface surface, int x, int z, int w, int d, int side) {
        return !surface.inFine(neighborX(x, w, side), neighborZ(z, d, side));
    }

    private static int neighborX(int x, int w, int side) {
        return side == SIDE_X_POS ? x + w : side == SIDE_X_NEG ? x - 1 : x;
    }

    private static int neighborZ(int z, int d, int side) {
        return switch (side) {
            case SIDE_X_POS, SIDE_X_NEG -> z;
            case SIDE_Z_POS -> z + d;
            default -> z - 1;
        };
    }

    /** 水平顶面，法线 +Y。 */
    public static float[] topFace(float x, float y, float z, float x1, float z1) {
        return new float[]{
                x, y, z,
                x, y, z1,
                x1, y, z1,
                x1, y, z
        };
    }

    /**
     * 侧壁四边形。顶点顺序让 {@code cross(v1-v0, v2-v0)} 指向外侧，G27 靠这个判方向。
     *
     * @param side 0=+X、1=-X、2=+Z、3=-Z
     */
    public static float[] wallFace(int side, float x, float z, float x1, float z1, float top, float bottom) {
        return switch (side) {
            case SIDE_X_POS -> new float[]{x1, top, z, x1, top, z1, x1, bottom, z1, x1, bottom, z};
            case SIDE_X_NEG -> new float[]{x, top, z1, x, top, z, x, bottom, z, x, bottom, z1};
            case SIDE_Z_POS -> new float[]{x1, top, z1, x, top, z1, x, bottom, z1, x1, bottom, z1};
            default -> new float[]{x, top, z, x1, top, z, x1, bottom, z, x, bottom, z};
        };
    }

    /** 侧壁的外法线（G27 用）。 */
    public static float[] wallNormal(int side) {
        return switch (side) {
            case SIDE_X_POS -> new float[]{1.0f, 0.0f, 0.0f};
            case SIDE_X_NEG -> new float[]{-1.0f, 0.0f, 0.0f};
            case SIDE_Z_POS -> new float[]{0.0f, 0.0f, 1.0f};
            default -> new float[]{0.0f, 0.0f, -1.0f};
        };
    }

    /**
     * 棋盘外围的一圈岩壁（seaLevel 往下 24 格，分三段亮度）与向内收缩的三层底锥台阶。
     * 全部是竖直面 + 水平台面，没有斜面。
     */
    private static void buildSolidSkirt(VoxelMeshBuilder builder, VoxelSurface surface) {
        int size = surface.size();
        int seaLevel = surface.seaLevel();
        int step = 8;
        float bandHeight = WALL_DEPTH / 3.0f;
        // 三段亮度都落在 [0.62,1.61] 里，像素着色器的三档面光才分得开。
        float[] bandShade = {1.15f, 0.98f, 0.84f};

        for (int i = 0; i < size; i += step) {
            int w = Math.min(step, size - i);
            float top = seaLevel + 1.0f;
            for (int s = 0; s < 4; s++) {
                float y = top;
                for (int band = 0; band < 3; band++) {
                    int color = VoxelStyle.of(TerrainPalette.ROCK, bandShade[band]);
                    builder.solidQuad(borderWall(s, i, w, size, y, y - bandHeight),
                            color, color, color, color);
                    y -= bandHeight;
                }
            }
        }

        float baseY = seaLevel + 1.0f - WALL_DEPTH;
        float[] ringInset = {0.0f, size / 8.0f, size / 4.0f, size * 3.0f / 8.0f};
        float[] ringY = {baseY, baseY - 8.0f, baseY - 18.0f, baseY - 28.0f};
        float[] ringShade = {1.02f, 0.90f, 0.78f, 0.66f};
        for (int r = 0; r < ringY.length - 1; r++) {
            float lo0 = ringInset[r];
            float hi0 = size - ringInset[r];
            float lo1 = ringInset[r + 1];
            float hi1 = size - ringInset[r + 1];
            float yTop = ringY[r];
            float yBot = ringY[r + 1];
            int wallColor = VoxelStyle.of(TerrainPalette.ROCK, ringShade[r]);
            int floorColor = VoxelStyle.of(TerrainPalette.ROCK, ringShade[r + 1]);
            for (int s = 0; s < 4; s++) {
                builder.solidQuad(ringWall(s, lo0, hi0, yTop, yBot), wallColor, wallColor, wallColor, wallColor);
                builder.solidQuad(ringFloor(s, lo0, hi0, lo1, hi1, yBot), floorColor, floorColor, floorColor, floorColor);
            }
        }
        float cap = ringInset[ringInset.length - 1];
        int capColor = VoxelStyle.of(TerrainPalette.ROCK, ringShade[ringShade.length - 1]);
        builder.solidQuad(topFace(cap, ringY[ringY.length - 1], cap, size - cap, size - cap),
                capColor, capColor, capColor, capColor);
    }

    /** 棋盘某一段在某一侧的竖直岩壁。 */
    private static float[] borderWall(int side, int i, int w, int size, float top, float bottom) {
        return switch (side) {
            case SIDE_X_POS -> wallFace(SIDE_X_POS, i, 0, size, i + w, top, bottom);
            case SIDE_X_NEG -> wallFace(SIDE_X_NEG, 0, i, 0, i + w, top, bottom);
            case SIDE_Z_POS -> wallFace(SIDE_Z_POS, i, 0, i + w, size, top, bottom);
            default -> wallFace(SIDE_Z_NEG, i, 0, i + w, 0, top, bottom);
        };
    }

    /** 底锥某一侧向内收的竖直台阶面。 */
    private static float[] ringWall(int side, float lo, float hi, float top, float bottom) {
        return switch (side) {
            case SIDE_X_POS -> new float[]{hi, top, lo, hi, top, hi, hi, bottom, hi, hi, bottom, lo};
            case SIDE_X_NEG -> new float[]{lo, top, hi, lo, top, lo, lo, bottom, lo, lo, bottom, hi};
            case SIDE_Z_POS -> new float[]{hi, top, hi, lo, top, hi, lo, bottom, hi, hi, bottom, hi};
            default -> new float[]{lo, top, lo, hi, top, lo, hi, bottom, lo, lo, bottom, lo};
        };
    }

    /** 底锥某一侧的水平台阶面。 */
    private static float[] ringFloor(int side, float lo, float hi, float lo1, float hi1, float y) {
        return switch (side) {
            case SIDE_X_POS -> topFace(hi1, y, lo, hi, hi1);
            case SIDE_X_NEG -> topFace(lo, y, lo, lo1, hi);
            case SIDE_Z_POS -> topFace(lo, y, hi1, hi, hi);
            default -> topFace(lo, y, lo, hi, lo1);
        };
    }

    private static final class Counters {
        int cells;
        int tops;
        int walls;
        int skirts;
        int water;
    }
}
