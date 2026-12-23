package com.yumo233.worldbox.client.ui;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 摘要行的排版计划（item 525 D 方案一期）。纯类：输入「最近事件 + 每条显不显示」，
 * 输出「这一屏画哪些行」，不碰 UI 也不碰快照，单测直接跑。
 *
 * <p>排版规则（方案里定下来的三条默认决策之一）：</p>
 * <ol>
 *   <li><b>按天分段</b>：同一天内的被折事件合成一条摘要，不会一天出一条摘要；
 *       连续被折的事件跨了几天就并成一条，天数写成区间「第 120–125 天」。</li>
 *   <li>摘要行插在它盖住的那段事件的位置上（最新的一条摘要在最上面），
 *       不把摘要统一甩到面板底部——玩家从上往下读，看到摘要就知道底下压着什么。</li>
 *   <li>被折事件的条数就是摘要行上的数字，永远可见（不藏在二级菜单里）。</li>
 * </ol>
 */
public final class EventFoldPlan {

    private EventFoldPlan() {
    }

    /** 一条事件在计划里的两个入参：第几天、当前档位下显不显示。 */
    public record Item(long day, boolean shown) {
    }

    /**
     * 计划里的一行。
     *
     * @param fold     true = 摘要行，false = 普通事件行
     * @param index    事件行 = 这条事件在输入里的下标；摘要行 = 它盖住的第一条事件的下标
     * @param count    事件行恒为 1；摘要行 = 折起来的条数
     * @param dayFrom  事件行 = 那天；摘要行 = 覆盖天数里较早（数值较小）的一天
     * @param dayTo    事件行 = 那天；摘要行 = 覆盖天数里较晚（数值较大）的一天
     */
    public record Row(boolean fold, int index, int count, long dayFrom, long dayTo) {
        /** 这一行是不是摘要行。 */
        public boolean isFold() {
            return fold;
        }
    }

    /**
     * 排一屏。{@code items} 按<b>最新在前</b>给（和面板里 {@code snapshot.events()} 的倒着遍历一致）。
     */
    public static List<Row> plan(List<Item> items) {
        List<Row> rows = new ArrayList<>();
        int runStart = -1;
        int runCount = 0;
        long runFrom = 0;
        long runTo = 0;
        for (int i = 0; i < items.size(); i++) {
            Item item = items.get(i);
            if (!item.shown()) {
                if (runStart < 0) {
                    runStart = i;
                    runCount = 0;
                    runFrom = item.day();
                    runTo = item.day();
                }
                runCount++;
                runFrom = Math.min(runFrom, item.day());
                runTo = Math.max(runTo, item.day());
                continue;
            }
            if (runStart >= 0) {
                rows.add(new Row(true, runStart, runCount, runFrom, runTo));
                runStart = -1;
                runCount = 0;
            }
            rows.add(new Row(false, i, 1, item.day(), item.day()));
        }
        if (runStart >= 0) {
            rows.add(new Row(true, runStart, runCount, runFrom, runTo));
        }
        return Collections.unmodifiableList(rows);
    }
}
