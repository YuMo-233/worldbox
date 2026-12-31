package com.yumo233.worldbox.sim;

/**
 * 对局规则的只读投影（ADR 0027 第 2 节端口）。
 *
 * <p>模拟核心需要读对局规则，现在经 {@code game.GameService.state(server).rules()} 拿到
 * {@code game.GameRules}。按 ADR，sim 不再直接 import {@code GameRules} / {@code GameService}，
 * 改为定义本端口，由 game 适配。</p>
 *
 */
public interface SimRuleSet {

    /** 棋盘边长（方块）。 */
    int worldSize();

    /** 开局人口。 */
    int startPopulation();

    /** 新城之间的最小间距（格）。 */
    int settleMinDistance();

    /** 每天行军格数。 */
    int marchSpeedBlocksPerDay();

    /** 开局额外放置的野生 AI 王国数量。 */
    int wildAiPolities();

    /** 本局天数（0 = 不限）。一局多长只由天决定，换算成现实分钟见 {@link SimRules#minutesForDays}。 */
    int maxGameDays();

    /** 全局游戏速度。 */
    int globalSpeed();

    /** 是否开放上帝工具。 */
    boolean godToolsEnabled();

    /** 宣战后的备战天数。 */
    int warPrepDays();

    /** AI 能否主动向玩家王国宣战（item 303）。默认 true，false = ADR 0020 v1 的硬关。 */
    boolean aiCanDeclareWarOnPlayer();

    /** 局内选择优先，未设置时采用传入的服务端默认值。 */
    default boolean autoDisasters(boolean configuredDefault) {
        return configuredDefault;
    }
}
