package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

/**
 * 对局设置六张卡的卡头「标题 + 括号明细」。
 *
 * <p>文案全在语言文件里，所以这里拿语言文件当翻译器（{@link SetupPresets.Phrase}），
 * 不需要起客户端、也不碰 {@link HudText} 背后的 {@code Minecraft.getInstance()}。
 * 宽度用 {@link SetupPresets#cardHeadWidth} 量——它和 ApricityUI 走同一条 AWT 尺子
 * （48px 基准宽 × 字号/48），不是按字符数估的。</p>
 */
class SetupCardDetailTest {

    private static final List<String> LANGUAGES = List.of("zh_cn", "en_us");

    /** 平表一行：{@code "键": "值"}。语言文件是平的一层，按行取就够，不引 JSON 库。 */
    private static final Pattern FLAT_LINE = Pattern.compile("\"([^\"]+)\"\\s*:\\s*\"(.*)\"\\s*,?");

    /** 读一份语言文件当翻译器；查不到的键原样返回（跟 Minecraft 的行为一致）。 */
    private static SetupPresets.Phrase phrase(String language) throws IOException {
        Map<String, String> values = langValues(language);
        return (key, args) -> {
            String text = values.get(key);
            if (text == null) {
                return key;
            }
            return args == null || args.length == 0 ? text : String.format(Locale.ROOT, text, args);
        };
    }

    private static Map<String, String> langValues(String language) throws IOException {
        String resource = "assets/worldbox/lang/" + language + ".json";
        try (InputStream in = SetupCardDetailTest.class.getClassLoader().getResourceAsStream(resource)) {
            assertNotNull(in, "classpath 里没有 " + resource);
            Map<String, String> values = new LinkedHashMap<>();
            for (String rawLine : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\n")) {
                Matcher matcher = FLAT_LINE.matcher(rawLine.strip());
                if (matcher.matches()) {
                    values.put(matcher.group(1), matcher.group(2));
                }
            }
            assertTrue(values.size() > 100, resource + " 只读到 " + values.size() + " 条键值，读取方式坏了");
            return values;
        }
    }

    private static boolean hasDigit(String text) {
        return text.chars().anyMatch(Character::isDigit);
    }

    // ------------------------------------------------------------------ G455 文案

    /** 游戏速度卡不挂明细（按钮本身已经写着 1x/2x/4x/8x），其余五张照贴。 */
    @Test
    void global_speed_shows_no_detail_but_the_other_cards_do() throws IOException {
        for (String language : LANGUAGES) {
            SetupPresets.Phrase tr = phrase(language);
            assertFalse(SetupPresets.showsDetail("globalSpeed"), "游戏速度卡不挂明细");
            assertTrue(SetupPresets.showsDetail("worldSize"), "世界大小卡要挂明细");
            assertTrue(SetupPresets.showsDetail("godToolsEnabled"), "上帝工具卡要挂明细");
            assertEquals("", SetupPresets.cardDetail("globalSpeed", "2", tr),
                    "游戏速度的卡头明细必须是空的");
            // 不挂明细就只剩标题：卡头宽必须正好是「标题 + 4px 间隔」，不能被空明细撑宽
            assertEquals(SetupPresets.textWidth(SetupPresets.cardTitle("globalSpeed", tr), 9) + 4,
                    SetupPresets.cardHeadWidth("globalSpeed", "2", 9, tr),
                    "游戏速度的卡头宽只算标题那一项");
        }
        for (SetupPresets.Preset preset : SetupPresets.PRESETS) {
            if ("globalSpeed".equals(preset.fieldKey())) {
                continue;
            }
            assertFalse(SetupPresets.cardDetail(preset.fieldKey(), preset.value(), phrase("zh_cn")).isBlank(),
                    preset.id() + " 其余五张卡都要挂明细");
        }
    }

