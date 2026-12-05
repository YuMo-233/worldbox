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
     * 小房子堆里两栋房子的中心距下限（格）：两栋半宽之和的 1.1 倍。
     *
     * <p>房子在多远都得在屏幕上留出一条缝，一堆里才数得出「几栋」；缝的大小跟着房子实际多大走，
     * 不能写死 2 格 —— 远看兜底会把房子从 4 格抬到 70 多格宽，写死 2 格必然叠成一坨色块。</p>
     */
    public static double pileMinGap(float houseBlocks) {
        return Math.max((double) HOUSE_MIN_BLOCKS, houseBlocks) * 1.1;
    }

    /**
     * 小房子堆的撒点半径（格）：跟散房同一口径（{@link #houseRadius}），但要先保证三栋摆得开。
     *
     * <p>三栋中心距都为 {@link #pileMinGap} 时外接圆半径是 {@code gap / √3}；这里取 {@code gap * 0.6}
     * （约 1.04 倍外接圆），随机撒点才有富余。疆域给不出这么大的圈时（近处房子才 4–8 格）还是按疆域那口径走。
     * 放宽这一条是必须的：24 px 下限下房子宽 75 格，半径若还封在疆域的一半，第二栋就放不进去，
     * 一堆退回一栋，「每座城 ≥2 栋」的达标线直接崩。</p>
     */
    public static double pileRadius(int territoryRadius, float houseBlocks) {
        return Math.max(houseRadius(territoryRadius), pileMinGap(houseBlocks) * 0.6);
    }

    /**
     * 一堆房子最多能摊到多远（格）：疆域半径的 1.2 倍（但不少于散房那口径）。
     *
     * <p>再大就跟隔壁城的房子撞在一起，屏幕上分不出「哪几栋是一座城」。</p>
     */
    public static double pileSpreadBudget(int territoryRadius) {
        return Math.max(houseRadius(territoryRadius), territoryRadius * 1.2);
    }

    /**
     * 这一堆实际放得下几栋：从 {@link #pileHouseCount} 往下试，直到「n 栋摆成正 n 边形」的圈
     * 装得进 {@link #pileSpreadBudget}。装不下就少放一栋 —— 宁可不摆，也不许叠成一团色块。
     */
    public static int pileHouseFit(int cityId, int territoryRadius, float houseBlocks) {
        double gap = pileMinGap(houseBlocks);
        double budget = pileSpreadBudget(territoryRadius);
        int count = Math.max(1, pileHouseCount(cityId));
        while (count > 1 && ringRadius(gap, count) > budget) {
            count--;
        }
        return count;
    }

    /** n 栋中心距都为 {@code gap} 摆成正 n 边形时的外接圆半径（n = 2 就是半个间距）。 */
    public static double ringRadius(double gap, int count) {
        if (count <= 1) {
            return 0.0;
        }
        if (count == 2) {
            return gap * 0.5;
        }
        return gap / (2.0 * Math.sin(Math.PI / count));
    }

    /**
     * 小房子堆的落点/尺寸/朝向：3–5 栋（装不下就少几栋）摊在城心周围，按城 id 确定性撒点。
     *
     * <p>位置不是「随机撒 + 撞了重摇」—— 24 px 下限下房子宽 75 格、间距下限 82 格，纯随机撒点
     * 第二次就几乎放不进去（实测城 0 只剩 1 栋）。这里改成构造式：把 n 栋摆成一个正 n 边形
     * （外接圆半径见 {@link #ringRadius}），角度严格等分、半径各自往外抖 0~12% ——
     * 外抖只会把两两距离拉大，所以间距一定 ≥ {@link #pileMinGap}，永远不会叠。</p>
     *
     * <p>哈希基值跟 {@link #scatterHouses} 完全一样（{@code mix64(cityId * 0x9E3779B97F4A7C15L + i)}），
     * 所以 PILE ↔ SCATTER 切换时前几栋房子位置不变，只是簇变密，不会有「重撒一遍」的跳动。</p>
     *
     * @param cityId          城 id
     * @param territoryRadius 疆域半径（格）
     * @param houseBlocks     这一堆房子当前的世界宽度（格，已按屏幕兜底取过档）
     */
    public static List<HousePlacement> pileHouses(int cityId, int territoryRadius, float houseBlocks) {
        int count = pileHouseFit(cityId, territoryRadius, houseBlocks);
        double gap = pileMinGap(houseBlocks);
        double radius = Math.max(houseRadius(territoryRadius), ringRadius(gap, count));
        long seed = mix64(cityId * 0x9E3779B97F4A7C15L);
        double phase = ((seed >>> 11) & 0x1FFFFFFFFFFFFFL) * 0x1.0p-53 * Math.PI * 2.0;
        double slot = Math.PI * 2.0 / count;
        double[] px = new double[count];
        double[] pz = new double[count];
        long[] hashes = new long[count];
        for (int i = 0; i < count; i++) {
            long h = mix64(seed + i * 0x9E3779B97F4A7C15L);
            hashes[i] = h;
            // 角度严格等分（正 n 边形）：任何角度抖动都会让弦长缩到间距以下；变化靠「整堆相位 + 半径外抖」
            double angle = phase + slot * i;
            // 只往外抖：抖大了间距只会更宽，抖小了下面统等比放大
            double r = radius * (1.0 + 0.12 * (((h >>> 40) & 0xFFFFFFL) / (double) 0x1000000L));
            px[i] = Math.cos(angle) * r;
            pz[i] = Math.sin(angle) * r;
        }
        double minDist = Double.MAX_VALUE;
        for (int i = 0; i < count; i++) {
            for (int j = i + 1; j < count; j++) {
                minDist = Math.min(minDist, Math.hypot(px[i] - px[j], pz[i] - pz[j]));
            }
        }
        double scale = minDist < gap ? gap / minDist : 1.0;
        List<HousePlacement> out = new ArrayList<>(count);
        int span = HOUSE_MAX_BLOCKS - HOUSE_MIN_BLOCKS + 1;
        for (int i = 0; i < count; i++) {
            int blocks = HOUSE_MIN_BLOCKS + (int) Math.floorMod(hashes[i] >>> 24, (long) span);
            out.add(new HousePlacement((float) (px[i] * scale), (float) (pz[i] * scale),
                    blocks, (int) (hashes[i] >>> 62)));
        }
        return out;
    }

    /**
     * 城禁区半径（格）：城的<b>建筑脚印</b>（堆半径 + 半栋房子）再加半棵树。
     *
     * <p>城地坪是按地形调色板重算的，城心本来就可能落在 FOREST 绿上，光判高度图颜色挡不住树；
     * 禁区按这个半径圆一圈，树冠搭不到房子上。</p>
     *
     * <p>半径必须跟「房子实际撒到哪儿」走，不能只按 {@link #houseRadius}（那是近景散房的口径）：
     * 俯瞰时一栋房子被屏幕兜底吹到 75 格宽、堆半径 50 格，若还按疆域口径的 22 格圈禁区，
     * 树照旧长在三栋房子中间 —— 实拍量到城 bbox 内树绿 11~18%（判据 ≤3%）。</p>
     *
     * @param territoryRadius 疆域半径（格）
     * @param houseBlocks     这一档房子的世界宽度（格，已按屏幕兜底取过档）
     */
    public static double treeExclusionRadius(int territoryRadius, float houseBlocks) {
        double spread = Math.max(houseRadius(territoryRadius),
                pileRadius(territoryRadius, houseBlocks) + houseBlocks / 2.0);
        return spread + TREE_MAX_BLOCKS / 2.0;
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
