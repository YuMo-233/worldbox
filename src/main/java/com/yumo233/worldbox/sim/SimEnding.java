package com.yumo233.worldbox.sim;

import com.yumo233.worldbox.sim.internal.SandboxSim;
import java.util.List;

/**
 * 一局终局的快照：一旦产生就冻结，直到本局结束。
 *
 * <p>item 302。只有 {@link Kind#LAST_POLITY}（存活政体只剩 1 个）与 {@link Kind#TIME_UP}
 * （走到天数上限）两种。{@link SandboxSim#tick()} 判定终局，结果随存档保存，供客户端读取。</p>
 */
public record SimEnding(Kind kind, long day, int victorPolityId, String victorName,
                        int lastRivalPolityId, String lastRivalName, int topScore,
                        List<ScoreRow> scoreboard, List<ChronicleRow> chronicle) {

    /** 终局类型（线上用 {@code ordinal()} 存，顺序不许改）。 */
    public enum Kind {
        /** 存活政体只剩一个。 */
        LAST_POLITY,
        /** 走到对局的天数上限。 */
        TIME_UP
    }

    /** 终局排行榜里的一行（排序与名次在 sim 里就定死）。 */
    public record ScoreRow(int rank, int polityId, String name, int score, int population, int cityCount) {
    }

    /** 编年史里的一行（{@code kind} = {@link SimEventKind} 的 ordinal）。 */
    public record ChronicleRow(long day, int kind, int polityId, String name) {
    }
}
