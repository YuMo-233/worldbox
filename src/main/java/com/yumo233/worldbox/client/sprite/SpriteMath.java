package com.yumo233.worldbox.client.sprite;

import java.util.ArrayList;
import java.util.List;

import com.yumo233.worldbox.sandbox.TerrainPalette;

/**
 * 像素精灵层的纯计算：城图标 LOD、房子散布、树落点。
 *
 * <p>整个类<b>不引用任何 {@code net.minecraft} 类型</b>，JUnit 直接喂数字就能把
 * G53/G54/G55 钉死；渲染线程只负责把这里算出来的实例变成四边形。</p>
 *
 * <p>所有「随机」都是坐标 / cityId 的确定性 hash，不看世界种子：同一座城每帧、每次重登
 * 位置必须一模一样，否则精灵会跳。{@link #mix64(long)} 是 SplitMix64 的收尾函数，
 * 输入差一位输出就完全不同。</p>
 */
public final class SpriteMath {

    /** 树落点用的固定盐（ADR 0010：树按 FOREST 格 hash 放，不需要世界种子）。 */
    public static final long TREE_SALT = 0x77E3_5EED_1A2B_3C4DL;
    /** 森林格里长树的概率（ADR 0010 §5：hash < 1/6）。 */
    public static final double TREE_CHANCE = 1.0 / 6.0;
    /** 树的世界尺寸范围（格）。 */
    public static final int TREE_MIN_BLOCKS = 4;
    public static final int TREE_MAX_BLOCKS = 6;
    /** 散房边长范围（格）：工单 §4.3「每栋房子宽 4–8 格」。 */
    public static final int HOUSE_MIN_BLOCKS = 4;
    public static final int HOUSE_MAX_BLOCKS = 8;
    /** 散房数量上限（ADR 0010 §4）。 */
    public static final int HOUSE_CAP = 48;
    /** 城 LOD 阈值：屏幕投影直径（像素）。 */
    public static final double ICON_THRESHOLD_PX = 48.0;
    /** 迟滞带宽度（±10%）：进带时保持上次状态，防抖。 */
    public static final double ICON_HYSTERESIS = 0.10;
    /** 屏幕投影小于这么多像素的精灵不画（工单 §5）。 */
    public static final float MIN_PIXELS = 2.0f;
    /**
     * 房子精灵在屏幕上的最小直径（像素）：24。
     *
     * <p>原版远景没有「城图标」这一档（15 张官方截图 + 236 帧视频里主画面零次出现图标），城市拉远就是
     * 房子变小，再远整片不画。所以远城画「一坨小房子」，每栋都按距离把世界尺寸抬到屏幕上至少 24 px，
     * 见 {@link #minScreenBlocks}。</p>
     */
    public static final float MIN_HOUSE_SCREEN_PX = 24.0f;
    /** 小房子堆的栋数范围（城 LOD 在 PILE 时）。 */
    public static final int PILE_MIN_HOUSES = 3;
    public static final int PILE_MAX_HOUSES = 5;
    /**
     * 屏幕兜底尺寸的档位倍率：{@code blocks = base * 1.15^k}。
     *
     * <p>不量化的话尺寸每帧随 distance 连续变，stamp 每帧都变、顶点每帧重建，G58 的 3 ms 直接超。
     * 吸附到档位后只有跨档才重建。</p>
     */
    public static final double ICON_TIER_RATIO = 1.15;
    /**
     * 屏幕兜底尺寸档位的「粘滞」倍率：往回走要跨过这么远才降档，往远走一超就升档。
     *
     * <p>比 {@link #ICON_TIER_RATIO} 再宽 10%，是为了让相机距离抖 ±5% 时档位绝对不动
     * （只宽 1.15 的话，值落在档位下沿附近时 5% 抖动仍会翻档）。</p>
     */
    public static final double ICON_STICKY_RATIO = ICON_TIER_RATIO * 1.1;
    /** 城的两种画法。 */
    public enum CityLod {
        /** 屏幕投影直径 < 48 px：画一坨 3–5 栋小房子（原版的远景城就是这个观感，没有单独图标）。 */
        PILE,
        /** ≥ 48 px：在城建范围内撒房子精灵。 */
        SCATTER
    }

    /** 一栋散房：相对城中心的偏移（格）、边长（格）、绕竖轴旋转的 90° 份数。 */
    public record HousePlacement(float dx, float dz, int blocks, int quarterTurns) {}

    private SpriteMath() {}

    // ------------------------------------------------------------ hash

