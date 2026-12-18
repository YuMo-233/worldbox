package com.yumo233.worldbox.sim;

import com.yumo233.worldbox.sim.internal.ResidentNames;
import com.yumo233.worldbox.sim.internal.SandboxSim;
/**
 * 一个居民（ADR 0018，A1 只做身份，不做位置）。
 *
 * <p>名字、编号、出生日、所属城、职业 —— 就这些。A1 里居民不走路、不占格、不参与逐个体战斗，
 * 也没有皮肤 / 盔甲 / 纸片实体；这些是 A2 / A3 的事。人口数不是独立变量：一座城的
 * {@code population} 就是它名册里活人的个数（见 {@link SandboxSim#residentsOf(int)}）。</p>
 *
 * <p><b>编号</b>：{@link #id} 1 起自增，世界生命周期内不复用 —— 死人也不回收，免得 A3 做家族 /
 * 历史记录时把「另一个人」当成同一个人。<b>所属城</b>：{@link #cityId} 是 final，城破易主整批
 * 改归属时由 {@link SandboxSim} 用同 id / 同名字 / 同生日重建一个只换城的副本（见名册三个入口）。</p>
 */
public final class Resident {

    /** 居民编号。1 起自增，世界生命周期内不复用。 */
    public final int id;

    /** 所属城 id。城破易主时整批改归属（重建换城，不原地改）。 */
    public final int cityId;

    /** 显示名。中文，由 {@link ResidentNames} 确定性生成；A1 之后可能被改名指令覆盖。 */
    public String name;

    /** 职业。A1 只有 {@link ResidentDuty#CITIZEN}；A3 会加士兵 / 国王 / 首领。 */
    public ResidentDuty duty;

    /** 出生那天的 {@link SandboxSim#day()}。旧档补齐的人取 {@code day - (序号 % 20)}。 */
    public final long bornDay;

    /** 环境危害用的模拟血量（Item 435）；新居民满血，日结按规则扣。 */
    public float hazardHealth = SimHazardRules.RESIDENT_ENV_HEALTH;

    public Resident(int id, int cityId, String name, ResidentDuty duty, long bornDay) {
        this.id = id;
        this.cityId = cityId;
        this.name = name == null ? "" : name;
        this.duty = duty == null ? ResidentDuty.CITIZEN : duty;
        this.bornDay = bornDay;
    }

    /** 诊断命令用的一行：{@code #12 王芳 生于第34天}。 */
    public String describe() {
        return "#" + id + " " + name + " 生于第" + bornDay + "天";
    }

    @Override
    public String toString() {
        return describe();
    }
}
