package com.yumo233.worldbox.sim;

import com.yumo233.worldbox.sim.internal.CreatureLedger;
import com.yumo233.worldbox.sim.internal.ResidentNames;
import com.yumo233.worldbox.sim.internal.SandboxSim;
/**
 * 一头野兽（ADR 0024 决定第 1 条：模拟名册的轻量一等公民）。
 *
 * <p>与 {@link Resident} 的三条硬区别，本类上就能看出来：</p>
 * <ol>
 *   <li><b>没有名字、没有出生职业</b>——不接 {@code ResidentNames} / {@code ResidentDuty}；</li>
 *   <li><b>编号空间独立</b>——{@link #id} 由 {@link CreatureLedger#nextId()} 从独立的计数器发，
 *       与居民编号互不顶号；</li>
 *   <li><b>不进城市名册，不进人口</b>——{@code City.population} 仍然只等于
 *       {@code SandboxSim.residentsOf(cityId).size()}。</li>
 * </ol>
 *
 * <p>位置只存平面坐标 {@link #x} / {@link #z}（格）：y 由实体层按地形取，模拟层不关心高度。</p>
 */
public final class Creature {

    /** 野兽编号。1 起自增，世界生命周期内不复用（死掉的号也不回收）。 */
    public final int id;

    /** 物种。从生到死不变（不做进化 / 变异 / 亚种，见 ADR 0024 第 6 节）。 */
    public final CreatureSpecies species;

    /** 世界平面坐标（格，双精度）。由模拟层独家维护，实体层只跟着摆。 */
    public double x;
    public double z;

    /** 当前血量。&le; 0 就从野兽表移除。 */
    public float health;

    /** 当前状态（五态）。 */
    public CreatureState state = CreatureState.IDLE;

    /** 追猎目标：另一头野兽的编号；0 = 没有。 */
    public int targetCreatureId;

    /** 追猎 / 袭城目标城：城的编号；0 = 没有。 */
    public int targetCityId;

    /** 驯养这只羊的城市编号；0 表示野生。城市易主时牧群随城交接。 */
    public int herdCityId;

    /** 出生那天（{@link SandboxSim#day()} 的口径）。诊断与「补种节奏」用，不参与决策。 */
    public final long bornDay;

    /**
     * 游荡朝向（弧度）。只在本 tick 的移动里用，<b>不落盘</b>：
     * 重进世界后第一轮决策会重新掷一次，位置连续性不是契约要求。
     */
    public double heading;

    public Creature(int id, CreatureSpecies species, double x, double z, long bornDay) {
        this.id = id;
        this.species = species == null ? CreatureSpecies.SHEEP : species;
        this.x = x;
        this.z = z;
        this.health = this.species.maxHealth();
        this.bornDay = bornDay;
    }

    /** 血到 0 就算死。判定只有这一条，别处不许另写一套。 */
    public boolean isDead() {
        return health <= 0.0F;
    }

    /** 诊断用的一行：{@code #12 wolf 状态HUNT 血14.0 @123.5,88.0}。 */
    public String describe() {
        return "#" + id + " " + species.key()
                + " 状态" + state.name()
                + " 血" + String.format(java.util.Locale.ROOT, "%.1f", health)
                + " @" + String.format(java.util.Locale.ROOT, "%.1f,%.1f", x, z);
    }

    @Override
    public String toString() {
        return describe();
    }
}
