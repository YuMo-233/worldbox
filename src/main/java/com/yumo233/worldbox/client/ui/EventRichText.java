package com.yumo233.worldbox.client.ui;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;

/**
 * 事件日志正文的富文本切分（item 525 追加 2 + 追加 3）。纯类，单测直接跑。
 *
 * <p>一条日志正文经过两道工序：</p>
 * <ol>
 *   <li>{@link LogText#parse(String)} 先把 {@code §6…§r} 颜色码切成段（金色动词那些）；</li>
 *   <li>再把段里的实体名包成「」：<b>整个名字加粗</b>，只有<b>专名</b>加下划线，
 *       通名不加（{@code 青禾自治领 → 青禾 有下划线，自治领 没有}）。</li>
 * </ol>
 *
 * <p>已经带「」的名字不重复包一层（正文里本来就有括号的情况）。</p>
 */
public final class EventRichText {

    /** 左书名号（U+300C）。方案里定死用中文角括号，不要英文引号、不要方括号。 */
    public static final char OPEN = '\u300c';
    /** 右书名号（U+300D）。 */
    public static final char CLOSE = '\u300d';

    private EventRichText() {
    }

    /** 一段文字 + 三个样式位。{@code underline} 只有专名段是 true。 */
    public record Run(String text, String colorName, boolean bold, boolean underline) {
    }

    /**
     * 切一条正文。{@code names} 是这条日志里可能出现的实体名（城名 / 国名），
     * 传空集合就等于原来的纯色文本。
     */
    public static List<Run> runs(String raw, Collection<String> names) {
        List<Run> out = new ArrayList<>();
        if (raw == null || raw.isEmpty()) {
            return out;
        }
        List<String> candidates = sorted(names);
        for (LogText.Segment segment : LogText.parse(raw)) {
            appendSegment(out, segment, candidates);
        }
        return out;
    }

    /** 候选名按长度降序：先试长名，短名才不会把长名咬掉一截。 */
    private static List<String> sorted(Collection<String> names) {
        List<String> list = new ArrayList<>();
        if (names != null) {
            for (String name : names) {
                if (name != null && name.length() >= 2) {
                    list.add(name);
                }
            }
        }
        list.sort(Comparator.comparingInt(String::length).reversed());
        return list;
    }

    /** 处理一个颜色段：扫出名字，切成「普通字 / 括号 / 专名 / 通名」四种 Run。 */
    private static void appendSegment(List<Run> out, LogText.Segment segment, List<String> names) {
        String text = segment.text();
        if (text == null || text.isEmpty()) {
            return;
        }
        if (names.isEmpty()) {
            out.add(new Run(text, segment.colorName(), segment.bold(), false));
            return;
        }
        int cursor = 0;
        while (cursor < text.length()) {
            String hit = matchAt(text, cursor, names);
            if (hit == null) {
                int next = cursor;
                while (next < text.length() && matchAt(text, next, names) == null) {
                    next++;
                }
                out.add(new Run(text.substring(cursor, next), segment.colorName(), segment.bold(), false));
                cursor = next;
                continue;
            }
            cursor = appendEntity(out, text, cursor, hit, segment);
        }
    }

    /** 切一个实体名：必要时补「」+ 专名（加粗+下划线）+ 通名（只加粗）。 */
    private static int appendEntity(List<Run> out, String text, int at, String name,
            LogText.Segment segment) {
        String color = segment.colorName();
        boolean bold = true;
        boolean wrapped = at > 0 && text.charAt(at - 1) == OPEN
                && at + name.length() < text.length() && text.charAt(at + name.length()) == CLOSE;
        if (!wrapped) {
            out.add(new Run(String.valueOf(OPEN), color, bold, false));
        }
        int core = EntityNames.coreLength(name);
        if (core > 0) {
            out.add(new Run(name.substring(0, core), color, bold, true));
        }
        if (core < name.length()) {
            out.add(new Run(name.substring(core), color, bold, false));
        }
        if (!wrapped) {
            out.add(new Run(String.valueOf(CLOSE), color, bold, false));
        }
        return at + name.length();
    }

    /** 从 {@code at} 开始能不能匹配到某个候选名；能就返回它（候选已按长度降序）。 */
    private static String matchAt(String text, int at, List<String> names) {
        for (String name : names) {
            if (text.startsWith(name, at)) {
                return name;
            }
        }
        return null;
    }

    /** 拼回纯文本（探针 / 断言用：应当和原文去掉颜色码后完全一致，括号除外）。 */
    public static String plain(List<Run> runs) {
        StringBuilder sb = new StringBuilder();
        for (Run run : runs) {
            sb.append(run.text());
        }
        return sb.toString();
    }
}