    @Test
    void every_preset_value_gets_a_bracketed_detail_in_both_languages() throws IOException {
        for (String language : LANGUAGES) {
            SetupPresets.Phrase tr = phrase(language);
            for (SetupPresets.Preset preset : SetupPresets.PRESETS) {
                if (!SetupPresets.showsDetail(preset.fieldKey())) {
                    continue;
                }
                String detail = SetupPresets.cardDetail(preset.fieldKey(), preset.value(), tr);
                String where = language + " " + preset.id();
                assertFalse(detail.isBlank(), where + " 的卡头明细是空的");
                assertFalse(detail.contains("worldbox."), where + " 的明细露出了语言键：" + detail);
                assertTrue(detail.startsWith("（") || detail.startsWith("("),
                        where + " 的明细没有括号包住：" + detail);
                assertTrue(detail.endsWith("）") || detail.endsWith(")"),
                        where + " 的明细括号没闭合：" + detail);
            }
        }
    }

    @Test
    void numeric_cards_repeat_their_value_in_the_detail() throws IOException {
        for (String language : LANGUAGES) {
            SetupPresets.Phrase tr = phrase(language);
            String[][] cases = {
                    {"worldSize", "512"},
                    {"startPopulation", "20"},
                    {"maxGameMinutes", "60"},
                    {"wildAiPolities", "3"},
            };
            for (String[] item : cases) {
                String detail = SetupPresets.cardDetail(item[0], item[1], tr);
                assertTrue(hasDigit(detail), language + " " + item[0] + "=" + item[1]
                        + " 的明细没带上数值：" + detail);
            }
            // 世界大小要说满两维，不然「512」到底是边长还是面积又得去高级区查
            String size = SetupPresets.cardDetail("worldSize", "512", tr);
            assertTrue(size.indexOf("512") != size.lastIndexOf("512"),
                    language + " 的世界大小明细要写两遍边长：" + size);
        }
    }

    @Test
    void zero_minutes_reads_as_unlimited_not_as_zero_minutes() throws IOException {
        String zh = SetupPresets.cardDetail("maxGameMinutes", "0", phrase("zh_cn"));
        String en = SetupPresets.cardDetail("maxGameMinutes", "0", phrase("en_us"));
        assertTrue(zh.contains("不限"), "中文 0 档要说「不限」，实际：" + zh);
        assertFalse(zh.contains("0"), "中文 0 档不许出现数字 0：" + zh);
        assertTrue(en.toLowerCase(Locale.ROOT).contains("no limit")
                        || en.toLowerCase(Locale.ROOT).contains("unlimited"),
                "英文 0 档也要说「不限制」，实际：" + en);
        assertFalse(hasDigit(en), "英文 0 档不许出现数字：" + en);
    }

    @Test
    void unknown_value_falls_back_to_the_raw_value_without_blowing_up() throws IOException {
        SetupPresets.Phrase zh = phrase("zh_cn");
        String detail = SetupPresets.cardDetail("worldSize", "2048", zh);
        assertTrue(detail.contains("2048"), "预设外的值要把原值带出来，实际：" + detail);
        assertTrue(detail.startsWith("（"), "预设外的值也要有括号，实际：" + detail);

        String people = SetupPresets.cardDetail("startPopulation", "99", zh);
        assertTrue(people.contains("99"), "预设外的人口要带数值，实际：" + people);

        // 完全查不到键（模拟语言文件缺键）时也不能抛：既不能抛异常，也不能把键名糊上画面
        SetupPresets.Phrase empty = (key, args) -> key;
        String raw = SetupPresets.cardDetail("maxGameMinutes", "7", empty);
        assertFalse(raw.contains("worldbox."), "没有任何翻译兜底时不许把键名糊上画面：" + raw);
        assertTrue(raw.contains("7"), "没有任何翻译兜底时至少要留下原值，实际：" + raw);
        assertTrue(raw.startsWith("(") && raw.endsWith(")"), "没有任何翻译兜底时也要有半角括号，实际：" + raw);
    }

    @Test
    void english_detail_has_no_chinese_characters() throws IOException {
        // 明细只许来自语言文件；英文那一份里出现汉字就说明 Java 里硬编码了中文
        SetupPresets.Phrase en = phrase("en_us");
        for (SetupPresets.Preset preset : SetupPresets.PRESETS) {
            if (!SetupPresets.showsDetail(preset.fieldKey())) {
                continue;
            }
            String detail = SetupPresets.cardDetail(preset.fieldKey(), preset.value(), en);
            assertFalse(detail.codePoints().anyMatch(SetupCardDetailTest::isCjk),
                    "英文明细里混进了汉字：" + preset.id() + " → " + detail);
        }
    }

