package com.yumo233.worldbox.client.ui;

import java.util.List;

import com.yumo233.worldbox.far.FarGeometry;
import com.yumo233.worldbox.net.SimSnapshot;

/**
 * 疆域的「按格宣称」图（纯 Java，几何在 CPU 上算好再交给显卡）。
 *
 * <p>原版观感的核心是疆域一格一格宣称出来、边界沿海岸线和山脊走、同色区能看出一块一块的方格质感。
 * 这里就是那个算法，逐条对应工单：</p>
 *
 * <ul>
 *   <li>采样格 {@link #CELL} = 2 格；1024 棋盘即 512×512 个采样格（一格一格的小方块像素云）。</li>
 *   <li>每个采样格在所有城里找平面最近的一座；距离 ≤ 那座的疆域半径（再乘一层外缘噪声）才归它所属王国，
 *       否则是无主荒野、不染色。⇒ 两城之间沿垂直平分线分割，三城交界自然成三角。</li>
 *   <li>地表高度 ≤ 海平面 → 不宣称（海岸线成为天然边界）。</li>
 *   <li>陡坡阻断：从该格走向最近城，按 4 格步长采样，任一步高差 &gt; {@link #STEEP_STEP} → 不宣称（山脊当边界）。</li>
 *   <li>外缘噪声：半径阈值 × (1 + value-noise)，种子 = polityId，约每 8 格一个起伏，幅度 ±{@link #NOISE_AMPLITUDE}。</li>
 *   <li>每格一个贴地四边形，四角高度取高度图、整体抬 {@link #LIFT} 格；填充色 = 王国色、alpha 0.30，
 *       再叠 ±4% 亮度微扰（{@link #fillColor}）。原版看到的深浅不一其实是透明覆盖层跟底下地形混色，
 *       不是状态区分，所以这里只有一档颜色。</li>
 *   <li>相邻格归属不同（含「归属 A vs 无主」）时，在各自一侧画一条 {@link #BORDER_WIDTH} 格宽的提亮窄条。</li>
 *   <li>{@link Mode#OUTLINE} 只产边界窄条、不填内部格 —— 相机拉到最远视图时用它，省顶点也少闪烁。</li>
 * </ul>
 *
 * <p>顶点格式跟 {@link FarGeometry} 一致：颜色 {@code 0xAABBGGRR}，每四边形 4 个顶点下标。</p>
 */
public final class TerritoryClaim {

    /** 采样格边长（方块）。1024 棋盘 → 512×512 采样格。 */
    public static final int CELL = 2;
    /** 填充四边形整体离地多少格（防 z-fighting）。 */
    public static final float LIFT = 0.08F;
    /** 边界窄条再高一点，免得和填充面 z-fighting。 */
    public static final float BORDER_LIFT = 0.10F;
    /**
     * 填充 alpha：0.30 → 77。
     *
     * <p>原版蒸汽-08 王国染色占 6.6% 像素，见 {@code docs/reports/worldbox-visuals-research.md}
     * §7 P1-1；浓度先沿用 0.30，等实测再调。</p>
     */
    public static final int ALPHA = 77;
    /**
     * 艺术路径（俯瞰段，叠在量化之后）的填充 alpha：140 → 0.55。
     *
     * <p>0.30 在俯瞰段「到屏幕了但认不出是哪国的地」（监工 2026-12-06 判读）：量化基色本身
     * 就有明暗抖动，30% 王国色混进去只剩一层灰调。俯瞰是远看分国，加浓到 0.55 才能一眼分色；
     * 近景段不跟着加浓（{@link #ALPHA} 不动），近看要真实。</p>
     */
    public static final int ART_ALPHA = 140;
    /** 边界 alpha：0.75 → 190（原版边界是浅色窄带，不能像 0.55 那样糊在填充里）。 */
    public static final int BORDER_ALPHA = 190;
    /** 边界窄条宽度（格）：0.6 太细，原版是浅色窄带，1.4 格在 art RT 里刚好可读。 */
    public static final float BORDER_WIDTH = 1.4F;
    /** 边界色与白混合的比例（报告 §7 P1-1：原版边界是浅色窄带，不是纯白细线）。 */
    public static final float BORDER_WHITE_MIX = 0.55F;
    /** 混白之后再乘的提亮系数。 */
    public static final float BORDER_BRIGHTEN = 1.35F;
    /**
     * 边界单通道上限。
     *
     * <p>工单写的是「clamp 到 255」，但夹到 255 会让饱和王国色的某个通道顶成纯白 ——
     * {@code 0xFF3366CC} 的蓝通道混白 0.55 再 ×1.35 ≈ 313，直接违反「不许纯白细线」。
     * 这里留 5 级 headroom 取 250：提亮效果肉眼一样，却保证 {@code max(r,g,b) < 255}。</p>
     */
    public static final int BORDER_CHANNEL_CEIL = 250;
    /** 「无主荒野」的归属值。 */
    public static final int UNCLAIMED = 0;
    /** 陡坡阈值（格）：从该格走向最近城，任一步高差超过它就阻断宣称。 */
    public static final int STEEP_STEP = 3;
    /** 高度未知时的兜底高度（M3 城市建造器把平地钉在 100）。 */
    public static final int FALLBACK_Y = 100;
    /** 外缘噪声的晶格间距（采样格数）：4 × 2 格 = 8 方块一个起伏。 */
    public static final int NOISE_LATTICE = 4;
    /** 外缘噪声幅度（±18%）。 */
    public static final float NOISE_AMPLITUDE = 0.18F;
    /** 每格亮度微扰幅度（±4%）。 */
    public static final float JITTER_AMPLITUDE = 0.04F;

