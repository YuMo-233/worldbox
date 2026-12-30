package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/**
 * Item 193：{@code RenderSystem.setShaderColor} 写的是<b>全局</b>状态 {@code RenderSystem.shaderColor}
 * （原版默认 {1,1,1,1}，见 {@code com.mojang.blaze3d.systems.RenderSystem}），之后画的每一样东西都会再乘它
 * 一遍。GUI 的文字、面板、按钮全在 {@code AFTER_LEVEL} 之后画，渲染阶段写进去不还，整层 GUI 就被乘上那个
 * alpha —— 领土边界线的 {@code lineOpacity()} 上限正好 0.78，PR #58 之后玩家看到的就是「面板和字全变淡」
 * （云端同带读数：面板底色 {@code #0e1013} 占比 0.8081 → 0.0735）。
 *
 * <p>不跑渲染、不起 JVM，只扫源码：文件里每一个写了<b>非 1.0 颜色</b>的 {@code setShaderColor} 调用，都必须
 * 落在带 {@code finally} 的 try 里，且那个 finally 里把颜色还回 {@code (1,1,1,1)}。兄弟类
 * {@code TerritoryArtLayer} / {@code WarArtLayer} 写的本来就是 (1,1,1,1)，等于没动全局状态，所以不在这条
 * 规则里。
 */
class TerritoryShaderColorRestoreTest {

    private static final Path CLIENT = Path.of("src/main/java/com/yumo233/worldbox/client");
    private static final Path TARGET = CLIENT.resolve("ui/TerritoryOverlayRenderer.java");
    private static final String CALL = "setShaderColor(";

    @Test
    void territoryOverlayRestoresShaderColorInFinally() throws IOException {
        String code = strip(Files.readString(TARGET, StandardCharsets.UTF_8));
        List<Call> calls = calls(code);
        long nonDefault = calls.stream().filter(c -> !isDefaultColor(c.args())).count();
        assertTrue(nonDefault > 0L, TARGET.toString() + " 里找不到写非 1.0 颜色的 setShaderColor —— "
                + "边界线的浓度就是靠它驱动的，这条门禁会退化成空跑（别把它改成常量颜色）");
        List<String> problems = problems(code, TARGET.getFileName().toString());
        assertTrue(problems.isEmpty(), String.join("\n", problems));
    }

    @Test
    void scannerAcceptsSavedColorRestoreInFinally() {
        String code = String.join("\n",
                "void draw() {",
                "    float[] saved = RenderSystem.getShaderColor().clone();",
                "    try {",
                "        RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, opacity);",
                "    } finally {",
                "        RenderSystem.setShaderColor(saved[0], saved[1], saved[2], saved[3]);",
                "    }",
                "}");
        assertTrue(problems(strip(code), "saved-color.java").isEmpty());
    }

    @Test
    void scannerStillRejectsMissingFinallyAndMissingRestore() {
        String noFinally = String.join("\n",
                "void draw() {",
                "    RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, opacity);",
                "}");
        String noRestore = String.join("\n",
                "void draw() {",
                "    try {",
                "        RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, opacity);",
                "    } finally {",
                "        RenderSystem.enableBlend();",
                "    }",
                "}");
        assertTrue(problems(strip(noFinally), "missing-finally.java").stream()
                .anyMatch(s -> s.contains("没有 finally")));
        assertTrue(problems(strip(noRestore), "missing-restore.java").stream()
                .anyMatch(s -> s.contains("没有 RGBA 恢复")));
    }

    @Test
    void everyClientRenderPathRestoresShaderColor() throws IOException {
        List<String> problems = new ArrayList<>();
        long nonDefault = 0L;
        try (Stream<Path> files = Files.walk(CLIENT)) {
            for (Path file : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                String code = strip(Files.readString(file, StandardCharsets.UTF_8));
                nonDefault += calls(code).stream().filter(c -> !isDefaultColor(c.args())).count();
                problems.addAll(problems(code, file.getFileName().toString()));
            }
        }
        assertTrue(nonDefault >= 1L, "client 包里没有一处写非 1.0 颜色的 setShaderColor，门禁空跑");
        assertTrue(problems.isEmpty(), String.join("\n", problems));
    }

    // ------------------------------------------------------------------ 扫描

    /** 记录一处 {@code setShaderColor} 调用：start=调用起点、args=括号里的实参原文。 */
    private record Call(int start, String args) {}

    /** 记录一个 try 块：body 的起止、对应 finally 的起止（没有 finally 时后两个是 -1）。 */
    private record TryBlock(int bodyOpen, int bodyClose, int finallyOpen, int finallyClose) {

