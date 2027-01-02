package com.yumo233.worldbox.client.ui;

import java.util.List;

import com.yumo233.worldbox.far.FarGeometry;
import com.yumo233.worldbox.net.SimSnapshot;

/**
 * 疆域的「按块宣称」图（纯 Java，几何在 CPU 上算好再交给显卡）。
 *
 * <p>原版观感的核心是疆域一大块一大块宣称出来、边界沿海岸线和山脊走、同色区是一整块纯色方块。
 * 这里就是那个算法，逐条对应工单 Item 166：</p>
 *
 * <ul>
 *   <li>量化块 {@link #TERRITORY_QUANTUM} = 4 格；1024 棋盘即 256×256 个块，每块一个纯色四边形。
 *       块内先用 {@link #SAMPLE} = 2 格的细分格判归属（最近城 + 半径噪声 + 海平面 + 山脊），再对
 *       2×2 个细分格取<b>众数</b>——不用平均值，避免两种颜色混成一个中间色；平局按块中心那格算。</li>
 *   <li>再过一遍 3×3 众数滤波，压掉孤立跳变的单块。</li>
 *   <li>从棋盘边缘泛洪：填不到的封闭未宣称区（山脊圈出来的孤洞）并入周围王国。</li>
 *   <li>每个采样格在所有城里找平面最近的一座；距离 ≤ 那座的疆域半径（再乘一层外缘噪声）才归它所属王国，
 *       否则是无主荒野、不染色。⇒ 两城之间沿垂直平分线分割，三城交界自然成三角。</li>
 *   <li>地表高度 ≤ 海平面 → 不宣称（海岸线成为天然边界）。</li>
 *   <li>陡坡阻断：从该格走向最近城，按 4 格步长采样，任一步高差 &gt; {@link #STEEP_STEP} → 不宣称（山脊当边界）。</li>
 *   <li>外缘噪声：半径阈值 × (1 + value-noise)，种子 = polityId，约每 8 格一个起伏，幅度 ±{@link #NOISE_AMPLITUDE}。</li>
 *   <li>填充色 = 王国色单色（不再逐格抖动），alpha 近景 {@link #ALPHA} / 俯瞰 {@link #ART_ALPHA}。
 *       颜色由 {@link MapLayerColors} 按图层给（Item 218）：默认档就是王国色，
 *       切到联盟 / 战争图层时同一个 {@code argb} 换成联盟色 / 战争色，填充与边界一起跟着换。</li>
 *   <li>边界完整闭合、内外两层：贴边一层压暗（{@link #borderColorOuter}），靠内一层提亮
 *       （{@link #borderColorInner}）——单方向在浅色/深色地形上总有一头看不见，必须两层互补。
 *       近景 3D 只画一层，改用「王国色压暗」({@link #borderColorNear})：既分得清国界归属，
 *       又不至于在草地上糊掉。</li>
 *   <li>同色行的相邻块高度一致时合并成一个四边形（{@link #buildGeometry}），像素外观不变、顶点少一个量级。</li>
 *   <li>{@link Mode#OUTLINE} 只产边界、不填内部块 —— 最远视图与近景 3D 世界都用它。</li>
 * </ul>
 *
 * <p>顶点格式跟 {@link FarGeometry} 一致：颜色 {@code 0xAABBGGRR}，每四边形 4 个顶点下标。</p>
 */
public final class TerritoryClaim {

    /** 疆域量化粒度（方块）：一块 4×4 方块整块纯色（工单 Item 166 已定案）。 */
    public static final int TERRITORY_QUANTUM = 4;
    /** 采样格边长（方块）= 量化粒度。外部一律用这个常数换算「格 ↔ 世界坐标」。 */
    public static final int CELL = TERRITORY_QUANTUM;
    /** 量化前的细分采样格边长（方块）：海平面 / 山脊 / 最近城都按它判，再按块取众数。 */
    public static final int SAMPLE = 2;
    /** 一个量化块含几个细分格（每边）：{@link #CELL} / {@link #SAMPLE}。 */
    public static final int SAMPLES_PER_CELL = CELL / SAMPLE;
    /** 填充四边形整体离地多少格（防 z-fighting）。工单 Item 166 改法 4：0.08 → 0.25。 */
    public static final float LIFT = 0.25F;
    /** 边界窄条再高一点，免得和填充面 z-fighting。 */
    public static final float BORDER_LIFT = 0.30F;
    /**
     * 填充 alpha：0.30 → 77。
     *
     * <p>原版蒸汽-08 王国染色占 6.6% 像素，见 {@code docs/reports/visuals-research.md}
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
    /** 边界窄条<b>每一层</b>的宽度（格）：两层合计 2.8 格，在 4 格宽的量化块上刚好可读。 */
    public static final float BORDER_WIDTH = 1.4F;
    /** 边界默认画几层：2 = 内外双层（沙盘 / 俯瞰）；近景 3D 世界按原版只画 1 层。 */
    public static final int BORDER_LAYERS = 2;
    /** 玩家指向王国时，沿边界向王国内展开的宽度（方块）。 */
    private static final float HIGHLIGHT_WIDTH = 3.2F;
    /** 在王国原色上混入白色的比例。 */
    private static final float HIGHLIGHT_WHITE_MIX = 0.32F;
    private static final int HIGHLIGHT_ALPHA = 255;
    private static final float HIGHLIGHT_LIFT = BORDER_LIFT + 0.03F;
    /** 色盲辅助线型层抬高端（比边界窄条再高一点，防 z-fighting）。 */
    static final float AID_LIFT = BORDER_LIFT + 0.06F;
    /** 线型亮色（近白，灰度下与任何色块都拉开）；格式 0xAABBGGRR。 */
    static final int AID_LIGHT = (235 << 24) | (240 << 16) | (240 << 8) | 240;
    /** 线型暗色（近黑，双线用）；格式 0xAABBGGRR。 */
    static final int AID_DARK = (235 << 24) | (16 << 16) | (16 << 8) | 16;
    /** 内层（提亮）边界色与白混合的比例（报告 §7 P1-1：原版边界是浅色窄带，不是纯白细线）。 */
    public static final float BORDER_WHITE_MIX = 0.55F;
    /** 内层混白之后再乘的提亮系数。 */
    public static final float BORDER_BRIGHTEN = 1.35F;
    /** 外层（压暗）边界色与 {@link #BORDER_DARK_RGB} 混合的比例。 */
    public static final float BORDER_DARK_MIX = 0.5F;
    /** 外层压暗用的深灰（{@code 0x1E1E1E}）：接近黑但保留一点灰，压暗后仍看得出是王国色。 */
    public static final int BORDER_DARK_RGB = 0x1E1E1E;
    /**
     * 近景 3D 单层边界：王国色整体乘这个系数（压暗一档，仍保留原色相）。
     *
     * <p>近景只有一层，不能再靠「提亮层 + 压暗层」互补；也不能用提亮色——那样所有国家的线
     * 都是浅白，分不出国界归属（Item 166 回修）。压到 0.90 后压草地/沙/雪都还看得见，
     * 且与俯瞰填充色仍属同一色系（ΔE76 上限见 GATES.md G422）。</p>
     */
    public static final float BORDER_NEAR_DARKEN = 0.90F;
    /** 近景边界单通道下限：留 2 而不是 1，纯黑王国色压暗后仍能看出一点色。 */
    public static final int BORDER_NEAR_MIN_CHANNEL = 2;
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
    /** 外缘噪声的晶格间距（细分格数）：4 × 2 格 = 8 方块一个起伏。 */
    public static final int NOISE_LATTICE = 4;
    /** 外缘噪声幅度（±18%）。 */
    public static final float NOISE_AMPLITUDE = 0.18F;