    /** SplitMix64 收尾：把任意 long 打散成雪崩分布的 long。 */
    public static long mix64(long value) {
        long z = value + 0x9E3779B97F4A7C15L;
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    /** 二维坐标 + 种子 → 64 位 hash。 */
    public static long hash2(long seed, int x, int z) {
        long h = seed ^ (x * 0x9E3779B97F4A7C15L) ^ (z * 0xC2B2AE3D27D4EB4FL);
        return mix64(h);
    }

    /** [0, 1) 的确定性随机数。 */
    public static double hash01(long seed, int x, int z) {
        return (hash2(seed, x, z) >>> 11) * 0x1.0p-53;
    }

    /** 0..3 的确定性四象限。 */
    public static int hashQuarter(long seed, int x, int z) {
        return (int) (hash2(seed, x, z) >>> 62);
    }

    // ------------------------------------------------------------ 相机 / 投影（G58 的判定口径）

    /**
     * 每格世界长度在屏幕上摊多少像素：{@code 屏幕高度 / (2 tan(fovY/2))}。
     *
     * <p>透视投影下距离 d 的物体，屏幕高度 = 世界高度 × 这个数 / d。</p>
     *
     * @param screenHeight 帧缓冲高度（像素）
     * @param fovY         垂直视场角（弧度）
     */
    public static float pixelsPerBlock(float screenHeight, float fovY) {
        double half = Math.tan(fovY * 0.5);
        if (half < 1.0E-4) {
            half = 1.0E-4;
        }
        return (float) (screenHeight / (2.0 * half));
    }

    /**
     * 直径 {@code diameterBlocks} 的东西在距离 {@code distance} 处的屏幕直径（像素）。
     *
     * @param diameterBlocks 世界直径（格）
     * @param distance       到相机的距离（格）
     * @param pixelsPerBlock {@link #pixelsPerBlock}
     */
    public static double projectedDiameterPx(double diameterBlocks, double distance, float pixelsPerBlock) {
        return diameterBlocks * pixelsPerBlock / Math.max(distance, 1.0);
    }

    // ------------------------------------------------------------ 城 LOD（G53）

    /**
     * 城 LOD 判定（带迟滞）：直径 < 48→小房子堆、≥ 48→散房；落在 48±10% 带里保持上次。
     *
     * @param diameterPx 城的屏幕投影直径（像素）
     * @param previous   上一次的画法；{@code null} = 第一次判定
     */
    public static CityLod cityLod(double diameterPx, CityLod previous) {
        if (previous == null) {
            return diameterPx < ICON_THRESHOLD_PX ? CityLod.PILE : CityLod.SCATTER;
        }
        double lower = ICON_THRESHOLD_PX * (1.0 - ICON_HYSTERESIS); // 43.2
        double upper = ICON_THRESHOLD_PX * (1.0 + ICON_HYSTERESIS); // 52.8
        if (previous == CityLod.PILE) {
            // 只有明确超过上沿才切散房；43~52.8 都继续画小房子堆。
            return diameterPx > upper ? CityLod.SCATTER : CityLod.PILE;
        }
        return diameterPx < lower ? CityLod.PILE : CityLod.SCATTER;
    }

    /**
     * 小房子堆的栋数：3–5 栋，按城 id 定死（同一座城每帧一样，不会闪）。
     *
     * <p>原版远景城就是「一坨小房子」，没有单独图标；投影小于 48 px 时用这一坨顶上，
     * 观感上仍是一堆建筑而不是一个符号。</p>
     */
    public static int pileHouseCount(int cityId) {
        long h = mix64(cityId * 0x9E3779B97F4A7C15L + 0x51ED270BL);
        return PILE_MIN_HOUSES + (int) Math.floorMod(h >>> 33, (long) (PILE_MAX_HOUSES - PILE_MIN_HOUSES + 1));
    }

    /**
     * 小房子堆的落点/尺寸/朝向：3–5 栋紧紧挤在城心周围，按城 id 确定性撒点。
     *
     * <p>哈希基值跟 {@link #scatterHouses} 完全一样（{@code mix64(cityId * 0x9E3779B97F4A7C15L + i)}），
     * 所以 PILE ↔ SCATTER 切换时前几栋房子位置不变，只是簇变密，不会有「重撒一遍」的跳动。
     * 半径取疆域半径的 0.3 倍并夹在 4–12 格：远了看着散，近了挤成一团。</p>
     */
    public static List<HousePlacement> pileHouses(int cityId, int territoryRadius) {
        int count = pileHouseCount(cityId);
        double radius = Math.min(12.0, Math.max(4.0, territoryRadius * 0.3));
        List<HousePlacement> out = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            long base = mix64(cityId * 0x9E3779B97F4A7C15L + i);
            HousePlacement placed = null;
            for (int attempt = 0; attempt < 24; attempt++) {
                long h = attempt == 0 ? base : mix64(base + attempt * 0x94D049BB133111EBL);
                double angle = ((h >>> 11) & 0x1FFFFFFFFFFFFFL) * 0x1.0p-53 * Math.PI * 2.0;
                double radial = ((h >>> 40) & 0xFFFFFFL) / (double) 0x1000000L;
                double r = radius * Math.sqrt(radial);
                float dx = (float) (Math.cos(angle) * r);
                float dz = (float) (Math.sin(angle) * r);
                boolean overlaps = false;
                for (HousePlacement other : out) {
                    double ox = dx - other.dx();
                    double oz = dz - other.dz();
                    // 堆得比散房紧：间距 2 格就够，允许边缘贴着，看着像连片的房子。
                    if (ox * ox + oz * oz < 4.0) {
                        overlaps = true;
                        break;
                    }
                }
                if (!overlaps) {
                    int span = HOUSE_MAX_BLOCKS - HOUSE_MIN_BLOCKS + 1;
                    int blocks = HOUSE_MIN_BLOCKS + (int) Math.floorMod(h >>> 24, (long) span);
                    placed = new HousePlacement(dx, dz, blocks, (int) (h >>> 62));
                    break;
                }
            }
            if (placed == null) {
                long h = mix64(base + 31 * 0x94D049BB133111EBL);
                double angle = (h >>> 11) * 0x1.0p-53 * Math.PI * 2.0;
                double r = radius * Math.sqrt(((h >>> 40) & 0xFFFFFFL) / (double) 0x1000000L);
                placed = new HousePlacement((float) (Math.cos(angle) * r), (float) (Math.sin(angle) * r), 5, 0);
            }
            out.add(placed);
        }
        return out;
    }

