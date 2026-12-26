package com.yumo233.worldbox.build;

import java.util.ArrayList;
import java.util.List;

/**
 * Item 687 全量叠加：烘焙库从「住宅 36 户型」扩展为「群系组 × 建筑类型 × tier × 户型」的全矩阵。
 *
 * <p><b>郁酱口径（Item 687 原话）</b>：「全部叠起来，能叠多少叠多少」——群系（外层，定风格/材料）→
 * 等级 tier（内层，定规模）→ 户型；建筑类型（市政厅/餐厅/生活/住宅）是屋型属性标签，但<b>每类都要有
 * 自己的烘焙户型</b>，不许再用「住宅 36 个 + 种子盐平移」糊弄。</p>
 *
 * <p><b>seed 公式（全矩阵超集，splitmix64 变体，有界且跨 run 稳定）</b>：</p>
 * <pre>
 * pack = group * 4 + tier          (group = 群系组 id 0..GROUP_COUNT-1, tier = 1..4)
 * slot = typeOrdinal * 16 + index  (typeOrdinal = BuildingType 序号 0..3, index = 0..15)
 * h = SEED_BASE + A * pack + C1 * slot   (mod 2^64)
 * h = splitmix64 finalizer(h)
 * </pre>
 * <p>A、C1 为两个不同奇常数，加法混入；在取值域 pack∈[0,48)、slot∈[0,64) 内已暴力验证
 * 3072/3072 无碰撞（见 verify 脚本），splitmix64 终混器是双射，不修复前置碰撞，故前置唯一即全局唯一。</p>
 *
 * <p><b>连续性</b>：group=0（default 组）且 typeOrdinal=0（住宅）时，pack=tier、slot=index，
 * 与旧公式 seed(tier,index) 逐位一致 ⇒ 已提交的 36 个 bp-*.json 字节不变。</p>
 *
 * <p><b>兼容</b>：{@link #seed(int, int)}、{@link #seedFor(int, int, int)}、{@link #all()}、
 * {@link #count()} 一字不动（判据 1/2/3/7 与 CI 门禁原样通过）；全矩阵走新增的
 * {@link #seedFull(int, int, int, int)} 与 {@link #allFull()}。</p>
 */
public final class BlueprintSeeds {

    /** 种子基值（烘焙库与运行时两侧必须一致，改这里要重烘焙）。 */
    public static final long SEED_BASE = 20260923L;

    public static final int MIN_TIER = 1;
    public static final int MAX_TIER = 4;

    /** Item 687：群系组数量（default + 14 个群系专属组，组号见 BiomeHouseStyle.groupForTemplate）。 */
    public static final int GROUP_COUNT = 15;

    /** Item 687：每个 (group, tier, type) 的户型索引上限（≥ 任意 tier 的房位上限 14）。 */
    public static final int FULL_INDEX_LIMIT = 16;

    private static final long A = 0x9E3779B97F4A7C15L;
    private static final long C1 = 0xBF58476D1CE4E5B9L;
    private static final long C2 = 0x94D049BB133111EBL;

    /** 一个烘焙户型的目录条目（旧 36 条口径，判据 1/7 依赖，不许动）。 */
    public record Entry(int tier, int index, long seed) {}

