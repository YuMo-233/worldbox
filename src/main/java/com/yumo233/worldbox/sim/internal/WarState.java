package com.yumo233.worldbox.sim.internal;

/**
 * 一场战争的进程账（Item 310）。
 *
 * <p>改造前：一场攻城打完就无条件停战，所以「战争」只有一仗，输赢都无痛——攻方掉点兵，
 * 第二天人口重算又把驻军补满，等于零代价。现在一场战争要打到
 * 「征服 / 守方投降 / 攻方打不动 / 僵持和谈」之一才算结束，败方当场赔款，且阵亡的兵要靠
 * 「兵力欠账」慢慢长回来（见 {@link SandboxSim} 的 {@code replenishTroops}）。</p>
 *
 * <p><b>不存盘</b>：这是运行时账本，存档格式本单不动。读档后按「这场战争重新记账」处理，
 * 最坏情况是多打一仗才收场，不影响任何不变量。</p>
 */
public final class WarState {

    /** 战争怎么结束的。{@link #ONGOING} 表示还在打。 */
    public enum Outcome {
        /** 还在打。 */
        ONGOING,
        /** 攻方拿下一座城 —— 征服目标达成，攻方胜。 */
        CONQUEST,
        /** 攻方累计战损超过开战兵力的 {@link SimRules#WAR_ATTACKER_BREAK_PERCENT}% —— 攻方打不动了，守方胜。 */
        ATTACKER_BROKEN,
        /** 守方累计战损超过开战兵力的 {@link SimRules#WAR_SURRENDER_PERCENT}% —— 守方投降，攻方胜。 */
        SURRENDER,
        /** 打满 {@link SimRules#WAR_MAX_DAYS} 天 / {@link SimRules#WAR_MAX_BATTLES} 仗还没分胜负 —— 僵持和谈，谁都不赔。 */
        STALEMATE
    }

    /** 这场战争从哪天算起（首次交战那天）。 */
    public final long startDay;

    /** 结束那天；{@link #ONGOING} 时为 -1。 */
    public long endDay = -1L;

    /** 已经打了几仗。 */
    public int battles;

    /** 第一仗时攻方投入的兵力（后续投降 / 打不动都按它折算比例）。 */
    public int attackerStrength;

    /** 第一仗时守方的驻军（同上）。 */
    public int defenderStrength;

    /** 攻方累计阵亡。 */
    public int attackerLosses;

    /** 守方累计阵亡。 */
    public int defenderLosses;

    /** 被攻下的城数。 */
    public int citiesTaken;

    /** 胜方王国 id；僵持和谈为 0。 */
    public int winnerPolityId;

    /** 胜方实收的赔款粮草。 */
    public int reparationsFood;

    /** 败方被记下的兵力欠账（要好多天才能补回）。 */
    public int reparationsTroops;

    /** 结局；{@link Outcome#ONGOING} 表示还在打。 */
    public Outcome outcome = Outcome.ONGOING;

    WarState(long startDay) {
        this.startDay = startDay;
    }

    /** 这场战争还在打吗。 */
    public boolean ongoing() {
        return outcome == Outcome.ONGOING;
    }

    /** 一行文字描述，给调试指令、日志、测试断言用。 */
    public String describe() {
        return "战争 第" + startDay + "天起"
                + " 仗数" + battles
                + " 攻损" + attackerLosses + "/" + attackerStrength
                + " 守损" + defenderLosses + "/" + defenderStrength
                + " 下城" + citiesTaken
                + " 结局" + outcome
                + (winnerPolityId > 0 ? " 胜方国" + winnerPolityId : "")
                + (endDay >= 0L ? " 结束于第" + endDay + "天" : "");
    }

    @Override
    public String toString() {
        return describe();
    }
}