    /**
     * 屏幕兜底后的世界宽度（格）：{@code max(base, minScreenPx / pixelsPerBlock * distance)}，向上吸附到
     * {@code base * 1.15^k} 的档位。
     *
     * <p>近距离（屏幕上本来就够大）返回 {@code baseWorldBlocks}，不会比工单的 20 / 10 格更小；
     * 远距离把精灵吹大到屏幕上至少 {@code minScreenPx} 像素，俯瞰全盘时一排小房子还认得出是城。
     * 返回的是档位值，不是连续值——相机静止时同一档位不变，stamp 才稳得住。</p>
     *
     * @param distance        城到相机的三维距离（格）
     * @param pixelsPerBlock  {@link #pixelsPerBlock}（距离 1 格处的像素焦距）
     * @param minScreenPx     这个精灵在屏幕上的最小直径（像素）
     * @param baseWorldBlocks 基准宽度（房子精灵 10 格）
     */
    public static float minScreenBlocks(double distance, float pixelsPerBlock, float minScreenPx, float baseWorldBlocks) {
        float base = Math.max(0.5f, baseWorldBlocks);
        float ppb = Math.max(pixelsPerBlock, 1.0E-4f);
        double wanted = (double) Math.max(0.0f, minScreenPx) / ppb * Math.max(distance, 1.0);
        if (!(wanted > base)) {
            return base;
        }
        // 向上取档：base * ratio^k >= wanted。（减 1e-9 是为了别让浮点误差把正好压线的值顶到下一档）
        double k = Math.ceil(Math.log(wanted / base) / Math.log(ICON_TIER_RATIO) - 1.0E-9);
        if (k <= 0) {
            return base;
        }
        return (float) (base * StrictMath.pow(ICON_TIER_RATIO, k));
    }

    /**
     * 带迟滞的版本：相机原地小幅抖动时尺寸不动，只有真正跨过一整档才换。
     *
     * <p>纯量化（上一版）有个边界问题：{@code wanted} 正好压在档位下沿时，距离抖 1% 都会翻档，
     * 翻了档 stamp 就变、顶点就重建，静态画面下相机微抖会一直重建。这里照 {@link #cityLod} 的做法
     * 用上一次的档位兜住：</p>
     * <ul>
     *   <li>{@code wanted} 落在 {@code (previous / 1.265, previous]} 里 → 保持 {@code previous}
     *       （此时屏幕尺寸只比 {@code minScreenPx} 更大，兜底不会破）；</li>
     *   <li>超出这个带 → 按 {@link #minScreenBlocks(double, float, float, float)} 重新取档。</li>
     * </ul>
     *
     * @param previous 上一次的档位值；{@code <= 0} = 第一次算
     */
    public static float minScreenBlocks(double distance, float pixelsPerBlock, float minScreenPx,
                                        float baseWorldBlocks, float previous) {
        if (previous > 0.0f) {
            float ppb = Math.max(pixelsPerBlock, 1.0E-4f);
            double wanted = (double) Math.max(0.0f, minScreenPx) / ppb * Math.max(distance, 1.0);
            if (wanted > 0.0 && wanted <= previous && wanted > previous / ICON_STICKY_RATIO) {
                return previous;
            }
        }
        return minScreenBlocks(distance, pixelsPerBlock, minScreenPx, baseWorldBlocks);
    }

