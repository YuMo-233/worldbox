package com.yumo233.worldbox.client.ui;

import java.util.ArrayList;
import java.util.List;

/**
 * 「对局设置」简单档的六张卡与全部预设按钮。
 *
 * <p>这里是按钮 id、规则字段与取值的唯一口径：页面按它摆按钮，{@link GameSetupScreen}
 * 按它把点击翻译成规则包，单测按它核对页面里的 id 与 {@link SetupHitTest} 的命中框。
 * 高级档的输入框不在这里——那些仍然按 {@code GameRules.UI_FIELDS} 排。</p>
 */
public final class SetupPresets {

    /** 一张卡：一个规则字段 + 一组预设。字段键必须能在 {@code GameRules.Field.byKey} 里查到。 */
    public record Card(String fieldKey, String title, String note, List<Preset> presets) {}

    /** 一个预设按钮：id 就是页面里的元素 id，点击后发 {@code field = value}。 */
    public record Preset(String id, String fieldKey, String value, String label) {}

    private static Preset preset(String fieldKey, String value, String label) {
        return new Preset("preset-" + fieldKey + "-" + value, fieldKey, value, label);
    }

    public static final List<Card> CARDS = List.of(
            new Card("worldSize", "世界大小", "小世界跑得快，适合两个人玩", List.of(
                    preset("worldSize", "256", "小"),
                    preset("worldSize", "512", "中"),
                    preset("worldSize", "1024", "大"))),
            new Card("startPopulation", "开局人口", "每座城开局住多少人", List.of(
                    preset("startPopulation", "10", "少"),
                    preset("startPopulation", "20", "标准"),
                    preset("startPopulation", "40", "多"))),
            new Card("maxGameMinutes", "这局打多久", "到点自动结算，不限可以慢慢打", List.of(
                    preset("maxGameMinutes", "15", "短局"),
                    preset("maxGameMinutes", "30", "标准"),
                    preset("maxGameMinutes", "60", "长局"),
                    preset("maxGameMinutes", "0", "不限"))),
            new Card("globalSpeed", "游戏速度", "时间走多快，开局后也能改", List.of(
                    preset("globalSpeed", "1", "1x"),
                    preset("globalSpeed", "2", "2x"),
                    preset("globalSpeed", "4", "4x"),
                    preset("globalSpeed", "8", "8x"))),
            new Card("wildAiPolities", "野外部落", "沙盘里随机游荡的野生部落", List.of(
                    preset("wildAiPolities", "0", "无"),
                    preset("wildAiPolities", "3", "少量"),
                    preset("wildAiPolities", "6", "一些"))),
            new Card("godToolsEnabled", "上帝工具", "给自己开上帝按钮，房主专属", List.of(
                    preset("godToolsEnabled", "false", "关"),
                    preset("godToolsEnabled", "true", "开"))));

    /** 扁平化后的全部预设，顺序与页面一致。 */
    public static final List<Preset> PRESETS;

    static {
        List<Preset> all = new ArrayList<>();
        for (Card card : CARDS) {
            all.addAll(card.presets());
        }
        PRESETS = List.copyOf(all);
    }

    private SetupPresets() {}

    /** 按元素 id 找预设；不是预设按钮就返回 null。 */
    public static Preset byId(String id) {
        if (id == null) {
            return null;
        }
        for (Preset preset : PRESETS) {
            if (preset.id().equals(id)) {
                return preset;
            }
        }
        return null;
    }

    /** 按字段键找卡；没有这张卡就返回 null。 */
    public static Card card(String fieldKey) {
        for (Card card : CARDS) {
            if (card.fieldKey().equals(fieldKey)) {
                return card;
            }
        }
        return null;
    }

    /** 卡面「当前选中值」：命中预设时用它的语言键，否则回退成带单位的原值。 */
    public static String valueText(String fieldKey, String raw) {
        String value = raw == null ? "" : raw.trim();
        for (Card card : CARDS) {
            if (!card.fieldKey().equals(fieldKey)) {
                continue;
            }
            for (Preset preset : card.presets()) {
                if (preset.value().equalsIgnoreCase(value)) {
                    return HudText.tr("worldbox.hud.setup.opt." + fieldKey + "." + preset.value());
                }
            }
        }
        return switch (fieldKey) {
            case "startPopulation" -> HudText.tr("worldbox.hud.setup.value.people", value);
            case "maxGameMinutes" -> HudText.tr("worldbox.hud.setup.value.minutes", value);
            case "globalSpeed" -> HudText.tr("worldbox.hud.setup.value.speed", value);
            case "wildAiPolities" -> HudText.tr("worldbox.hud.setup.value.polities", value);
            default -> value;
        };
    }

    /** 所有预设按钮 id，测试和页面契约共用。 */
    public static List<String> ids() {
        List<String> ids = new ArrayList<>();
        for (Preset preset : PRESETS) {
            ids.add(preset.id());
        }
        return ids;
    }
}