    /** 出几何的两种画法。 */
    public enum Mode {
        /** 一块一个填充四边形 + 边界窄条（默认，沙盘 / 俯瞰）。 */
        FILL,
        /** 只画外轮廓与王国边界，不填内部块（最远视图、近景 3D 世界，省顶点、抗闪烁）。 */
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
    /** 每格的不依赖色相的线型（{@link ColorBlindAid.LineStyle#ordinal()}），0 = 无。 */
    private final int[] lineStyles;
    private final int claimedCells;
    private final Height height;

    private FarGeometry fillGeometry;
    private FarGeometry artFillGeometry;
    private FarGeometry outlineGeometry;

    private TerritoryClaim(int gridWidth, int gridHeight, int size, int[] owners, int[] fills,
                           int[] baseColors, int[] lineStyles, int claimedCells, Height height) {
        this.gridWidth = gridWidth;
        this.gridHeight = gridHeight;
        this.size = size;
        this.owners = owners;
        this.fills = fills;
        this.baseColors = baseColors;
        this.lineStyles = lineStyles;
        this.claimedCells = claimedCells;
        this.height = height;
    }

    // ------------------------------------------------------------------ 构建

    /** 按快照里的城宣称整张图（只算归属与颜色，几何按需生成）：王国色口径。 */
    public static TerritoryClaim build(SimSnapshot snapshot, Height height, int size, int seaLevel) {
        return build(snapshot, height, size, seaLevel, null);
    }

    /**
     * 按快照里的城宣称整张图，疆域色由 {@code colors} 定（Item 218 图层）。
     *
     * <p>{@code colors == null} 走王国色（改前的老口径），此时结果与四参版本逐格一致 ——
     * 「默认观感不许变」就是靠这一点保证的：填充色与边界色都从同一个 {@code argb} 派生，
     * 只要这里取到的是 {@code snapshot.polityColor(id)}，画出来就和加图层之前一模一样。</p>
     *
     * @param colors 图层取色表（{@link MapLayerColors#of}）；{@code null} = 王国色
     */
    public static TerritoryClaim build(SimSnapshot snapshot, Height height, int size, int seaLevel,
                                       MapLayerColors colors) {
        int grid = size <= 0 ? 0 : (size + CELL - 1) / CELL;
        int[] owners = new int[grid * grid];
        int[] fills = new int[grid * grid];
        int[] baseColors = new int[grid * grid];
        int[] lineStyles = new int[grid * grid];
        if (snapshot == null || height == null || grid <= 0) {
            return new TerritoryClaim(grid, grid, size, owners, fills, baseColors, lineStyles, 0, height);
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

        // 1) 细分层：还是老口径（2 格一格、最近城 + 噪声半径 + 海平面 + 山脊），只是不再直接出几何。
        int[] fine = sampleFine(cityX, cityZ, radius, polity, height, size, seaLevel);
        // 2) 量化：4 格一块，2×2 个细分格取众数（平局用块中心那格）。
        int[] tiles = quantize(fine, size, grid);
        // 3) 3×3 众数滤波：压掉孤立跳变。
        int[] smoothed = smooth3x3(tiles, grid);
        // 4) 泛洪填内部孤洞：棋盘边缘到不了的封闭未宣称区并入周围王国。
        int[] filled = fillInteriorHoles(smoothed, grid);

        int claimed = 0;
        for (int idx = 0; idx < filled.length; idx++) {
            int polityId = filled[idx];
            if (polityId == UNCLAIMED) {
                continue;
            }
            // 图层取色（Item 256）：这张表来自 MapLayerColors.groundColor 的同一出口，null = 王国色，与加图层之前的读数逐格一致。
            int argb = colors == null ? snapshot.polityColor(polityId) : colors.colorOf(polityId);
            owners[idx] = polityId;
            baseColors[idx] = argb;
            fills[idx] = fillColor(argb, ALPHA);
            lineStyles[idx] = ColorBlindAid.styleOf(polityId, snapshot).ordinal();
            claimed++;
        }
        return new TerritoryClaim(grid, grid, size, owners, fills, baseColors, lineStyles, claimed, height);
    }

    /**
     * 细分采样：每 {@link #SAMPLE} 格判一次归属，返回细分层归属（{@code grid×grid}，无主 = 0）。
     */
    private static int[] sampleFine(int[] cityX, int[] cityZ, int[] radius, int[] polity,
                                    Height height, int size, int seaLevel) {
        int fineGrid = (size + SAMPLE - 1) / SAMPLE;
        int[] fine = new int[fineGrid * fineGrid];
        int count = cityX.length;
        for (int fz = 0; fz < fineGrid; fz++) {
            for (int fx = 0; fx < fineGrid; fx++) {
                int blockX = fx * SAMPLE + SAMPLE / 2;
                int blockZ = fz * SAMPLE + SAMPLE / 2;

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
                        + NOISE_AMPLITUDE * valueNoise(fx, fz, polity[best]));
                if (bestDistance2 > limit * limit) {
                    continue;
                }
                if (blockedByRidge(cityX[best], cityZ[best], blockX, blockZ, surface, height)) {
                    continue;
                }
                fine[fz * fineGrid + fx] = polity[best];
            }
        }
        return fine;
    }

