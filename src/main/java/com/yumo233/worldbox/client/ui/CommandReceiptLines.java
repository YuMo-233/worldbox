package com.yumo233.worldbox.client.ui;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * HUD 回执队列的<b>纯状态</b>（不碰 Minecraft 类，方便单测）。
 *
 * <p>规则（Item 255 定的）：最多同时挂 {@link #MAX_VISIBLE} 条，再来新的挤掉最旧的；
 * 每条活 {@link #LIFETIME_MILLIS} 毫秒，最后 {@link #FADE_MILLIS} 毫秒淡出后消失。</p>
 *
 * <p>时间用毫秒整数由调用方传进来 —— 单测喂假时钟，游戏里喂 {@code Util.getMillis()}。</p>
 */
public final class CommandReceiptLines {

    /** 屏幕上最多同时挂几条。 */
    public static final int MAX_VISIBLE = 3;

    /** 一条回执从此处开始淡出（毫秒，从出生算起）。 */
    public static final long LIFETIME_MILLIS = 6000L;

    /** 淡出段长度（毫秒）。 */
    public static final long FADE_MILLIS = 800L;

    /** 一条回执。{@code ok} 用于选择颜色。 */
    public static final class Line {

        private final String text;
        private final boolean ok;
        private final long bornMillis;

        Line(String text, boolean ok, long bornMillis) {
            this.text = text;
            this.ok = ok;
            this.bornMillis = bornMillis;
        }

        public String text() {
            return text;
        }

        public boolean ok() {
            return ok;
        }

        public long bornMillis() {
            return bornMillis;
        }
    }

    private final Deque<Line> lines = new ArrayDeque<>();

    private long sequence;

    /** 压一条进来；超过上限就挤掉最旧的。 */
    public void push(String text, boolean ok, long nowMillis) {
        if (text == null || text.isBlank()) {
            return;
        }
        lines.addLast(new Line(text, ok, nowMillis));
        while (lines.size() > MAX_VISIBLE) {
            lines.removeFirst();
        }
        sequence++;
    }

    /** 清理从加入起已经过期的回执。 */
    public void prune(long nowMillis) {
        lines.removeIf(line -> nowMillis - line.bornMillis() >= LIFETIME_MILLIS);
    }

    /** 现在还能看见的行（旧的在上面），按出生顺序。 */
    public List<Line> visible(long nowMillis) {
        prune(nowMillis);
        return new ArrayList<>(lines);
    }

    /** 这一行当前的透明度 0~255。 */
    public static int alpha(long nowMillis, long bornMillis) {
        long age = nowMillis - bornMillis;
        if (age >= LIFETIME_MILLIS) {
            return 0;
        }
        long fadeStart = LIFETIME_MILLIS - FADE_MILLIS;
        if (age <= fadeStart) {
            return 255;
        }
        double ratio = 1.0d - (double) (age - fadeStart) / (double) FADE_MILLIS;
        return (int) Math.max(0L, Math.min(255L, Math.round(ratio * 255.0d)));
    }

    public boolean isEmpty() {

        return lines.isEmpty();
    }

    public void clear() {
        lines.clear();
    }

    /** 调试用：一共压进来过多少条。 */
    public long sequence() {
        return sequence;
    }
}
