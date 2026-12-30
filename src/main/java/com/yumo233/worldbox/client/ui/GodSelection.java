package com.yumo233.worldbox.client.ui;

import com.yumo233.worldbox.god.GodActionKind;

/**
 * 上帝面板三处形态共用的「当前选中能力」（Item 363）。
 *
 * <p><b>为什么单独一份</b>：俯瞰段的详细面板、近景段的 9 格快捷栏、原版背包界面上的详细面板
 * 是同一套能力数据的三种画法，主人定的口径是「切换任意一处，其他两处同步」。所以选中态只能有
 * 一个事实源 —— 谁改都改这一份，谁画都从这一份读，不各存一个下标。</p>
 */
public final class GodSelection {

    /** 当前选中的能力协议值（{@code sculpt.raise}）；空串 = 还没选过。 */
    private static String selected = "";

    private GodSelection() {}

    enum Result { BLOCKED, UNCHANGED, CHANGED }

    static boolean available(GodActionKind kind, boolean citySelected) {
        return kind != null && (!kind.needsCity() || citySelected);
    }

    /** 重选可以重新进入瞄准，点灰格则必须保留原来的工具和瞄准状态。 */
    static Result select(GodActionKind kind, boolean citySelected) {
        if (!available(kind, citySelected)) return Result.BLOCKED;
        return select(kind.id()) ? Result.CHANGED : Result.UNCHANGED;
    }

    /** 当前选中的能力协议值；空串表示还没选过。 */
    public static String selected() {
        return selected;
    }

    /** 这个能力是不是当前选中的那个。 */
    public static boolean isSelected(String id) {
        return id != null && !id.isEmpty() && id.equals(selected);
    }

    /**
     * 把选中态改成 {@code id}（三处形态唯一的写入口）。
     *
     * @return 选中态有没有真的变（没变就不必重排 / 重打读数）
     */
    public static boolean select(String id) {
        String next = id == null ? "" : id;
        if (next.equals(selected)) {
            return false;
        }
        selected = next;
        return true;
    }

    /** 清空选中态（面板整份拆掉 / 单测复位用）。 */
    public static void clear() {
        selected = "";
    }
}
