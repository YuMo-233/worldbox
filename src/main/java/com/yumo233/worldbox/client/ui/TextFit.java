package com.yumo233.worldbox.client.ui;

import java.util.ArrayList;
import java.util.List;
import java.util.function.ToIntFunction;

/**
 * 通用文本换行 / 装得下判定。
 *
 * <p>把「一段文字在给定宽度、给定尺子下会折成几行、每行是什么、会不会被截断」这件事单独拿出来，
 * 谁要谁调，不再各写一份。纯算术：不 import 任何 AUI / Minecraft / 面板类，宽度全靠调用方传进来的
 * {@code measure}（生产里传 {@code minecraft.font::width} 或 {@code SetupPresets.textWidth} 的适配），
 * 所以单元测试用一个假的等宽尺子就能把边界全钉死。</p>
 *
 * <p><b>断行口径</b>：贪心装，装不下时优先在最后一个空格处断（不劈开英文词）；没有空格（CJK / 数字串 /
 * 超长英文词）就地硬断一个字符，保证不死循环、不溢出。与 AUI 的 {@code word-break: normal} 同一口径：
 * 只在空格 / CJK / 无断点的超长词上断。</p>
 */
public final class TextFit {

    private TextFit() {
    }

    /**
     * 把 {@code text} 按 {@code maxWidth} 折成多行。
     *
     * @param text     原文；{@code null} / 空串 / {@code measure == null} 返回空列表
     * @param maxWidth 一行最多能装多少像素；{@code <= 0} 当 1 处理（至少塞一个字，别死循环）
     * @param measure  量一段文字的宽度
     * @return 每行文字，按顺序；行内不含行首空格
     */
    public static List<String> wrap(String text, int maxWidth, ToIntFunction<String> measure) {
        List<String> lines = new ArrayList<>();
        if (text == null || text.isEmpty() || measure == null) {
            return lines;
        }
        int limit = Math.max(1, maxWidth);
        int start = 0;
        while (start < text.length()) {
            int end = start;
            while (end < text.length() && measure.applyAsInt(text.substring(start, end + 1)) <= limit) {
                end++;
            }
            int cut;
            if (end <= start) {
                cut = start + 1; // 一个字都装不下：硬断一个，别死循环
            } else if (end < text.length()) {
                cut = end;
                int space = lastSpace(text, start, end);
                if (space > start) {
                    cut = space; // 在最后一个空格处断，别把词劈开
                }
            } else {
                cut = end;
            }
            lines.add(text.substring(start, cut));
            start = cut;
            while (start < text.length() && isSpace(text.charAt(start))) {
                start++;
            }
        }
        return lines;
    }

    /**
     * 这段文字能不能<b>一行</b>装进 {@code maxWidth}（不折行、不截断）。
     *
     * <p>给「单行盒」用：{@code white-space: nowrap} 的元素，{@code fits == false} 就是会被省略号 / 裁掉。</p>
     */
    public static boolean fits(String text, int maxWidth, ToIntFunction<String> measure) {
        if (text == null || text.isEmpty()) {
            return true;
        }
        if (measure == null) {
            return true;
        }
        return measure.applyAsInt(text) <= Math.max(1, maxWidth);
    }

    /** {@link #wrap} 会折出几行；空串 / null 记 0 行。 */
    public static int lineCount(String text, int maxWidth, ToIntFunction<String> measure) {
        return wrap(text, maxWidth, measure).size();
    }

    /** 一行装不下、需要折行（= {@link #lineCount} > 1）。单行盒里为真即「会被截断」。 */
    public static boolean needsWrap(String text, int maxWidth, ToIntFunction<String> measure) {
        return lineCount(text, maxWidth, measure) > 1;
    }

    /** 折行后最宽那一行的像素宽；空串 / null 记 0。用来断言「折完也不超出允许宽」。 */
    public static int widestLine(String text, int maxWidth, ToIntFunction<String> measure) {
        int widest = 0;
        for (String line : wrap(text, maxWidth, measure)) {
            widest = Math.max(widest, measure.applyAsInt(line));
        }
        return widest;
    }

    private static int lastSpace(String text, int from, int until) {
        for (int i = until - 1; i > from; i--) {
            if (isSpace(text.charAt(i))) {
                return i; // 断在空格处：这一行不含行尾空格
            }
        }
        return -1;
    }

    private static boolean isSpace(char c) {
        return c == ' ' || c == '\t' || c == '　';
    }
}
