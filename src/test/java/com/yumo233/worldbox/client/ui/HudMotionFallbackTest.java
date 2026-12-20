package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * Item 415 静态 + 行为判据：折叠/展开过渡的动效 token 统一、减少动效回退、两种模式开关。
 *
 * <p>只看源文件文本 + HudReveal 纯逻辑，不起界面（本机不许起 JVM，云端 build.yml 跑）：</p>
 * <ul>
 *   <li>正常模式：--wb-motion-fast / --wb-motion-base ≤ 200ms、--wb-ease 无回弹，
 *       所有 transition 只许引用这两个 token；</li>
 *   <li>减少动效模式：prefers-reduced-motion 与 body.wb-reduce-motion 两个入口都把
 *       token 归零（过渡降为 0ms）；</li>
 *   <li>开关行为：HudReveal 正常模式 0→1 斜坡（≤200ms），motion=false 瞬时到终态；</li>
 *   <li>接线：AuiHud 的 /worldbox ui motion 命令与 body 类同步、HUD_MOTION 探针日志都在。</li>
 * </ul>
 */
class HudMotionFallbackTest {
    private static final Path RES = Path.of("src/main/resources/worldbox/pages/hud");
    private static final Path JAVA_UI = Path.of("src/main/java/com/yumo233/worldbox/client/ui");

    private static String read(Path path) throws IOException {
        return Files.readString(path, StandardCharsets.UTF_8);
    }

    private static String hudCss() throws IOException {
        return read(RES.resolve("hud.css"));
    }

    /** 取 token 定义行的数值（ms）。 */
    private static double tokenMs(String css, String name) {
        Matcher m = Pattern.compile(Pattern.quote(name) + "\\s*:\\s*(\\d+)ms").matcher(css);
        assertTrue(m.find(), name + " 令牌缺失或不是裸 ms 值");
        return Double.parseDouble(m.group(1));
    }

    @Test
    void 动效令牌在两百毫秒上限内且缓动无回弹() throws IOException {
        String css = hudCss();
        double fast = tokenMs(css, "--wb-motion-fast");
        double base = tokenMs(css, "--wb-motion-base");
        assertTrue(fast <= 200.0, "--wb-motion-fast " + fast + "ms 超过 200ms 上限");
        assertTrue(base <= 200.0, "--wb-motion-base " + base + "ms 超过 200ms 上限");
        assertTrue(fast > 0 && fast < base, "fast 必须在 (0, base) 区间：" + fast + " / " + base);
        Matcher ease = Pattern.compile("--wb-ease\\s*:\\s*cubic-bezier\\(([^)]+)\\)").matcher(css);
        assertTrue(ease.find(), "--wb-ease 必须是 cubic-bezier，不许换回关键词缓动");
        String[] nums = ease.group(1).split(",");
        assertEquals(4, nums.length, "cubic-bezier 必须是 4 个参数");
        // 控制点 y 全在 [0,1] 才是无回弹；y>1 或 y<0 会冲出端点（弹跳）。
        for (int i = 0; i < 4; i++) {
            double v = Double.parseDouble(nums[i].trim());
            assertTrue(v >= 0.0 && v <= 1.0, "cubic-bezier 第 " + (i + 1) + " 个参数 " + v + " 出界，动效会回弹");
        }
    }

    @Test
    void 所有过渡只引用动效令牌不许裸时长() throws IOException {
        // 先剥掉 /* */ 注释：注释里的示例文案不能被当成 transition 规则。
        String css = hudCss().replaceAll("(?s)/\\*.*?\\*/", "");
        Matcher m = Pattern.compile("(?m)^\\s*transition\\s*:\\s*([^;]+);").matcher(css);
        int checked = 0;
        while (m.find()) {
            String value = m.group(1).trim();
            checked++;
            if (value.equals("none")) {
                continue; // 减少动效块里的显式关闭，合法。
            }
            assertFalse(Pattern.compile("\\d+(\\.\\d+)?ms").matcher(value).find(),
                    "transition 里有裸毫秒时长：" + value);
            assertTrue(value.contains("var(--wb-motion-fast)") || value.contains("var(--wb-motion-base)"),
                    "transition 没引用动效 token：" + value);
            assertTrue(value.contains("var(--wb-ease)"), "transition 没引用 --wb-ease：" + value);
        }
        assertTrue(checked >= 5, "hud.css 的 transition 声明太少（" + checked + "），判据没扫到东西");
    }

