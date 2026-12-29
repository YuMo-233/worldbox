package com.yumo233.worldbox.client.ui;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import com.yumo233.worldbox.client.ui.EndingData.ChronicleRow;
import com.yumo233.worldbox.client.ui.EndingData.ScoreRow;

/**
 * 结算面板的排版规则（纯逻辑，不碰 Minecraft 类，单测直接喂数组）：
 * <ol>
 *   <li><b>积分榜按 {@code rank} 升序</b>：服务端给的顺序不保证，界面不照搬；同 rank 保持原顺序。
 *   <li><b>积分榜最多画 {@link #SCOREBOARD_LIMIT} 行</b>：面板高度有限（640×360 档也要装得下），
 *       截掉的条数由 {@link #scoreboardHidden} 报成「另有 N 国未列出」，不是默默丢掉。
 *   <li><b>年表按 {@code day} 升序、最多 {@link #CHRONICLE_LIMIT} 条</b>（契约上限 50）：
 *       超出部分从尾部截掉（保留最早的 50 条）。
 * </ol>
 *
 * <p>{@code null} 行直接跳过：渲染循环里不能抛异常，宁可少一行也不能整块面板不画。</p>
 */
public final class EndingRows {

    /** 积分榜最多画几行（面板在 640×360 逻辑屏里也要装下）。 */
    public static final int SCOREBOARD_LIMIT = 8;

    /** 年表最多留几条（契约给的上限就是 50）。 */
    public static final int CHRONICLE_LIMIT = 50;

    private EndingRows() {}

    /** 从目标位置累加，连续滚动也能逐行推进。 */
    static double scrollTarget(double target, double delta, double contentHeight, double visibleHeight) {
        return Math.clamp(target - delta * 20.0, 0.0, Math.max(0.0, contentHeight - visibleHeight));
    }

    /** 按 {@code rank} 升序（稳定排序）并截到 {@link #SCOREBOARD_LIMIT} 行。 */
    public static List<ScoreRow> scoreboard(List<ScoreRow> rows) {
        List<ScoreRow> kept = new ArrayList<>();
        if (rows != null) {
            for (ScoreRow row : rows) {
                if (row != null) {
                    kept.add(row);
                }
            }
        }
        kept.sort(Comparator.comparingInt(ScoreRow::rank));
        if (kept.size() > SCOREBOARD_LIMIT) {
            return List.copyOf(kept.subList(0, SCOREBOARD_LIMIT));
        }
        return List.copyOf(kept);
    }

    /** 被 {@link #scoreboard} 截掉多少条（面板上写「另有 N 国未列出」）。 */
    public static int scoreboardHidden(List<ScoreRow> rows) {
        return Math.max(0, countScoreRows(rows) - SCOREBOARD_LIMIT);
    }

    /** 按 {@code day} 升序（稳定排序）并截到 {@link #CHRONICLE_LIMIT} 条。 */
    public static List<ChronicleRow> chronicle(List<ChronicleRow> rows) {
        List<ChronicleRow> kept = new ArrayList<>();
        if (rows != null) {
            for (ChronicleRow row : rows) {
                if (row != null) {
                    kept.add(row);
                }
            }
        }
        kept.sort(Comparator.comparingLong(ChronicleRow::day));
        if (kept.size() > CHRONICLE_LIMIT) {
            return List.copyOf(kept.subList(0, CHRONICLE_LIMIT));
        }
        return List.copyOf(kept);
    }

    /** 年表原始条数（读数里报「给了多少 / 画了多少」）。 */
    public static int chronicleTotal(List<ChronicleRow> rows) {
        if (rows == null) {
            return 0;
        }
        int count = 0;
        for (ChronicleRow row : rows) {
            if (row != null) {
                count++;
            }
        }
        return count;
    }

    private static int countScoreRows(List<ScoreRow> rows) {
        if (rows == null) {
            return 0;
        }
        int count = 0;
        for (ScoreRow row : rows) {
            if (row != null) {
                count++;
            }
        }
        return count;
    }
}
