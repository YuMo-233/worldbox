package com.yumo233.worldbox.sim;

import com.yumo233.worldbox.sim.internal.ResidentNames;
import com.yumo233.worldbox.sim.internal.SandboxSim;
/** 持久身份和亲缘随居民迁移，年龄与职业按模拟日、城级派生。 */
public final class Resident {

    /** 居民编号。1 起自增，世界生命周期内不复用。 */
    public final int id;

    /** 所属城 id。城破易主时整批改归属（重建换城，不原地改）。 */
    public final int cityId;

    /** 显示名。中文，由 {@link ResidentNames} 确定性生成；A1 之后可能被改名指令覆盖。 */
    public String name;

    /** 职业。A1 只有 {@link ResidentDuty#CITIZEN}；A3 会加士兵 / 国王 / 首领。 */
    public ResidentDuty duty;
    public ResidentJob job = ResidentJob.NONE;
    public final ResidentAppearance appearance;
    public int parentA, parentB;
    public long lastBirthDay = -1L;
    public static final int CHILD_DAYS = 18;
    public static final int BIRTH_INTERVAL = 8;

    public boolean childAt(long day) {
        return parentA > 0 && day - bornDay < CHILD_DAYS;
    }

    public void assignJob(long day, int tier) {
        job = childAt(day) ? ResidentJob.CHILD : switch (duty) {
            case SOLDIER -> ResidentJob.WARRIOR;
            case LEADER, KING -> ResidentJob.NONE;
            case CITIZEN -> ResidentJob.vocation(id, tier);
        };
    }

    public Resident moveTo(int destination) {
        Resident moved = new Resident(id, destination, name, duty, bornDay, appearance);
        moved.hazardHealth = hazardHealth;
        moved.parentA = parentA;
        moved.parentB = parentB;
        moved.lastBirthDay = lastBirthDay;
        moved.job = job;
        return moved;
    }

    /** 出生那天的 {@link SandboxSim#day()}。旧档补齐的人取 {@code day - (序号 % 20)}。 */
    public final long bornDay;

    /** 环境危害用的模拟血量（Item 435）；新居民满血，日结按规则扣。 */
    public float hazardHealth = SimHazardRules.RESIDENT_ENV_HEALTH;

    public Resident(int id, int cityId, String name, ResidentDuty duty, long bornDay) {
        this(id, cityId, name, duty, bornDay, ResidentAppearance.founder(id));
    }

    public Resident(int id, int cityId, String name, ResidentDuty duty, long bornDay, ResidentAppearance appearance) {
        this.id = id;
        this.cityId = cityId;
        this.name = name == null ? "" : name;
        this.duty = duty == null ? ResidentDuty.CITIZEN : duty;
        this.bornDay = bornDay;
        this.appearance = java.util.Objects.requireNonNull(appearance);
    }

    /** 诊断命令用的一行：{@code #12 王芳 生于第34天}。 */
    public String describe() {
        return "#" + id + " " + name + " 生于第" + bornDay + "天" + (parentA == 0 ? "" : " 双亲 #" + parentA + "、#" + parentB);
    }

    @Override
    public String toString() {
        return describe();
    }
}