    /** 出几何的两种画法。 */
    public enum Mode {
        /** 一格一个填充四边形 + 边界窄条（默认，近景）。 */
        FILL,
        /** 只画外轮廓与王国边界，不填内部格（最远视图，省顶点、抗闪烁）。 */
        OUTLINE
    }

    /** 高度查询（客户端接高度图，测试里给个常量）。未知返回负数。 */
    public interface Height {
        int surfaceY(int x, int z);
    }

    private final int gridWidth;
    private final int gridHeight;
    private final int size;
    private final int[] owners;
    private final int[] fills;
    private final int[] baseColors;
    private final int claimedCells;
    private final Height height;

    private FarGeometry fillGeometry;
    private FarGeometry artFillGeometry;
    private FarGeometry outlineGeometry;

    private TerritoryClaim(int gridWidth, int gridHeight, int size, int[] owners, int[] fills,
                           int[] baseColors, int claimedCells, Height height) {
        this.gridWidth = gridWidth;
        this.gridHeight = gridHeight;
        this.size = size;
        this.owners = owners;
        this.fills = fills;
        this.baseColors = baseColors;
        this.claimedCells = claimedCells;
        this.height = height;
    }

    // ------------------------------------------------------------------ 构建

    /** 按快照里的城宣称整张图（只算归属与颜色，几何按需生成）。 */
    public static TerritoryClaim build(SimSnapshot snapshot, Height height, int size, int seaLevel) {
        int grid = size <= 0 ? 0 : (size + CELL - 1) / CELL;
        int[] owners = new int[grid * grid];
        int[] fills = new int[grid * grid];
        int[] baseColors = new int[grid * grid];
        if (snapshot == null || height == null || grid <= 0) {
            return new TerritoryClaim(grid, grid, size, owners, fills, baseColors, 0, height);
        }

        List<SimSnapshot.CityInfo> cities = snapshot.cities();
        int count = cities.size();
        int[] cityX = new int[count];
        int[] cityZ = new int[count];
        int[] radius = new int[count];
        int[] polity = new int[count];
        for (int i = 0; i < count; i++) {
            SimSnapshot.CityInfo city = cities.get(i);
            cityX[i] = city.x();
            cityZ[i] = city.z();
            radius[i] = city.territoryRadius();
            polity[i] = city.polityId();
        }

        int claimed = 0;
        for (int gz = 0; gz < grid; gz++) {
            for (int gx = 0; gx < grid; gx++) {
                int idx = gz * grid + gx;
                int blockX = gx * CELL + CELL / 2;
                int blockZ = gz * CELL + CELL / 2;

                int best = -1;
                double bestDistance2 = Double.MAX_VALUE;
                for (int i = 0; i < count; i++) {
                    double dx = blockX - cityX[i];
                    double dz = blockZ - cityZ[i];
                    double distance2 = dx * dx + dz * dz;
                    if (distance2 < bestDistance2) {
                        bestDistance2 = distance2;
                        best = i;
                    }
                }
                if (best < 0 || radius[best] <= 0) {
                    continue;
                }

                int surface = height.surfaceY(blockX, blockZ);
                if (surface < 0 || surface <= seaLevel) {
                    continue;
                }

                double limit = radius[best] * (1.0
                        + NOISE_AMPLITUDE * valueNoise(gx, gz, polity[best]));
                if (bestDistance2 > limit * limit) {
                    continue;
                }
                if (blockedByRidge(cityX[best], cityZ[best], blockX, blockZ, surface, height)) {
                    continue;
                }

                int polityId = polity[best];
                int argb = snapshot.polityColor(polityId);
                owners[idx] = polityId;
                baseColors[idx] = argb;
                fills[idx] = fillColor(argb, gx, gz, polityId);
                claimed++;
            }
        }

        return new TerritoryClaim(grid, grid, size, owners, fills, baseColors, claimed, height);
    }

