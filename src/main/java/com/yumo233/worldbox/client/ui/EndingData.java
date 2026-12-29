package com.yumo233.worldbox.client.ui;

import java.util.List;
import java.util.Locale;

import com.yumo233.worldbox.sim.SimEnding;
import com.yumo233.worldbox.sim.SimEventKind;

/** 一局结束后供榜单和年表显示的服务端结果。 */
public record EndingData(
        String kind,
        long day,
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

    /** 采用服务端冻结的名次与得分，重新进服也不从当前城市反推结果。 */
    static EndingData from(SimEnding result) {
        if (result == null || result.victorPolityId() <= 0) return null;
        var scores = result.scoreboard().stream().map(row -> new ScoreRow(row.rank(), row.polityId(),
                row.name(), row.score(), row.population(), row.cityCount())).toList();
        var events = result.chronicle().stream().map(row -> new ChronicleRow(row.day(),
                eventKey(row.kind()), row.polityId(), row.name())).toList();
        return new EndingData(result.kind().name(), result.day(), result.victorPolityId(), result.victorName(),
                result.lastRivalPolityId(), result.lastRivalName(), result.topScore(), scores, events);
    }

    private static final SimEventKind[] EVENTS = SimEventKind.values();

    static String eventKey(int code) {
        if (code < 0 || code >= EVENTS.length) return "";
        SimEventKind kind = EVENTS[code];
        return kind == SimEventKind.ALLIANCE_FORMED ? "alliance" : kind.name().toLowerCase(Locale.ROOT);
    }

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

    public record ChronicleRow(long day, String kind, int polityId, String name) {}
}
