package com.yumo233.worldbox.sandbox;

/**
 * 远景地形网格的取色规则：地形高度 + 一点斑驳噪声 → 一个色号（{@link #colorIndex}）。
 *
 * <p>本类是纯 Java（不引用任何 {@code net.minecraft} 类型），服务端和客户端都能用，
 * 色号随高度图一起下发给客户端，客户端只负责查表。</p>
 *
 * <p>取色规则（{@code above = 高度 - 海平面}）：</p>
 * <ul>
 *   <li>{@code above < 0}：海床蓝灰 —— 这一格在地面之下，多数会被水盖住</li>
 *   <li>{@code 0 ≤ above ≤ 1}：沙滩黄 —— 贴着水面的两圈</li>
 *   <li>{@code 2 ≤ above ≤ 9}：草地绿 / 森林深绿（按斑驳噪声二选一）</li>
 *   <li>{@code 10 ≤ above ≤ 17}：森林深绿 / 岩石灰</li>
 *   <li>{@code 18 ≤ above ≤ 24}：岩石灰</li>
 *   <li>{@code above ≥ 25}：雪白 —— 沙盘地形垂直压缩过，y≈91 以上才会出现</li>
 * </ul>
 */
public final class TerrainPalette {
    /** 海床（水面以下的地面）。 */
    public static final int SEABED = 0;
    /** 沙滩：紧贴海平面的地面。 */
    public static final int SAND = 1;
    /** 草地。 */
    public static final int GRASS = 2;
    /** 森林：草地上的深绿斑块。 */
    public static final int FOREST = 3;
    /** 岩石：高处、山体。 */
    public static final int ROCK = 4;
    /** 雪顶：最高的那一撮。 */
    public static final int SNOW = 5;
    /** 调色板里一共几个色号（高度图里色号用一字节存）。 */
    public static final int COUNT = 6;

    /**
     * 调色板，下标就是色号。数值打包成 {@code 0xAABBGGRR}（顶点色在缓冲里的字节序），
     * 和 {@code VertexConsumer#setColor(int)} 的约定一致；{@link #rgb(int)} 负责把它还原成给人看的 RGB。
     */
    private static final int[] COLORS = {
            pack(46, 69, 92),    // SEABED
            pack(216, 199, 140), // SAND
            pack(110, 166, 82),  // GRASS
            pack(52, 92, 46),    // FOREST
            pack(138, 138, 132), // ROCK
            pack(240, 242, 244), // SNOW
    };

    /** 斑驳噪声的格子边长（方块）：森林/草地的分块按 16 格一片，看起来像林子而不是雪花屏。 */
    private static final int PATCH = 16;

    private TerrainPalette() {}

    /** 把 RGB 打包成 {@code 0xAABBGGRR}（alpha 满）。 */
    public static int pack(int r, int g, int b) {
        return 0xFF000000 | (b & 0xFF) << 16 | (g & 0xFF) << 8 | (r & 0xFF);
    }

    /** 调色板里第 {@code index} 号颜色（打包好的 {@code 0xAABBGGRR}）。 */
    public static int color(int index) {
        int i = index & 0xFF;
        return COLORS[i < COUNT ? i : GRASS];
    }

    /** 把打包颜色拆成给人看的 {@code 0xRRGGBB}（报告、日志、截图取色都用这个）。 */
    public static int rgb(int packedColor) {
        int r = packedColor & 0xFF;
        int g = packedColor >> 8 & 0xFF;
        int b = packedColor >> 16 & 0xFF;
        return r << 16 | g << 8 | b;
    }

    /** 调暗／调亮一档，alpha 保持不变：{@code factor} 1.0 是原色，0.5 是一半亮。 */
    public static int shade(int packedColor, float factor) {
        int a = packedColor >>> 24;
        int r = Math.min(255, Math.round((packedColor & 0xFF) * factor));
        int g = Math.min(255, Math.round((packedColor >> 8 & 0xFF) * factor));
        int b = Math.min(255, Math.round((packedColor >> 16 & 0xFF) * factor));
        return a << 24 | b << 16 | g << 8 | r;
    }

    /**
     * 取色规则的本体：给一列地表高度、海平面、斑驳噪声（0~1），返回色号。
     *
     * @see TerrainPalette 类注释里的规则表
     */
    public static int colorIndex(int surfaceHeight, int seaLevel, double patchNoise) {
        int above = surfaceHeight - seaLevel;
        if (above < 0) {
            return SEABED;
        }
        if (above <= 1) {
            return SAND;
        }
        if (above <= 9) {
            return patchNoise < 0.42 ? FOREST : GRASS;
        }
        if (above <= 17) {
            if (patchNoise < 0.55) {
                return FOREST;
            }
            return patchNoise < 0.78 ? GRASS : ROCK;
        }
        if (above <= 24) {
            return ROCK;
        }
        return SNOW;
    }

    /**
     * 斑驳噪声：按 {@link #PATCH} 格一片做双线性插值的哈希，值域 [0, 1)。
     *
     * <p>为什么不用噪声函数：这里只需要「哪里长林子」这种大色块，插值哈希够了，
     * 而且纯整数哈希在服务端生成高度图时不会额外拖慢速度。</p>
     */
    public static double patchNoise(int x, int z) {
        int px = Math.floorDiv(x, PATCH);
        int pz = Math.floorDiv(z, PATCH);
        float fx = (float) Math.floorMod(x, PATCH) / PATCH;
        float fz = (float) Math.floorMod(z, PATCH) / PATCH;
        double n00 = hash01(px, pz);
        double n10 = hash01(px + 1, pz);
        double n01 = hash01(px, pz + 1);
        double n11 = hash01(px + 1, pz + 1);
        double top = n00 + (n10 - n00) * fx;
        double bottom = n01 + (n11 - n01) * fx;
        return top + (bottom - top) * fz;
    }

    /** 整数坐标 → [0, 1) 的确定性哈希（splitmix64 混一下）。 */
    public static double hash01(int x, int z) {
        long h = (long) x * 0x9E3779B97F4A7C15L ^ (long) z * 0xC2B2AE3D27D4EB4FL;
        h ^= h >>> 33;
        h *= 0xFF51AFD7ED558CCDL;
        h ^= h >>> 33;
        h *= 0xC4CEB9FE1A85EC53L;
        h ^= h >>> 33;
        return (h >>> 11) * 0x1.0p-53;
    }
}
