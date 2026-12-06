package com.yumo233.worldbox.sim;

/**
 * 城策：每座城三选一，改的是这座城在模拟里的一组权重，不是另一套玩法。
 *
 * <ul>
 *   <li>{@link #MUSTER} 征兵 —— 驻军更多、吃得多一点、长得慢一点，自动分城冷却翻倍；</li>
 *   <li>{@link #EXPAND} 扩张 —— <b>默认档，所有系数都是 1.0</b>，即改造前的原始行为；</li>
 *   <li>{@link #DEFEND} 守城 —— 驻军略多、吃得省一点、城防更硬，但永不自动分城、AI 也不从这里出兵。</li>
 * </ul>
 *
 * <p>数值本身不在这里，全部在 {@link SimRules}（{@code garrisonMultiplier} /
 * {@code foodConsumptionMultiplier} / {@code growthMultiplier} / {@code defenseMultiplier} 等）。
 * 这个枚举只管「叫什么、存档里怎么写字」，不 import 任何 {@code net.minecraft}。</p>
 *
 * <p>为什么默认档一个数字都不改：现成的模拟本来就是扩张向（自动分城 + 驻军 = 人口 / 10），
 * 默认档系数全 1.0 才能让既有的七十条 GameTest 数值一格不差。</p>
 */
public enum CityPolicy {

    /** 征兵：驻军 ×1.5，粮耗 ×1.10，人口增长 ×0.90，自动分城冷却 ×2。 */
    MUSTER("muster", "征兵"),

    /** 扩张：默认档，系数全 1.0（等于改造前的行为）。 */
    EXPAND("expand", "扩张"),

    /** 守城：驻军 ×1.2，粮耗 ×0.95，增长 ×0.95，城防 ×1.15，不自动分城也不自动出兵。 */
    DEFEND("defend", "守城");

    /** 新城 / 老存档 / 读不出来时的兜底档。 */
    public static final CityPolicy DEFAULT = EXPAND;

    private final String id;
    private final String displayName;

    CityPolicy(String id, String displayName) {
        this.id = id;
        this.displayName = displayName;
    }

    /** 存档里写的那个词（小写 ASCII，跨语言不影响）。 */
    public String id() {
        return id;
    }

    /** 给人看的中文名（指令回话、城列表用）。 */
    public String displayName() {
        return displayName;
    }

    /** {@code "muster"} / {@code "expand"} / {@code "defend"}，不认大小写与首尾空白；不认识返回 {@code null}。 */
    public static CityPolicy fromId(String id) {
        if (id == null) {
            return null;
        }
        String key = id.trim().toLowerCase(java.util.Locale.ROOT);
        for (CityPolicy policy : values()) {
            if (policy.id.equals(key)) {
                return policy;
            }
        }
        return null;
    }

    /**
     * 存档 / 快照里的字符串换回枚举，读不出来就当默认档（旧 v2 存档没有这一段）。
     *
     * @param id 存档里的政策词，可以是 {@code null}
     */
    public static CityPolicy fromIdOrDefault(String id) {
        CityPolicy policy = fromId(id);
        return policy == null ? DEFAULT : policy;
    }

    /** 空值兜底：{@code null} 当 {@link #DEFAULT}。 */
    public static CityPolicy orDefault(CityPolicy policy) {
        return policy == null ? DEFAULT : policy;
    }

    /** 三个合法词，给指令报错时列出来用（{@code muster / expand / defend}）。 */
    public static String idList() {
        StringBuilder sb = new StringBuilder();
        for (CityPolicy policy : values()) {
            if (sb.length() > 0) {
                sb.append(" / ");
            }
            sb.append(policy.id);
        }
        return sb.toString();
    }

    @Override
    public String toString() {
        return displayName;
    }
}
