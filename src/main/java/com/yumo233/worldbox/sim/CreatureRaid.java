package com.yumo233.worldbox.sim;

import com.yumo233.worldbox.sim.internal.SandboxSim;
/**
 * 一次强盗袭城（ADR 0024 第 3 节表格最后一行）。
 *
 * <p><b>它不是 {@link Battle}</b>：强盗的目标是抢，不是占城。所以这里没有王国 id、不进
 * {@code battleHistory}、不触发 {@code captureCity}、不改 {@code City.polityId}、**不产生 Battle**。
 * 它只记「打谁、还剩几个人、走到哪一步、结果如何」，结算走的是野兽那条最小伤害路径。</p>
 *
 * <p>阶段推进：{@code MUSTERING}（预警）→ {@code APPROACH}（从城外陆路行军）→
 * {@code ENGAGED}（抵达城下）→ {@code RETREATING}（有幸存者时撤退）→ {@code OVER}（结束）。</p>
 *
 * <p>自动触发的袭城前面多一段 {@code MUSTERING}（预警）：城先被点名、报一条事件，
 * 过了 {@link SimRules#CREATURE_RAID_WARN_DAYS} 天队伍才从城外上路。</p>
 */
public final class CreatureRaid {

    /** 袭城阶段。按 {@link #ordinal()} 落盘，只能往后追加。 */
    public enum RaidStage {
        /** 从城外陆路朝目标城行军。 */
        APPROACH,
        /** 抵达城下，与驻军交战。 */
        ENGAGED,
        /** 结束，详见 {@link CreatureRaid#outcome}。 */
        OVER,

        /**
         * 预警中：城已经被点了名，队伍还没上路（场上一个强盗都没有）。
         *
         * <p>与其它阶段不同：这一阶段的 {@link #remaining} 记的是「要来的人数」，不是「还剩的人数」。</p>
         */
        MUSTERING,
        /** 已结算得失，幸存队伍正在撤离。 */
        RETREATING;

        public static RaidStage fromOrdinal(int ordinal) {
            RaidStage[] values = values();
            return ordinal < 0 || ordinal >= values.length ? APPROACH : values[ordinal];
        }
    }

    /** 袭城结果。按 {@link #ordinal()} 落盘，只能往后追加。 */
    public enum RaidOutcome {
        /** 尚未有结局，或预警取消、队伍尚未出发。 */
        NONE,
        /** 驻军把强盗打退了。 */
        REPELLED,
        /** 强盗得手：城里被抢，但<b>不换旗</b>。 */
        SACKED,
        /** 队伍在期限内未能完成袭城，自行撤退。 */
        WITHDREW;

        public static RaidOutcome fromOrdinal(int ordinal) {
            RaidOutcome[] values = values();
            return ordinal < 0 || ordinal >= values.length ? NONE : values[ordinal];
        }
    }

    /** 袭城编号，1 起自增。 */
    public final int id;

    /** 目标城的编号。 */
    public final int targetCityId;

    /** 开始那天（{@link SandboxSim#day()} 的口径）。 */
    public final long startDay;

    /** 还剩几个强盗（活着的队伍成员数，每天推进时刷新）。 */
    public int remaining;

    /** 阶段。 */
    public RaidStage stage = RaidStage.APPROACH;

    /** 结果。 */
    public RaidOutcome outcome = RaidOutcome.NONE;

    /** 实抢粮、双方阵亡数和收尾前幸存强盗数。老档缺失时记 -1。 */
    public int foodStolen;
    public int banditDeaths;
    public int residentDeaths;
    public int survivors = -1;

    /** 开始撤离的模拟日；尚未撤离时为 -1。 */
    public long retreatDay = -1;

    public CreatureRaid(int id, int targetCityId, long startDay, int remaining) {
        this.id = id;
        this.targetCityId = targetCityId;
        this.startDay = startDay;
        this.remaining = Math.max(0, remaining);
    }

    /** 结束了吗。 */
    public boolean over() {
        return stage == RaidStage.OVER;
    }

    /** 还在预警期吗（城被点了名，队伍还没到）。 */
    public boolean mustering() {
        return stage == RaidStage.MUSTERING;
    }

    /** 诊断用的一行。 */
    public String describe() {
        return "#" + id + " 城" + targetCityId + " 第" + startDay + "天"
                + " 余" + remaining + " " + stage.name() + "/" + outcome.name();
    }

    @Override
    public String toString() {
        return describe();
    }
}
