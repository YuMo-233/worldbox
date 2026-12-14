package com.yumo233.worldbox.client.ui;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * 「在输入框里按回车 = 点它那一行的『改』」的判定口径（纯数据，不碰 AUI / Minecraft 类型）。
 *
 * <p>为什么单独拎出来：回车走的是 AUI 的 keydown，焦点元素 id 要从 {@code KeyEvent} 里读，
 * 而单元测试跑在没加载 Minecraft 客户端类的纯 JVM 里（同 {@link SetupButtons}）。这里只做
 * 「焦点元素 id → 规则字段」的映射与取值，屏幕类拿到结果后照样发 {@code GameSetupActionPayload}，
 * 与点「改」走同一条服务端校验，客户端不自己判断数值合不合法。</p>
 *
 * <p>为什么按焦点元素认字段、不按「最后一个输入过的」：十行输入挨在一起，猜错一行就会把
 * 人的数字写进另一条规则。焦点在谁身上就提交谁，认不出来（焦点在按钮、body、页面上）就不提交。</p>
 */
public final class SetupEnter {

    /** AUI 的 keydown 里回车对应的 {@code KeyEvent.key}。 */
    public static final String ENTER_KEY = "Enter";

    /** 输入框 id 前缀（页面里是 {@code input-<规则字段键>}）。 */
    public static final String INPUT_PREFIX = "input-";

    /** 应用按钮 id 前缀（页面里是 {@code apply-<规则字段键>}）。 */
    public static final String APPLY_PREFIX = "apply-";

    /** 一次要发出去的东西：规则字段键 + 这个字段当前该提交的值。 */
    public record Submission(String fieldKey, String value) {}

    private static final Map<String, String> FIELD_BY_INPUT_ID;

    static {
        Map<String, String> map = new LinkedHashMap<>();
        for (SetupButtons.RuleButton rule : SetupButtons.RULES) {
            map.put(INPUT_PREFIX + rule.fieldKey(), rule.fieldKey());
        }
        FIELD_BY_INPUT_ID = Map.copyOf(map);
    }

    private SetupEnter() {}

    /** 是不是回车键。 */
    public static boolean isEnter(String key) {
        return ENTER_KEY.equals(key);
    }

    /** 输入框 id → 规则字段键；不是十项规则的输入框就返回 {@code null}。 */
    public static String fieldKeyForInput(String elementId) {
        return elementId == null ? null : FIELD_BY_INPUT_ID.get(elementId);
    }

    /**
     * 焦点元素 id → 要发的字段与值。
     *
     * @param elementId 焦点元素 id，来自 {@code KeyEvent} 的目标元素
     * @param valueOf   按字段键取「现在该发什么值」；真机上就是读那个输入框
     * @return 认得出字段、且值非空才提交；焦点在别处（按钮、body）或值为空都不提交
     */
    public static Optional<Submission> submitFor(String elementId, ValueLookup valueOf) {
        String fieldKey = fieldKeyForInput(elementId);
        if (fieldKey == null || valueOf == null) {
            return Optional.empty();
        }
        String raw = valueOf.value(fieldKey);
        String value = raw == null ? "" : raw.trim();
        return value.isEmpty() ? Optional.empty() : Optional.of(new Submission(fieldKey, value));
    }

    /** 取值口径：给「按字段读当前值」用，便于单测喂假输入框。 */
    public interface ValueLookup {
        String value(String fieldKey);
    }
}
