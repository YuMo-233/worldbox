package com.yumo233.worldbox.client.ui;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 高级区「当前规则」十行文案的拼接口径（纯数据，不碰 AUI / Minecraft 类型）。
 *
 * <p>为什么不让服务端把整句发过来：那十句的标签写死在 {@code GameRules.describeLines()} 里是中文，
 * 英文客户端展开高级档就是一整块中文（工单 260 要修的就是这个）。服务端那份原样留着（只当调试读数），
 * 界面上这十行改成「字段值 + 语言文件」在客户端拼：标签、注释、连接符全走 {@code assets/worldbox/lang}。</p>
 *
 * <p>行序与 {@link SetupButtons#RULES} 一致（页面里 {@code #rule-line-0..9} 就是那个顺序），
 * 恒定十行——短了补空串，{@code GameSetupUiGameTest} 也按「十行」卡。</p>
 */
public final class SetupRuleLines {

    /** 翻译口径：与 {@code HudText.tr} 同一个签名，单测可以喂假字典。 */
    public interface Phrase {
        String tr(String key, Object... args);
    }

    /** 十项规则的语言键后缀，与 {@link SetupButtons#RULES} 一一对应。 */
    private static final List<String> SUFFIXES = List.of(
            "world_size", "world_seed", "start_population", "settle_min_distance", "march_speed",
            "wild_ai_polities", "max_game_minutes", "global_speed", "god_tools", "war_prep_days");

    /** 带单位的值走这条语言键（{@code %s} 填数字），没列进来的就原样显示。 */
    private static final Map<String, String> UNIT_KEY = Map.of(
            "startPopulation", "worldbox.hud.setup.value.people",
            "maxGameMinutes", "worldbox.hud.setup.value.minutes",
            "globalSpeed", "worldbox.hud.setup.value.speed",
            "wildAiPolities", "worldbox.hud.setup.value.polities");

    /** 布尔值要翻成「开/关」而不是 true/false。 */
    private static final String BOOL_KEY_PREFIX = "worldbox.hud.setup.opt.godToolsEnabled.";

    private static final String LABEL_PREFIX = "worldbox.hud.setup.rule.";
    private static final String NOTE_PREFIX = "worldbox.hud.setup.line_note.";
    private static final String FORMAT = "worldbox.hud.setup.line_format";
    private static final String FORMAT_NOTE = "worldbox.hud.setup.line_format_note";

    private static final int LINE_COUNT = 10;

    private SetupRuleLines() {}

    /**
     * 拼十行。
     *
     * @param fields 服务端下发的 {@code key|value} 列表（{@code GameUiStatePayload.fields()}）
     * @return 恒定十行；某项没下发就补空串
     */
    public static List<String> render(List<String> fields, Phrase phrase) {
        Map<String, String> values = new LinkedHashMap<>();
        if (fields != null) {
            for (String item : fields) {
                int cut = item.indexOf('|');
                if (cut > 0) {
                    values.put(item.substring(0, cut), item.substring(cut + 1));
                }
            }
        }
        List<String> lines = new ArrayList<>(LINE_COUNT);
        for (int i = 0; i < LINE_COUNT; i++) {
            SetupButtons.RuleButton rule = SetupButtons.RULES.get(i);
            String label = phrase.tr(LABEL_PREFIX + SUFFIXES.get(i));
            String value = display(rule.fieldKey(), values.get(rule.fieldKey()), phrase);
            String note = phrase.tr(NOTE_PREFIX + SUFFIXES.get(i));
            if (missing(note)) {
                lines.add(phrase.tr(FORMAT, label, value));
            } else {
                lines.add(phrase.tr(FORMAT_NOTE, label, value, note));
            }
        }
        return List.copyOf(lines);
    }

    /** 单项的值文本：布尔翻成开/关，带单位的补单位，其余原样。 */
    private static String display(String fieldKey, String raw, Phrase phrase) {
        String value = raw == null ? "" : raw.trim();
        if (value.isEmpty()) {
            return "";
        }
        if ("godToolsEnabled".equals(fieldKey)) {
            String key = BOOL_KEY_PREFIX + value;
            String text = phrase.tr(key);
            return missing(text) ? value : text;
        }
        String unit = UNIT_KEY.get(fieldKey);
        if (unit == null) {
            return value;
        }
        String text = phrase.tr(unit, value);
        return missing(text) ? value : text;
    }

    /** 语言键缺失时 {@code Component.translatable} 会把键本身当文案吐回来，这里按「没翻译」处理。 */
    private static boolean missing(String text) {
        return text == null || text.isBlank() || text.contains("worldbox.");
    }
}