    @Test
    void 减少动效两个入口都把令牌归零() throws IOException {
        String css = hudCss();
        int media = css.indexOf("@media (prefers-reduced-motion: reduce)");
        assertTrue(media >= 0, "缺 @media (prefers-reduced-motion: reduce) 回退");
        String window = css.substring(media, Math.min(css.length(), media + 400));
        assertTrue(window.contains(":root"), "减少动效媒体块没落到 :root 令牌上");
        assertTrue(window.contains("--wb-motion-fast: 0ms"), "减少动效下 --wb-motion-fast 没归零");
        assertTrue(window.contains("--wb-motion-base: 0ms"), "减少动效下 --wb-motion-base 没归零");
        int bodyRule = css.indexOf("body.wb-reduce-motion {");
        assertTrue(bodyRule >= 0, "缺 body.wb-reduce-motion 覆盖（游戏内设置项的 CSS 落点）");
        String rule = css.substring(bodyRule, css.indexOf('}', bodyRule));
        assertTrue(rule.contains("--wb-motion-fast: 0ms"), "body.wb-reduce-motion 没把 fast 归零");
        assertTrue(rule.contains("--wb-motion-base: 0ms"), "body.wb-reduce-motion 没把 base 归零");
    }

    @Test
    void HudReveal正常模式斜坡且不超过两百毫秒() {
        assertTrue(HudReveal.DURATION_MS >= 80L && HudReveal.DURATION_MS <= 200L,
                "HudReveal 时长 " + HudReveal.DURATION_MS + "ms 必须在 80-200ms 带内");
        HudReveal reveal = new HudReveal();
        double start = reveal.update(true, 1000L, true);
        assertEquals(0.0d, start, 1e-9, "展开第一帧必须是 0（从收起态起步）");
        double mid = reveal.update(true, 1000L + HudReveal.DURATION_MS / 2, true);
        assertTrue(mid > 0.0d && mid < 1.0d, "中途必须在 (0,1) 斜坡上，实际 " + mid);
        double end = reveal.update(true, 1000L + HudReveal.DURATION_MS, true);
        assertEquals(1.0d, end, 1e-9, "到时必须到终态 1");
        assertTrue(reveal.open(), "终态 open 必须为 true");
    }

    @Test
    void HudReveal减少动效瞬时到终态() {
        // 开关关着（motion=false）：不管在哪一帧都直达终态，不插值。
        HudReveal fresh = new HudReveal();
        assertEquals(1.0d, fresh.update(true, 1000L, false), 1e-9, "减少动效下展开必须瞬时到 1");
        assertEquals(0.0d, fresh.update(false, 1001L, false), 1e-9, "减少动效下收起必须瞬时到 0");
        // 斜坡中途被关掉：也立刻跳到终态，不留半截进度。
        HudReveal midway = new HudReveal();
        midway.update(true, 0L, true);
        double ramped = midway.update(true, 35L, true);
        assertTrue(ramped > 0.0d && ramped < 1.0d, "正常模式下应在斜坡上，实际 " + ramped);
        assertEquals(1.0d, midway.update(true, 36L, false), 1e-9, "中途关开关必须跳到终态");
    }

    @Test
    void AuiHud接了开关命令和body类同步() throws IOException {
        String java = read(JAVA_UI.resolve("AuiHud.java"));
        assertTrue(java.contains("Commands.literal(\"motion\")"), "缺 /worldbox ui motion 命令");
        assertTrue(java.contains("setHudMotion"), "缺 setHudMotion 实现");
        assertTrue(java.contains("wb-reduce-motion"), "缺 body.wb-reduce-motion 类同步");
        assertTrue(java.contains("|m\" + (hudMotion ? 1 : 0)"), "档位指纹没带 motion 态，切开关后不会重挂类");
        assertTrue(java.contains("HUD_MOTION"), "缺 HUD_MOTION 探针日志（两种模式对比要读它）");
        assertTrue(java.contains("hudMotion"), "缺 hudMotion 开关字段");
    }
}