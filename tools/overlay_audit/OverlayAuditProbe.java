package com.yumo233.worldbox.audit;

import com.yumo233.worldbox.client.ui.OverlayBudget;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 覆盖层审计探针：把 {@code /worldbox ui rects} 的实测包围盒喂给
 * {@link OverlayBudget#budget}，逐格打印「实测占屏比 vs 预算允许值」。
 *
 * <p>只读：不写文件、不改页面、不连游戏。输入是 {@code docs/debug_shots/overlay-audit/}
 * 下由 {@code tools/overlay_audit_run.sh} 落盘的 {@code rects-s<档>-<窗>-<状态>.txt}
 * （已由 iconv 转成 UTF-8）。输出同时含逐格明细与一张 markdown 表，报告直接复制。
 *
 * <p>用法：
 * <pre>
 *   javac -d build/overlay-audit tools/overlay_audit/OverlayBudget.java \
 *         tools/overlay_audit/OverlayAuditProbe.java
 *   java -cp build/overlay-audit com.yumo233.worldbox.audit.OverlayAuditProbe \
 *         docs/debug_shots/overlay-audit
 * </pre>
 */
public final class OverlayAuditProbe {

    /** 审计的三块覆盖层：事件日志 / 信息面板 / 选中面板。 */
    private static final List<String> WANT = List.of("#eventlog", "#panel", "#selpanel");

    private static final Pattern BEGIN = Pattern.compile(
            "RECT-BEGIN guiScale=(\\d+) window=(\\d+)x(\\d+) gui=(\\d+)x(\\d+)");
    private static final Pattern RECT = Pattern.compile(
            "RECT doc=(\\S+) el=(\\S+) x=(-?\\d+(?:\\.\\d+)?) y=(-?\\d+(?:\\.\\d+)?)"
                    + " w=(\\d+(?:\\.\\d+)?) h=(\\d+(?:\\.\\d+)?)");
    private static final Pattern NAME = Pattern.compile("rects-(s\\d+-\\d+x\\d+)-(hud|sel)\\.txt");

    private OverlayAuditProbe() {
    }

    private record Box(double x, double y, double w, double h) {
    }

    private record Sample(Path file, String group, String state, int guiScale,
                          int windowWidth, int windowHeight, int guiWidth, int guiHeight,
                          Map<String, Box> boxes) {
    }

    public static void main(String[] args) throws IOException {
        Path dir = Path.of(args.length > 0 ? args[0] : "docs/debug_shots/overlay-audit");
        List<Sample> samples = load(dir);
        if (samples.isEmpty()) {
            System.out.println("没有找到 rects-s*-*.txt（先跑 tools/overlay_audit_driver.sh）");
            System.exit(2);
        }

        int failures = 0;
        System.out.println("== 逐格明细（预算尺子：OverlayBudget.budget(RAIL, vw, vh)）");
        List<String[]> rows = new ArrayList<>();
        for (Sample sample : samples) {
            OverlayBudget.Budget budget = OverlayBudget.budget(
                    OverlayBudget.Kind.RAIL, sample.guiWidth(), sample.guiHeight());
            int wantW = OverlayBudget.guiViewportWidth(sample.windowWidth(), sample.guiScale());
            int wantH = OverlayBudget.guiViewportHeight(sample.windowHeight(), sample.guiScale());
            System.out.printf(Locale.ROOT,
                    "%n-- %s [%s] window=%dx%d @%d 视口=%dx%d（由窗口/档位算出 %dx%d，差 %dx%d）%n",
                    sample.group(), sample.state(), sample.windowWidth(), sample.windowHeight(),
                    sample.guiScale(), sample.guiWidth(), sample.guiHeight(), wantW, wantH,
                    sample.guiWidth() - wantW, sample.guiHeight() - wantH);
            System.out.printf(Locale.ROOT,
                    "   budget=RAIL/%s %dx%d cap=%.0f%%x%.0f%% fits=%s%n",
                    budget.form(), budget.width(), budget.height(),
                    budget.capWidth() * 100, budget.capHeight() * 100, budget.fits());

            int dw = Math.abs(sample.guiWidth() - wantW);
            int dh = Math.abs(sample.guiHeight() - wantH);
            if (dw > 1 || dh > 1) {
                failures++;
                System.out.printf(Locale.ROOT, "   FAIL 视口与窗口/档位算出的差 %dx%d（>1）%n", dw, dh);
            }

            boolean table = sample.state().equals("sel"); // #selpanel 只有选中时才存在，尺寸表取 sel 状态
            List<String> required = sample.state().equals("sel")
                    ? List.of("#eventlog", "#selpanel")   // 打开选中时 #panel 会折叠为 0x0（有矩形，不报缺）
                    : List.of("#eventlog", "#panel");      // hud 状态无选中，#selpanel 正常不存在
            String[] row = null;
            if (table) {
                row = new String[8];
                row[0] = sample.group();
                row[1] = sample.state();
                row[2] = sample.guiWidth() + "×" + sample.guiHeight();
                for (int c = 3; c < 8; c++) {
                    row[c] = "—";
                }
            }
            boolean exceeded = false;
            for (int i = 0; i < WANT.size(); i++) {
                String el = WANT.get(i);
                Box box = sample.boxes().get(el);
                if (box == null) {
                    if (!required.contains(el)) {
                        System.out.println("   " + el + " 未出现（本状态正常）");
                    } else {
                        failures++;
                        System.out.println("   FAIL 缺 " + el + " 的 RECT");
                        if (table) {
                            row[3 + i] = "—";
                        }
                    }
                    continue;
                }
                double shareW = box.w() / sample.guiWidth();
                double shareH = box.h() / sample.guiHeight();
                boolean within = box.w() <= budget.width() && box.h() <= budget.height();
                if (!within) {
                    exceeded = true;
                }
                System.out.printf(Locale.ROOT,
                        "   %-10s %.0fx%.0f  占屏=%.1f%%x%.1f%%  预算允许=%dx%d  余量=%.0fx%.0f  %s%n",
                        el, box.w(), box.h(), shareW * 100, shareH * 100,
                        budget.width(), budget.height(),
                        budget.width() - box.w(), budget.height() - box.h(),
                        within ? "WITHIN" : "EXCEEDS");
                if (table) {
                    row[3 + i] = String.format(Locale.ROOT, "%.0f×%.0f %.1f%%×%.1f%%",
                            box.w(), box.h(), shareW * 100, shareH * 100);
                }
            }
            if (table) {
                row[6] = budget.form() + " " + budget.width() + "×" + budget.height();
                row[7] = exceeded ? "**EXCEEDS**" : "WITHIN";
                rows.add(row);
            }
        }

        System.out.println();
        System.out.println("| 组 | 状态 | GUI 视口 | #eventlog 事件日志 | #panel 信息面板 | #selpanel 选中面板 | 预算形态 | 判定 |");
        System.out.println("|---|---|---|---|---|---|---|---|");
        for (String[] row : rows) {
            System.out.println("| " + String.join(" | ", row) + " |");
        }
        System.out.println();
        System.out.printf(Locale.ROOT,
                "共 %d 份探针、%d 组；预算超限：%s；解析失败：%d。%n",
                samples.size(),
                samples.stream().map(Sample::group).distinct().count(),
                rows.stream().anyMatch(r -> r[7].contains("EXCEEDS")) ? "有" : "无",
                failures);
        if (failures > 0) {
            System.exit(2);
        }
    }

    private static List<Sample> load(Path dir) throws IOException {
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        List<Path> files;
        try (Stream<Path> stream = Files.list(dir)) {
            files = stream.filter(Files::isRegularFile)
                    .filter(p -> NAME.matcher(p.getFileName().toString()).matches())
                    .sorted(Comparator.comparing(p -> p.getFileName().toString()))
                    .toList();
        }
        List<Sample> out = new ArrayList<>();
        for (Path file : files) {
            Matcher name = NAME.matcher(file.getFileName().toString());
            if (!name.matches()) {
                continue;
            }
            List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
            Integer guiScale = null;
            Integer ww = null;
            Integer wh = null;
            Integer gw = null;
            Integer gh = null;
            Map<String, Box> boxes = new LinkedHashMap<>();
            for (String line : lines) {
                Matcher begin = BEGIN.matcher(line);
                if (begin.find()) {
                    guiScale = Integer.parseInt(begin.group(1));
                    ww = Integer.parseInt(begin.group(2));
                    wh = Integer.parseInt(begin.group(3));
                    gw = Integer.parseInt(begin.group(4));
                    gh = Integer.parseInt(begin.group(5));
                    continue;
                }
                Matcher rect = RECT.matcher(line);
                if (rect.find() && WANT.contains(rect.group(2))) {
                    boxes.put(rect.group(2), new Box(
                            Double.parseDouble(rect.group(3)), Double.parseDouble(rect.group(4)),
                            Double.parseDouble(rect.group(5)), Double.parseDouble(rect.group(6))));
                }
            }
            if (guiScale == null) {
                System.out.println("【警告】" + file + " 里没有 RECT-BEGIN");
                continue;
            }
            out.add(new Sample(file, name.group(1), name.group(2), guiScale, ww, wh, gw, gh, boxes));
        }
        return out;
    }
}
