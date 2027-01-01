package com.yumo233.worldbox.advisor;

import java.util.Comparator;
import java.util.List;

import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.net.SimSnapshot.CityInfo;
import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.worldbox.sim.Mission;
import com.yumo233.worldbox.sim.SimRules;

/** 根据当前母城的账面数据，为玩家解释开拓门槛和下一步。 */
final class ColonyAdvice {
    private ColonyAdvice() {}

    static boolean wildlifeQuestion(String words) {
        return words != null && words.matches(".*(?:动物|野兽|打猎|狩猎|狼).*" )
                && words.matches(".*(?:有树|森林|树林|林地|迁出|往外走).*" )
                && AdvisorTurn.mode(words) == AdvisorTurn.Mode.ASK;
    }

    static String wildlife(SimSnapshot snapshot, int self, List<Mission> missions) {
        var polity = snapshot.polity(self);
        var home = polity == null ? null : snapshot.city(polity.capitalCityId());
        if (home == null) return describe(snapshot, self, 0, missions);
        long wolves = snapshot.creatures().stream().filter(c -> c.wolf()
                && Math.hypot(c.x() - home.x(), c.z() - home.z()) <= 32).count();
        String danger = wolves > 0 ? "首都周围32格内看到了" + wolves + "头狼，先保留守军。"
                : "首都周围32格内暂未看到狼，其他动物也不一定安全。";
        return danger + "不建议全打。试玩里猎人会捕羊和鼠，猎获才有粮。找林地也要看水和耕地。未派队。\n"
                + next(snapshot, self, 0, missions);
    }

    static String next(SimSnapshot snapshot, int self, int cityId, List<Mission> missions) {
        return assess(snapshot, self, cityId, missions, true);
    }

    static String describe(SimSnapshot snapshot, int self, int cityId, List<Mission> missions) {
        return assess(snapshot, self, cityId, missions, false);
    }