        boolean hasFinally() {
            return finallyOpen > 0;
        }
    }

    private static List<Call> calls(String code) {
        List<Call> out = new ArrayList<>();
        int from = 0;
        while (true) {
            int at = code.indexOf(CALL, from);
            if (at < 0) {
                return out;
            }
            int open = at + CALL.length() - 1;
            int close = matchParen(code, open);
            if (close > open) {
                out.add(new Call(at, code.substring(open + 1, close)));
                from = close + 1;
            } else {
                from = open + 1;
            }
        }
    }

    /** 实参是不是纯 (1,1,1,1)——写它等于把全局状态设回默认，不算「写颜色」，也不需要再还。 */
    private static boolean isDefaultColor(String args) {
        String[] parts = args.split(",");
        if (parts.length != 4) {
            return false;
        }
        for (String part : parts) {
            try {
                if (Float.parseFloat(part.trim()) != 1.0F) {
                    return false;
                }
            } catch (NumberFormatException e) {
                return false; // 变量 / 表达式（如 opacity）：非默认值，必须还
            }
        }
        return true;
    }

    private static List<String> problems(String code, String name) {
        List<String> out = new ArrayList<>();
        for (Call call : calls(code)) {
            if (isDefaultColor(call.args())) {
                continue;
            }
            TryBlock block = enclosingTry(code, call.start());
            String where = name + ":" + lineOf(code, call.start()) + " setShaderColor(" + call.args().trim() + ")";
            if (block == null) {
                out.add(where + " 不在任何 try 块里：没有 finally 兜底，异常路径也把全局 shaderColor 留成这个颜色");
            } else if (!block.hasFinally()) {
                out.add(where + " 所在的 try 没有 finally：异常路径不还原，全局 shaderColor 会残留");
            } else if (!hasRestoreCall(code, block.finallyOpen(), block.finallyClose())) {
                out.add(where + " 的 finally 里没有 RGBA 恢复调用："
                        + "还原没落在 finally，GUI（文字/面板/按钮）会被再乘一遍这个 alpha");
            }
        }
        return out;
    }

    private static boolean hasRestoreCall(String code, int from, int to) {
        return calls(code).stream()
                .anyMatch(c -> c.start() >= from && c.start() <= to && isColorRestore(c.args()));
    }

    /** 接受默认白色，或同一 RGBA 数组的 0、1、2、3 分量回写。 */
    private static boolean isColorRestore(String args) {
        if (isDefaultColor(args)) {
            return true;
        }
        String[] parts = args.split(",");
        if (parts.length != 4) {
            return false;
        }
        String prefix = null;
        for (int i = 0; i < parts.length; i++) {
            String part = parts[i].trim();
            String suffix = "[" + i + "]";
            if (!part.endsWith(suffix)) {
                return false;
            }
            String current = part.substring(0, part.length() - suffix.length()).trim();
            if (!current.matches("[A-Za-z_$][A-Za-z0-9_$]*")) {
                return false;
            }
            if (prefix == null) {
                prefix = current;
            } else if (!prefix.equals(current)) {
                return false;
            }
        }
        return true;
    }

    /** 找包含 idx 的最内层 try 块（带着它对应的 finally），找不到返回 null。 */
    private static TryBlock enclosingTry(String code, int idx) {
        TryBlock best = null;
        for (int p = 0; ; ) {
            int t = indexWord(code, "try", p);
            if (t < 0) {
                return best;
            }
            int body = skipWs(code, t + "try".length());
            int bodyClose = body < code.length() && code.charAt(body) == '{' ? matchBrace(code, body) : -1;
            if (bodyClose < 0) {
                p = t + "try".length();
                continue;
            }
            if (body < idx && idx < bodyClose) {
                TryBlock block = withFinally(code, body, bodyClose);
                if (best == null || body > best.bodyOpen()) {
                    best = block;
                }
            }
            p = bodyClose + 1;
        }
    }

    /** 从 try 体之后顺着 catch / finally 读出对应的 finally 体，读不到就记「没有 finally」。 */
    private static TryBlock withFinally(String code, int bodyOpen, int bodyClose) {
        int p = skipWs(code, bodyClose + 1);
        while (p < code.length()) {
            if (startsWithWord(code, p, "catch")) {
                int open = skipWs(code, p + "catch".length());
                int close = open < code.length() && code.charAt(open) == '{' ? matchBrace(code, open) : -1;
                if (close < 0) {
                    return new TryBlock(bodyOpen, bodyClose, -1, -1);
                }
                p = skipWs(code, close + 1);
            } else if (startsWithWord(code, p, "finally")) {
                int open = skipWs(code, p + "finally".length());
                int close = open < code.length() && code.charAt(open) == '{' ? matchBrace(code, open) : -1;
                return new TryBlock(bodyOpen, bodyClose, open, close);
            } else {
                return new TryBlock(bodyOpen, bodyClose, -1, -1);
            }
        }
        return new TryBlock(bodyOpen, bodyClose, -1, -1);
    }