    /** 该格到最近城之间有没有一道翻不过去的山脊（按 4 格步长走一遍）。 */
    static boolean blockedByRidge(int cityX, int cityZ, int blockX, int blockZ, int startY, Height height) {
        double dx = cityX - blockX;
        double dz = cityZ - blockZ;
        double distance = Math.sqrt(dx * dx + dz * dz);
        int steps = (int) Math.ceil(distance / 4.0);
        if (steps <= 0) {
            return false;
        }
        int previous = startY;
        for (int i = 1; i <= steps; i++) {
            double t = (double) i / steps;
            int x = (int) Math.round(blockX + dx * t);
            int z = (int) Math.round(blockZ + dz * t);
            int y = height.surfaceY(x, z);
            if (y < 0) {
                return false; // 没高度图就别乱阻断
            }
            if (Math.abs(y - previous) > STEEP_STEP) {
                return true;
            }
            previous = y;
        }
        return false;
    }

    // ------------------------------------------------------------------ 颜色

    /** 把 ARGB 主色换成 {@link FarGeometry} 要的 {@code 0xAABBGGRR}，alpha 由调用方给。 */
    public static int packColor(int argb, int alpha) {
        int red = (argb >> 16) & 0xFF;
        int green = (argb >> 8) & 0xFF;
        int blue = argb & 0xFF;
        return ((alpha & 0xFF) << 24) | (blue << 16) | (green << 8) | red;
    }

    /** 填充色：王国色 × ±4% 抖动，alpha {@link #ALPHA}（近景），返回 {@code 0xAABBGGRR}。 */
    static int fillColor(int argb, int cellX, int cellZ, int polityId) {
        return fillColor(argb, cellX, cellZ, polityId, ALPHA);
    }

    /** 填充色，alpha 由调用方给（近景 {@link #ALPHA} / 俯瞰 {@link #ART_ALPHA}），抖动源不变。 */
    static int fillColor(int argb, int cellX, int cellZ, int polityId, int alpha) {
        float jitter = 1.0F + jitterStep(cellX, cellZ, polityId) * JITTER_AMPLITUDE / 4.0F;
        int red = clampChannel(((argb >> 16) & 0xFF) * jitter);
        int green = clampChannel(((argb >> 8) & 0xFF) * jitter);
        int blue = clampChannel((argb & 0xFF) * jitter);
        return (alpha << 24) | (blue << 16) | (green << 8) | red;
    }

    /**
     * 边界条颜色：王国色与白按 {@link #BORDER_WHITE_MIX} 混、再乘 {@link #BORDER_BRIGHTEN}，
     * 每通道夹到 {@link #BORDER_CHANNEL_CEIL}（不是 255，见该常量注释），alpha 0.75。
     *
     * <p>每格 ±4% 亮度抖动沿用 {@link #jitterStep}，不另写一份 —— 抖动源和填充完全一致，
     * 同一个格子的填充与边界永远一起亮一起暗。</p>
     */
    static int borderColor(int argb, int cellX, int cellZ, int polityId) {
        float factor = BORDER_BRIGHTEN * (1.0F + jitterStep(cellX, cellZ, polityId) * JITTER_AMPLITUDE / 4.0F);
        int red = clampBorderChannel(whiteMix((argb >> 16) & 0xFF) * factor);
        int green = clampBorderChannel(whiteMix((argb >> 8) & 0xFF) * factor);
        int blue = clampBorderChannel(whiteMix(argb & 0xFF) * factor);
        return (BORDER_ALPHA << 24) | (blue << 16) | (green << 8) | red;
    }