    private static boolean isCjk(int codePoint) {
        return codePoint >= 0x4E00 && codePoint <= 0x9FFF;
    }

    // ------------------------------------------------------------------ G456 宽度

    @Test
    void card_head_fits_the_card_at_both_font_tiers() throws IOException {
        StringBuilder table = new StringBuilder("\n卡头实测宽度（标题 + 4px + 明细，单位 GUI px）\n");
        table.append(String.format(Locale.ROOT, "%-18s %-8s %8s %8s %10s %8s%n",
                "字段", "值", "9px宽", "9px余量", "13px宽", "13px余量"));
        for (String language : LANGUAGES) {
            SetupPresets.Phrase tr = phrase(language);
            for (SetupPresets.Preset preset : SetupPresets.PRESETS) {
                for (int fontPx : new int[] {SetupPresets.SMALL_FONT_PX, SetupPresets.LARGE_FONT_PX}) {
                    double width = SetupPresets.cardHeadWidth(preset.fieldKey(), preset.value(), fontPx, tr);
                    double limit = SetupPresets.cardHeadWidthLimit(fontPx);
                    assertTrue(width <= limit, language + " " + preset.id() + " 在 " + fontPx
                            + "px 下卡头 " + String.format(Locale.ROOT, "%.1f", width)
                            + "px 超出可用宽 " + String.format(Locale.ROOT, "%.1f", limit) + "px");
                }
                double small = SetupPresets.cardHeadWidth(
                        preset.fieldKey(), preset.value(), SetupPresets.SMALL_FONT_PX, tr);
                double large = SetupPresets.cardHeadWidth(
                        preset.fieldKey(), preset.value(), SetupPresets.LARGE_FONT_PX, tr);
                table.append(String.format(Locale.ROOT, "%-18s %-8s %8.1f %8.1f %10.1f %8.1f  (%s)%n",
                        preset.fieldKey(), preset.value(), small,
                        SetupPresets.cardHeadWidthLimit(SetupPresets.SMALL_FONT_PX) - small,
                        large, SetupPresets.cardHeadWidthLimit(SetupPresets.LARGE_FONT_PX) - large,
                        language));
            }
        }
        table.append(String.format(Locale.ROOT, "可用宽：9px 档 %.2f，13px 档 %.2f%n",
                SetupPresets.cardHeadWidthLimit(SetupPresets.SMALL_FONT_PX),
                SetupPresets.cardHeadWidthLimit(SetupPresets.LARGE_FONT_PX)));
        System.out.print(table);
    }

    @Test
    void nothing_needs_the_fallback_text_at_normal_values() throws IOException {
        // 退让链只是兜底：正常六卡两档都用不上，用上了说明文案长到该改写了
        for (String language : LANGUAGES) {
            SetupPresets.Phrase tr = phrase(language);
            for (SetupPresets.Preset preset : SetupPresets.PRESETS) {
                for (int fontPx : new int[] {SetupPresets.SMALL_FONT_PX, SetupPresets.LARGE_FONT_PX}) {
                    String fitted = SetupPresets.cardDetailFitted(preset.fieldKey(), preset.value(), fontPx, tr);
                    assertEquals(SetupPresets.cardDetail(preset.fieldKey(), preset.value(), tr), fitted,
                            language + " " + preset.id() + " 在 " + fontPx + "px 下动用了退让");
                }
            }
        }
    }