    private static String assess(SimSnapshot snapshot, int self, int cityId, List<Mission> missions, boolean shortReply) {
        if (snapshot == null) return "暂时没有沙盘数据，请打开当前对局后再问开拓。";
        if (snapshot.ending() != null) return "本局已经结束。请在新对局建立自己的城市后再计划开拓。";
        var polity = snapshot.polity(self);
        CityInfo city = cityId == 0 && polity != null ? snapshot.city(polity.capitalCityId()) : snapshot.city(cityId);
        if (self <= 0 || city == null || city.polityId() != self) {
            return "请指定本国的一座现有城市，作为开拓队的出发城。";
        }

        List<Mission> knownMissions = missions == null ? List.of() : missions;
        int missionFloor = knownMissions.stream()
                .filter(m -> m.type() == Mission.Type.GARRISON_FLOOR && m.state() == Mission.State.ACTIVE
                        && m.polityId() == self && m.cityId() == city.id())
                .max(Comparator.comparingInt(Mission::id)).map(Mission::threshold).orElse(0);
        int reserve = Math.max(SimRules.MIN_HOME_GARRISON, missionFloor);
        int escort = SimRules.ATTACK_MIN_STRENGTH;
        long requiredTroops = (long) escort + reserve;
        long troopGap = requiredTroops - city.troops();
        int population = city.population();
        int populationGap = SimRules.EXPAND_MIN_POPULATION - population;
        int migrants = Math.max(1, Math.min((int) ((long) population * SimRules.EXPAND_SHARE_PERCENT / 100), population - 1));
        long travelFood = (long) migrants * SimRules.START_FOOD_DAYS;
        long reserveFood = (long) (population - migrants) * SimRules.EXPAND_MIN_FOOD_DAYS;
        long requiredFood = travelFood + reserveFood;
        long foodGap = requiredFood - Math.max(0, city.food());
        CityPolicy policy = CityPolicy.fromIdOrDefault(city.policy());
        long armiesOutside = snapshot.armies().stream()
                .filter(a -> a.homeCityId() == city.id() && a.polityId() == self).count();
        boolean slotFull = armiesOutside >= SimRules.MAX_ARMIES_PER_CITY;
        boolean colonyInProgress = knownMissions.stream().anyMatch(m -> m.polityId() == self
                && m.armyId() > 0 && !m.state().terminal() && snapshot.army(m.armyId()) != null);

        String name = city.name();
        if (city.food() <= 0) {
            String stock = city.food() < 0 ? "上次日结缺了 " + -(long) city.food() + " 份口粮" : "粮仓见底";
            return name + stock + "。先保口粮，暂缓征兵和开拓。查近四天收支，确认有没有收割或猎获。"
                    + "若没有田，猎物也不够，单靠守城只能减耗，仍需同国余粮支援。";
        }
        if (shortReply) {
            if (foodGap > 0) return name + "开拓还差 " + foodGap + " 粮，先保口粮，别急着征兵。查近四天收支，看收成能否覆盖消耗。";
            if (colonyInProgress || slotFull) return name + "已有队伍占用出发名额，先核对在外队伍的去向。";
            if (populationGap > 0) return name + "还差 " + populationGap + " 人。先保粮发展人口，到 " + SimRules.EXPAND_MIN_POPULATION + " 人再复查。";
            if (troopGap > 0) {
                String gap = name + "兵还差 " + troopGap + " 人，出发前至少要有 " + requiredTroops + " 名驻军。";
                int possible = SimRules.garrisonForPopulation(population, CityPolicy.MUSTER);
                if (possible < requiredTroops) return gap + "征兵满编也只有 " + possible + " 人，先发展人口，或换座城出发。";
                if (policy == CityPolicy.MUSTER) return gap + "已在征兵，先核对外派和上缴兵力，等实际补齐再勘察。";
                return gap + "建议先改征兵，预计满编 " + possible + " 人，日耗粮从 " + dailyFood(population, policy)
                        + " 增至 " + dailyFood(population, CityPolicy.MUSTER) + "，人口增长也会放慢。确认实际兵力够了再勘察，尚未改策。";
            }
            return SimRules.allowsAutoExpand(policy) ? name + "账面人粮和驻军都够了，先勘察林地与陆路，冷却还要核实。"
                    : name + "守城期间不能开拓。可先改扩张，再复查驻军和路线。";
        }

        StringBuilder advice = new StringBuilder("「").append(city.name()).append("」（#").append(city.id())
                .append("）当前 ").append(population).append(" 人、").append(city.troops()).append(" 名驻军、存粮 ")
                .append(Math.max(0, city.food())).append("，城策是").append(policy.displayName()).append("。开拓要派 ")
                .append(escort).append(" 人护卫、至少留 ").append(reserve).append(" 人守城，出发前共需 ")
                .append(requiredTroops).append(" 名驻军。");
        if (troopGap > 0) advice.append("兵还差 ").append(troopGap).append(" 人。");
        if (missions == null) advice.append("生效的留守委托待核，守军暂按规则最低值算。");
        if (!SimRules.allowsAutoExpand(policy)) advice.append("守城城策会挡住开拓，出发前要改城策。");

        advice.append("人口门槛 ").append(SimRules.EXPAND_MIN_POPULATION).append(" 人，")
                .append(populationGap > 0 ? "还差 " + populationGap + " 人" : "已达标").append("。按当前人口算，迁出 ")
                .append(migrants).append(" 人、携粮 ").append(travelFood).append("，母城至少留粮 ")
                .append(reserveFood).append("，粮库门槛 ").append(requiredFood).append("，")
                .append(foodGap > 0 ? "还差 " + foodGap : "粮已够").append("。");

        if (colonyInProgress) advice.append("本国已有开拓队在外，先处理这支队伍，等它建城或回城后再派下一支。");
        if (slotFull) advice.append("母城出兵名额已用满，等本城在外军队回城或结束任务再勘察派遣。");
        if (troopGap > 0 || !SimRules.allowsAutoExpand(policy)) {
            appendPolicyAdvice(advice, city, policy, requiredTroops, troopGap, foodGap, slotFull || colonyInProgress);
        }
        if (foodGap > 0) advice.append("先让粮库攒到当时的门槛，人口变动后重新核算。");
        advice.append("条件齐了，先发起开拓勘察，选有陆路、在补给范围内的落点，再确认派遣。冷却、外方保护、城数上限和实际留守由游戏核对。");
        return advice.toString();
    }

