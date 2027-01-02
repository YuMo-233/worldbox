package com.yumo233.worldbox.sim.internal;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CityTrend.Cause;
import com.yumo233.worldbox.sim.CivicFood;
import com.yumo233.worldbox.sim.DevelopmentFocus;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.SimEvent;
import com.yumo233.worldbox.sim.SimEventKind;
import com.yumo233.worldbox.sim.SiteResources;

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

    record Harvest(City city, double fertility, boolean atWar, CityGrowth.FoodState opening, int localFood,
                   long foodBalance, int openingPopulation, SiteResources resources) {}

    void settleCities() {
        settleCities(Map.of());
    }

    void settleCities(Map<Integer, Integer> naturalDeaths) {
        if (sim.usesPhysicalFood()) {
            RefugeMigration.advance(sim);
            settleRefugeRations();
        }
        List<Harvest> harvests = new ArrayList<>(state.cities.size());
        for (City city : state.cities.values()) {
            if (sim.relocating(city.id)) continue;
            if (sim.usesPhysicalFood()) TrialHousing.observe(sim, city);
            harvests.add(harvest(city));
        }
        GrainRelief.distribute(sim, harvests);
        if (sim.usesPhysicalFood()) {
            state.diplomacy.sendEmergencyRelief(sim, state.diplomacy.memory());
            // 已到货的援粮优先填当天口粮欠额。
            for (Harvest harvest : harvests) distributeRations(harvest);
            RefugeMigration.depart(sim, harvests);
            for (Harvest harvest : harvests) {
                int id = harvest.city().id;
                if (sim.relocating(id)) sim.civic().leaveWorksites(id);
            }
            harvests.removeIf(h -> sim.relocating(h.city().id) || sim.city(h.city().id) != h.city());
        }
        for (Harvest harvest : harvests) {
            growPopulation(harvest, naturalDeaths.getOrDefault(harvest.city().id, 0));
        }
        Map<Integer, Integer> departures = ResidentMigration.resettle(sim, harvests);
        for (Harvest harvest : harvests) {
            settle(harvest, departures.getOrDefault(harvest.city().id, 0));
        }
    }

    void updateCityDaily(City city) {
        Harvest harvest = harvest(city);
        if (sim.usesPhysicalFood()) distributeRations(harvest);
        growPopulation(harvest, 0);
        settle(harvest, 0);
    }

    private Harvest harvest(City city) {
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
        var opening = CityGrowth.foodState(city.population, city.food);

        // --- 粮食：产出 - 消耗，净结余进库存
        var terrain = config.terrain();
        double yield = terrain.foodYield(city.x, city.z);
        SiteResources resources = terrain.siteResources(city.x, city.z);
        double perCapita = SimRules.FOOD_PER_CAPITA * yield * resources.foodMultiplier();
        if (city.tech >= this.state.techFoodThreshold) {
            perCapita *= 1.0d + SimRules.TECH_FOOD_BONUS;
        }
        boolean physical = sim.usesPhysicalFood();
        var delivery = sim.deliveries.remove(city.id);
        boolean credited = delivery != null && delivery.owner() == city.polityId;
        int produced = physical ? (credited ? delivery.crops() + delivery.game() : 0)
                : (int) Math.floor(city.population * perCapita);
        // 城策只在这里乘一个系数；扩张档系数 1.0，乘 1.0 在 IEEE 下逐位不变。
        int consumed = CivicFood.dailyNeed(city, physical);
        // 负粮只记录上一次日结未供足的量，不是下一天要偿还的库存。
        // 用 long 累加，避免旧存档的库存接近 int 上限时溢出。
        long foodAfter = (long) Math.max(0, city.food) + (physical ? 0 : produced) - consumed;
        city.food = (int) Math.max(Integer.MIN_VALUE, Math.min(foodAfter, Integer.MAX_VALUE));

        state.cityTrends.harvest(city, produced, consumed);
        if (physical && credited) {
            com.yumo233.worldbox.sim.PhysicalTownProduction.serviceWorkshop(city, sim.civic().town(city.id),
                    state.day, state.techFoodThreshold, produced);
        }
        if (physical) {
            if (produced == 0) state.cityTrends.cause(city, Cause.NO_HARVEST);
            if (credited && delivery.crops() > 0) state.cityTrends.cause(city, Cause.CROP_HARVEST);
            if (credited && delivery.game() > 0) state.cityTrends.cause(city, Cause.HUNT);
        }
        return new Harvest(city, yield, this.sim.isAtWar(city.polityId), opening, city.food,
                (long) produced - consumed, city.population, resources);
    }

    private void distributeRations(Harvest harvest) {
        var residents = state.residentsByCity.getOrDefault(harvest.city().id, List.of());
        ResidentRations.distribute(residents, state.day, CivicFood.dailyNeed(harvest.city()), harvest.city().food,
                sim.nearby()::hasResident);
    }

    private void settleRefugeRations() {
        if (sim.speed() <= 0) return;
        Map<Integer, Integer> carriedMeals = new LinkedHashMap<>();
        for (var journey : sim.life().refuges().values()) {
            City city = sim.city(journey.cityId());
            if (city == null || city.polityId != journey.polityId() || sim.rosterSize(city.id) == 0) continue;
            carriedMeals.put(city.id, Math.min(Math.max(0, city.food), CivicFood.dailyNeed(city)));
        }
        RefugeMigration.settleInTransit(sim);
        // 粮随避难队携带。队员在途中开包领粮，不必回原城仓位。
        carriedMeals.forEach((city, paid) -> ResidentRations.distribute(
                state.residentsByCity.getOrDefault(city, List.of()), state.day, paid, 0, id -> false));
    }

    private void growPopulation(Harvest harvest, int naturalDeaths) {
        City city = harvest.city();
        if (city.food > harvest.localFood()) state.cityTrends.cause(city, Cause.GRAIN_RELIEF);
        if (city.population < 2) return;

        // --- 人口：logistic 增长，承载上限按地形肥力算
        int capacity = SimRules.capacityFor(harvest.fertility());
        // 新增人口也要有种粮。欠粮时暂停积攒，原有小数保留，避免一补粮就透支。
        int fedRoom = Math.max(0, city.food) / SimRules.EXPAND_MIN_FOOD_DAYS - city.population;
        if (fedRoom > 0) {
            // 保留原来的净增长节奏。当天寿终造成的缺位和常规增长共享一次出生结算。
            int populationBeforeDeaths = city.population + naturalDeaths;
            int capacityRoom = Math.max(0, capacity - city.population);
            int replacementPlaces = Math.min(naturalDeaths, capacityRoom);
            double room = 1.0d - (double) populationBeforeDeaths / capacity;
            int gain;
            boolean investsInPopulation = false;
            if (room <= 0.0d) {
                gain = 0;
                city.growthResidue = 0.0d;
            } else {
                double perDay = populationBeforeDeaths * SimRules.GROWTH_RATE
                        * city.happiness / 100.0d * room
                        * SimRules.growthMultiplier(city.policy);
                double supportedGrowth = perDay * 1.25d;
                long plannedResidents = replacementPlaces
                        + Math.max(1L, (long) Math.ceil(supportedGrowth + city.growthResidue));
                // 每位新居民花一份余粮，同时为增长后的人口留齐原有种粮。
                if (city.developmentFocus == DevelopmentFocus.POPULATION && perDay > 0.0d
                        && city.food - CityGrowth.seedReserve(city.population)
                                >= plannedResidents * (SimRules.EXPAND_MIN_FOOD_DAYS + 1L)) {
                    perDay = supportedGrowth;
                    investsInPopulation = true;
                }
                if (populationBeforeDeaths < SimRules.EXPAND_MIN_POPULATION) {
                    // 拓荒期：人口还没到分城门槛的新城，保留「每天至少 1 个生育名额」的起步条款。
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
            int requested = replacementPlaces + Math.min(gain, capacityRoom - replacementPlaces);
            if (requested <= 0 || ResidentMigration.disasterDamage(sim, city)) return;
            int places = TrialHousing.birthPlaces(sim, city, Math.min(fedRoom, requested));
            int added = sim.roster.births(city, places);
            if (added > 0) state.cityTrends.cause(city, Cause.BIRTHS);
            if (investsInPopulation) city.food -= added;
        }
    }

    private void settle(Harvest harvest, int departed) {
        City city = harvest.city();
        int popBefore = harvest.openingPopulation();
        int tierBefore = city.tier;
        double yield = harvest.fertility();
        boolean atWar = harvest.atWar();
        int relief = Math.max(0, city.food - harvest.localFood());

        // 把成功安置的人计入当地当天的人口减量，避免先把人迁走、再按原来的数量减一次。
        if (city.food < 0) {
            int loss = Math.max(1, popBefore / SimRules.FAMINE_DIVISOR);
            this.sim.removeResidents(city.id, Math.max(0, loss - departed), "饥荒");
            state.cityTrends.cause(city, Cause.FAMINE);
            departed = Math.max(0, departed - loss);
        }

        // --- 超承载回流：旧存档 / 战斗 / 分城后的存量每天回落一点
        int capacity = SimRules.capacityFor(yield);
        // 先按扣除饥荒后的原有人口算应减量，再把尚未计入饥荒减量的迁出抵扣一次。
        long over = (long) city.population + departed - capacity;
        if (over > 0) {
            int back = Math.max(1, (int) Math.ceil(over * SimRules.OVERCAPACITY_SHRINK));
            int beforeShrink = city.population;
            this.sim.removeResidents(city.id, Math.max(0, back - departed), "超容");
            if (city.population < beforeShrink) state.cityTrends.cause(city, Cause.OVERCAPACITY);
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
        var closing = CityGrowth.foodState(city.population, city.food);
        if (closing == CityGrowth.FoodState.SEEDED) {
            happiness += SimRules.HAPPINESS_FOOD_GAIN;
        } else if (closing == CityGrowth.FoodState.FAMINE) {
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
        int techInterval = harvest.resources().techIntervalDays(SimRules.techDaysPerPoint(city.happiness));
        if (cityAge > 0L && cityAge % techInterval == 0L) {
            city.tech = Math.min(techCap, city.tech + 1);
            useResearchMaterials(city, techCap);
        } else if (cityAge > 0L && techInterval > 1 && city.tech < techCap
                && city.developmentFocus == DevelopmentFocus.RESEARCH && cityAge % techInterval == techInterval / 2
                && city.food - CityGrowth.seedReserve(city.population) >= city.population) {
            // 在常规研究间隔中间用一日余粮多研究一次，种粮不足时继续原来的节奏。
            city.food -= city.population;
            city.tech++;
        }

        // 旧存档的墙等级不再参与结算。
        city.tier = SimRules.tierForPopulation(city.population);
        city.walls = 0;

        if (closing != harvest.opening()) {
            this.state.growthQueue.add(new CityGrowth(city.id, popBefore, city.population, tierBefore, city.tier,
                    harvest.opening(), closing, relief));
        } else if (city.tier != tierBefore) {
            this.state.growthQueue.add(new CityGrowth(city.id, popBefore, city.population, tierBefore, city.tier));
        }

        // --- 兵民分工：人口 / 兵源算完后按 id 升序重排职业（幂等）。
        // 这里读到的是昨天的驻军数，tick ② 重算驻军后还会再同步一次 —— 那次才是当天的最终值；
        // 但直接调 updateCityDaily 的地方（测试 / 手动结算）也能立刻拿到一致的职业。
        this.sim.syncDuties(city);
        state.cityTrends.settled(city);
    }

    // 封顶时不再消耗，每轮正常研究最多用一批矿材。
    static void useResearchMaterials(City city, int cap) {
        if (city.tech >= cap) return;
        if (city.diamond > 0 && cap - city.tech >= 3) {
            city.diamond--;
            city.tech += 3;
        } else if (city.coal > 0 && city.iron > 0) {
            city.coal--;
            city.iron--;
            city.tech++;
        }
    }

    void notePopulationMilestones(SandboxSim sim, City city, int populationBefore) { for (int milestone : sim.POPULATION_MILESTONES) { if (populationBefore < milestone && city.population >= milestone) { sim.emit(SimEventKind.POPULATION_MILESTONE, city.polityId, 0, city.x, city.z, SimEvent.KEY_POPULATION_MILESTONE, city.name, milestone); } } }
}
