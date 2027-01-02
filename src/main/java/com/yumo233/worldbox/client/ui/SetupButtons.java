package com.yumo233.worldbox.client.ui;

import java.util.ArrayList;
import java.util.List;

/**
 * 「对局设置」页面里全部可点按钮的 id 清单（纯数据，不碰 AUI / Minecraft 类型）。
 *
 * <p>为什么单独拎出来：命中框与点击分发必须共用同一份 id，而单元测试跑在没加载 Minecraft
 * 客户端类的纯 JVM 里，不能直接引用 {@link GameSetupScreen}。这里当唯一口径，
 * 屏幕类只负责按它去 DOM 取包围盒。</p>
 */
public final class SetupButtons {

    /** 高级设置折叠按钮 id。 */
    public static final String ADVANCED_TOGGLE = "ui-advanced-toggle";

    public static final List<String> ACTION_IDS = List.of("ui-end", "ui-pause", "ui-resume");
    public static final String START_MAP = "ui-start";
    public static final String CONTINUE = "ui-continue";
    public static final String AI_LESS = "ui-ai-less";
    public static final String AI_MORE = "ui-ai-more";

    /** AI 宣战开关的两个按钮 id（item 303，挂在简单档的 {@code card-aiWar} 上）。 */
    public static final List<String> AI_WAR_IDS = List.of("aiWar-off", "aiWar-on");
    public static final String AI_WAR_TOGGLE = "apply-aiWar";

    /** 默认游戏模式的两个按钮 id（item 364，挂在简单档 {@code card-gameMode} 上）：旁观者 / 创造。 */
    public static final List<String> GAME_MODE_IDS = List.of("gameMode-spectator", "gameMode-creative");

    public static final List<String> AUTO_DISASTER_IDS = List.of("autoDisasters-off", "autoDisasters-on");
    public static final String GOD_TOOLS_FIELD = "godToolsEnabled";
    public static final String GOD_TOOLS_TOGGLE = "apply-godToolsEnabled";

    private static final List<String> MAP_FIELDS = List.of("worldSize", "worldSeed", "wildAiPolities");

    /** 高级区规则字段，顺序与 {@code GameRules.UI_FIELDS} 一致。 */
    public static final List<String> RULE_FIELDS = List.of(
            "worldSize", "worldSeed", "startPopulation", "settleMinDistance", "marchSpeedBlocksPerDay",
            "wildAiPolities", "maxGameDays", "globalSpeed", GOD_TOOLS_FIELD, "warPrepDays");

    private static final List<String> CLICKABLE_IDS;

    static {
        List<String> ids = new ArrayList<>();
        for (SetupPresets.Preset preset : SetupPresets.PRESETS) {
            if (isEditable(preset.fieldKey())) ids.add(preset.id());
        }
        ids.addAll(List.of(ADVANCED_TOGGLE, START_MAP, CONTINUE, AI_LESS, AI_MORE));
        ids.addAll(ACTION_IDS);
        ids.addAll(AI_WAR_IDS);
        ids.add(AI_WAR_TOGGLE);
        ids.addAll(GAME_MODE_IDS);
        ids.addAll(AUTO_DISASTER_IDS);
        ids.add(GOD_TOOLS_TOGGLE);
        CLICKABLE_IDS = List.copyOf(ids);
    }

    private SetupButtons() {}

    static boolean isEditable(String ruleField) {
        return !MAP_FIELDS.contains(ruleField);
    }

    /** 全部可点 id；命中框与点击分发都照这份清单遍历。 */
    public static List<String> clickableIds() {
        return CLICKABLE_IDS;
    }
}