    /** 单通道与白按 {@link #BORDER_WHITE_MIX} 混。 */
    private static float whiteMix(int channel) {
        return channel * (1.0F - BORDER_WHITE_MIX) + 255.0F * BORDER_WHITE_MIX;
    }

    /** 边界通道夹取：下限 1（永不为黑）、上限 {@link #BORDER_CHANNEL_CEIL}（永不纯白）。 */
    private static int clampBorderChannel(float value) {
        int rounded = Math.round(value);
        return Math.max(1, Math.min(BORDER_CHANNEL_CEIL, rounded));
    }

    private static int clampChannel(float value) {
        int rounded = Math.round(value);
        return Math.max(0, Math.min(255, rounded));
    }

    /**
     * 确定性亮度台阶 {@code -4..4}（对应 ±4%）。
     *
     * <p>抖动源就是工单写的 {@code (cellX * 31 + cellZ * 17 + polityId)}，不用随机数 ——
     * 同一份快照重算出来的颜色必须一模一样，否则每次重建都闪一下。</p>
     */
    public static int jitterStep(int cellX, int cellZ, int polityId) {
        int h = cellX * 31 + cellZ * 17 + polityId;
        h ^= h >>> 15;
        h *= 0x2545F491;
        h ^= h >>> 13;
        return Math.floorMod(h, 9) - 4;
    }

    // ------------------------------------------------------------------ 外缘噪声

    /**
     * 值噪声，返回 {@code [-1, 1]}。晶格间距 {@link #NOISE_LATTICE} 个采样格，
     * 种子 = 王国 id —— 同一王国的外缘起伏形状固定，重算不会跳。
     */
    public static float valueNoise(int cellX, int cellZ, int seed) {
        float fx = (float) cellX / NOISE_LATTICE;
        float fz = (float) cellZ / NOISE_LATTICE;
        int x0 = (int) Math.floor(fx);
        int z0 = (int) Math.floor(fz);
        float tx = smoothstep(fx - x0);
        float tz = smoothstep(fz - z0);
        float v00 = latticeValue(x0, z0, seed);
        float v10 = latticeValue(x0 + 1, z0, seed);
        float v01 = latticeValue(x0, z0 + 1, seed);
        float v11 = latticeValue(x0 + 1, z0 + 1, seed);
        float low = v00 + (v10 - v00) * tx;
        float high = v01 + (v11 - v01) * tx;
        return low + (high - low) * tz;
    }

    private static float smoothstep(float t) {
        return t * t * (3.0F - 2.0F * t);
    }

    private static float latticeValue(int x, int z, int seed) {
        long h = seed * 0x9E3779B97F4A7C15L;
        h ^= (long) x * 0xC2B2AE3D27D4EB4FL;
        h ^= (long) z * 0x165667B19E3779F9L;
        h ^= h >>> 29;
        h *= 0xBF58476D1CE4E5B9L;
        h ^= h >>> 32;
        return ((h >>> 40) / 8388608.0F) - 1.0F;
    }

    // ------------------------------------------------------------------ 几何

    /** 填充版几何（首次调用时算，之后复用）：近景老路径用它，alpha {@link #ALPHA}。 */
    public FarGeometry geometry() {
        if (this.fillGeometry == null) {
            this.fillGeometry = buildGeometry(Mode.FILL, ALPHA);
        }
        return this.fillGeometry;
    }

    /**
     * 填充版几何，填充 alpha 换成 {@link #ART_ALPHA}：只给艺术路径（俯瞰段，量化之后合成）用。
     *
     * <p>两份几何分开缓存：近景/俯瞰切换时不用每帧重建，代价是每份约 2 MB。</p>
     */
    public FarGeometry artGeometry() {
        if (this.artFillGeometry == null) {
            this.artFillGeometry = buildGeometry(Mode.FILL, ART_ALPHA);
        }
        return this.artFillGeometry;
    }