    // ------------------------------------------------------------------ 小工具

    /**
     * 把注释与字符串 / 字符字面量换成等长空格，行号与偏移都不动 —— 类注释里就写着
     * {@code setShaderColor(…, opacity)}，不先剥掉会被当成真调用。
     */
    private static String strip(String src) {
        char[] out = src.toCharArray();
        int state = 0; // 0 正常，1 行注释，2 块注释，3 字符串，4 字符
        for (int i = 0; i < out.length; i++) {
            char c = out[i];
            switch (state) {
                case 0:
                    if (c == '/' && i + 1 < out.length) {
                        if (out[i + 1] == '/') {
                            state = 1;
                            out[i] = out[i + 1] = ' ';
                            i++;
                        } else if (out[i + 1] == '*') {
                            state = 2;
                            out[i] = out[i + 1] = ' ';
                            i++;
                        }
                    } else if (c == '"') {
                        state = 3;
                        out[i] = ' ';
                    } else if (c == '\'') {
                        state = 4;
                        out[i] = ' ';
                    }
                    break;
                case 1:
                    if (c != '\n') {
                        out[i] = ' ';
                    }
                    state = c == '\n' ? 0 : 1;
                    break;
                case 2:
                    if (c == '*' && i + 1 < out.length && out[i + 1] == '/') {
                        out[i] = out[i + 1] = ' ';
                        i++;
                        state = 0;
                    } else if (c != '\n') {
                        out[i] = ' ';
                    }
                    break;
                case 3:
                    if (c == '\\' && i + 1 < out.length) {
                        out[i] = out[i + 1] = ' ';
                        i++;
                    } else if (c == '"') {
                        state = 0;
                    } else {
                        out[i] = ' ';
                    }
                    break;
                case 4:
                    if (c == '\\' && i + 1 < out.length) {
                        out[i] = out[i + 1] = ' ';
                        i++;
                    } else if (c == '\'') {
                        state = 0;
                    } else {
                        out[i] = ' ';
                    }
                    break;
            }
        }
        return new String(out);
    }

    private static int matchParen(String code, int open) {
        int depth = 0;
        for (int i = open; i < code.length(); i++) {
            char c = code.charAt(i);
            if (c == '(') {
                depth++;
            } else if (c == ')') {
                depth--;
                if (depth == 0) {
                    return i;
                }
            }
        }
        return -1;
    }

    private static int matchBrace(String code, int open) {
        int depth = 0;
        for (int i = open; i < code.length(); i++) {
            char c = code.charAt(i);
            if (c == '{') {
                depth++;
            } else if (c == '}') {
                depth--;
                if (depth == 0) {
                    return i;
                }
            }
        }
        return -1;
    }

    /** 找 code 里从 from 起第一个等于 word 且前后都不是标识符字符的位置，找不到返回 -1。 */
    private static int indexWord(String code, String word, int from) {
        int at = code.indexOf(word, from);
        while (at >= 0) {
            if (boundaryBefore(code, at) && boundaryAfter(code, at + word.length())) {
                return at;
            }
            at = code.indexOf(word, at + 1);
        }
        return -1;
    }

    private static boolean startsWithWord(String code, int at, String word) {
        return code.startsWith(word, at) && boundaryBefore(code, at) && boundaryAfter(code, at + word.length());
    }

    private static boolean boundaryBefore(String code, int at) {
        return at <= 0 || !isIdentifierChar(code.charAt(at - 1));
    }

    private static boolean boundaryAfter(String code, int at) {
        return at >= code.length() || !isIdentifierChar(code.charAt(at));
    }

    private static boolean isIdentifierChar(char c) {
        return Character.isJavaIdentifierPart(c) && !isWhitespace(c);
    }

    private static boolean isWhitespace(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\f';
    }

    private static int skipWs(String code, int from) {
        while (from < code.length() && isWhitespace(code.charAt(from))) {
            from++;
        }
        return from;
    }

    private static int lineOf(String code, int at) {
        int line = 1;
        for (int i = 0; i < at && i < code.length(); i++) {
            if (code.charAt(i) == '\n') {
                line++;
            }
        }
        return line;
    }
}
