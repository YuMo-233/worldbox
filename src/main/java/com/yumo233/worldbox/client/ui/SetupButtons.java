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

    /** 直接开局的按钮 id。下一局/结束/暂停/恢复藏在高级区，先保留唯一入口。 */
    public static final List<String> ACTION_IDS = List.of("ui-start", "ui-next", "ui-end", "ui-pause", "ui-resume");

    /** AI 宣战开关的两个按钮 id（item 303，挂在简单档的 {@code card-aiWar} 上）。 */
    public static final List<String> AI_WAR_IDS = List.of("aiWar-off", "aiWar-on");

    /** 默认游戏模式的两个按钮 id（item 364，挂在简单档 {@code card-gameMode} 上）：旁观者 / 创造。 */
    public static final List<String> GAME_MODE_IDS = List.of("gameMode-spectator", "gameMode-creative");

    /**
     * 「清空重来」按钮 id（Item 328）。
     *
     * <p>故意<b>不</b>放进 {@link #ACTION_IDS}：那份清单有两个消费者——{@code paintButtons} 的
     * {@code switch default ->} 会把不认识的动作当成 resume，{@code activate} 也会照着发一个
     * resume 包。这个按钮要走自己的二次确认闸门（{@link SetupResetConfirm}），所以单独一条常量，
     * 只进 {@link #CLICKABLE_IDS} 保证能点得中。</p>
     */
    public static final String RESET = "ui-reset";

    /** 一条高级规则：应用按钮 id 与规则字段键（顺序与 {@code GameRules.UI_FIELDS} 一致）。 */
    public record RuleButton(String id, String fieldKey) {}

    /** 高级区十项规则的应用按钮，按页面行顺序。 */
    public static final List<RuleButton> RULES = List.of(
            new RuleButton("apply-worldSize", "worldSize"),
            new RuleButton("apply-worldSeed", "worldSeed"),
            new RuleButton("apply-startPopulation", "startPopulation"),
            new RuleButton("apply-settleMinDistance", "settleMinDistance"),
            new RuleButton("apply-marchSpeedBlocksPerDay", "marchSpeedBlocksPerDay"),
            new RuleButton("apply-wildAiPolities", "wildAiPolities"),
            new RuleButton("apply-maxGameDays", "maxGameDays"),
            new RuleButton("apply-globalSpeed", "globalSpeed"),
            new RuleButton("apply-godToolsEnabled", "godToolsEnabled"),
            new RuleButton("apply-warPrepDays", "warPrepDays"));

    private static final List<String> CLICKABLE_IDS;

    static {
        List<String> ids = new ArrayList<>(SetupPresets.ids());
        // Item 322：开局实验预设（一个按钮下发整组开局参数）。id 走 scene- 前缀，
        // 与 preset-* 那批单字段档位分属两套清单，页面契约不会互相干扰。
        ids.addAll(SetupStartPresets.ids());
        ids.add(ADVANCED_TOGGLE);
        ids.add(RESET);
        ids.addAll(ACTION_IDS);
        ids.addAll(AI_WAR_IDS);
        ids.addAll(GAME_MODE_IDS);
        for (RuleButton rule : RULES) {
            ids.add(rule.id());
        }
        CLICKABLE_IDS = List.copyOf(ids);
    }

    private SetupButtons() {}

    /** 全部可点 id；命中框与点击分发都照这份清单遍历。 */
    public static List<String> clickableIds() {
        return CLICKABLE_IDS;
    }
}
