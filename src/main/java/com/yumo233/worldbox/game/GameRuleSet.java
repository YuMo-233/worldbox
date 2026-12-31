package com.yumo233.worldbox.game;

import net.minecraft.server.MinecraftServer;

import com.yumo233.worldbox.sim.SimRuleSet;

/**
 * {@link SimRuleSet} 的 game 侧实现（ADR 0027 第 2 节 game 行）。
 *
 * <p>对局规则是热项（{@code mapLocked = false}）：界面上改完立刻生效，没有「应用」这一步。
 * 所以这里不缓存快照，每个访问器都现读一次 {@code GameService.state(server).rules()}，
 * 读到什么答什么 —— 缓存一份就会和界面上的数字分叉。</p>
 *
 * <p>开局之前对局状态还没建起来（存档未就绪，{@code state(...)} 会抛），这种「还没有规则」
 * 的情形按 {@link GameRules} 自带的默认值回答。这原本是 {@code SimHost} 里的分支，搬进
 * 适配器之后 sim 侧不必再知道什么值算默认。</p>
 */
public final class GameRuleSet implements SimRuleSet {

    private final MinecraftServer server;

    public GameRuleSet(MinecraftServer server) {
        this.server = server;
    }

    /** 现读一次规则；开局之前没有规则就返回 {@code null}，由各访问器给默认值。 */
    private GameRules current() {
        try {
            return GameService.state(this.server).rules();
        } catch (RuntimeException e) {
            return null;
        }
    }

    @Override
    public int worldSize() {
        GameRules rules = current();
        return rules == null ? GameRules.WORLD_SIZE_DEFAULT : rules.worldSize();
    }

    @Override
    public int startPopulation() {
        GameRules rules = current();
        return rules == null ? GameRules.START_POPULATION_DEFAULT : rules.startPopulation();
    }

    @Override
    public int settleMinDistance() {
        GameRules rules = current();
        return rules == null ? GameRules.SETTLE_MIN_DISTANCE_DEFAULT : rules.settleMinDistance();
    }

    @Override
    public int marchSpeedBlocksPerDay() {
        GameRules rules = current();
        return rules == null ? GameRules.MARCH_SPEED_DEFAULT : rules.marchSpeedBlocksPerDay();
    }

    @Override
    public int wildAiPolities() {
        GameRules rules = current();
        return rules == null ? GameRules.WILD_AI_POLITIES_DEFAULT : rules.wildAiPolities();
    }

    @Override
    public int maxGameDays() {
        GameRules rules = current();
        return rules == null ? GameRules.MAX_GAME_DAYS_DEFAULT : rules.maxGameDays();
    }

    @Override
    public int globalSpeed() {
        GameRules rules = current();
        return rules == null ? GameRules.GLOBAL_SPEED_DEFAULT : rules.globalSpeed();
    }

    @Override
    public boolean godToolsEnabled() {
        GameRules rules = current();
        return rules == null ? GameRules.GOD_TOOLS_ENABLED_DEFAULT : rules.godToolsEnabled();
    }

    @Override
    public int warPrepDays() {
        GameRules rules = current();
        return rules == null ? GameRules.WAR_PREP_DAYS_DEFAULT : rules.warPrepDays();
    }

    @Override
    public boolean aiCanDeclareWarOnPlayer() {
        GameRules rules = current();
        return rules == null ? GameRules.AI_CAN_DECLARE_WAR_ON_PLAYER_DEFAULT
                : rules.aiCanDeclareWarOnPlayer();
    }

    @Override
    public boolean autoDisasters(boolean configuredDefault) {
        GameRules rules = current();
        return rules == null ? configuredDefault : rules.autoDisasters(configuredDefault);
    }
}
