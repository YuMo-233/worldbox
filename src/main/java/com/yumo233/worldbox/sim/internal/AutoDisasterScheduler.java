package com.yumo233.worldbox.sim.internal;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.yumo233.worldbox.sim.AutoDisaster;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.Creature;
import com.yumo233.worldbox.sim.CreatureSpecies;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.SimStateRecord.DisasterProgress;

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

    /** 开关。默认关，由服务端按对局选择和配置设置。 */
    private boolean enabled = false;
    /** 上一次抽签是第几天；{@code Long.MIN_VALUE} 表示还没抽过。 */
    private long lastCheckDay = Long.MIN_VALUE;
    /** 每座城上一次受灾的日子，用来落实冷却（同一天反复挨灾没意思）。 */
    private final Map<Integer, Long> lastHitDayByCity = new LinkedHashMap<>();
    /** 最近一次调度所属的日历年及该年已调度的灾害数。 */
    private long triggeredYear = -1L;
    private int triggeredCount;
    /** 排好、等着服务器侧落地的天灾。 */
    private final List<AutoDisaster> pending = new ArrayList<>();

    void configure(boolean enabled) {
        this.enabled = enabled;
        if (!enabled) {
            pending.clear();
        }
    }

    boolean enabled() {
        return enabled;
    }

    void reset() {
        lastCheckDay = Long.MIN_VALUE;
        lastHitDayByCity.clear();
        triggeredYear = -1L;
        triggeredCount = 0;
        pending.clear();
    }

    DisasterProgress snapshot(SimState state) {
        Map<Integer, Long> liveCooldowns = new LinkedHashMap<>();
        lastHitDayByCity.forEach((city, day) -> {
            if (state.cities.containsKey(city)) liveCooldowns.put(city, day);
        });
        return new DisasterProgress(lastCheckDay, liveCooldowns, triggeredIn(state.day / SimRules.DAYS_PER_YEAR), pending);
    }

    void restore(DisasterProgress progress, SimState state) {
        reset();
        lastCheckDay = progress.lastCheckDay();
        progress.lastHitDays().forEach((city, day) -> {
            if (state.cities.containsKey(city)) lastHitDayByCity.put(city, day);
        });
        triggeredYear = state.day / SimRules.DAYS_PER_YEAR;
        triggeredCount = progress.triggeredThisYear();
        pending.addAll(progress.pending());
    }

    private int triggeredIn(long year) {
        return triggeredYear == year ? triggeredCount : 0;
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
        int earlierDisasters = triggeredIn(year);
        if (earlierDisasters >= SimRules.DISASTER_AUTO_MAX_PER_YEAR) {
            return;
        }
        City city = pickCity(sim, day);
        if (city == null) {
            return;
        }
        Rule rule = pickKind(sim, city, day);
        if (rule == null) {
            return;
        }
        pending.add(new AutoDisaster(day, rule.kindId, city.id, city.x, city.z, rule.radius, rule.strength));
        lastHitDayByCity.put(city.id, day);
        triggeredYear = year;
        triggeredCount = earlierDisasters + 1;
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

    /** 先选过了冷却的城，再按季节和这座城的风险抽灾种。 */
    private static Rule pickKind(SandboxSim sim, City city, long day) {
        int season = (int) ((day % SimRules.DAYS_PER_YEAR) / (SimRules.DAYS_PER_YEAR / 4L));
        double fertility = sim.foodYieldAt(city.x, city.z);
        int rats = 0;
        boolean swarm = false;
        double radius = SimRules.CREATURE_LOCUST_EAT_RADIUS;
        for (Creature c : sim.creatures().all()) {
            double dx = city.x - c.x;
            double dz = city.z - c.z;
            if (c.isDead() || dx * dx + dz * dz > radius * radius) {
                continue;
            }
            if (c.species == CreatureSpecies.RAT) rats++;
            if (c.species == CreatureSpecies.LOCUST) swarm = true;
        }
        int[] weights = new int[RULES.size()];
        int total = 0;
        for (int i = 0; i < RULES.size(); i++) {
            Rule rule = RULES.get(i);
            int base = rule.seasonWeights[season];
            weights[i] = switch (rule.kindId) {
                case "plague" -> base + Math.min(3, rats / 2);
                case "swarm" -> city.food <= 0 || swarm || sim.creatures().count() >= sim.creatures().rosterCap()
                        ? 0 : base;
                case "fire", "drought" -> fertility < 1 ? base * 2 : base;
                case "flood" -> fertility > 1 ? base * 2 : base;
                default -> base;
            };
            total += weights[i];
        }
        int target = (int) (SimRandom.unit(sim.seed(), (int) day, PURPOSE_KIND, 1) * total);
        for (int i = 0; i < weights.length; i++) {
            target -= weights[i];
            if (target < 0) return RULES.get(i);
        }
        return null;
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
