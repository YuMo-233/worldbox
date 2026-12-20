package com.yumo233.worldbox.sim.internal;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.yumo233.worldbox.sim.AutoDisaster;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.SimRules;

/**
 * 天灾自动调度器（Item 493）：让灾害随季节 / 概率自己来，而不是只等玩家点指令。
 *
 * <p>分工（与野兽层 {@code CreatureLedger} 同一思路）：模拟层只算「哪天、哪种、落在哪座城、
 * 多大半径多强」，把结果排进待执行队列；真正落地（烧方块、收人、记账、发事件）一律由服务器侧
 * {@code god/DisasterService} 用玩家放灾的同一条 {@code start} 入口做完。这样自动来的灾和玩家放的灾
 * 共用同一套死亡管线与事件日志，不会出现两套记账。</p>
 *
 * <p>确定性：所有随机数都走 {@link SimRandom}（世界种子 + 编号 + 用途 + 序号），不用时钟、
 * 不用 {@code Math.random}；同一种子同一调度序列，任何时候重放结果一致。阈值 / 概率全部集中在
 * {@link SimRules} 的 {@code DISASTER_AUTO_*} 常量里，改一处全局生效。</p>
 */
final class AutoDisasterScheduler {

    /** 抽签用途：这一轮要不要出灾。 */
    private static final int PURPOSE_ROLL = 41;
    /** 抽签用途：按季节权重挑种类。 */
    private static final int PURPOSE_KIND = 42;
    /** 抽签用途：挑落点城市。 */
    private static final int PURPOSE_CITY = 43;

    /**
     * 一条「种类规则」：种类键 + 四季权重（春 / 夏 / 秋 / 冬）+ 自动半径 + 自动强度。
     *
     * <p>权重只表达「相对更容易在哪个季节来」，不是概率本身；概率由 {@code DISASTER_AUTO_BASE_PERCENT}
     * 统一决定，权重决定的是「来了之后是哪种」。地震不分季节，四季一样。</p>
     */
    private record Rule(String kindId, int[] seasonWeights, int radius, int strength) {}

    private static final List<Rule> RULES = List.of(
            new Rule("fire", new int[]{1, 3, 3, 1}, 4, 1),
            new Rule("plague", new int[]{1, 1, 2, 3}, 64, 1),
            new Rule("quake", new int[]{1, 1, 1, 1}, 8, 2),
            new Rule("drought", new int[]{1, 4, 2, 1}, 8, 1),
            new Rule("flood", new int[]{3, 2, 2, 1}, 8, 1),
            new Rule("swarm", new int[]{1, 3, 3, 1}, 10, 1));

    /** 开关。默认关：模拟层不主动起灾，由 {@code SimHost} 按 {@code SimRules} 与 GameTest 环境决定。 */
    private boolean enabled = false;
    /** 上一次抽签是第几天；{@code Long.MIN_VALUE} 表示还没抽过。 */
    private long lastCheckDay = Long.MIN_VALUE;
    /** 每座城上一次受灾的日子，用来落实冷却（同一天反复挨灾没意思）。 */
    private final Map<Integer, Long> lastHitDayByCity = new LinkedHashMap<>();
    /** 每个日历年已经出了几次灾，用来落实「一年最多几场」。 */
    private final Map<Long, Integer> triggeredByYear = new LinkedHashMap<>();
    /** 排好、等着服务器侧落地的天灾。 */
    private final List<AutoDisaster> pending = new ArrayList<>();

    void configure(boolean enabled) {
        this.enabled = enabled;
    }

    /** 某座城上一次受灾的日子；没受灾过返回 {@code null}。 */
    Long lastHitDay(int cityId) {
        return lastHitDayByCity.get(cityId);
    }

    /**
     * 每个模拟日调一次（由 {@code DailySettlement} 的固定步骤触发）。
     *
     * <p>节奏：{@code DISASTER_AUTO_MIN_DAY} 天之后开始，每 {@code DISASTER_AUTO_CHECK_PERIOD_DAYS} 天
     * 抽一次签；中签概率 {@code DISASTER_AUTO_BASE_PERCENT}%。中签后按季节权重挑种类、挑一座
     * 人口够大且过了冷却期的城，排进待执行队列。</p>
     */
    void tick(SandboxSim sim, long day) {
        if (!enabled || sim == null) {
            return;
        }
        if (day < SimRules.DISASTER_AUTO_MIN_DAY) {
            return;
        }
        if (lastCheckDay != Long.MIN_VALUE && day - lastCheckDay < SimRules.DISASTER_AUTO_CHECK_PERIOD_DAYS) {
            return;
        }
        lastCheckDay = day;
        double roll = SimRandom.unit(sim.seed(), (int) day, PURPOSE_ROLL, 1);
        if (roll * 100.0d >= SimRules.DISASTER_AUTO_BASE_PERCENT) {
            return;
        }
        long year = day / SimRules.DAYS_PER_YEAR;
        if (triggeredByYear.getOrDefault(year, 0) >= SimRules.DISASTER_AUTO_MAX_PER_YEAR) {
            return;
        }
        Rule rule = pickKind(sim, day);
        City city = pickCity(sim, day);
        if (rule == null || city == null) {
            return;
        }
        pending.add(new AutoDisaster(day, rule.kindId, city.id, city.x, city.z, rule.radius, rule.strength));
        lastHitDayByCity.put(city.id, day);
        triggeredByYear.merge(year, 1, Integer::sum);
    }

    /** 取出全部待执行天灾并清空队列（服务器侧落地用）。 */
    List<AutoDisaster> drain() {
        List<AutoDisaster> out = new ArrayList<>(pending);
        pending.clear();
        return out;
    }

    /** 队列里还排着几条没落地（GameTest / 诊断用）。 */
    int pendingCount() {
        return pending.size();
    }

    /** 按当前季节的权重抽一个种类。 */
    private static Rule pickKind(SandboxSim sim, long day) {
        int season = (int) ((day % SimRules.DAYS_PER_YEAR) / (SimRules.DAYS_PER_YEAR / 4L));
        int total = 0;
        for (Rule rule : RULES) {
            total += rule.seasonWeights[season];
        }
        double draw = SimRandom.unit(sim.seed(), (int) day, PURPOSE_KIND, 1);
        int target = (int) Math.floor(draw * total);
        int acc = 0;
        for (Rule rule : RULES) {
            acc += rule.seasonWeights[season];
            if (target < acc) {
                return rule;
            }
        }
        return RULES.get(RULES.size() - 1);
    }

    /** 挑一座人口够大、且过了冷却期的城；没有合格的城就返回 {@code null}（这一轮白抽）。 */
    private City pickCity(SandboxSim sim, long day) {
        List<City> eligible = new ArrayList<>();
        for (City city : sim.cities()) {
            if (city.population < SimRules.DISASTER_AUTO_MIN_CITY_POP) {
                continue;
            }
            Long last = lastHitDay(city.id);
            if (last != null && day - last < SimRules.DISASTER_AUTO_COOLDOWN_DAYS) {
                continue;
            }
            eligible.add(city);
        }
        if (eligible.isEmpty()) {
            return null;
        }
        int index = (int) Math.floorMod((long) (SimRandom.unit(sim.seed(), (int) day, PURPOSE_CITY, 1)
                * eligible.size()), eligible.size());
        return eligible.get(index);
    }
}