    @Test
    void overlong_detail_degrades_in_the_order_the_ticket_asks_for() throws IOException {
        SetupPresets.Phrase zh = phrase("zh_cn");
        int detailPx = SetupPresets.detailFontPx(SetupPresets.SMALL_FONT_PX);
        String full = SetupPresets.cardDetail("worldSize", "1024", zh);
        String tight = "（1024×1024）";
        String half = "(1024×1024)";
        assertTrue(full.contains("1024 × 1024"), "正常形态保留 × 两侧空格：" + full);

        // 三档宽度都用明细自己那一档字号量（明细比标题小一号）
        double titleWidth = SetupPresets.textWidth(SetupPresets.cardTitle("worldSize", zh), 9) + 4;
        double fullWidth = titleWidth + SetupPresets.textWidth(full, detailPx);
        double tightWidth = titleWidth + SetupPresets.textWidth(tight, detailPx);
        double halfWidth = titleWidth + SetupPresets.textWidth(half, detailPx);
        assertTrue(tightWidth < fullWidth, "紧凑版必须比原版窄，否则退让链断在第一档");
        assertTrue(halfWidth < tightWidth, "半角括号必须比全角窄，否则退让链断在第二档");

        // 卡到「原版放不下、紧凑版放得下」之间：先去掉 × 两侧空格
        assertEquals(tight, SetupPresets.cardDetailFitted("worldSize", "1024", 9,
                (fullWidth + tightWidth) / 2, zh), "第一档退让是去掉 × 两侧空格");

        // 再窄一点（紧凑版放不下、半角放得下）：括号换半角
        assertEquals(half, SetupPresets.cardDetailFitted("worldSize", "1024", 9,
                (tightWidth + halfWidth) / 2, zh), "第二档退让是把全角括号换半角");
    }

    @Test
    void detail_font_is_one_tier_smaller_than_the_title() throws IOException {
        // 主人 2026-12-10 定「明细矮一点」：明细字号必须严格小于标题，不是「不超过」
        assertEquals(8, SetupPresets.detailFontPx(SetupPresets.SMALL_FONT_PX), "小档 9px 标题配 8px 明细");
        assertEquals(12, SetupPresets.detailFontPx(SetupPresets.LARGE_FONT_PX), "大档 13px 标题配 12px 明细");
        for (int titlePx : new int[] {SetupPresets.SMALL_FONT_PX, SetupPresets.LARGE_FONT_PX}) {
            assertTrue(SetupPresets.detailFontPx(titlePx) < titlePx,
                    titlePx + "px 的标题必须配更小的明细，实际 " + SetupPresets.detailFontPx(titlePx) + "px");
        }
        // 卡头宽度模型也得用明细自己那一档量，否则明细缩了宽度还按旧的算
        SetupPresets.Phrase zh = phrase("zh_cn");
        double expected = SetupPresets.textWidth(SetupPresets.cardTitle("worldSize", zh), 9) + 4
                + SetupPresets.textWidth(SetupPresets.cardDetail("worldSize", "1024", zh),
                        SetupPresets.detailFontPx(9));
        assertEquals(expected, SetupPresets.cardHeadWidth("worldSize", "1024", 9, zh), 1e-9,
                "卡头宽 = 标题(9px) + 4 + 明细(8px)");
    }

    /**
     * 时长卡下面的说明必须说「到点暂停」。
     *
     * <p>到点只是把模拟速度压到 0（{@code GameService} 的时长上限分支），阶段仍是 RUNNING、
     * 玩家可以手动接着打，所以写「结算」会让人误以为这局到此为止。中英两边都不能再出现结算口径，
     * 且 {@link SetupPresets.CARDS} 里那份 Java 兜底文案要与中文语言文件逐字一致。</p>
     */
    @Test
    void time_limit_note_says_pause_not_settle_in_both_languages() throws IOException {
        String key = "worldbox.hud.setup.note.max_game_minutes";
        String zh = langValues("zh_cn").get(key);
        String en = langValues("en_us").get(key);
        assertNotNull(zh, "中文缺 " + key);
        assertNotNull(en, "英文缺 " + key);

        assertTrue(zh.contains("自动暂停"), "中文说明应写「到点自动暂停」，实际：" + zh);
        assertFalse(zh.contains("结算"), "中文说明不能再出现「结算」，实际：" + zh);
        assertTrue(en.contains("Pauses"), "英文说明应写「Pauses automatically」，实际：" + en);
        assertFalse(en.contains("Settles") || en.contains("settles"), "英文说明不能再出现 Settles，实际：" + en);

        String javaNote = SetupPresets.CARDS.stream()
                .filter(card -> "maxGameMinutes".equals(card.fieldKey()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("CARDS 里没有 maxGameMinutes"))
                .note();
        assertEquals(zh, javaNote, "SetupPresets 里的兜底说明应与中文语言文件一致");
    }
}