    /** 只画边界版几何（首次调用时算，之后复用）。 */
    public FarGeometry outlineGeometry() {
        if (this.outlineGeometry == null) {
            this.outlineGeometry = buildGeometry(Mode.OUTLINE, ALPHA);
        }
        return this.outlineGeometry;
    }

    /** 按指定画法生成几何（填充一律用近景的 {@link #ALPHA}）。 */
    public FarGeometry buildGeometry(Mode mode) {
        return buildGeometry(mode, ALPHA);
    }

    /** 按指定画法生成几何，填充 alpha 由调用方给（近景 {@link #ALPHA} / 俯瞰 {@link #ART_ALPHA}）。 */
    public FarGeometry buildGeometry(Mode mode, int fillAlpha) {
        int grid = this.gridWidth;
        if (grid <= 0) {
            return empty();
        }
        // 顶点高度：先把 (grid+1)² 个角的高度采一遍，格子共用角、不会裂缝
        int cornerSide = grid + 1;
        int[] corners = new int[cornerSide * cornerSide];
        for (int cz = 0; cz < cornerSide; cz++) {
            for (int cx = 0; cx < cornerSide; cx++) {
                int blockX = Math.min(cx * CELL, this.size - 1);
                int blockZ = Math.min(cz * CELL, this.size - 1);
                int y = this.heightAt(blockX, blockZ);
                corners[cz * cornerSide + cx] = y < 0 ? FALLBACK_Y : y;
            }
        }

        boolean fill = mode == Mode.FILL;
        Builder out = new Builder(fill ? Math.max(1024, this.claimedCells) : Math.max(1024, this.claimedCells / 6));
        for (int gz = 0; gz < grid; gz++) {
            for (int gx = 0; gx < grid; gx++) {
                int idx = gz * grid + gx;
                int polityId = this.owners[idx];
                if (polityId == UNCLAIMED) {
                    continue;
                }
                float x0 = gx * CELL;
                float z0 = gz * CELL;
                float x1 = Math.min(this.size, x0 + CELL);
                float z1 = Math.min(this.size, z0 + CELL);
                int y00 = corners[gz * cornerSide + gx];
                int y10 = corners[gz * cornerSide + gx + 1];
                int y11 = corners[(gz + 1) * cornerSide + gx + 1];
                int y01 = corners[(gz + 1) * cornerSide + gx];

                if (fill) {
                    int color = fillAlpha == ALPHA ? this.fills[idx]
                            : fillColor(this.baseColors[idx], gx, gz, polityId, fillAlpha);
                    int a = out.vertex(x0, y00 + LIFT, z0, color);
                    int b = out.vertex(x1, y10 + LIFT, z0, color);
                    int c = out.vertex(x1, y11 + LIFT, z1, color);
                    int d = out.vertex(x0, y01 + LIFT, z1, color);
                    out.quad(a, b, c, d);
                }

                // 边界描边：右边、下边各看一次邻居，归属不同就在自己这一侧画窄条
                int argb = this.baseColors[idx];
                if (gx + 1 < grid && neighborOwner(gx + 1, gz) != polityId) {
                    int border = borderColor(argb, gx, gz, polityId);
                    out.quad(
                            out.vertex(x1 - BORDER_WIDTH, y10 + BORDER_LIFT, z0, border),
                            out.vertex(x1, y10 + BORDER_LIFT, z0, border),
                            out.vertex(x1, y11 + BORDER_LIFT, z1, border),
                            out.vertex(x1 - BORDER_WIDTH, y11 + BORDER_LIFT, z1, border));
                }
                if (gz + 1 < grid && neighborOwner(gx, gz + 1) != polityId) {
                    int border = borderColor(argb, gx, gz, polityId);
                    out.quad(
                            out.vertex(x0, y01 + BORDER_LIFT, z1 - BORDER_WIDTH, border),
                            out.vertex(x1, y11 + BORDER_LIFT, z1 - BORDER_WIDTH, border),
                            out.vertex(x1, y11 + BORDER_LIFT, z1, border),
                            out.vertex(x0, y01 + BORDER_LIFT, z1, border));
                }
            }
        }
        return out.toGeometry();
    }

    /** 采角高用。 */
    private int heightAt(int x, int z) {
        return this.height == null ? -1 : this.height.surfaceY(x, z);
    }