    /** 量化：每个 4 格块对 {@link #SAMPLES_PER_CELL}² 个细分格取众数（平局按块中心那格，再按编号小）。 */
    static int[] quantize(int[] fine, int size, int grid) {
        int fineGrid = (size + SAMPLE - 1) / SAMPLE;
        int[] tiles = new int[grid * grid];
        int[] candidates = new int[4];
        for (int gz = 0; gz < grid; gz++) {
            for (int gx = 0; gx < grid; gx++) {
                int n = 0;
                for (int sz = 0; sz < SAMPLES_PER_CELL; sz++) {
                    int fz = gz * SAMPLES_PER_CELL + sz;
                    if (fz >= fineGrid) {
                        continue;
                    }
                    for (int sx = 0; sx < SAMPLES_PER_CELL; sx++) {
                        int fx = gx * SAMPLES_PER_CELL + sx;
                        if (fx >= fineGrid) {
                            continue;
                        }
                        candidates[n++] = fine[fz * fineGrid + fx];
                    }
                }
                // 块中心那格（4g+2 → 细分格 2g+1）作平局裁决，等价于老版「中心格判据」。
                int centerFx = Math.min(fineGrid - 1, gx * SAMPLES_PER_CELL + SAMPLES_PER_CELL / 2);
                int centerFz = Math.min(fineGrid - 1, gz * SAMPLES_PER_CELL + SAMPLES_PER_CELL / 2);
                int center = centerFx >= 0 && centerFz >= 0 ? fine[centerFz * fineGrid + centerFx] : UNCLAIMED;
                tiles[gz * grid + gx] = modeOf(candidates, n, center);
            }
        }
        return tiles;
    }

    /** 3×3 众数滤波（只压孤立跳变；平局取编号小的，保证确定性）。 */
    static int[] smooth3x3(int[] tiles, int grid) {
        int[] out = new int[tiles.length];
        int[] candidates = new int[9];
        for (int gz = 0; gz < grid; gz++) {
            for (int gx = 0; gx < grid; gx++) {
                int n = 0;
                for (int dz = -1; dz <= 1; dz++) {
                    int z = gz + dz;
                    if (z < 0 || z >= grid) {
                        continue;
                    }
                    for (int dx = -1; dx <= 1; dx++) {
                        int x = gx + dx;
                        if (x < 0 || x >= grid) {
                            continue;
                        }
                        candidates[n++] = tiles[z * grid + x];
                    }
                }
                out[gz * grid + gx] = modeOf(candidates, n, tiles[gz * grid + gx]);
            }
        }
        return out;
    }

    /** 取众数；出现次数相同时优先 {@code tieBreak}，再优先编号小的。 */
    private static int modeOf(int[] values, int count, int tieBreak) {
        int best = UNCLAIMED;
        int bestCount = -1;
        boolean bestIsTieBreak = false;
        for (int i = 0; i < count; i++) {
            int value = values[i];
            int occurrences = 0;
            for (int j = 0; j < count; j++) {
                if (values[j] == value) {
                    occurrences++;
                }
            }
            boolean isTieBreak = value == tieBreak;
            if (occurrences > bestCount
                    || (occurrences == bestCount && isTieBreak && !bestIsTieBreak)
                    || (occurrences == bestCount && isTieBreak == bestIsTieBreak && value < best)) {
                best = value;
                bestCount = occurrences;
                bestIsTieBreak = isTieBreak;
            }
        }
        return best;
    }

    /**
     * 从棋盘四边泛洪标出「外部未宣称区」，剩下的封闭未宣称块（山脊圈出的孤洞）并入周围王国：
     * 取与该洞相邻边数最多的王国，平局取编号小的。
     */
    static int[] fillInteriorHoles(int[] tiles, int grid) {
        int total = grid * grid;
        int[] result = tiles.clone();
        boolean[] outside = new boolean[total];
        int[] queue = new int[total];

        int head = 0;
        int tail = 0;
        for (int g = 0; g < grid; g++) {
            tail = enqueue(result, outside, queue, tail, g);                       // 上边
            tail = enqueue(result, outside, queue, tail, (grid - 1) * grid + g);   // 下边
            tail = enqueue(result, outside, queue, tail, g * grid);                // 左边
            tail = enqueue(result, outside, queue, tail, g * grid + grid - 1);     // 右边
        }
        while (head < tail) {
            int idx = queue[head++];
            int gx = idx % grid;
            int gz = idx / grid;
            if (gx > 0) {
                tail = enqueue(result, outside, queue, tail, idx - 1);
            }
            if (gx + 1 < grid) {
                tail = enqueue(result, outside, queue, tail, idx + 1);
            }
            if (gz > 0) {
                tail = enqueue(result, outside, queue, tail, idx - grid);
            }
            if (gz + 1 < grid) {
                tail = enqueue(result, outside, queue, tail, idx + grid);
            }
        }

        int[] holeQueue = new int[total];
        for (int start = 0; start < total; start++) {
            if (result[start] != UNCLAIMED || outside[start]) {
                continue;
            }
            // 收集这个洞的连通块，并统计四周各王国的相邻边数。
            int hHead = 0;
            int hTail = 0;
            holeQueue[hTail++] = start;
            outside[start] = true; // 洞内标记复用 outside，防止重复入队
            int[] borderOwners = new int[16];
            int[] borderCounts = new int[16];
            int borderSize = 0;
            while (hHead < hTail) {
                int idx = holeQueue[hHead++];
                int gx = idx % grid;
                int gz = idx / grid;
                int[] neighbours = {
                        gx > 0 ? idx - 1 : -1,
                        gx + 1 < grid ? idx + 1 : -1,
                        gz > 0 ? idx - grid : -1,
                        gz + 1 < grid ? idx + grid : -1,
                };
                for (int next : neighbours) {
                    if (next < 0) {
                        continue;
                    }
                    int owner = result[next];
                    if (owner == UNCLAIMED) {
                        if (!outside[next]) {
                            outside[next] = true;
                            holeQueue[hTail++] = next;
                        }
                    } else {
                        int slot = -1;
                        for (int i = 0; i < borderSize; i++) {
                            if (borderOwners[i] == owner) {
                                slot = i;
                                break;
                            }
                        }
                        if (slot < 0) {
                            if (borderSize == borderOwners.length) {
                                borderOwners = java.util.Arrays.copyOf(borderOwners, borderSize * 2);
                                borderCounts = java.util.Arrays.copyOf(borderCounts, borderSize * 2);
                            }
                            slot = borderSize++;
                            borderOwners[slot] = owner;
                        }
                        borderCounts[slot]++;
                    }
                }
            }
            int winner = UNCLAIMED;
            int bestCount = -1;
            for (int i = 0; i < borderSize; i++) {
                if (borderCounts[i] > bestCount
                        || (borderCounts[i] == bestCount && borderOwners[i] < winner)) {
                    bestCount = borderCounts[i];
                    winner = borderOwners[i];
                }
            }
            if (winner == UNCLAIMED) {
                continue; // 整张图都空：没有周围王国可并
            }
            for (int i = 0; i < hTail; i++) {
                result[holeQueue[i]] = winner;
            }
        }
        return result;
    }