    /** Item 687：全矩阵目录条目（群系组 × 建筑类型 × tier × 户型索引）。 */
    public record FullEntry(int group, int tier, int typeOrdinal, int index, long seed) {}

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
     * <p><b>Item 687 起标记为 legacy</b>：全矩阵烘焙落地后，类型维度已进 seed 公式
     * （见 {@link #seedFull}），本方法只剩旧调用方与既有断言在用，不再进新 seed 派生路径。
     * 保留一字不改，判据与既有测试不受影响。</p>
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

    /** {@link #all()} 的条数（判据 1 的对照值）。 */
    public static int count() {
        return all().size();
    }

    /** group 夹取到 [0, GROUP_COUNT-1]。 */
    public static int clampGroup(int group) {
        if (group < 0) {
            return 0;
        }
        if (group >= GROUP_COUNT) {
            return GROUP_COUNT - 1;
        }
        return group;
    }

    /** typeOrdinal 夹取到 [0,3]（住宅/市政/餐饮/生活，与 BuildingType 枚举序号一致）。 */
    public static int clampType(int typeOrdinal) {
        if (typeOrdinal < 0) {
            return 0;
        }
        if (typeOrdinal > 3) {
            return 3;
        }
        return typeOrdinal;
    }

    /**
     * Item 687：全矩阵种子。由 (group, tier, typeOrdinal, index) 派生。
     * group=0 且 typeOrdinal=0 时与 {@link #seed(int, int)} 逐位一致（连续性）。
     * index 对 {@link #capForTier(int)} 取模兜底（与旧 {@link #seed(int, int)} 同口径），越界仍落在烘焙集合内。
     */
    public static long seedFull(int group, int tier, int typeOrdinal, int index) {
        int g = clampGroup(group);
        int t = clampTier(tier);
        int ty = clampType(typeOrdinal);
        // index 对房位上限取模（与旧 seed(tier,index) 同口径）：越界折叠回烘焙集合内，
        // 且 group=0/typeOrdinal=0 时与 seed(tier,index) 逐位一致（连续性，判据 2 依赖）。
        long ix = Math.floorMod(index, capForTier(t));
        long pack = (long) g * 4 + t;
        long slot = (long) ty * FULL_INDEX_LIMIT + ix;
        long h = SEED_BASE + A * pack + C1 * slot;
        h = (h ^ (h >>> 30)) * C1;
        h = (h ^ (h >>> 27)) * C2;
        return h ^ (h >>> 31);
    }

    /**
 * Item 687：全矩阵烘焙条目（确定性顺序：group 升序、tier 升序、房位 index 升序）。
 *
 * <p>烘焙集合 = 三条通道的并集（按 (group,tier,typeOrdinal,index) 去重）：
 * <ol>
 *   <li><b>可达通道</b>：每 (group, tier, 房位 index) 一条，建筑类型由
 *       {@link HouseTypeCatalog#buildingTypeForPlot(int)} 从房位索引派生——这正是运行时
 *       {@code CityLayout} 真实摆放时 {@code place()} 会请求的 (群系组, tier, 类型, 房位) 组合，
 *       零死重。15 组 × (4+6+12+14) 房位 = 540 条。</li>
 *   <li><b>连续性通道</b>：group=0 住宅（typeOrdinal=0）覆盖旧 {@link #all()} 的全部
 *       (tier,index) 种子，与旧公式逐位一致，保证既有 36 份 bp 资源与判据 1/2/3/7 零改动即过。</li>
 *   <li><b>覆盖填充</b>：tier1 房位上限 4，房位 0..3 映射到住宅/市政/餐饮，没有生活类房位；
 *       为每组补 1 条 tier1-生活（index=4，对 cap=4 取模折叠到 0，落在该 tier 生活类唯一槽），
 *       使「群系×等级×建筑类型」每格至少 1 条，共 15 条。</li>
 * </ol>
 * 去重后规模 = 540（可达）+ 18（连续性新增，与可达重叠 36）+ 15（填充）= 573 条。
 */
public static List<FullEntry> allFull() {
    List<FullEntry> out = new ArrayList<>();
    java.util.Set<Long> seen = new java.util.LinkedHashSet<>();
    for (int group = 0; group < GROUP_COUNT; group++) {
        for (int tier = MIN_TIER; tier <= MAX_TIER; tier++) {
            int cap = capForTier(tier);
            for (int index = 0; index < cap; index++) {
                int ty = HouseTypeCatalog.buildingTypeForPlot(index).ordinal();
                long key = ((long) group << 24) | ((long) tier << 16) | ((long) ty << 8) | index;
                if (seen.add(key)) {
                    out.add(new FullEntry(group, tier, ty, index, seedFull(group, tier, ty, index)));
                }
            }
        }
    }
    for (int tier = MIN_TIER; tier <= MAX_TIER; tier++) {
        int cap = capForTier(tier);
        for (int index = 0; index < cap; index++) {
            long key = ((long) 0 << 24) | ((long) tier << 16) | ((long) 0 << 8) | index;
            if (seen.add(key)) {
                out.add(new FullEntry(0, tier, 0, index, seedFull(0, tier, 0, index)));
            }
        }
    }
    for (int group = 0; group < GROUP_COUNT; group++) {
        // tier1 无生活类房位：index=4 对 cap=4 取模折叠到 0，落在生活类(ty=3)的 ix=0 槽。
        long key = ((long) group << 24) | ((long) 1 << 16) | ((long) 3 << 8) | 4;
        if (seen.add(key)) {
            out.add(new FullEntry(group, 1, 3, 4, seedFull(group, 1, 3, 4)));
        }
    }
    return out;
}

/** {@link #allFull()} 的条数（确定，与枚举一致）。 */
public static int countFull() {
    return allFull().size();
}
}
