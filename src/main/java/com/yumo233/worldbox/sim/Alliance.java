package com.yumo233.worldbox.sim;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 一个同盟（item 97 / 98 的面板要显示「所属联盟等级」）。
 *
 * <p>成员集合用 {@link LinkedHashSet}：遍历顺序 = 入盟顺序 = id 升序（入盟顺序跟 id 不完全一致，
 * 但同样确定），灭国时 {@link #members} 里的位置会被摘掉。</p>
 *
 * <p>等级 1~{@link DiplomacyOffice#MAX_ALLIANCE_LEVEL}，每次 {@code ALLIANCE_LEVEL_UP} 加一级。
 * v1 没有自动升级规则，只有 {@link SandboxSim#raiseAllianceLevel(int)} 显式调用。</p>
 */
public final class Alliance {

    /** 同盟 id（只增不减）。 */
    public final int id;

    /** 成员王国 id，入盟顺序。 */
    public final Set<Integer> members = new LinkedHashSet<>();

    /** 同盟名（暂时留空，界面显示「同盟 #id」）。 */
    public String name = "";

    /** 等级 1..{@link DiplomacyOffice#MAX_ALLIANCE_LEVEL}。 */
    public int level = 1;

    /** 成立当天。 */
    public long formedDay;

    Alliance(int id, long formedDay) {
        this.id = id;
        this.formedDay = formedDay;
    }

    /** 是不是这个王国的盟（含自己）。 */
    public boolean has(int polityId) {
        return members.contains(polityId);
    }

    /** 成员表（只读）。 */
    public Set<Integer> membersView() {
        return Collections.unmodifiableSet(members);
    }

    /** 成员数。 */
    public int size() {
        return members.size();
    }

    @Override
    public String toString() {
        return "Alliance#" + id + "(Lv" + level + ", " + members + ")";
    }
}