    private static void appendPolicyAdvice(StringBuilder advice, CityInfo city, CityPolicy policy, long requiredTroops,
                                           long troopGap, long foodGap, boolean armyBlocked) {
        int population = city.population();
        int musterTroops = SimRules.garrisonForPopulation(population, CityPolicy.MUSTER);
        int expandTroops = SimRules.garrisonForPopulation(population, CityPolicy.EXPAND);
        int musterPopulation = minimumPopulation(requiredTroops, CityPolicy.MUSTER);
        int expandPopulation = minimumPopulation(requiredTroops, CityPolicy.EXPAND);
        advice.append("按现在人口估算满编，征兵有 ").append(musterTroops).append(" 名驻军，扩张有 ")
                .append(expandTroops).append(" 名。上缴兵和在外军队会影响实际驻军，阵亡也会影响每日补员。");
        advice.append("算上开拓人口门槛，");
        appendPopulationTarget(advice, "征兵", musterPopulation, population);
        advice.append("，");
        appendPopulationTarget(advice, "扩张", expandPopulation, population);
        advice.append("。");

        if (musterPopulation < 0) {
            advice.append("请改从另一座符合门槛的本国城市出发，或在愿意减少留守时调整守军委托。");
        } else if (population < musterPopulation) {
            advice.append("先让城市优先发展人口、留足种粮，或从另一座符合门槛的本国城市出发。");
        } else if (policy == CityPolicy.MUSTER && troopGap > 0) {
            advice.append("本城已经在征兵，先等实际驻军补到 ").append(requiredTroops)
                    .append(" 名。若驻军一直偏低，核对上缴和在外用兵，或改用兵力足够的本国城市。");
        } else if (policy != CityPolicy.MUSTER) {
            if (armyBlocked || foodGap > 0) advice.append("先补齐其他门槛，再");
            else advice.append("现在可以先");
            if (policy == CityPolicy.DEFEND && expandTroops >= requiredTroops) {
                advice.append("把城策改成扩张，改后核对实际驻军是否达到 ").append(requiredTroops).append(" 名。");
            } else {
                advice.append("把城策改成征兵。改策时会重算驻军，看到实际驻军达到 ").append(requiredTroops)
                        .append(" 名再出发。");
                if (expandTroops < requiredTroops) advice.append("开拓队出发前保持征兵档。");
            }
        }

        int expandFood = dailyFood(population, CityPolicy.EXPAND);
        int musterFood = dailyFood(population, CityPolicy.MUSTER);
        int extraConsumption = (int) Math.round((SimRules.foodConsumptionMultiplier(CityPolicy.MUSTER) - 1) * 100);
        int slowerGrowth = (int) Math.round((1 - SimRules.growthMultiplier(CityPolicy.MUSTER)) * 100);
        advice.append("征兵期间，粮耗系数增加 ").append(extraConsumption).append("%（按当前人口，每日约从 ")
                .append(expandFood).append(" 增至 ").append(musterFood).append("），人口增长系数下降 ")
                .append(slowerGrowth).append("%，分城基础冷却从 ").append(SimRules.expandCooldownDays(CityPolicy.EXPAND))
                .append(" 天增至 ").append(SimRules.expandCooldownDays(CityPolicy.MUSTER)).append(" 天。");
    }

    private static int dailyFood(int population, CityPolicy policy) {
        return (int) Math.floor(population * SimRules.FOOD_CONSUMPTION_PER_CAPITA
                * SimRules.foodConsumptionMultiplier(policy));
    }

    private static void appendPopulationTarget(StringBuilder advice, String policy, int target, int population) {
        advice.append(policy);
        if (target < 0) {
            advice.append("档的满编无法达到这项留守要求");
        } else {
            advice.append("至少需 ").append(target).append(" 人");
            if (population < target) advice.append("（还差 ").append(target - population).append(" 人）");
        }
    }

    private static int minimumPopulation(long requiredTroops, CityPolicy policy) {
        if (SimRules.garrisonForPopulation(Integer.MAX_VALUE, policy) < requiredTroops) return -1;
        int low = SimRules.EXPAND_MIN_POPULATION;
        int high = Integer.MAX_VALUE;
        while (low < high) {
            int mid = low + (high - low) / 2;
            if (SimRules.garrisonForPopulation(mid, policy) >= requiredTroops) high = mid;
            else low = mid + 1;
        }
        return low;
    }
}
