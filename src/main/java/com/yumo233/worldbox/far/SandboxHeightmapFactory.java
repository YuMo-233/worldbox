package com.yumo233.worldbox.far;

import java.util.Arrays;
import java.util.Map;
import java.util.WeakHashMap;

import com.yumo233.worldbox.sandbox.SandboxHeightmap;
import com.yumo233.worldbox.sandbox.TerrainPalette;
import com.yumo233.worldbox.worldgen.SandboxBoardTerrain;
import com.yumo233.worldbox.worldgen.SandboxChunkGenerator;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;

/**
 * 服务端算高度图：新图使用生成器的棋盘地表，旧维度从最终密度函数解出地表高度。
 *
 * <p><b>为什么这样算出来的高度一定和真方块对得上</b>（G11 的地基）：</p>
 * <ol>
 *   <li>区块填充时 {@code NoiseChunk} 用的就是 {@code noise_router.final_density} 加
 *       beardifier（无结构恒 0）；水开关关掉以后，{@code Aquifer.createDisabled} 的规则是
 *       「密度 &gt; 0 → 放 default_block（石头），否则放水/空气」⇒ <b>固体 ⟺ 密度 &gt; 0</b>。</li>
 *   <li>沙盘的 final_density 里三个噪声的 {@code y_scale} 都是 0，只有一项
 *       {@code y_clamped_gradient(0→160, 0→-13.333)} 随 y 变 ⇒ 在 y ∈ [0,160] 上密度
 *       <b>严格仿射</b>：{@code d(x, y, z) = A(x, z) - k·y}，k 是常数。</li>
 *   <li>对着同一个列先量 y=64、y=96 两个密度值，就能解出零点
 *       {@code yStar = y0 - d0·(y1-y0)/(d1-d0)}，这就是那一列「密度从正变负」的高度。</li>
 *   <li>游戏画方块时是对密度做<b>三线性插值</b>；密度对 y 是仿射的，插值在 y 方向是精确的，
 *       x/z 方向是双线性 ⇒ 插值后的零点恰好等于「节点零点的双线性插值」。
 *       所以只要在 {@code cellWidth}（沙盘是 4）的节点网格上求零点、再双线性插到每一格，
 *       结果和游戏逐格判定的地表<b>逐格相等</b>，不是近似。</li>
 * </ol>
 *
 * <p>逐列调 {@code getBaseHeight} 也能得到一样的结果，但那是每列新建一个 NoiseChunk，
 * 1024×1024 要一百万个，G12 的 3 秒预算根本不够；节点法只要 257×257×2 ≈ 13 万次密度求值。</p>
 */
public final class SandboxHeightmapFactory {
    /** 求斜率用的两个探针高度：都落在仿射区 [0,160] 内，又贴着实测地形高度。 */
    private static final int PROBE_Y0 = 64;
    private static final int PROBE_Y1 = 96;
    /** 生成器设置没读到时按原版默认的 4 走。 */
    private static final int DEFAULT_CELL_WIDTH = 4;
    private static final Map<ServerLevel, BaseMap> BASE_MAPS = new WeakHashMap<>();

    private SandboxHeightmapFactory() {}

    /** 供远景发包使用，基础图上附带当前群系色。 */
    public static SandboxHeightmap build(ServerLevel level, int size, int seaLevel) {
        SandboxHeightmap map = baseMap(level, size, seaLevel);
        SandboxBiomeTints.Sample sample = SandboxBiomeTints.sample(level, map);
        if (sample != null) {
            map = map.withBiomeTint(sample.index(), sample.grass(), sample.foliage());
        }
        return map;
    }

    /** 同一层共用生成器地表。群系色、城市地坪和雕塑由各调用方读取或叠加。 */
    public static synchronized SandboxHeightmap baseMap(ServerLevel level, int size, int seaLevel) {
        var chunks = level.getChunkSource();
        ChunkGenerator generator = chunks.getGenerator();
        SandboxBoardTerrain board = generator instanceof SandboxChunkGenerator sandbox ? sandbox.boardTerrain() : null;
        // 旧存档的生成器可能在同一层内换种。使用当前噪声状态的身份区分地形版本。
        RandomState random = board == null ? SandboxChunkGenerator.randomStateFor(level, chunks.randomState()) : null;
        Object terrain = board == null ? random : board;
        BaseMap cached = BASE_MAPS.get(level);
        if (cached != null && cached.terrain() == terrain
                && cached.map().size() == size && cached.map().seaLevel() == seaLevel) {
            return cached.map();
        }

        SandboxHeightmap map = board == null ? buildFromDensity(generator, random, size, seaLevel)
                : build(board, size, seaLevel, level.getMinBuildHeight());
        BASE_MAPS.put(level, new BaseMap(terrain, map));
        return map;
    }

    private record BaseMap(Object terrain, SandboxHeightmap map) {}