    private static int enqueue(int[] tiles, boolean[] marked, int[] queue, int tail, int idx) {
        if (tiles[idx] != UNCLAIMED || marked[idx]) {
            return tail;
        }
        marked[idx] = true;
        queue[tail] = idx;
        return tail + 1;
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

    /** 填充色：王国色纯色（没有逐格抖动），alpha {@link #ALPHA}（近景），返回 {@code 0xAABBGGRR}。 */
    static int fillColor(int argb, int cellX, int cellZ, int polityId) {
        return fillColor(argb, cellX, cellZ, polityId, ALPHA);
    }

    /** 填充色，alpha 由调用方给（近景 {@link #ALPHA} / 俯瞰 {@link #ART_ALPHA}）；格坐标只为接口兼容。 */
    static int fillColor(int argb, int cellX, int cellZ, int polityId, int alpha) {
        int red = clampChannel((argb >> 16) & 0xFF);
        int green = clampChannel((argb >> 8) & 0xFF);
        int blue = clampChannel(argb & 0xFF);
        return ((alpha & 0xFF) << 24) | (blue << 16) | (green << 8) | red;
    }

    /** 按给定 alpha 打包王国色纯色（近景 3D 边界线用，alpha 随视野缩放）。 */
    public static int fillColor(int argb, int alpha) {
        return ((alpha & 0xFF) << 24) | ((argb & 0xFF) << 16) | (((argb >> 8) & 0xFF) << 8)
                | ((argb >> 16) & 0xFF);
    }

    /**
     * 内层（提亮）边界色：王国色与白按 {@link #BORDER_WHITE_MIX} 混、再乘 {@link #BORDER_BRIGHTEN}，
     * 每通道夹到 {@link #BORDER_CHANNEL_CEIL}（不是 255，见该常量注释），alpha {@link #BORDER_ALPHA}。
     */
    static int borderColorInner(int argb) {
        float factor = BORDER_BRIGHTEN;
        int red = clampBorderChannel(whiteMix((argb >> 16) & 0xFF) * factor);
        int green = clampBorderChannel(whiteMix((argb >> 8) & 0xFF) * factor);
        int blue = clampBorderChannel(whiteMix(argb & 0xFF) * factor);
        return (BORDER_ALPHA << 24) | (blue << 16) | (green << 8) | red;
    }

    /**
     * 外层（压暗）边界色：王国色向 {@link #BORDER_DARK_RGB} 混 {@link #BORDER_DARK_MIX}，
     * 每通道仍夹在 1..{@link #BORDER_CHANNEL_CEIL}，alpha {@link #BORDER_ALPHA}。
     */
    static int borderColorOuter(int argb) {
        int red = clampBorderChannel(darkMix((argb >> 16) & 0xFF));
        int green = clampBorderChannel(darkMix((argb >> 8) & 0xFF));
        int blue = clampBorderChannel(darkMix(argb & 0xFF));
        return (BORDER_ALPHA << 24) | (blue << 16) | (green << 8) | red;
    }

    /**
     * 近景 3D 单层边界色：就是王国色本身压暗 {@link #BORDER_NEAR_DARKEN}，色相不变。
     *
     * <p>压暗是为了压在浅色沙/雪上不糊，但不同王国之间必须仍能一眼分开；因此不再混白、
     * 不再提亮。alpha 在这里固定 255，调用方仍会用 {@code withAlpha} 按视野覆盖。</p>
     */
    static int borderColorNear(int argb) {
        int red = clampNearChannel(((argb >> 16) & 0xFF) * BORDER_NEAR_DARKEN);
        int green = clampNearChannel(((argb >> 8) & 0xFF) * BORDER_NEAR_DARKEN);
        int blue = clampNearChannel((argb & 0xFF) * BORDER_NEAR_DARKEN);
        return (255 << 24) | (blue << 16) | (green << 8) | red;
    }

    /** 近景边界单通道夹取：下限 {@link #BORDER_NEAR_MIN_CHANNEL}，上限 255。 */
    private static int clampNearChannel(float value) {
        int rounded = Math.round(value);
        return Math.max(BORDER_NEAR_MIN_CHANNEL, Math.min(255, rounded));
    }

    /** 单通道与白按 {@link #BORDER_WHITE_MIX} 混。 */
    private static float whiteMix(int channel) {
        return channel * (1.0F - BORDER_WHITE_MIX) + 255.0F * BORDER_WHITE_MIX;
    }

    /** 单通道向 {@link #BORDER_DARK_RGB} 混 {@link #BORDER_DARK_MIX}。 */
    private static float darkMix(int channel) {
        int dark = (BORDER_DARK_RGB >> 16) & 0xFF;
        return channel * (1.0F - BORDER_DARK_MIX) + dark * BORDER_DARK_MIX;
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

    // ------------------------------------------------------------------ 外缘噪声

    /**
     * 值噪声，返回 {@code [-1, 1]}。晶格间距 {@link #NOISE_LATTICE} 个细分格，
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
            this.fillGeometry = buildGeometry(Mode.FILL, ALPHA, BORDER_LAYERS, BORDER_ALPHA);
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
            this.artFillGeometry = buildGeometry(Mode.FILL, ART_ALPHA, BORDER_LAYERS, BORDER_ALPHA);
        }
        return this.artFillGeometry;
    }

    /** 只画边界版几何（首次调用时算，之后复用），双层边界。 */
    public FarGeometry outlineGeometry() {
        if (this.outlineGeometry == null) {
            this.outlineGeometry = buildGeometry(Mode.OUTLINE, ALPHA, BORDER_LAYERS, BORDER_ALPHA);
        }
        return this.outlineGeometry;
    }

    /** 按指定画法生成几何（填充一律用近景的 {@link #ALPHA}）。 */
    public FarGeometry buildGeometry(Mode mode) {
        return buildGeometry(mode, ALPHA, BORDER_LAYERS, BORDER_ALPHA);
    }

    /** 按指定画法生成几何，填充 alpha 由调用方给（近景 {@link #ALPHA} / 俯瞰 {@link #ART_ALPHA}）。 */
    public FarGeometry buildGeometry(Mode mode, int fillAlpha) {
        return buildGeometry(mode, fillAlpha, BORDER_LAYERS, BORDER_ALPHA);
    }

    /**
     * 按指定画法生成几何。
     *
     * @param mode        {@link Mode#FILL} 产填充块 + 边界；{@link Mode#OUTLINE} 只产边界
     * @param fillAlpha   填充 alpha（{@link Mode#OUTLINE} 时忽略）
     * @param borderLayers 边界层数：2 = 内外双层（沙盘 / 俯瞰），1 = 单层提亮（近景 3D 世界）；
     *                     单层没有「内层」可选，取提亮档，否则压暗档在草地上跟地形一个亮度
     * @param borderAlpha 边界 alpha（近景 3D 世界传 255，实际浓度交给绘制时的 shader 色）
     */
    public FarGeometry buildGeometry(Mode mode, int fillAlpha, int borderLayers, int borderAlpha) {
        return buildGeometry(mode, fillAlpha, borderLayers, borderAlpha, BORDER_WIDTH);
    }

    /**
     * 按指定画法生成几何，每层边界的宽度也由调用方给。
     *
     * @param borderWidth 每层边界宽度（格）：沙盘 / 俯瞰用 {@link #BORDER_WIDTH}，
     *                    近景 3D 世界照原版用 1 格
     */
    public FarGeometry buildGeometry(Mode mode, int fillAlpha, int borderLayers, int borderAlpha,
                                     float borderWidth) {
        if (this.gridWidth <= 0) {
            return empty();
        }
        Border border = new Border(borderLayers, borderAlpha, borderWidth, BORDER_LIFT, UNCLAIMED, 0);
        int[] tileTops = sampleTileTops(border);
        Builder out = new Builder(Math.max(1024, this.claimedCells));
        if (mode == Mode.FILL) {
            emitFill(out, tileTops, fillAlpha);
        }
        if (borderLayers > 0) {
            emitBorders(out, tileTops, border);
        }
        return out.toGeometry();
    }

    /** 复用领土的边与转角，颜色取被指向王国自己的旗色。 */
    FarGeometry highlightedOutline(int polityId, int polityColor) {
        if (polityId <= UNCLAIMED || this.claimedCells == 0) {
            return empty();
        }
        int red = brightenHighlight((polityColor >> 16) & 0xFF);
        int green = brightenHighlight((polityColor >> 8) & 0xFF);
        int blue = brightenHighlight(polityColor & 0xFF);
        int color = packColor(red << 16 | green << 8 | blue, HIGHLIGHT_ALPHA);
        Border border = new Border(1, HIGHLIGHT_ALPHA, HIGHLIGHT_WIDTH, HIGHLIGHT_LIFT, polityId, color);
        Builder out = new Builder(1024);
        emitBorders(out, sampleTileTops(border), border);
        return out.toGeometry();
    }

    private static int brightenHighlight(int channel) {
        return clampChannel(channel + (255 - channel) * HIGHLIGHT_WHITE_MIX);
    }

    private record Border(int layers, int alpha, float width, float lift, int highlightedPolity, int color) {
        boolean includes(int owner) {
            return owner != UNCLAIMED && (highlightedPolity == UNCLAIMED || owner == highlightedPolity);
        }

        int colorFor(int argb, int layer) {
            return highlightedPolity == UNCLAIMED ? borderLineColor(argb, layers, layer, alpha) : color;
        }
    }

    private int[] sampleTileTops(Border border) {
        // 顶点高度：每格取「本格渲染顶面」的最大值 —— 在格内严格内部的四个点各采一次
        // （偏移 1 / 3：与任何重叠本格的 LOD 格都相交、又不会采到邻格的 LOD 格）。
        // 填充 / 边界 / 角片 / 线型全部坐在这张平屋顶上：旧做法采 (grid+1)² 个角的高度，
        // 边界条整段套首格角高、填充按角高双线性铺开，起伏地形上表面会沉进渲染顶面以下
        // 被深度裁掉 —— 填充坑坑洼洼漏了一地洞、边界在转角处断裂（Item 509 验收①②）。
        int grid = this.gridWidth;
        int[] tileTops = new int[grid * grid];
        for (int cz = 0; cz < grid; cz++) {
            for (int cx = 0; cx < grid; cx++) {
                int idx = cz * grid + cx;
                if (!border.includes(this.owners[idx])) {
                    continue;
                }
                int blockX = cx * CELL;
                int blockZ = cz * CELL;
                int top = this.heightAt(blockX + 1, blockZ + 1);
                top = Math.max(top, this.heightAt(blockX + 3, blockZ + 1));
                top = Math.max(top, this.heightAt(blockX + 1, blockZ + 3));
                top = Math.max(top, this.heightAt(blockX + 3, blockZ + 3));
                tileTops[idx] = top < 0 ? FALLBACK_Y : top;
            }
        }
        return tileTops;
    }

    private void emitBorders(Builder out, int[] tileTops, Border border) {
        int grid = this.gridWidth;
        for (int gz = 0; gz < grid; gz++) {
            emitHorizontalBorders(out, tileTops, gz, true, border);
            emitHorizontalBorders(out, tileTops, gz, false, border);
        }
        for (int gx = 0; gx < grid; gx++) {
            emitVerticalBorders(out, tileTops, gx, true, border);
            emitVerticalBorders(out, tileTops, gx, false, border);
        }
        // 斜边在拐点补角片，线型随后绘制，保证高亮时仍可辨认。
        emitCornerPatches(out, tileTops, border);
        emitAidPatterns(out, tileTops, border);
    }

    /**
     * 填充：每格一块「本格渲染顶面 + {@link #LIFT}」的平四边形；同一行里连续、同归属、
     * 顶面相同的格合成一整条（平屋顶同高，合成不改变覆盖面）。
     *
     * <p>高度必须逐格取渲染顶面 —— 旧版按格子四角高双线性铺开，格内表面会沉进渲染顶面
     * 以下被深度裁掉，俯瞰就是坑坑洼洼漏了一地洞（Item 509 验收①）。只合并等高段，
     * 合并结果与逐格版本覆盖的平面完全一致，顶点数照样少一个量级。</p>
     */
    private void emitFill(Builder out, int[] tileTops, int fillAlpha) {
        int grid = this.gridWidth;
        for (int gz = 0; gz < grid; gz++) {
            int gx = 0;
            while (gx < grid) {
                int owner = this.owners[gz * grid + gx];
                if (owner == UNCLAIMED) {
                    gx++;
                    continue;
                }
                int top = tileTops[gz * grid + gx];
                int end = gx;
                while (end + 1 < grid
                        && this.owners[gz * grid + end + 1] == owner
                        && tileTops[gz * grid + end + 1] == top) {
                    end++;
                }
                int color = fillColor(this.baseColors[gz * grid + gx], fillAlpha);
                float x0 = gx * (float) CELL;
                float x1 = Math.min(this.size, (end + 1) * (float) CELL);
                float z0 = gz * (float) CELL;
                float z1 = Math.min(this.size, (gz + 1) * (float) CELL);
                float y = top + LIFT;
                int a = out.vertex(x0, y, z0, color);
                int b = out.vertex(x1, y, z0, color);
                int c = out.vertex(x1, y, z1, color);
                int d = out.vertex(x0, y, z1, color);
                out.quad(a, b, c, d);
                gx = end + 1;
            }
        }
    }

    /**
     * 水平边界（上边 / 下边）：逐行找「本块归属 = owner 且边界外邻居 = edgeOwner」的连续段，
     * 段内再按「本格渲染顶面」切子段，等高子段合成一条平四边形。
     */
    private void emitHorizontalBorders(Builder out, int[] tileTops, int gz,
                                       boolean top, Border border) {
        int grid = this.gridWidth;
        float borderWidth = border.width();
        int row = gz * grid;
        float zEdge = top ? gz * (float) CELL : Math.min(this.size, (gz + 1) * (float) CELL);
        int gx = 0;
        while (gx < grid) {
            int owner = this.owners[row + gx];
            int edgeOwner = top ? neighborOwner(gx, gz - 1) : neighborOwner(gx, gz + 1);
            if (!border.includes(owner) || owner == edgeOwner) {
                gx++;
                continue;
            }
            int end = gx;
            while (end + 1 < grid) {
                int next = end + 1;
                if (this.owners[row + next] != owner) {
                    break;
                }
                int nextEdge = top ? neighborOwner(next, gz - 1) : neighborOwner(next, gz + 1);
                if (nextEdge != edgeOwner) {
                    break;
                }
                end = next;
            }
            int argb = this.baseColors[row + gx];
            // 段内再按「本格渲染顶面」切子段：每个子段一条平四边形。旧版整段套首格西角高，
            // 段尾 / 转角处高度是错的，窄条会沉进地形被裁掉 —— 边界在转角处断裂（Item 509 验收②）。
            int k = gx;
            while (k <= end) {
                int cellTop = tileTops[row + k];
                int m = k;
                while (m + 1 <= end && tileTops[row + m + 1] == cellTop) {
                    m++;
                }
                float x0 = k * (float) CELL;
                float x1 = Math.min(this.size, (m + 1) * (float) CELL);
                for (int layer = 0; layer < border.layers(); layer++) {
                    float za = top ? zEdge + layer * borderWidth : zEdge - layer * borderWidth;
                    float zb = top ? za + borderWidth : za - borderWidth;
                    int color = border.colorFor(argb, layer);
                    float y = cellTop + border.lift();
                    out.quad(
                            out.vertex(x0, y, za, color),
                            out.vertex(x1, y, za, color),
                            out.vertex(x1, y, zb, color),
                            out.vertex(x0, y, zb, color));
                }
                k = m + 1;
            }
            gx = end + 1;
        }
    }

    /**
     * 垂直边界（左边 / 右边）：逐列找连续段，段内再按「本格渲染顶面」切子段，等高子段合成一条平四边形。
     */
    private void emitVerticalBorders(Builder out, int[] tileTops, int gx,
                                     boolean leftSide, Border border) {
        int grid = this.gridWidth;
        float borderWidth = border.width();
        float xEdge = leftSide ? gx * (float) CELL : Math.min(this.size, (gx + 1) * (float) CELL);
        int gz = 0;
        while (gz < grid) {
            int owner = this.owners[gz * grid + gx];
            int edgeOwner = leftSide ? neighborOwner(gx - 1, gz) : neighborOwner(gx + 1, gz);
            if (!border.includes(owner) || owner == edgeOwner) {
                gz++;
                continue;
            }
            int end = gz;
            while (end + 1 < grid) {
                int next = end + 1;
                if (this.owners[next * grid + gx] != owner) {
                    break;
                }
                int nextEdge = leftSide ? neighborOwner(gx - 1, next) : neighborOwner(gx + 1, next);
                if (nextEdge != edgeOwner) {
                    break;
                }
                end = next;
            }
            int argb = this.baseColors[gz * grid + gx];
            // 段内再按「本格渲染顶面」切子段：每个子段一条平四边形。旧版整段套首格北角高，
            // 段尾 / 转角处高度是错的，窄条会沉进地形被裁掉 —— 边界在转角处断裂（Item 509 验收②）。
            int k = gz;
            while (k <= end) {
                int cellTop = tileTops[k * grid + gx];
                int m = k;
                while (m + 1 <= end && tileTops[(m + 1) * grid + gx] == cellTop) {
                    m++;
                }
                float z0 = k * (float) CELL;
                float z1 = Math.min(this.size, (m + 1) * (float) CELL);
                for (int layer = 0; layer < border.layers(); layer++) {
                    // 条子必须画在「自己这一块」的内侧：左边界向右伸、右边界向左伸。
                    float xa = leftSide ? xEdge + layer * borderWidth : xEdge - layer * borderWidth;
                    float xb = leftSide ? xa + borderWidth : xa - borderWidth;
                    int color = border.colorFor(argb, layer);
                    float y = cellTop + border.lift();
                    out.quad(
                            out.vertex(xa, y, z0, color),
                            out.vertex(xa, y, z1, color),
                            out.vertex(xb, y, z1, color),
                            out.vertex(xb, y, z0, color));
                }
                k = m + 1;
            }
            gz = end + 1;
        }
    }

    /**
     * 转角角片：把「水平段 + 竖直段」在格子拐点处缺的那一块补上。
     *
     * <p>斜线量化后是每格错一级的阶梯。拐点 V 四周是三格同主、一格异己（另一个王国或无主）：
     * 两段边界窄条分别长在异己格的两个直邻格里，各止于 V，于是 V 的对角象限空出
     * {@code borderWidth²} 见方 —— 窄条之间只剩一个点接触（4 连通断开、斜线发虚）。
     * 这里给每个这样的拐点在对角格里补一片方角片，两层照窄条的内外错层方向铺。</p>
     *
     * <p>高度取对角格自己的渲染顶面（与填充 / 窄条同一口径），
     * 再抬 {@link #BORDER_LIFT}：平屋顶同高，角片和两段窄条在 V 处严丝合缝，
     * 不悬空、也不会沉进地形被裁掉。</p>
     */
    private void emitCornerPatches(Builder out, int[] tileTops, Border border) {
        int grid = this.gridWidth;
        float borderWidth = border.width();
        for (int vz = 0; vz <= grid; vz++) {
            for (int vx = 0; vx <= grid; vx++) {
                int nw = neighborOwner(vx - 1, vz - 1);
                int ne = neighborOwner(vx, vz - 1);
                int sw = neighborOwner(vx - 1, vz);
                int se = neighborOwner(vx, vz);
                // ux / uz：异己格相对拐点的方位（-1 = 西 / 北半边）。
                int ux;
                int uz;
                if (ne == nw && ne == se && sw != nw) {
                    ux = -1;
                    uz = 1;
                } else if (nw == ne && nw == sw && se != nw) {
                    ux = 1;
                    uz = 1;
                } else if (nw == sw && nw == se && ne != nw) {
                    ux = 1;
                    uz = -1;
                } else if (ne == sw && ne == se && nw != ne) {
                    ux = -1;
                    uz = -1;
                } else {
                    continue;
                }
                // 主格（对角格）坐标与底色。
                int dx = vx - (ux > 0 ? 1 : 0);
                int dz = vz - (uz > 0 ? 1 : 0);
                int owner = neighborOwner(dx, dz);
                if (!border.includes(owner)) {
                    // 凸角：三格无主、一格有主，异己格自己的两条窄条在 V 处本来就接上了。
                    continue;
                }
                int argb = this.baseColors[dz * grid + dx];
                float vxw = vx * (float) CELL;
                float vzw = vz * (float) CELL;
                // 角片铺在异己格的对角象限：沿 -ux / -uz 方向张开。
                float sx = -ux;
                float sz = -uz;
                float y = tileTops[dz * grid + dx] + border.lift();
                for (int layer = 0; layer < border.layers(); layer++) {
                    int color = border.colorFor(argb, layer);
                    if (layer == 0) {
                        // 贴着拐点那一格见方：正好补上两段窄条之间那个点接触的缺口。
                        emitPatchQuad(out, vxw, vxw + sx * borderWidth,
                                vzw, vzw + sz * borderWidth,
                                color, y);
                        continue;
                    }
                    // 第 l 层：把「距边界 bw..(l+1)bw」的一圈补齐，拆成不重叠的两片 ——
                    // 一片顺着横条的内错方向（跨 x 拉满到 (l+1)bw），一片顺着竖条的内错方向。
                    float far = (layer + 1) * borderWidth;
                    float near = layer * borderWidth;
                    emitPatchQuad(out, vxw, vxw + sx * far,
                            vzw + sz * far, vzw + sz * near,
                            color, y);
                    emitPatchQuad(out, vxw + sx * near, vxw + sx * far,
                            vzw, vzw + sz * near,
                            color, y);
                }
            }
        }
    }

    /** 角片四边形：四顶点同高（对角格的渲染顶面），平平整整坐在那格的平屋顶上。 */
    private static void emitPatchQuad(Builder out, float x0, float x1, float z0, float z1, int color,
                                      float y) {
        out.quad(
                out.vertex(x0, y, z0, color),
                out.vertex(x1, y, z0, color),
                out.vertex(x1, y, z1, color),
                out.vertex(x0, y, z1, color));
    }

    /**
     * Item 308 线型层：逐格判四个方向的邻居归属，是边界格就沿那条边叠本政体的线型图案。
     * 完全落在现有 {@link #buildGeometry} 的同一份 {@link FarGeometry} 里，不新开渲染层。
     */
    private void emitAidPatterns(Builder out, int[] tileTops, Border border) {
        if (this.lineStyles == null) {
            return;
        }
        int grid = this.gridWidth;
        for (int gz = 0; gz < grid; gz++) {
            for (int gx = 0; gx < grid; gx++) {
                int idx = gz * grid + gx;
                int owner = this.owners[idx];
                if (!border.includes(owner)) {
                    continue;
                }
                int styleOrdinal = this.lineStyles[idx];
                if (styleOrdinal <= ColorBlindAid.LineStyle.NONE.ordinal()) {
                    continue;
                }
                ColorBlindAid.LineStyle style = ColorBlindAid.LineStyle.values()[styleOrdinal];
                int cellTop = tileTops[idx];
                float cellX = gx * (float) CELL;
                float cellZ = gz * (float) CELL;
                float x1 = Math.min(this.size, cellX + CELL);
                float z1 = Math.min(this.size, cellZ + CELL);
                if (neighborOwner(gx, gz - 1) != owner) {
                    emitAidSide(out, style, 0, gx, gz, cellX, cellZ, x1, z1, cellTop);
                }
                if (neighborOwner(gx, gz + 1) != owner) {
                    emitAidSide(out, style, 1, gx, gz, cellX, cellZ, x1, z1, cellTop);
                }
                if (neighborOwner(gx - 1, gz) != owner) {
                    emitAidSide(out, style, 2, gx, gz, cellX, cellZ, x1, z1, cellTop);
                }
                if (neighborOwner(gx + 1, gz) != owner) {
                    emitAidSide(out, style, 3, gx, gz, cellX, cellZ, x1, z1, cellTop);
                }
            }
        }
    }

    /**
     * 一条边界格边上的线型图案。side：0 北边（z 小）、1 南边（z 大）、2 西边（x 小）、3 东边（x 大）。
     */
    private void emitAidSide(Builder out, ColorBlindAid.LineStyle style, int side, int gx, int gz,
                             float cellX, float cellZ, float x1, float z1, int cellTop) {
        boolean horizontal = side == 0 || side == 1;
        boolean nearLow = side == 0 || side == 2;
        int index = horizontal ? gx : gz;
        float alongLo = horizontal ? cellX : cellZ;
        float alongHi = horizontal ? x1 : z1;
        // 每种线型都必须同时带近白与近黑两种亮度：主线用近白，贴内侧再压一条近黑衬线。
        // 原先只有独立国的双线用近黑，三个联盟线型（实线 / 虚线 / 点线）全用近白，亮地形上就糊没了
        // （云端北对实测近黑占 0%）。双线中间补一条近白芯，同样两种亮度都有。
        switch (style) {
            case SOLID -> {
                emitAidBars(out, new float[] {0F}, 0.7F, AID_LIGHT, horizontal, nearLow,
                        cellX, cellZ, x1, z1, alongLo, alongHi, cellTop);
                emitAidBars(out, new float[] {0.7F}, 0.3F, AID_DARK, horizontal, nearLow,
                        cellX, cellZ, x1, z1, alongLo, alongHi, cellTop);
            }
            case DASHED -> {
                if (index % 4 >= 2) {
                    return;
                }
                emitAidBars(out, new float[] {0F}, 0.7F, AID_LIGHT, horizontal, nearLow,
                        cellX, cellZ, x1, z1, alongLo, alongHi, cellTop);
                emitAidBars(out, new float[] {0.7F}, 0.3F, AID_DARK, horizontal, nearLow,
                        cellX, cellZ, x1, z1, alongLo, alongHi, cellTop);
            }
            case DOTTED -> {
                if (index % 3 != 1) {
                    return;
                }
                float mid = (alongLo + alongHi) / 2F;
                alongLo = mid - 0.5F;
                alongHi = mid + 0.5F;
                emitAidBars(out, new float[] {0F}, 0.9F, AID_LIGHT, horizontal, nearLow,
                        cellX, cellZ, x1, z1, alongLo, alongHi, cellTop);
                emitAidBars(out, new float[] {0.9F}, 0.35F, AID_DARK, horizontal, nearLow,
                        cellX, cellZ, x1, z1, alongLo, alongHi, cellTop);
            }
            case DOUBLE -> {
                emitAidBars(out, new float[] {0.25F, 1.15F}, 0.35F, AID_DARK, horizontal, nearLow,
                        cellX, cellZ, x1, z1, alongLo, alongHi, cellTop);
                emitAidBars(out, new float[] {0.62F}, 0.5F, AID_LIGHT, horizontal, nearLow,
                        cellX, cellZ, x1, z1, alongLo, alongHi, cellTop);
            }
            default -> {
            }
        }
    }

    /** 按「离边界多少、多厚、什么亮度」铺平行条，方向由 horizontal / nearLow 定。 */
    private void emitAidBars(Builder out, float[] offsets, float thickness, int color,
                             boolean horizontal, boolean nearLow,
                             float cellX, float cellZ, float x1, float z1,
                             float alongLo, float alongHi, int cellTop) {
        for (float offset : offsets) {
            float perpLo;
            float perpHi;
            if (horizontal) {
                if (nearLow) {
                    perpLo = cellZ + offset;
                    perpHi = cellZ + offset + thickness;
                } else {
                    perpLo = z1 - offset - thickness;
                    perpHi = z1 - offset;
                }
                emitAidRect(out, alongLo, alongHi, perpLo, perpHi, color, cellTop);
            } else {
                if (nearLow) {
                    perpLo = cellX + offset;
                    perpHi = cellX + offset + thickness;
                } else {
                    perpLo = x1 - offset - thickness;
                    perpHi = x1 - offset;
                }
                emitAidRect(out, perpLo, perpHi, alongLo, alongHi, color, cellTop);
            }
        }
    }

    private static void emitAidRect(Builder out, float xa, float xb, float za, float zb, int color,
                                    int cellTop) {
        // Item 308 评审：整条同高 —— 逐角双线性会让线型带跟着坡面走，下坡格里嵌进地形；
        // 四顶点同高才能保证越过高点、整条悬在格子之上。
        // Item 509：高度口径统一成「本格渲染顶面」（tileTops，与填充 / 边界同源），
        // 平屋顶同高，线型带稳稳压在边界条之上。
        int y = cellTop;
        out.quad(
                out.vertex(xa, y + AID_LIFT, za, color),
                out.vertex(xb, y + AID_LIFT, za, color),
                out.vertex(xb, y + AID_LIFT, zb, color),
                out.vertex(xa, y + AID_LIFT, zb, color));
    }

    /** 替换顶点色的 alpha（几何里边界色默认用 {@link #BORDER_ALPHA}）。 */
    /** 边界线取色：单层近景用王国色压暗，多层沿用「外层压暗 + 内层提亮」。 */
    private static int borderLineColor(int argb, int layers, int layer, int borderAlpha) {
        int base;
        if (layers <= 1) {
            base = borderColorNear(argb);
        } else {
            base = layer == 0 ? borderColorOuter(argb) : borderColorInner(argb);
        }
        return withAlpha(base, borderAlpha);
    }

    private static int withAlpha(int argbPacked, int alpha) {
        return (argbPacked & 0x00FFFFFF) | ((alpha & 0xFF) << 24);
    }

    /** 采渲染顶面用（网格未就绪时返回 -1）。 */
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

    /** 单点查询沿用领土的最近城、海岸、山脊和外缘判定，除命中的地形线外无需扫描其他地块。 */
    static SimSnapshot.CityInfo cityAt(List<SimSnapshot.CityInfo> cities, Height height,
                                       int seaLevel, int x, int z) {
        int fx = x / SAMPLE, fz = z / SAMPLE;
        int columnX = fx * SAMPLE + SAMPLE / 2, columnZ = fz * SAMPLE + SAMPLE / 2;
        int surface = height.surfaceY(columnX, columnZ);
        if (surface < 0 || surface <= seaLevel) return null;
        SimSnapshot.CityInfo best = null;
        double nearest = Double.POSITIVE_INFINITY;
        for (SimSnapshot.CityInfo city : cities) {
            double dx = columnX - city.x(), dz = columnZ - city.z();
            double distance = dx * dx + dz * dz;
            if (distance < nearest) {
                best = city;
                nearest = distance;
            }
        }
        if (best == null || best.territoryRadius() <= 0) return null;
        double limit = best.territoryRadius() * (1.0 + NOISE_AMPLITUDE * valueNoise(fx, fz, best.polityId()));
        return nearest <= limit * limit && !blockedByRidge(best.x(), best.z(), columnX, columnZ, surface, height)
                ? best : null;
    }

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
