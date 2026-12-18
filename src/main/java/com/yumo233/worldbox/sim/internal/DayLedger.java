package com.yumo233.worldbox.sim.internal;

import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.SimEvent;
import com.yumo233.worldbox.sim.SimEventKind;

/**
 * 每日城市结算（ADR 0028 S5）：产出/消费/粮/人口/幸福/科技/等级与成长事件。
 */
final class DayLedger {

    private final SandboxSim sim;
    private final SimState state;
    private final SimConfig config;

    DayLedger(SandboxSim sim) {
        this.sim = sim;
        this.state = sim.state;
        this.config = sim.config;
    }

    void updateCityDaily(City city) {
        // 名册是人口的真身：City 刚构造 / 手改档 / 外部直接写 population 时，先按人口缓存把名册对平。
        // 对完账之后，今天的每一次「人口增减」都落在名册上，tick 结束时两者一定相等。
        int rosterBefore = this.sim.rosterSize(city.id);
        if (rosterBefore != city.population) {
            if (rosterBefore < city.population) {
                this.sim.addResidents(city.id, city.population - rosterBefore);
            } else {
                this.sim.removeResidents(city.id, rosterBefore - city.population, "对账");
            }
        }
        int popBefore = city.population;
        int tierBefore = city.tier;

        // --- 粮食：产出 - 消耗，净结余进库存
        double yield = config.terrain().foodYield(city.x, city.z);
        double perCapita = SimRules.FOOD_PER_CAPITA * yield;
        if (city.tech >= this.state.techFoodThreshold) {
            perCapita *= 1.0d + SimRules.TECH_FOOD_BONUS;
        }
        int produced = (int) Math.floor(city.population * perCapita);
        // 城策只在这里乘一个系数；扩张档系数 1.0，乘 1.0 在 IEEE 下逐位不变。
        int consumed = (int) Math.floor(city.population * SimRules.FOOD_CONSUMPTION_PER_CAPITA
                * SimRules.foodConsumptionMultiplier(city.policy));
        // 用 long 累加：旧存档的 food 可能已接近 int 上限，直接 += 会溢出成负数触发假饥荒。
        long foodAfter = (long) city.food + produced - consumed;
        city.food = (int) Math.max(Integer.MIN_VALUE, Math.min(foodAfter, Integer.MAX_VALUE));

        // --- 战争标记：本国与任何别国处于 WAR
        boolean atWar = this.sim.isAtWar(city.polityId);

        // --- 人口：logistic 增长，承载上限按地形肥力算
        int capacity = SimRules.capacityFor(yield);
        if (city.food > 0) {
            double room = 1.0d - (double) city.population / capacity;
            int gain;
            if (room <= 0.0d) {
                gain = 0;
                city.growthResidue = 0.0d;
            } else {
                double perDay = city.population * SimRules.GROWTH_RATE
                        * city.happiness / 100.0d * room
                        * SimRules.growthMultiplier(city.policy);
                if (city.population < SimRules.EXPAND_MIN_POPULATION) {
                    // 拓荒期：人口还没到分城门槛的新城，保留「每天至少 1 人」的起步条款。
                    // 只按比例涨的话，十来人的殖民地一天连 0.1 人都不到，永远长不到 50 人，
                    // 分城链就断在第一代、全图铺不开。零头清零，免得拓荒期攒下的余量在越线
                    // 那天额外跳一人。
                    gain = Math.max(1, (int) Math.ceil(perDay));
                    city.growthResidue = 0.0d;
                } else {
                    // 成年城：按连续速率攒零头（见 City#growthResidue）。人口越多涨得越快这条
                    // 关系必须留住，否则开局的兵力差会被「人人每天 +1」拉平。
                    city.growthResidue += perDay;
                    gain = (int) Math.floor(city.growthResidue);
                    city.growthResidue -= gain;
                }
            }
            this.sim.addResidents(city.id, Math.max(0, gain));
        } else {
            int loss = Math.max(1, city.population / SimRules.FAMINE_DIVISOR);
            this.sim.removeResidents(city.id, loss, "饥荒");
        }

        // --- 超承载回流：旧存档 / 战斗 / 分城后的存量每天回落一点
        if (city.population > capacity) {
            int over = city.population - capacity;
            int back = Math.max(1, (int) Math.ceil(over * SimRules.OVERCAPACITY_SHRINK));
            this.sim.removeResidents(city.id, back, "超容");
        }

        // --- 人口里程碑（item 97）：100 / 500 / 1000，只报「往上跨过」的那一次
        this.sim.notePopulationMilestones(city, popBefore);

        // --- 粮库上限：最多存这么多天的口粮（population 用更新后的当日值；food 仍可为负）
        long foodLimit = (long) city.population * SimRules.FOOD_STORE_MAX_DAYS;
        if (city.food > foodLimit) {
            city.food = (int) Math.min(foodLimit, Integer.MAX_VALUE);
        }

        // --- 幸福
        int happiness = city.happiness;
        if (city.food > 0) {
            happiness += SimRules.HAPPINESS_FOOD_GAIN;
        } else {
            happiness += SimRules.HAPPINESS_FAMINE_LOSS;
        }
        if (atWar) {
            happiness += SimRules.HAPPINESS_WAR_LOSS;
        }
        // 幸福上限跟肥力走：地产越好封顶越高，贫瘠地 60~80、缺粮再往下掉到 0。
        city.happiness = Math.min(SimRules.happinessCapFor(yield), SimRules.clampHappiness(happiness));

        // --- 科技：攒到「粮食 +10%」的阈值就封顶（阈值可配，默认 100），不再无限上涨。
        //     封顶值 = 阈值，科技正好停在解锁 +10% 粮产那一点上：从此有用途，也不再是纯累加的读数。
        //     增量按天攒整数点（满幸福每 TECH_DAYS_PER_POINT 天 1 点、幸福不满格按比例放慢），
        //     阈值 100 就是满幸福 2000 天到顶：单局 7200 天里科技线占三成，不再是开局的零头。
        int techCap = Math.max(0, this.state.techFoodThreshold);
        long cityAge = this.state.day - city.foundedDay;
        if (cityAge > 0L && cityAge % SimRules.techDaysPerPoint(city.happiness) == 0L) {
            city.tech = Math.min(techCap, city.tech + 1);
        }

        // --- 等级 / 城墙
        city.tier = SimRules.tierForPopulation(city.population);
        city.walls = SimRules.wallsForTier(city.tier);

        if (city.tier != tierBefore) {
            this.state.growthQueue.add(new CityGrowth(city.id, popBefore, city.population, tierBefore, city.tier));
        }

        // --- 兵民分工：人口 / 兵源算完后按 id 升序重排职业（幂等）。
        // 这里读到的是昨天的驻军数，tick ② 重算驻军后还会再同步一次 —— 那次才是当天的最终值；
        // 但直接调 updateCityDaily 的地方（测试 / 手动结算）也能立刻拿到一致的职业。
        this.sim.syncDuties(city);
    }

void notePopulationMilestones(SandboxSim sim, City city, int populationBefore) { for (int milestone : sim.POPULATION_MILESTONES) { if (populationBefore < milestone && city.population >= milestone) { sim.emit(SimEventKind.POPULATION_MILESTONE, city.polityId, 0, city.x, city.z, SimEvent.KEY_POPULATION_MILESTONE, city.name, milestone); } } }
}
