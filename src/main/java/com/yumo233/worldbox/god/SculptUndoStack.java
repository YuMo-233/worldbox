package com.yumo233.worldbox.god;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * 捏地形的撤销栈：最多记 {@link #MAX_DEPTH} 次，再压就丢最旧的一次（并告诉调用方丢了）。
 *
 * <p>纯 Java，不碰世界；{@link SculptService} 每台服务器持有一个。工单 §2.1：栈深 8。</p>
 */
public final class SculptUndoStack {

    /** 撤销栈深度上限。 */
    public static final int MAX_DEPTH = 8;

    private final Deque<SculptPlan.Result> entries = new ArrayDeque<>();

    /**
     * 压一次。
     *
     * @return 被挤掉的最旧一次（没有挤掉返回 {@code null}）
     */
    public SculptPlan.Result push(SculptPlan.Result result) {
        SculptPlan.Result dropped = null;
        while (this.entries.size() >= MAX_DEPTH) {
            dropped = this.entries.removeLast();
        }
        this.entries.addFirst(result);
        return dropped;
    }

    /** 弹出最近一次；空栈返回 {@code null}。 */
    public SculptPlan.Result pop() {
        return this.entries.pollFirst();
    }

    public int depth() {
        return this.entries.size();
    }

    public void clear() {
        this.entries.clear();
    }
}
