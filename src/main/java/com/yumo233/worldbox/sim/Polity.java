package com.yumo233.worldbox.sim;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 一个王国（城邦联盟 / 王国 / 部落）。契约 §「Polity」定稿。
 *
 * <p>{@link #colorArgb} 是 ABGR 还是 ARGB 在 M4 再定；这里只存数字，M3/M5 渲染时再解释。</p>
 */
public final class Polity {

    public final int id;
    public String name;

    /** 旗帜 / 主色，一个打包好的颜色值。 */
    public int colorArgb;

    /** 首都城 id，0 表示还没有城。 */
    public int capitalCityId;

    /** 名下所有城 id，用 {@link LinkedHashSet} 保持插入顺序（确定性）。 */
    public final Set<Integer> cityIds = new LinkedHashSet<>();

    /**
     * 国内总兵力（各城驻军之和，不含在外行军的军队）。
     * 由 {@link SandboxSim} 每天重算并写入，别在外部改。
     */
    int troops;

    Polity(int id, String name, int colorArgb, int capitalCityId) {
        this.id = id;
        this.name = name;
        this.colorArgb = colorArgb;
        this.capitalCityId = capitalCityId;
    }

    /** 深拷贝，给 {@link SimView#snapshot()} 用。 */
    Polity(Polity other) {
        this.id = other.id;
        this.name = other.name;
        this.colorArgb = other.colorArgb;
        this.capitalCityId = other.capitalCityId;
        this.troops = other.troops;
        this.cityIds.addAll(other.cityIds);
    }

    /** 总兵力：所有城的驻军之和（不含在外行军中的军队）。 */
    public int totalTroops() {
        return troops;
    }

    /** 只读视图，给 M4 界面用。 */
    Set<Integer> cityIdsView() {
        return Collections.unmodifiableSet(new LinkedHashSet<>(cityIds));
    }

    /** 一行文字描述，给调试指令、日志、测试断言用。 */
    public String describe() {
        return "国#" + id + " " + name
                + " 城" + cityIds
                + " 兵" + totalTroops();
    }

    @Override
    public String toString() {
        return describe();
    }
}