    // ------------------------------------------------------------ 散房（G54）

    /** 一座城撒几栋房：随 tier / 人口涨，封顶 48。 */
    public static int houseCount(int tier, int population) {
        return Math.min(HOUSE_CAP, 4 + Math.max(0, tier) * 8 + Math.max(0, population) / 120);
    }

    /** 散房半径：取疆域半径的 55%，最少 8 格。 */
    public static double houseRadius(int territoryRadius) {
        return Math.max(8.0, territoryRadius * 0.55);
    }

    /**
     * 撒房子：位置只跟 {@code cityId} 有关（同一 id 两次调用逐位相同），不同 id 不同。
     *
     * @param cityId         城 id
     * @param tier           城等级
     * @param population     人口
     * @param territoryRadius 疆域半径（格）
     */
    public static List<HousePlacement> scatterHouses(int cityId, int tier, int population, int territoryRadius) {
        int count = houseCount(tier, population);
        double radius = houseRadius(territoryRadius);
        List<HousePlacement> out = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            // 工单 §4.3 定死的基 hash：mix64(cityId * 0x9E3779B97F4A7C15L + i)；
            // 重摇（撞了别的房子）时在这个基值上再滚一轮，保证同一 cityId 永远同一套位置。
            long base = mix64(cityId * 0x9E3779B97F4A7C15L + i);
            HousePlacement placed = null;
            for (int attempt = 0; attempt < 24; attempt++) {
                long h = attempt == 0 ? base : mix64(base + attempt * 0x94D049BB133111EBL);
                double angle = ((h >>> 11) & 0x1FFFFFFFFFFFFFL) * 0x1.0p-53 * Math.PI * 2.0;
                double radial = ((h >>> 40) & 0xFFFFFFL) / (double) 0x1000000L;
                // 0.92：留出房子自身半宽的余量，保证整栋都在 radius 内。
                double r = radius * 0.92 * Math.sqrt(radial);
                float dx = (float) (Math.cos(angle) * r);
                float dz = (float) (Math.sin(angle) * r);
                boolean overlaps = false;
                for (HousePlacement other : out) {
                    double ox = dx - other.dx();
                    double oz = dz - other.dz();
                    if (ox * ox + oz * oz < 9.0) {
                        overlaps = true;
                        break;
                    }
                }
                if (!overlaps) {
                    int span = HOUSE_MAX_BLOCKS - HOUSE_MIN_BLOCKS + 1;
                    int blocks = HOUSE_MIN_BLOCKS + (int) Math.floorMod(h >>> 24, (long) span);
                    placed = new HousePlacement(dx, dz, blocks, (int) (h >>> 62));
                    break;
                }
            }
            if (placed == null) {
                // 24 次都撞：放宽重叠限制硬放一个，保证数量不缩水（仍然确定性）。
                long h = mix64(base + 31 * 0x94D049BB133111EBL);
                double angle = (h >>> 11) * 0x1.0p-53 * Math.PI * 2.0;
                double r = radius * 0.92 * Math.sqrt(((h >>> 40) & 0xFFFFFFL) / (double) 0x1000000L);
                placed = new HousePlacement((float) (Math.cos(angle) * r), (float) (Math.sin(angle) * r), 4, 0);
            }
            out.add(placed);
        }
        return out;
    }

    // ------------------------------------------------------------ 树（G55）

    /**
     * 这一格是不是树：只有 FOREST 色号才可能长；概率 1/6。
     *
     * @param seed         树盐（客户端用固定 {@link #TREE_SALT}）
     * @param x            格坐标
     * @param z            格坐标
     * @param paletteColor {@link TerrainPalette} 色号（heightmap.colorAt）
     */
    public static boolean treeAt(long seed, int x, int z, int paletteColor) {
        return paletteColor == TerrainPalette.FOREST && hash01(seed, x, z) < TREE_CHANCE;
    }

    /** 树的世界边长（格）：4/5/6，按坐标确定性取。 */
    public static int treeBlocks(long seed, int x, int z) {
        int span = TREE_MAX_BLOCKS - TREE_MIN_BLOCKS + 1;
        return TREE_MIN_BLOCKS + (int) (hash2(seed ^ 0x51ED270B5EEDL, x, z) >>> 59) % span;
    }

    /** 树 / 房子的落点微抖（±0.4 格），避免整格对齐的死板感。 */
    public static float jitter(long seed, int x, int z, int salt) {
        double v = hash01(seed ^ (0xA5A5A5A5L + salt * 0x9E3779B97F4A7C15L), x, z);
        return (float) ((v - 0.5) * 0.8);
    }
}