    private static SandboxHeightmap build(SandboxBoardTerrain terrain, int size, int seaLevel, int minY) {
        int terrainSide = Math.min(terrain.size(), size);
        short[] topSolid = new short[size * size];
        byte[] colors = new byte[size * size];
        if (terrainSide < size) {
            // 超出生成器棋盘的列按海床处理，保留原棋盘的坐标和标高。
            Arrays.fill(topSolid, (short) minY);
            Arrays.fill(colors, (byte) TerrainPalette.SEABED);
        }
        for (int z = 0; z < terrainSide; z++) {
            for (int x = 0; x < terrainSide; x++) {
                int index = z * size + x;
                int top = terrain.topSolidAt(x, z);
                topSolid[index] = (short) top;
                colors[index] = (byte) terrain.colorAt(x, z, top);
            }
        }
        return new SandboxHeightmap(size, seaLevel, topSolid, colors, new byte[size * size]);
    }

    private static SandboxHeightmap buildFromDensity(ChunkGenerator generator, RandomState randomState,
                                                     int size, int seaLevel) {
        int cellWidth = DEFAULT_CELL_WIDTH;
        boolean aquifers = false;
        if (generator instanceof NoiseBasedChunkGenerator noiseGenerator) {
            NoiseGeneratorSettings settings = noiseGenerator.generatorSettings().value();
            cellWidth = Math.max(1, settings.noiseSettings().getCellWidth());
            aquifers = settings.aquifersEnabled();
        }
        if (aquifers) {
            // 沙盘配置里水开关是关的；万一以后开了，这里算出来的高度会偏向「第一次碰到固体」，
            // 那时得改成逐列扫描，先在报告里记一笔。
            com.yumo233.worldbox.WorldBoxMod.LOGGER.warn(
                    "[worldbox] 沙盘 noise_settings 打开了 aquifers，高度图可能偏低（期望 false）");
        }
        return build(randomState.router().finalDensity(), size, seaLevel, cellWidth);
    }

    /**
     * 核心算法（纯参数，测试可以拿任意密度函数喂进来）。
     *
     * @param density   生成器的最终密度函数
     * @param size      棋盘边长（方块）
     * @param seaLevel  海平面
     * @param cellWidth 噪声节点间距（方块），沙盘是 4
     */
    public static SandboxHeightmap build(DensityFunction density, int size, int seaLevel, int cellWidth) {
        int width = Math.max(1, cellWidth);
        int nodes = (size + width - 1) / width;
        float[] nodeZero = new float[(nodes + 1) * (nodes + 1)];
        for (int nz = 0; nz <= nodes; nz++) {
            int z = nz * width;
            for (int nx = 0; nx <= nodes; nx++) {
                int x = nx * width;
                double d0 = density.compute(new DensityFunction.SinglePointContext(x, PROBE_Y0, z));
                double d1 = density.compute(new DensityFunction.SinglePointContext(x, PROBE_Y1, z));
                double slope = (d1 - d0) / (double) (PROBE_Y1 - PROBE_Y0);
                float zero;
                if (slope < -1.0E-9 || slope > 1.0E-9) {
                    zero = (float) (PROBE_Y0 - d0 / slope);
                } else {
                    // 不该发生：沙盘密度在 y 上必然单调下降。真碰上了就按「这里没有地」处理。
                    zero = Float.NaN;
                }
                nodeZero[nz * (nodes + 1) + nx] = zero;
            }
        }

        short[] topSolid = new short[size * size];
        byte[] colors = new byte[size * size];
        // 生成器地形没有灾害痕迹：覆盖 id 全 NONE。灾害换料后的覆盖 id 由
        // SandboxHeightmapSender.decorate 按真方块状态补上（Item 225）。
        byte[] surfaceOverride = new byte[size * size];
        for (int z = 0; z < size; z++) {
            int gz = z / width;
            float fz = (z - gz * width) / (float) width;
            for (int x = 0; x < size; x++) {
                int gx = x / width;
                float fx = (x - gx * width) / (float) width;
                int i00 = gz * (nodes + 1) + gx;
                int i10 = i00 + 1;
                int i01 = i00 + (nodes + 1);
                int i11 = i01 + 1;
                float y00 = nodeZero[i00];
                float y10 = nodeZero[i10];
                float y01 = nodeZero[i01];
                float y11 = nodeZero[i11];
                float top = Math.max(y00, Math.max(y10, Math.max(y01, y11)));
                float yStar;
                if (Float.isNaN(top)) {
                    yStar = -64f;
                } else {
                    float a = y00 + (y10 - y00) * fx;
                    float b = y01 + (y11 - y01) * fx;
                    yStar = a + (b - a) * fz;
                }
                // 密度 > 0 才算固体：整数高度恰好落在零点上时那一格是空气，所以减一
                int solid = (int) Math.ceil(yStar) - 1;
                int index = z * size + x;
                topSolid[index] = (short) solid;
                colors[index] = (byte) TerrainPalette.colorIndex(solid + 1, seaLevel,
                        TerrainPalette.patchNoise(x, z));
            }
        }
        return new SandboxHeightmap(size, seaLevel, topSolid, colors, surfaceOverride);
    }
}
