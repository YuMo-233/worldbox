package com.yumo233.worldbox;

import com.yumo233.worldbox.sim.SimSettings;

/**
 * {@link SimSettings} 的根目录实现（ADR 0027 第 2 节根目录 {@code Config} 行）。
 *
 * <p>把一个静态注册表投影成端口：每个方法一次 {@code getAsInt()} / {@code get()}，
 * 不做缓存、不做换算。{@link com.yumo233.worldbox.sim.SimHost} 在服务端主线程同步热项。</p>
 *
 * <p>取值语义一位都不改：整数项走 {@code getAsInt()}，布尔项走 {@code get()}，
 * 调用方原有的分支与短路顺序（例如 GameTest 分支）留在调用方，本类不替它判断。</p>
 */
public final class ConfigSimSettings implements SimSettings {

    @Override
    public int settleMinDistance() {
        return Config.SIM_SETTLE_MIN_DISTANCE.getAsInt();
    }

    @Override
    public int techFoodThreshold() {
        return Config.SIM_TECH_FOOD_THRESHOLD.getAsInt();
    }

    @Override
    public int marchSpeed() {
        return Config.SIM_MARCH_SPEED.getAsInt();
    }

    @Override
    public int aiPolities() {
        return Config.SIM_AI_POLITIES.getAsInt();
    }

    @Override
    public int startPopulation() {
        return Config.SIM_START_POPULATION.getAsInt();
    }

    @Override
    public int creatureRosterCap() {
        return Config.SIM_CREATURE_ROSTER_CAP.getAsInt();
    }

    @Override
    public int creatureAiPeriodTicks() {
        return Config.SIM_CREATURE_AI_PERIOD_TICKS.getAsInt();
    }

    @Override
    public int creatureRespawnPerDay() {
        return Config.SIM_CREATURE_RESPAWN_PER_DAY.getAsInt();
    }

    @Override
    public boolean autoDisasters() {
        return Config.SIM_AUTO_DISASTERS.get();
    }

    @Override
    public boolean banditRaidEnabled() {
        return Config.SIM_BANDIT_RAID_ENABLED.get();
    }

    @Override
    public int banditRaidMinDay() {
        return Config.SIM_BANDIT_RAID_MIN_DAY.getAsInt();
    }

    @Override
    public int banditRaidIntervalDays() {
        return Config.SIM_BANDIT_RAID_INTERVAL_DAYS.getAsInt();
    }
}
