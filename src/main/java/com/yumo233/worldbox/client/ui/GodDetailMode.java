package com.yumo233.worldbox.client.ui;

import java.util.Locale;

/**
 * 3D（近景）段按 E 打开的能力详情面板状态机（Item 245）。
 *
 * <p>主人定的口径：3D 下按 E 弹出详情面板，面板外观**完全复用沙盒俯瞰段那块上帝面板**
 * （{@code god.html}），鼠标指针出现、能力像俯瞰段一样点得中，再按 E 关掉，<b>全程不暂停</b>。</p>
 *
 * <p>所以这个面板**不是 MC 的 Screen**：AUI 的平面文档只在 {@code screen == null} 时画，
 * 一开 Screen 整块 HUD 就黑掉了（还会把游戏暂停）。做法是让 GodPanel 在这一段画「完整版」
 * （分类 + 全部能力格），并把鼠标从原版手里放出来。这里只管「开没开」，不碰 MC，
 * 单测直接喂 true / false 就能把状态机钉死。</p>
 *
 * <p>开关是纯切换：E 一次开、再 E 一次关；点选能力**不**关面板（随手试几个能力不用反复按 E）。</p>
 */
public final class GodDetailMode {

    /** {@link #toggle} / {@link #dismiss} 的结果：这一次调用把状态怎么了。 */
    public enum Change {
        /** 没变（重复按 E 关、或本来就没开）。 */
        NONE,
        /** 刚刚打开 —— 调用方据此把鼠标放出来。 */
        OPENED,
        /** 刚刚关上 —— 调用方据此把鼠标交还原版。 */
        CLOSED
    }

    private boolean open;

    /** 面板现在开着吗。 */
    public boolean open() {
        return open;
    }

    /** 面板开着时吃掉的鼠标事件要不要整段拦下（原版视角 / 侧键都得停）。 */
    public boolean consumesInput() {
        return open;
    }

    /**
     * 按了一次 E。
     *
     * @param eligible 现在允许开吗（沙盘 + 有上帝权限 + 没有别的界面 + 不在视角渐变里）
     * @return 状态这一次怎么变的
     */
    public Change toggle(boolean eligible) {
        if (open) {
            open = false;
            return Change.CLOSED;
        }
        if (!eligible) {
            return Change.NONE;
        }
        open = true;
        return Change.OPENED;
    }

    /**
     * 每 tick 复查前提：前提没了就强制关（切回俯瞰段、丢了上帝权限、开了别的界面、
     * 离开沙盘都走这条），保证不会留下「鼠标被放出来但面板没画」的死状态。
     *
     * @param stillValid 现在还能开着吗
     */
    public Change dismiss(boolean stillValid) {
        if (open && !stillValid) {
            open = false;
            return Change.CLOSED;
        }
        return Change.NONE;
    }

    /** 静默关掉（面板被整体拆下时用，不做「交还鼠标」这类副作用）。 */
    public void close() {
        open = false;
    }

    /** 调试 / 读数用的短标签。 */
    public String stateLabel() {
        return open ? "开" : "关";
    }

    /** 键名 → 方便日志读的中文（只给读数用）。 */
    public static String describe(Change change) {
        return change.name().toLowerCase(Locale.ROOT);
    }
}
