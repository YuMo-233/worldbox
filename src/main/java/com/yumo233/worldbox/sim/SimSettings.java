package com.yumo233.worldbox.sim;

/**
 * 根目录配置的只读投影（ADR 0027 第 2 节端口）。
 *
 * <p>模拟核心需要读根目录 {@code Config} 里的 {@code SIM_*} 配置项。按 ADR，sim 不再直接
 * import {@code Config}，改为定义本端口，由根目录 {@code Config} 适配、{@code WorldBoxMod} 注入。</p>
 *
 * <p>按类型取值：只暴露模拟核心实际读取的 {@code SIM_*} 配置项，整数 / 布尔两类，不扩第三种。</p>
 */
public interface SimSettings {

    /** {@code Config.SIM_SETTLE_MIN_DISTANCE}：新城之间的最小间距。 */
    int settleMinDistance();

    /** {@code Config.SIM_TECH_FOOD_THRESHOLD}：解锁科技的粮食阈值。 */
    int techFoodThreshold();

    /** {@code Config.SIM_MARCH_SPEED}：每天行军格数。 */
    int marchSpeed();

    /** {@code Config.SIM_AI_POLITIES}：开局额外放置的野生 AI 王国数量。 */
    int aiPolities();

    /** {@code Config.SIM_START_POPULATION}：开局人口。 */
    int startPopulation();

    /** {@code Config.SIM_CREATURE_ROSTER_CAP}：生物名册上限。 */
    int creatureRosterCap();

    /** {@code Config.SIM_CREATURE_AI_PERIOD_TICKS}：生物 AI 执行周期（tick）。 */
    int creatureAiPeriodTicks();

    /** {@code Config.SIM_CREATURE_RESPAWN_PER_DAY}：每天生物重生数量。 */
    int creatureRespawnPerDay();

    /** {@code Config.SIM_BANDIT_RAID_ENABLED}：匪帮袭击开关。 */
    boolean banditRaidEnabled();

    default boolean autoDisasters() { return false; }

    /** {@code Config.SIM_BANDIT_RAID_MIN_DAY}：匪帮袭击最早开始的天数。 */
    int banditRaidMinDay();

    /** {@code Config.SIM_BANDIT_RAID_INTERVAL_DAYS}：匪帮袭击间隔天数。 */
    int banditRaidIntervalDays();
}
