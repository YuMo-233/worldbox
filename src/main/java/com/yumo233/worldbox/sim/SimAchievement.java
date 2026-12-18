package com.yumo233.worldbox.sim;

import java.util.List;

/**
 * 一条成就的解锁状态。
 *
 * <p>item 302。字段定稿不许改名：{@code id}（见下面五个常量）、{@code unlocked}、
 * {@code unlockedDay}（未解锁记 0，因为第 0 天还没过完，不会和「第 0 天解锁」撞车）。</p>
 *
 * <p>只记第一次解锁：解锁后即使条件不再成立（比如大城被攻下、联盟解散）也不回退，
 * 这是「成就」这个概念的常识口径。</p>
 */
public record SimAchievement(String id, boolean unlocked, long unlockedDay) {

    /** 任意一座城人口首次达到 1000。 */
    public static final String GREAT_CITY = "great_city";
    /** 第一次成立联盟。 */
    public static final String FIRST_ALLIANCE = "first_alliance";
    /** 第一次亲手灭掉一个王国。 */
    public static final String WAR_VICTOR = "war_victor";
    /** 打完一局（只剩一个王国）。 */
    public static final String WORLD_UNITED = "world_united";
    /** 熬到天数上限仍没被灭。 */
    public static final String TIME_SURVIVOR = "time_survivor";
    /** Item 403 Phase 5：第一次圈定一片地。 */
    public static final String LAND_SURVEYOR = "land_surveyor";
    /** Item 403 Phase 5：第一次完整办完一份长线计划。 */
    public static final String PLAN_FINISHER = "plan_finisher";

    /** 全部成就的固定顺序（快照与存档都按它遍历，保证确定性）。 */
    public static final List<String> IDS = List.of(
            GREAT_CITY, FIRST_ALLIANCE, WAR_VICTOR, WORLD_UNITED, TIME_SURVIVOR,
            LAND_SURVEYOR, PLAN_FINISHER);

    /** 成就条数。 */
    public static final int COUNT = IDS.size();
}
