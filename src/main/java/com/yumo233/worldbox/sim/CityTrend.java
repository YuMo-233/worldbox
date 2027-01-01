package com.yumo233.worldbox.sim;

import java.util.List;

/** 单城最近若干结算日的账目，按模拟日从早到晚排列。 */
public record CityTrend(int cityId, String cityName, List<Day> days) {
    public static final int HISTORY_DAYS = 30;

    public CityTrend {
        days = List.copyOf(days);
    }

    /** 存档和网络使用此顺序编码，追加类型时保留已有编号。 */
    public enum Cause {
        FOUNDED, EXPANSION, BIRTHS, FAMINE, OVERCAPACITY, MIGRATION, GRAIN_RELIEF,
        OWNERSHIP_CHANGED, OTHER_POPULATION_CHANGE, RESIDENT_DEATH, BATTLE_LOSS, BEAST_LOSS, CROP_HARVEST, HUNT, NO_HARVEST
    }

    /**
     * 人口、粮库和驻军取日终数。产粮、耗粮取常规日结的产出和人口口粮，
     * 无本国日结（如结算中建城或易主）时两项均为 0。负粮库表示未供足的口粮。
     */
    public record Day(long day, int population, int food, int garrison,
                      int foodProduced, int foodConsumed, List<Cause> causes) {
        public Day {
            causes = List.copyOf(causes);
        }
    }
}