    private int neighborOwner(int gx, int gz) {
        if (gx < 0 || gz < 0 || gx >= this.gridWidth || gz >= this.gridHeight) {
            return UNCLAIMED;
        }
        return this.owners[gz * this.gridWidth + gx];
    }

    private static FarGeometry empty() {
        return new FarGeometry(new float[0], new int[0], new int[0]);
    }

    // ------------------------------------------------------------------ 查询（测试 / 门禁用）

    /** 采样格列数（= 行数）。 */
    public int gridWidth() {
        return this.gridWidth;
    }

    public int gridHeight() {
        return this.gridHeight;
    }

    /** 该采样格归属的王国 id，{@link #UNCLAIMED} 表示无主。越界也算无主。 */
    public int ownerAt(int cellX, int cellZ) {
        if (cellX < 0 || cellZ < 0 || cellX >= this.gridWidth || cellZ >= this.gridHeight) {
            return UNCLAIMED;
        }
        return this.owners[cellZ * this.gridWidth + cellX];
    }

    /**
     * 逐格填充的城数上限：超过就只画轮廓（老路径与艺术路径共用这一条）。
     *
     * <p>32 → 64 是 2026-12-06 返工时放的：实测世界常态 42 座城，卡在 32 会把填充整体降级。</p>
     */
    public static final int FILL_MAX_CITIES = 64;

    /**
     * 逐格填充的采样格预算：超过就只画轮廓。城数只是粗筛，真正吃内存的是采样格数
     * （每格 4 顶点 × 28 字节；20 城实测 2.7 万四边形 ≈ 3 MB，6.4 万格约 22 MB）。
     */
    public static final int FILL_MAX_CELLS = 64_000;

    /** 城数超上限就降轮廓。 */
    public static boolean cityBudgetExceeded(int cityCount) {
        return cityCount > FILL_MAX_CITIES;
    }

    /** 采样格超预算就降轮廓（防 OOM 的真开关）。 */
    public static boolean fillBudgetExceeded(int claimedCells) {
        return claimedCells > FILL_MAX_CELLS;
    }

    /** 该采样格的填充色（{@code 0xAABBGGRR}），无主返回 0。 */
    public int fillColorAt(int cellX, int cellZ) {
        if (cellX < 0 || cellZ < 0 || cellX >= this.gridWidth || cellZ >= this.gridHeight) {
            return 0;
        }
        return this.fills[cellZ * this.gridWidth + cellX];
    }

    /** 被宣称的采样格数。 */
    public int claimedCells() {
        return this.claimedCells;
    }

    // ------------------------------------------------------------------ 攒顶点

    private static final class Builder {
        private float[] positions;
        private int[] colors;
        private int[] quadVerts;
        private int vertices;
        private int quads;

        Builder(int quadHint) {
            int vertexHint = Math.max(1024, quadHint * 4);
            this.positions = new float[vertexHint * 3];
            this.colors = new int[vertexHint];
            this.quadVerts = new int[Math.max(1024, quadHint) * 4];
        }

        int vertex(float x, float y, float z, int color) {
            if ((this.vertices + 1) * 3 > this.positions.length) {
                this.positions = java.util.Arrays.copyOf(this.positions, this.positions.length * 2);
                this.colors = java.util.Arrays.copyOf(this.colors, this.colors.length * 2);
            }
            this.positions[this.vertices * 3] = x;
            this.positions[this.vertices * 3 + 1] = y;
            this.positions[this.vertices * 3 + 2] = z;
            this.colors[this.vertices] = color;
            return this.vertices++;
        }

        void quad(int a, int b, int c, int d) {
            if ((this.quads + 1) * 4 > this.quadVerts.length) {
                this.quadVerts = java.util.Arrays.copyOf(this.quadVerts, this.quadVerts.length * 2);
            }
            this.quadVerts[this.quads * 4] = a;
            this.quadVerts[this.quads * 4 + 1] = b;
            this.quadVerts[this.quads * 4 + 2] = c;
            this.quadVerts[this.quads * 4 + 3] = d;
            this.quads++;
        }

        FarGeometry toGeometry() {
            return new FarGeometry(
                    java.util.Arrays.copyOf(this.positions, this.vertices * 3),
                    java.util.Arrays.copyOf(this.colors, this.vertices),
                    java.util.Arrays.copyOf(this.quadVerts, this.quads * 4));
        }
    }
}
