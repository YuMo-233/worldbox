package com.yumo233.worldbox.client.ui;

import java.util.List;

/**
 * 终局结算的数据契约（Item 304 只做界面，字段由机制侧 Item 302 产出）。
 *
 * <p>字段名<b>照契约原样</b>，一个都不许改：{@code kind} / {@code day} / {@code victorPolityId} /
 * {@code victorName} / {@code lastRivalPolityId} / {@code lastRivalName} / {@code topScore} /
 * {@code scoreboard[]} / {@code chronicle[]}。未结束时整份数据是 {@code null}
 * （见 {@link EndingClientState#ending()}），界面走空态。</p>
 *
 * <p>{@code kind} 只有两种：{@link #KIND_LAST_POLITY}（末国结算：只剩一国）与
 * {@link #KIND_TIME_UP}（时限到：按分数排名）。别的值界面当「不认识的结算」→ 空态，不猜。</p>
 */
public record EndingData(
        String kind,
        int day,
        int victorPolityId,
        String victorName,
        int lastRivalPolityId,
        String lastRivalName,
        int topScore,
        List<ScoreRow> scoreboard,
        List<ChronicleRow> chronicle) {

    /** 末国结算：场上只剩最后一方。 */
    public static final String KIND_LAST_POLITY = "LAST_POLITY";

    /** 时限到：按积分排名的结算。 */
    public static final String KIND_TIME_UP = "TIME_UP";

    public EndingData {
        scoreboard = scoreboard == null ? List.of() : List.copyOf(scoreboard);
        chronicle = chronicle == null ? List.of() : List.copyOf(chronicle);
    }

    public boolean lastPolity() {
        return KIND_LAST_POLITY.equals(kind);
    }

    public boolean timeUp() {
        return KIND_TIME_UP.equals(kind);
    }

    /** 积分榜一行：{@code rank / polityId / name / score / population / cityCount}。 */
    public record ScoreRow(int rank, int polityId, String name, int score, int population, int cityCount) {}

    /** 年表一行：{@code day / kind / polityId / name}。{@code kind} 是事件类型串（由 302 定）。 */
    public record ChronicleRow(int day, String kind, int polityId, String name) {}
}
