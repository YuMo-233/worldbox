package com.yumo233.worldbox.client.ui;

/**
 * 事件日志的「画几行」纯算术：不 import 任何 AUI / MC 的类，可以直接单测。
 *
 * <p>两条口径：</p>
 * <ul>
 *   <li><b>只画整行</b>：日志框里装不下完整一行就一行都不画这一行，绝不让最后一行被
 *       {@code overflow-y:hidden} 裁掉半截。装 2.4 行 → 2 行，不是 3 行。</li>
 *   <li><b>藏起来的要报数</b>：框里放不下的事件（含被 {@code /worldbox log clear}
 *       水位线挡住的旧事件）数量报给 "+N" 角标，N 一律按「候选项总数 − 实际画出的行数」算，
 *       不从任何子集合反推。</li>
 * </ul>
 */
public final class EventLogRows {

    private EventLogRows() {}

    /**
     * 在 {@code available} 高度里能放下几整行。
     *
     * @param heights     从上往下的每行实测高（px），负数按 0 处理
     * @param count       参与排行的行数，从 {@code heights[0]} 开始
     * @param available   可放行的高度（已扣掉内边距、标题、底边框）
     * @return 完整放得下的行数；放下第一行之前就装不下返回 0
     */
    public static int visible(double[] heights, int count, double available) {
        int rows = 0;
        double used = 0;
        for (int i = 0; i < count; i++) {
            double height = heights[i] > 0 ? heights[i] : 0;
            // 1e-4 是浮点容差，只吃 getBoundingClientRect 的亚像素抖动。别放大到 0.5：
            // 那会把「可用 10.9px / 行高 11px」也判成装得下，等于偷偷画了半行（G265）。
            if (used + height <= available + 1e-4) {
                used += height;
                rows++;
            } else {
                break;
            }
        }
        return rows;
    }

    /**
     * "+N" 角标里的 N：候选项总数减去真画出来的行数。
     *
     * @param total   候选项总数（事件日志里是当前快照的全部事件，含水位线以下的旧事件）
     * @param visible 已经画出来的行数
     * @return 藏起来的条数，不会小于 0
     */
    public static int hidden(int total, int visible) {
        return Math.max(0, total - Math.max(0, visible));
    }
}
