package com.yumo233.worldbox.client.ui;

import java.util.ArrayList;
import java.util.List;

/**
 * 终局三块界面的<b>让位算式</b>（只碰常量与纯算术，普通 JUnit 直接测）。
 *
 * <p><b>为什么要在运行时算而不是写进 CSS</b>：成就列表与成就提示都落在右侧那一竖列，
 * 而这一竖列上还站着别的 AUI 弹窗 —— 建城放置确认框 {@code #place}（右贴边、底 55，
 * 宽 220）与选中信息面板 {@code #selpanel}。它们的高度随内容与视口变，CSS 里算不出来；
 * 640×360 下放置框正好压在成就列表下半截（成就 176~256、放置框 235~305，横向 414~634
 * 与成就右缘 634 重合），那张截图里最后三行成就就是被框盖住的。</p>
 *
 * <p><b>让不开就少画</b>：成就列表整块收起、提示少挂一行或横向让开，绝不叠着画 ——
 * 叠着画在截图里说不清「是没画还是被盖住」，也违反门禁的「所有在场面板两两不压」。</p>
 */
public final class EndingHudSlot {

    /** 成就列表在 {@code ending.css} 里的默认上沿 = 26px + 40vh + 6px（避开选中面板的上限高度）。 */
    public static final double ACH_TOP_BASE = 32.0;

    /** 让位缝：与 {@code ending.css} 里贴边的 6px 同一口径。 */
    public static final double GAP = 6.0;

    /** 成就列表能往上让到的极限：再往上就压到状态条（0~22）与横幅带（34~46）。 */
    public static final double ACH_TOP_MIN = 46.0;

    /** 提示框宽度，对齐 {@code ending.css} 的 {@code .wb-ach-toast}。 */
    public static final double TOAST_WIDTH = 220.0;

    public static final double TOAST_BOTTOM = EndingToastBand.TOAST_BOTTOM;

    private EndingHudSlot() {
    }

    /**
     * 成就列表这一帧该摆在哪个上沿。
     *
     * <p>先在默认位置（右栏、选中面板下面）试，撞上遮挡弹窗就往它上面 / 下面让；
     * 让完还要落在视口里、不压快捷栏、不撞别的弹窗。挑离默认位置最近的那个。</p>
     *
     * @param vw 逻辑视口宽
     * @param vh 逻辑视口高
     * @param w  成就列表宽
     * @param h  成就列表高（取上一帧实测值）
     * @param blockers 同屏遮挡弹窗的矩形（可为空表）
     * @return 上沿；一处都放不下返回 {@link Double#NaN}（调用方据此整块收起）
     */
    public static double achTop(double vw, double vh, double w, double h,
            List<GodPanelLayout.Box> blockers) {
        double left = vw - GAP - w;
        double bottomLimit = vh - OverlayBudget.VANILLA_HOTBAR_HEIGHT - GAP;
        double base = Math.round(vh * 0.4d) + ACH_TOP_BASE;
        List<Double> candidates = new ArrayList<>();
        candidates.add(base);
        for (GodPanelLayout.Box box : blockers) {
            if (box == null || !xOverlap(left, w, box)) {
                continue;
            }
            candidates.add(box.y() - GAP - h);
            candidates.add(box.bottom() + GAP);
        }
        double best = Double.NaN;
        double bestGap = Double.MAX_VALUE;
        for (double top : candidates) {
            if (top < ACH_TOP_MIN - 0.5 || top + h > bottomLimit + 0.5) {
                continue;
            }
            if (hit(left, top, w, h, blockers)) {
                continue;
            }
            double gap = Math.abs(top - base);
            if (gap < bestGap - 1e-9) {
                best = top;
                bestGap = gap;
            }
        }
        return best;
    }

    /**
     * 成就提示这一帧能挂几行、横向摆在哪。
     *
     * <p>先按「结算面板下沿 → 快捷栏上沿」的带子切行数，再逐个试横向位置（先居中，
     * 撞上弹窗就左右顺移）；横着让不开才少挂一行 —— 少挂的那条留在队列里等，不丢。</p>
     *
     * @return {@code {左沿, 行数}}；一行都放不下返回 {@code null}（宁可不画）
     */
    public static double[] toastSlot(int vw, int vh, int panelTop, int panelMaxHeight,
            List<GodPanelLayout.Box> blockers) {
        int rows = EndingToastBand.rows(vh, panelTop, panelMaxHeight);
        while (rows > 0) {
            double height = rows * (double) EndingToastBand.ROW_PITCH;
            double top = vh - TOAST_BOTTOM - height;
            double left = toastLeft(vw, top, height, blockers);
            if (!Double.isNaN(left)) {
                return new double[] {left, rows};
            }
            rows--;
        }
        return null;
    }

    private static double toastLeft(double vw, double top, double height,
            List<GodPanelLayout.Box> blockers) {
        // 紧凑窗口靠左排，给右下图例保留连续宽度。
        double centered = vw < 480 ? GAP : Math.round((vw - TOAST_WIDTH) / 2.0d);
        if (!hit(centered, top, TOAST_WIDTH, height, blockers)) {
            return centered;
        }
        double best = Double.NaN;
        double bestGap = Double.MAX_VALUE;
        for (GodPanelLayout.Box box : blockers) {
            if (box == null) {
                continue;
            }
            for (double left : new double[] {box.x() - GAP - TOAST_WIDTH, box.right() + GAP}) {
                if (left < GAP - 0.5 || left + TOAST_WIDTH > vw - GAP + 0.5) {
                    continue;
                }
                if (hit(left, top, TOAST_WIDTH, height, blockers)) {
                    continue;
                }
                double gap = Math.abs(left - centered);
                if (gap < bestGap - 1e-9) {
                    best = left;
                    bestGap = gap;
                }
            }
        }
        return best;
    }

    private static boolean xOverlap(double left, double width, GodPanelLayout.Box box) {
        return left < box.right() - 0.5 && left + width > box.x() + 0.5;
    }

    /** 这块矩形撞上任何一块遮挡物了吗（贴边 0.5 的容差，防小数来回翻）。 */
    static boolean hit(double left, double top, double width, double height,
            List<GodPanelLayout.Box> blockers) {
        for (GodPanelLayout.Box box : blockers) {
            if (box == null) {
                continue;
            }
            if (left < box.right() - 0.5 && left + width > box.x() + 0.5
                    && top < box.bottom() - 0.5 && top + height > box.y() + 0.5) {
                return true;
            }
        }
        return false;
    }
}
