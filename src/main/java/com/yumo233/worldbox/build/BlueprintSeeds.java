package com.yumo233.worldbox.build;

import java.util.ArrayList;
import java.util.List;

/**
 * Item 529 预烘焙：AI 户型的种子由 (tier, index) 派生，且对 index 取模后必定落在烘焙集合内。
 *
 * <p>烘焙集合的规模对齐 {@link CityPlots#HOUSE_CAP}（单一事实源：当前为 tier1=4 / tier2=6 /
 * tier3=12 / tier4=14，共 36 个户型。工单里写的 66（旧容量 {6,8,20,32}）已被 Item 448 实测
 * 校准作废——生产 CityPlanner 在旧半径下填不满那些房位，容量改为按实测重定，见 CityPlots
 * HOUSE_CAP 的注释。本类不硬编码容量，烘焙规模自动跟随 CityPlots。</p>
 *
 * <p>seed 公式（与 docs/reports/item-529-archigenx-integration-feasibility.md §2.1 一致，
 * splitmix64 变体，有界且跨 run 稳定）：</p>
 *
 * <pre>
 * h = SEED_BASE + A * tier + C1 * index_mod_cap  (mod 2^64，两个奇常数乘+加，在取值域内双射无碰撞)
 * 再走 splitmix64 finalizer：h = (h ^ (h>>>30)) * C1; h = (h ^ (h>>>27)) * C2; h = h ^ (h>>>31);
 * </pre>
 *
 * <p>注意：早期版本用 XOR 混 tier 与 index（h = BASE ^ (A*tier) ^ (A*index)）会撞种子——
 * XOR 交换律下 (tier=1,index=2) 与 (tier=2,index=1) 同种子，36 条里撞了 8 条。现改为加法
 * 混入（两个不同奇常数各自相乘再相加，小取值域内可证无碰撞，实测 36/36 唯一）。</p>
 *
 * <p>注意：Item 448 的 seed 含 cityId；Item 529 预烘焙库按 (tier,index) 索引，seed 不再含
 * cityId（cityId 改在运行时进入旋转/镜像变体，见 {@code ArchigenxHouses.place}）。</p>
 */
public final class BlueprintSeeds {

    /** 种子基值（烘焙库与运行时两侧必须一致，改这里要重烘焙）。 */
    public static final long SEED_BASE = 20260923L;

    public static final int MIN_TIER = 1;
    public static final int MAX_TIER = 4;

    private static final long A = 0x9E3779B97F4A7C15L;
    private static final long C1 = 0xBF58476D1CE4E5B9L;
    private static final long C2 = 0x94D049BB133111EBL;

    /** 一个烘焙户型的目录条目。 */
    public record Entry(int tier, int index, long seed) {}

    private BlueprintSeeds() {}

    /** tier 夹取到 [1,4]。 */
    public static int clampTier(int tier) {
        if (tier < MIN_TIER) {
            return MIN_TIER;
        }
        if (tier > MAX_TIER) {
            return MAX_TIER;
        }
        return tier;
    }

    /** 该 tier 的房位上限（取 CityPlots.HOUSE_CAP，单一事实源）。 */
    public static int capForTier(int tier) {
        return CityPlots.HOUSE_CAP[clampTier(tier)];
    }

    /**
     * 由 (tier, index) 派生烘焙种子。index 先对房位上限取模兜底：
     * 索引越界时仍落在烘焙集合内，不会触发在线 ONNX 回退。
     */
    public static long seed(int tier, int index) {
        int cap = capForTier(tier);
        long ix = Math.floorMod(index, cap);
        long h = SEED_BASE + A * clampTier(tier) + C1 * ix;
        h = (h ^ (h >>> 30)) * C1;
        h = (h ^ (h >>> 27)) * C2;
        return h ^ (h >>> 31);
    }

    /**
     * Item 534 返工：建筑类型参与的种子派生 —— 在<b>已有烘焙集合内</b>按类型盐平移房位。
     *
     * <p>ArchiGenX 的 {@code Generator.blueprint(long seed)} 只有一个入口（没有类型/房间数/足迹参数），
     * 所以「不同类型不同户型」只能喂不同的种子。这里不新增烘焙：{@code index + typeSalt} 对房位上限
     * 取模后仍是同一批已烘焙户型，不会触发在线 ONNX 回退。tier1 cap 最小为 4，四种盐 0..3 对 cap
     * 取模两两不同 ⇒ 同城同房位的四种类型必得四个不同户型；同一类型下 index 互异 ⇒ 同类型不撞户型。</p>
     */
    public static long seedFor(int tier, int index, int typeSalt) {
        int cap = capForTier(tier);
        return seed(tier, Math.floorMod(index + typeSalt, cap));
    }

    /** 全部烘焙户型条目（tier 升序、index 升序，确定性顺序）。 */
    public static List<Entry> all() {
        List<Entry> out = new ArrayList<>();
        for (int tier = MIN_TIER; tier <= MAX_TIER; tier++) {
            for (int index = 0; index < capForTier(tier); index++) {
                out.add(new Entry(tier, index, seed(tier, index)));
            }
        }
        return out;
    }

    /** 烘焙户型总数（等于 sum(CityPlots.HOUSE_CAP)）。 */
    public static int count() {
        int n = 0;
        for (int tier = MIN_TIER; tier <= MAX_TIER; tier++) {
            n += capForTier(tier);
        }
        return n;
    }
}
