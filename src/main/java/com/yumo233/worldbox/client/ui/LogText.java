package com.yumo233.worldbox.client.ui;

import java.util.ArrayList;
import java.util.List;

/**
 * 事件日志正文的 {@code §} 颜色码解析（item 175 阶段二）。
 *
 * <p>语言文件里的模板直接写 MC 颜色码（例如 §6 包住关键动作），拼出来的整句就带着码。
 * 但 AUI 不认 {@code §}（全仓库源码与 ApricityUI 1.3.2 都没有处理 U+00A7 的地方），
 * 原样塞进 {@code setTextContent} 会把「§6宣战」当普通文字画出来。所以这里先把整句切成
 * 若干段，每段带「颜色名 + 是否加粗」，再由 {@code EventLogPanel} 落成一个个
 * {@code <span style="color:…">}。
 *
 * <p>纯函数，不碰 MC / AUI，单测直接跑（见 {@code LogTextTest}）。
 *
 * <p>认识的码：{@code §0}~{@code §f} 换色、{@code §l} 加粗、{@code §r} 复位（颜色与加粗一起清）、
 * {@code §k}~{@code §o} 以及任何不认识的码一律吞掉（不显示，也不改变状态）。
 * 大写码（{@code §R} 之类）按小写处理。
 */
public final class LogText {

    /** 颜色码前缀。写成转义是为了源码里看得见它是 U+00A7 而不是别的长得像的字符。 */
    public static final char MARK = '§';

    /**
     * 一段同格式的文字。
     *
     * @param text      这段的字面文字（已去掉颜色码）
     * @param colorName MC 颜色名（{@code "gold"} 等），{@code null} = 不指定，沿用外层颜色
     * @param bold      是否加粗
     */
    public record Segment(String text, String colorName, boolean bold) {
    }

    private static final String[] COLOR_NAMES = {
            "black", "dark_blue", "dark_green", "dark_aqua",
            "dark_red", "dark_purple", "gold", "gray",
            "dark_gray", "blue", "green", "aqua",
            "red", "light_purple", "yellow", "white"
    };

    /**
     * MC 原表的十六进制值。金色取项目自己的 {@code #ffd24a}（与 {@code .wb-log-title}、
     * {@code .wb-num} 同色）而不是原版 {@code #ffaa00}：一块面板里出现两种金会显脏。
     */
    private static final String GOLD_CSS = "#ffd24a";

    private static final String[] COLOR_CSS = {
            "#000000", "#0000aa", "#00aa00", "#00aaaa",
            "#aa0000", "#aa00aa", GOLD_CSS, "#aaaaaa",
            "#555555", "#5555ff", "#55ff55", "#55ffff",
            "#ff5555", "#ff55ff", "#ffff55", "#ffffff"
    };

    private LogText() {
    }

    /**
     * 把带颜色码的整句切成段。没有码时返回只含一段的列表；空串返回空列表。
     * 段与段按原顺序拼接一定还原出「去掉所有码」的原文（吞掉的码不算）。
     */
    public static List<Segment> parse(String raw) {
        List<Segment> segments = new ArrayList<>();
        if (raw == null || raw.isEmpty()) {
            return segments;
        }
        String color = null;
        boolean bold = false;
        StringBuilder text = new StringBuilder();
        int i = 0;
        while (i < raw.length()) {
            char c = raw.charAt(i);
            if (c != MARK) {
                text.append(c);
                i++;
                continue;
            }
            if (i + 1 >= raw.length()) {
                // 行尾孤立的 §：后面没有码字符可跟，当残码吞掉（不显示）。
                break;
            }
            char code = Character.toLowerCase(raw.charAt(i + 1));
            i += 2;
            if (code >= '0' && code <= '9') {
                flush(segments, text, color, bold);
                color = COLOR_NAMES[code - '0'];
            } else if (code >= 'a' && code <= 'f') {
                flush(segments, text, color, bold);
                color = COLOR_NAMES[code - 'a' + 10];
            } else if (code == 'l') {
                flush(segments, text, color, bold);
                bold = true;
            } else if (code == 'r') {
                flush(segments, text, color, bold);
                color = null;
                bold = false;
            }
            // 其余码（k/m/n/o、未知字符）吞掉：不显示，也不改状态。
        }
        flush(segments, text, color, bold);
        return segments;
    }

    /** 颜色名 → CSS 颜色；{@code null} 或没见过的名字返回空串（表示「不写 color」）。 */
    public static String cssColor(String colorName) {
        if (colorName == null) {
            return "";
        }
        for (int i = 0; i < COLOR_NAMES.length; i++) {
            if (COLOR_NAMES[i].equals(colorName)) {
                return COLOR_CSS[i];
            }
        }
        return "";
    }

    /** 整句里是否真的带了会生效的码（用来决定走纯文本快路径还是拆段）。 */
    public static boolean isStyled(String raw) {
        if (raw == null) {
            return false;
        }
        for (int i = 0; i < raw.length(); i++) {
            if (raw.charAt(i) != MARK || i + 1 >= raw.length()) {
                continue;
            }
            char code = Character.toLowerCase(raw.charAt(i + 1));
            if ((code >= '0' && code <= '9') || (code >= 'a' && code <= 'f')
                    || code == 'l' || code == 'r') {
                return true;
            }
        }
        return false;
    }

    /** 去掉所有颜色码之后的纯文字（不认识的码也一并去掉）。 */
    public static String plain(String raw) {
        List<Segment> segments = parse(raw);
        StringBuilder out = new StringBuilder(raw == null ? 0 : raw.length());
        for (Segment segment : segments) {
            out.append(segment.text());
        }
        return out.toString();
    }

    private static void flush(List<Segment> segments, StringBuilder text, String color, boolean bold) {
        if (text.isEmpty()) {
            return;
        }
        segments.add(new Segment(text.toString(), color, bold));
        text.setLength(0);
    }
}