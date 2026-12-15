package com.yumo233.worldbox.client.ui;

/**
 * 3D（近景）段快捷栏上方那条能力名的淡出计时（Item 245）。
 *
 * <p>主人定的口径：按数字键 1~9 换能力时，在快捷栏上方把名字显示出来，<b>2 秒内淡出</b>。
 * 这里只算「现在该多不透明」，<b>不碰 MC / AUI</b>，单测直接喂毫秒数就能钉住边界。</p>
 *
 * <p>分成两段：先完全不透明 {@link #HOLD_MILLIS}，再用 {@link #FADE_MILLIS} 线性降到 0。
 * 两段加起来才是 {@link #TOTAL_MILLIS}（= 2 秒）—— 直接把 2 秒全用来淡出的话，
 * 玩家刚看清就开始变淡，读起来反而急。</p>
 *
 * <p>状态在实例里而不是静态字段：多条面板 / 单测各自一份，互不串味。</p>
 */
public final class GodNameBar {

    /** 完全不透明的时长（毫秒）。 */
    public static final long HOLD_MILLIS = 1500L;

    /** 之后线性淡出的时长（毫秒）。 */
    public static final long FADE_MILLIS = 500L;

    /** 从出现到彻底看不见的总时长（毫秒）= 2 秒。 */
    public static final long TOTAL_MILLIS = HOLD_MILLIS + FADE_MILLIS;

    /** 还没显示过。 */
    private static final long NEVER = Long.MIN_VALUE;

    private long shownAt = NEVER;
    private String text = "";

    /**
     * 显示一行名字（再按一次就重新从头计时 —— 连续按数字键时名字条不会闪）。
     *
     * @param name 已经翻译好的文字（空串表示这次什么都没选上，不显示）
     * @param now  当前毫秒（{@code Util.getMillis()}）
     */
    public void show(String name, long now) {
        text = name == null ? "" : name;
        shownAt = now;
    }

    /** 立刻收掉（离开沙盘 / 换视角段 / 面板被拆）。 */
    public void clear() {
        shownAt = NEVER;
        text = "";
    }

    /** 现在要显示的文字（可能已经淡完了，配 {@link #alpha} 用）。 */
    public String text() {
        return text;
    }
    /** 从显示到现在过了多少毫秒；还没显示过返回 {@code -1}。 */
    public long elapsed(long now) {
        return shownAt == NEVER ? -1L : now - shownAt;
    }

    /** 这一帧看不看得见（= 透明度大于 0）。 */
    public boolean visible(long now) {
        return alpha(now) > 0.0F;
    }

    /**
     * 这一帧的透明度：0 表示不画，1 表示全不透明。
     *
     * <p>{@code now} 比显示时刻还早（系统时钟被往回拨）时按「已过期」处理：
     * 宁可少闪一下，也不要拿负数去算出一个 1 以上的值。</p>
     */
    public float alpha(long now) {
        if (shownAt == NEVER) {
            return 0.0F;
        }
        long elapsed = now - shownAt;
        if (elapsed < 0L || elapsed >= TOTAL_MILLIS) {
            return 0.0F;
        }
        if (elapsed <= HOLD_MILLIS) {
            return 1.0F;
        }
        return (float) (TOTAL_MILLIS - elapsed) / (float) FADE_MILLIS;
    }
}
