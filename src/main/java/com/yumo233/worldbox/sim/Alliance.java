package com.yumo233.worldbox.sim;

import com.yumo233.worldbox.sim.internal.DiplomacyOffice;
/**
 * 联盟：独立实体，不是 stance。
 *
 * <p>原版 WorldBox 里联盟有名字、旗帜色、成员表和 1~5 级；成员之间除了「结盟」这个关系本身，
 * 还各自保留 {@link Stance#ALLIANCE}（本批为了向后兼容现有的 {@code updateAiDiplomacy} 同时写两处）。</p>
 *
 * <p>等级只跟「存在了多久」有关：每过 {@link SimRules#ALLIANCE_LEVEL_UP_DAYS} 天升一级，封顶
 * {@link SimRules#ALLIANCE_MAX_LEVEL} 级。升级间隔是照原版「联盟随时间变强」的观感估的 ——
 * 原版没公开具体天数，20 天是让一局 60 天的快棋大约能摸到 3 级。</p>
 *
 * <p>纯数据 + 纯算术，不碰 {@code net.minecraft}。</p>
 */
public final class Alliance {

    /** 自增 id，从 1 开始。 */
    public final int id;

    /** 联盟名，建盟时按发起国名字拼出来，之后可以改（本批没有改名入口）。 */
    public String name;

    /** 旗帜色，ARGB。 */
    public int colorArgb;

    /** 成员王国 id，插入序 = 入盟顺序。 */
    public final java.util.Set<Integer> memberPolityIds = new java.util.LinkedHashSet<>();

    /** 建盟那天。等级按 {@code day - foundedDay} 算。 */
    public final long foundedDay;

    /** 当前等级 1~{@link SimRules#ALLIANCE_MAX_LEVEL}，由 {@link #refreshLevel(long)} 按天数推。 */
    public int level = 1;

    public Alliance(int id, String name, int colorArgb, long foundedDay) {
        this.id = id;
        this.name = name == null ? "" : name;
        this.colorArgb = colorArgb;
        this.foundedDay = Math.max(0L, foundedDay);
    }

    /** 拷贝构造：快照（{@code SimView}）要深拷，别让界面线程摸到活的成员表。 */
    public Alliance(Alliance other) {
        this.id = other.id;
        this.name = other.name;
        this.colorArgb = other.colorArgb;
        this.foundedDay = other.foundedDay;
        this.level = other.level;
        this.memberPolityIds.addAll(other.memberPolityIds);
    }

    public boolean has(int polityId) {
        return memberPolityIds.contains(polityId);
    }

    public int size() {
        return memberPolityIds.size();
    }

    /**
     * 按「存在天数」把 {@link #level} 推到该有的值。只升不降（成员退光了也不掉级，
     * 联盟本身由 {@link DiplomacyOffice} 负责删）。
     */
    public void refreshLevel(long day) {
        int wanted = levelForAge(Math.max(0L, day - foundedDay));
        if (wanted > level) {
            level = wanted;
        }
    }

    /**
     * 存在 {@code ageDays} 天时应该是几级。第 0 天 1 级，每满
     * {@link SimRules#ALLIANCE_LEVEL_UP_DAYS} 天 +1，封顶 5 级。
     */
    static int levelForAge(long ageDays) {
        int steps = (int) Math.max(0L, ageDays) / SimRules.ALLIANCE_LEVEL_UP_DAYS;
        return Math.min(SimRules.ALLIANCE_MAX_LEVEL, 1 + steps);
    }

    /** 本级带来的结构化加成。 */
    public AllianceBonuses allianceBonuses() {
        return AllianceBonuses.forLevel(level);
    }

    public String describe() {
        return "联盟#" + id + " " + name + " Lv" + level + " 成员" + memberPolityIds
                + "（" + allianceBonuses().describe() + "）";
    }

    @Override
    public String toString() {
        return describe();
    }
}