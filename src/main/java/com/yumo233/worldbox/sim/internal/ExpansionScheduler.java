package com.yumo233.worldbox.sim.internal;

import com.yumo233.worldbox.sim.WoodlandSite;

import com.yumo233.worldbox.sim.internal.SandboxSim.ColonyChoice;
import com.yumo233.worldbox.sim.internal.SiteSelector.OrderedSite;
import com.yumo233.worldbox.sim.internal.SiteSelector.Point;
import com.yumo233.worldbox.sim.internal.SiteSelector.SiteChoice;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import com.yumo233.worldbox.sim.Army;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.worldbox.sim.CityTrend;
import com.yumo233.worldbox.sim.ColonyOrderResult;
import com.yumo233.worldbox.sim.ColonySurvey;
import com.yumo233.worldbox.sim.Polity;
import com.yumo233.worldbox.sim.SimRules;

/**
 * 自动分城调度（ADR 0028 S7）：AI 自动扩张、选址与建城决策。
 */
final class ExpansionScheduler {
    private static final int ESCORT_STRENGTH = SimRules.ATTACK_MIN_STRENGTH;
    private static final int AUTONOMOUS_COOLDOWN_DIVISOR = 8;

    private final SandboxSim sim;
    private final SimState state;
    private final SimConfig config;
    private final SiteSelector site;
    private final MaritimeRoutes maritime;
    // 军队一天可能走多步。若本日刚确认无路，等下一日再查，读档仍可重新计算。
    private final Map<ColonyExpedition, Long> strandedSince = new WeakHashMap<>();

    ExpansionScheduler(SandboxSim sim, SiteSelector site) {
        this.sim = sim;
        this.state = sim.state;
        this.config = sim.config;
        this.site = site;
        this.maritime = new MaritimeRoutes(sim);
    }

    void updateExpansion() {
        int cap = maxCities();
        if (this.state.cities.size() + this.state.colonyExpeditions.size() >= cap) {
            return;
        }
        // 快照一份 id 列表：分城会往 cities 里加东西，不能边遍历边加
        List<City> candidates = new ArrayList<>(this.state.cities.values());
        for (City city : candidates) {
            if (this.state.cities.size() + this.state.colonyExpeditions.size() >= cap) return;
            if (this.sim.trialFrontier) {
                if (this.state.expandRequested.contains(city.id) && SimRules.allowsAutoExpand(city.policy)) {
                    orderCityExpansion(city.id, false);
                } else {
                    this.state.expandRequested.remove(city.id);
                    considerHomestead(city);
                }
                continue;
            }
            // 守城档永不自动分城；顺手把之前排进来的分城令也撤掉，免得以后改成扩张时突然补一次旧账。
            if (!SimRules.allowsAutoExpand(city.policy)) {
                this.state.expandRequested.remove(city.id);
                continue;
            }
            boolean requested = this.state.expandRequested.contains(city.id);
            if (!requested) {
                if (this.sim.missions.managesExpansion(city)) continue;
                if (city.population < SimRules.EXPAND_MIN_POPULATION) {
                    continue;
                }
                if ((this.state.day + city.id) % SimRules.EXPAND_CHECK_PERIOD != 0L) {
                    continue;
                }
            }
            if (expansionBlocked(city, 0, false) != null) {
                continue;
            }
            // 有真人参与的棋盘上，野生王国也必须出队走陆路。纯模拟旧基准保留原有规则。
            if (this.state.playerPolityId > 0 || !this.state.playerPolities.isEmpty()) {
                orderCityExpansion(city.id, false);
                continue;
            }
            SiteChoice choice = this.site.chooseExpansionSite(city);
            if (choice == null) {
                this.state.expandRequested.remove(city.id);
                continue; // 找不到合法点就跳过这天，别死循环
            }
            int[] point = choice.site();
            foundExpansion(city, point[0], point[1], migrantsFrom(city), choice.source());
            // 落点是一次性的：真的在落点上把城立起来了就清空，下一次恢复自动选点。
            if (choice.source() == ColonyChoice.COLONY) {
                this.state.colonyTargets.remove(city.polityId);
            }
        }
    }

    private void considerHomestead(City city) {
        int nation = city.polityId;
        if (city.policy != CityPolicy.EXPAND || state.day - city.foundedDay < 12
                || (state.day + city.id) % 6 != 0 || sim.homestead == null
                || state.colonyTargets.containsKey(nation) || state.pendingEliminations.containsKey(nation)
                || sim.isAtWar(nation) || orderBlocked(nation) != null || dispatchBlocked(city) != null
                || !Homestead.safeAt(sim, city.x, city.z) || sim.missions.managesExpansion(city)
                || state.nextArmyId == Integer.MAX_VALUE || state.nextCityId == Integer.MAX_VALUE) return;
        var raid = sim.activeCreatureRaid();
        if (raid != null && raid.targetCityId == city.id) return;
        int count = migrantsFrom(city);
        var idea = Homestead.find(sim, city, count);
        if (idea == null) return;
        var order = dispatchColony(idea.site(), idea.leader().id, idea.reason(), idea.voyage());
        if (order.success()) sim.frontierNotice(nation, "「" + city.name + "」的" + idea.leader().name
                + "和乡亲们自发迁居，" + order.population() + " 人带上 " + order.food() + " 粮，"
                + order.escortStrength() + " 人护送，正往（" + order.x() + "，" + order.z() + "）去。" + idea.reason());
    }

    ColonyOrderResult orderMissionExpansion(City city, int x, int z) {
        if (x == -1 && z == -1) return orderCityExpansion(city.id);
        String blocked = orderBlocked(city.polityId);
        if (blocked == null) blocked = dispatchBlocked(city);
        if (blocked != null) return ColonyOrderResult.refused(blocked);
        if (!canAllocateCity(migrantsFrom(city)) || this.state.nextArmyId == Integer.MAX_VALUE) {
            return ColonyOrderResult.refused("城市、居民或军队编号已经用尽");
        }
        OrderedSite route;
        if (x == this.config.size() && z == 0) {
            route = this.site.surveyCandidates(city, ColonySurvey.Preference.EAST).stream().findFirst().orElse(null);
        } else {
            if (!inRange(city, x, z) || this.site.foreignProtected(city.polityId, x, z)) {
                return ColonyOrderResult.refused("目标超出母城供给范围或受外方城池保护");
            }
            route = this.site.findExactColonySite(city, x, z);
        }
        if (route != null) return dispatchColony(route);
        var voyage = insideMap(x, z) ? maritime.plan(city, new Point(x, z), migrantsFrom(city), false) : null;
        return voyage == null ? ColonyOrderResult.refused("未找到陆路或有港口、船材和航粮支持的合法航线")
                : dispatchColony(voyage.site(), 0, "", voyage);
    }

    ColonyOrderResult orderCityExpansion(int cityId) {
        return orderCityExpansion(cityId, true);
    }

    private ColonyOrderResult orderCityExpansion(int cityId, boolean explicit) {
        return dispatchFromCity(cityId, explicit, false, false);
    }

    ColonyOrderResult orderPlayerExpansion(int cityId, boolean farmland) {
        return dispatchFromCity(cityId, true, true, farmland);
    }

    private ColonyOrderResult dispatchFromCity(int cityId, boolean explicit, boolean playerOrdered, boolean farmland) {
        City city = this.state.cities.get(cityId);
        if (city == null || !this.state.polities.containsKey(city.polityId)
                || this.state.pendingEliminations.containsKey(city.polityId)) {
            return ColonyOrderResult.refused("母城或所属王国不存在");
        }
        String blocked = orderBlocked(city.polityId);
        if (blocked == null) {
            blocked = dispatchBlocked(city, playerOrdered);
        }
        if (blocked != null) {
            return ColonyOrderResult.refused(blocked);
        }
        if (!canAllocateCity(migrantsFrom(city)) || this.state.nextArmyId == Integer.MAX_VALUE) {
            return ColonyOrderResult.refused("城市、居民或军队编号已经用尽");
        }
        if (farmland) {
            OrderedSite route = this.site.findFarmlandColonySite(city, migrantsFrom(city));
            return route == null ? ColonyOrderResult.refused("母城供给范围内未找到陆路可达、可建城的肥沃土地")
                    : dispatchColony(route);
        }
        SandboxSim.ColonyTarget preferred = this.state.colonyTargets.get(city.polityId);
        if (preferred != null && inRange(city, preferred.x(), preferred.z())
                && !this.site.foreignProtected(city.polityId, preferred.x(), preferred.z())) {
            int competingPolityId = explicit && this.sim.trialFrontier ? city.polityId : 0;
            OrderedSite route = this.site.findOrderedSite(List.of(city), preferred.x(), preferred.z(), competingPolityId);
            if (route != null) {
                var result = dispatchColony(route);
                if (result.success()) this.state.colonyTargets.remove(city.polityId);
                return result;
            }
            var voyage = maritime.plan(city, new Point(preferred.x(), preferred.z()), migrantsFrom(city), false);
            if (voyage != null) {
                var result = dispatchColony(voyage.site(), 0, "", voyage);
                if (result.success()) state.colonyTargets.remove(city.polityId);
                return result;
            }
        }
        OrderedSite route = this.site.findAutomaticColonySite(city);
        if (route != null) return dispatchColony(route);
        var voyage = maritime.plan(city, null, migrantsFrom(city), false);
        return voyage == null ? ColonyOrderResult.refused("母城的供给范围内没有陆路或航线可达的合法空地")
                : dispatchColony(voyage.site(), 0, "", voyage);
    }

    WoodlandSite nearestWoodland(int polityId) {
        Polity owner = state.polities.get(polityId);
        if (owner == null || state.pendingEliminations.containsKey(polityId)) {
            throw new IllegalArgumentException("本国不存在或已失去领地");
        }
        String blocked = orderBlocked(polityId);
        if (blocked != null) throw new IllegalArgumentException(blocked);
        WoodlandSite best = null;
        boolean eligible = false;
        String reason = "本国没有能分城的城市";
        for (int id : owner.cityIds) {
            City city = state.cities.get(id);
            if (city == null || city.polityId != polityId) continue;
            String problem = dispatchBlocked(city, true);
            if (problem != null) {
                reason = city.name + "：" + problem;
                continue;
            }
            eligible = true;
            var candidate = site.nearestWoodland(city, best == null ? Integer.MAX_VALUE : best.steps() - 1);
            if (candidate != null) best = candidate;
        }
        if (best == null) throw new IllegalArgumentException(eligible
                ? "供给范围内没有陆路可达、城距合规且林地占比达标的城址" : reason);
        return best;
    }

    ColonyOrderResult orderColony(int polityId, int x, int z) {
        ColonyPlan plan = planColony(polityId, x, z);
        return plan.site() == null ? ColonyOrderResult.refused(plan.reason())
                : dispatchColony(plan.site(), 0, "", plan.voyage());
    }

    ColonySurvey surveySite(int polityId, int x, int z) {
        ColonyPlan plan = planColony(polityId, x, z);
        return plan.site() == null ? ColonySurvey.refused(plan.reason())
                : new ColonySurvey(List.of(surveyCandidate(plan.site(), plan.voyage())), "");
    }

    ColonySurvey surveyArea(int polityId, int cityId, int x1, int z1, int x2, int z2) {
        City city = state.cities.get(cityId);
        String blocked = surveyOriginBlocked(polityId, city);
        if (blocked != null) return ColonySurvey.refused(blocked);
        if (!insideMap(x1, z1) || !insideMap(x2, z2)) return ColonySurvey.refused("选区超出沙盘范围");
        var candidates = site.surveyArea(city, Math.min(x1, x2), Math.min(z1, z2), Math.max(x1, x2), Math.max(z1, z2))
                .stream().map(this::surveyCandidate).toList();
        return candidates.isEmpty() ? ColonySurvey.refused("选区内没有母城可沿陆路抵达的合法空地")
                : new ColonySurvey(candidates, "");
    }

    ColonyOrderResult orderExactColony(int polityId, int cityId, int x, int z) {
        City city = state.cities.get(cityId);
        String blocked = surveyOriginBlocked(polityId, city);
        if (blocked != null) return ColonyOrderResult.refused(blocked);
        if (!insideMap(x, z)) return ColonyOrderResult.refused("指定坐标超出沙盘范围");
        OrderedSite choice = site.findExactColonySite(city, x, z);
        if (choice != null) return dispatchColony(choice);
        var voyage = maritime.plan(city, new Point(x, z), migrantsFrom(city), false);
        return voyage == null ? ColonyOrderResult.refused("指定落点无法建城或缺少可用陆路、码头、船材或航粮")
                : dispatchColony(voyage.site(), 0, "", voyage);
    }

    private boolean insideMap(int x, int z) {
        return x >= 0 && z >= 0 && x < config.size() && z < config.size();
    }

    private String surveyOriginBlocked(int polityId, City city) {
        Polity owner = state.polities.get(polityId);
        if (owner == null || state.pendingEliminations.containsKey(polityId)) return "本国不存在或已失去领地";
        if (city == null || city.polityId != polityId) return "请选择本国母城";
        String blocked = orderBlocked(polityId);
        if (blocked == null) blocked = dispatchBlocked(city, true);
        if (blocked != null) return blocked;
        return !canAllocateCity(migrantsFrom(city)) || state.nextArmyId == Integer.MAX_VALUE
                ? "城市、居民或军队编号已经用尽" : null;
    }

    ColonySurvey surveyCandidates(int polityId, int cityId, ColonySurvey.Preference preference) {
        City city = state.cities.get(cityId);
        String blocked = surveyOriginBlocked(polityId, city);
        if (blocked != null) return ColonySurvey.refused(blocked);
        var candidates = site.surveyCandidates(city, preference).stream().map(this::surveyCandidate).toList();
        if (candidates.isEmpty() && preference == ColonySurvey.Preference.ANY) {
            var voyage = maritime.plan(city, null, migrantsFrom(city), false);
            if (voyage != null) return new ColonySurvey(List.of(surveyCandidate(voyage.site(), voyage)), "");
        }
        return candidates.isEmpty() ? ColonySurvey.refused(switch (preference) {
            case ANY -> "母城的供给范围内没有可沿陆路抵达的合法空地";
            case EAST -> "母城以东的供给范围内没有可沿陆路抵达的合法空地";
            case WOODLAND -> "母城的供给范围内没有可沿陆路抵达的合规林地";
        }) : new ColonySurvey(candidates, "");
    }

    private ColonySurvey.Candidate surveyCandidate(OrderedSite choice) {
        return surveyCandidate(choice, null);
    }

    private ColonySurvey.Candidate surveyCandidate(OrderedSite choice, MaritimeRoutes.Voyage voyage) {
        City city = choice.source();
        var route = new ArrayList<ColonySurvey.Point>(choice.route().size() + 1);
        route.add(new ColonySurvey.Point(city.x, city.z));
        for (Point step : choice.route()) route.add(new ColonySurvey.Point(step.x(), step.z()));
        int woodland = config.terrain().siteResources(choice.x(), choice.z()).woodlandPercent();
        int migrants = migrantsFrom(city);
        var passengers = sim.roster.expeditionPassengers(city.id, migrants, 0);
        int garrison = sim.roster.garrisonAfterExpedition(city, passengers, ESCORT_STRENGTH);
        return new ColonySurvey.Candidate(city.id, city.name,
                new ColonySurvey.Point(choice.x(), choice.z()), route, woodland, migrants,
                migrants * SimRules.START_FOOD_DAYS + (voyage == null ? 0 : voyage.seaGrain()),
                ESCORT_STRENGTH, garrison, choice.route().size());
    }

    private record ColonyPlan(OrderedSite site, MaritimeRoutes.Voyage voyage, String reason) {
        static ColonyPlan refused(String reason) {
            return new ColonyPlan(null, null, reason);
        }
    }

    private ColonyPlan planColony(int polityId, int x, int z) {
        Polity owner = this.state.polities.get(polityId);
        if (owner == null || this.state.pendingEliminations.containsKey(polityId)) {
            return ColonyPlan.refused("本国不存在或已失去领地");
        }
        String blocked = orderBlocked(polityId);
        if (blocked != null) {
            return ColonyPlan.refused(blocked);
        }
        if (x < 0 || z < 0 || x >= this.config.size() || z >= this.config.size()) {
            return ColonyPlan.refused("指定坐标超出沙盘范围（0 至 " + (this.config.size() - 1) + " 格）");
        }
        if (this.site.foreignProtected(polityId, x, z)) {
            return ColonyPlan.refused("指定点在外方城池的领地或保护范围内");
        }
        List<City> homeCities = owner.cityIds.stream().map(this.state.cities::get)
                .filter(city -> city != null && city.polityId == polityId)
                .sorted(Comparator.comparingLong(city -> SiteSelector.squaredDistance(x, z, city.x, city.z)))
                .toList();
        List<City> eligible = new ArrayList<>();
        String nearestRejection = "本国没有能分城的城市";
        for (City city : homeCities) {
            String cityBlocked = dispatchBlocked(city, true);
            if (cityBlocked == null) {
                eligible.add(city);
            } else if (city == homeCities.getFirst()) {
                nearestRejection = city.name + "：" + cityBlocked;
            }
        }
        if (eligible.isEmpty()) {
            return ColonyPlan.refused(nearestRejection);
        }
        City nearest = eligible.getFirst();
        if (eligible.stream().noneMatch(city -> inRange(city, x, z))) {
            return ColonyPlan.refused("超出供给范围。距「" + nearest.name + "」约 "
                    + Math.round(Math.hypot(nearest.x - x, nearest.z - z)) + " 格，该城最多能走 "
                    + this.site.supplyRange(nearest) + " 格陆路");
        }
        City closest = homeCities.getFirst();
        double distance = Math.hypot(closest.x - x, closest.z - z);
        if (distance + SiteSelector.COLONY_SEARCH_RADIUS < this.state.settleMinDistance) {
            return ColonyPlan.refused("距「" + closest.name + "」约 " + Math.round(distance)
                    + " 格，城间至少相隔 " + this.state.settleMinDistance + " 格。请往外选");
        }
        OrderedSite choice = this.site.findOrderedSite(eligible, x, z, this.sim.trialFrontier ? polityId : 0);
        MaritimeRoutes.Voyage voyage = null;
        if (choice == null || choice.x() != x || choice.z() != z) {
            for (City city : eligible) {
                voyage = maritime.plan(city, new Point(x, z), migrantsFrom(city), false);
                if (voyage != null) {
                    choice = voyage.site();
                    break;
                }
            }
        }
        if (choice == null) {
            return ColonyPlan.refused("指定点及附近 " + SiteSelector.COLONY_SEARCH_RADIUS
                    + " 格内没有陆路可达的合法落点，指定点也没有可用航线");
        }
        if (!canAllocateCity(migrantsFrom(choice.source())) || this.state.nextArmyId == Integer.MAX_VALUE) {
            return ColonyPlan.refused("城市、居民或军队编号已经用尽");
        }
        return new ColonyPlan(choice, voyage, "");
    }

    private boolean inRange(City city, int x, int z) {
        int range = this.site.supplyRange(city);
        return SiteSelector.squaredDistance(x, z, city.x, city.z) <= (long) range * range;
    }

    String orderBlocked(int polityId) {
        Polity owner = state.polities.get(polityId);
        if (owner != null && owner.expansionPaused) return "王国已暂停外出建城，须先恢复开拓";
        if (this.state.ending != null) {
            return "本局已经结束";
        }
        if (this.state.cities.size() + this.state.colonyExpeditions.size() >= maxCities()) {
            return "沙盘已达到 " + maxCities() + " 座城的上限";
        }
        if (this.state.armies.values().stream().anyMatch(army -> army.settling && army.polityId == polityId)) {
            return "本国已有开拓队在路上，等这支队伍建城或返回后再派下一支";
        }
        return null;
    }

    String dispatchBlocked(City city) {
        return dispatchBlocked(city, false);
    }

    private String dispatchBlocked(City city, boolean playerOrdered) {
        if (sim.trialFrontier && sim.relocating(city.id)) return "这座城正在整城撤离";
        String blocked = expansionBlocked(city, migrantsFrom(city), playerOrdered);
        if (blocked != null) {
            return blocked;
        }
        if (this.site.foreignProtected(city.polityId, city.x, city.z)) {
            return "母城在外方城池的保护范围内";
        }
        if (this.sim.countArmiesFrom(city.id) >= SimRules.MAX_ARMIES_PER_CITY) {
            return "母城已有军队在外";
        }
        int reserve = departureReserve(city);
        if ((long) city.troops - reserve < ESCORT_STRENGTH) return garrisonRefusal(reserve);
        var passengers = sim.roster.expeditionPassengers(city.id, migrantsFrom(city), 0);
        if (passengers.isEmpty()) return "没有足够的居民组成开拓队";
        return sim.roster.garrisonAfterExpedition(city, passengers, ESCORT_STRENGTH) < reserve
                ? garrisonRefusal(reserve) : null;
    }

    private int departureReserve(City city) {
        return Math.max(SimRules.MIN_HOME_GARRISON, sim.missions.floor(city));
    }

    private static String garrisonRefusal(int reserve) {
        return "至少需要 " + ESCORT_STRENGTH + " 人护卫和 " + reserve + " 人留守";
    }

    private ColonyOrderResult dispatchColony(OrderedSite choice) {
        return dispatchColony(choice, 0, "", null);
    }

    private ColonyOrderResult dispatchColony(OrderedSite choice, int leader, String reason, MaritimeRoutes.Voyage voyage) {
        City mother = choice.source();
        int migrants = migrantsFrom(mother);
        int food = migrants * SimRules.START_FOOD_DAYS;
        if (voyage != null) {
            long villageReserve = (long) (mother.population - migrants) * SimRules.EXPAND_MIN_FOOD_DAYS;
            food += voyage.seaGrain();
            if (mother.wood < voyage.wood() || (long) mother.food - villageReserve < food) {
                return ColonyOrderResult.refused("母城剩余船材或航粮不足");
            }
        }
        int radius = this.site.supplyRange(mother);
        var passengers = sim.roster.expeditionPassengers(mother.id, migrants, leader);
        if (passengers.isEmpty()) return ColonyOrderResult.refused("没有足够的居民组成开拓队");
        int reserve = departureReserve(mother);
        if (sim.roster.garrisonAfterExpedition(mother, passengers, ESCORT_STRENGTH) < reserve) {
            return ColonyOrderResult.refused(garrisonRefusal(reserve));
        }
        sim.roster.departExpedition(mother.id, passengers);
        Army army = new Army(this.state.nextArmyId++, mother.polityId, mother.id, mother.x, mother.z, ESCORT_STRENGTH, 0);
        army.settling = true;
        army.marching = true;
        this.state.armies.put(army.id, army);
        var expedition = new ColonyExpedition(mother.x, mother.z, radius, choice.x(), choice.z(), migrants, food,
                false, voyage == null ? radius : choice.route().size(),
                voyage == null ? choice.route() : null, passengers, leader != 0, reason);
        this.state.colonyExpeditions.put(army.id, expedition);
        if (voyage != null) {
            expedition.voyage = List.copyOf(choice.route());
            mother.wood -= voyage.wood();
            sim.frontierNotice(mother.polityId, "「" + mother.name + "」用 " + voyage.wood()
                    + " 木料造船，开拓队带上 " + voyage.seaGrain() + " 额外航粮，准备出海。");
        }
        int previousPopulation = mother.population + migrants;
        mother.food -= food;
        mother.troops -= ESCORT_STRENGTH;
        this.state.cityTrends.expansion(mother);
        if (leader != 0) this.state.cityTrends.cause(mother, CityTrend.Cause.MIGRATION);
        refreshAfterPopulationChange(mother, previousPopulation);
        this.state.lastExpandDay.put(mother.id, this.state.day);
        this.state.expandRequested.remove(mother.id);
        if (this.sim.trialFrontier) {
            this.sim.checkFrontier(army);
        }
        return new ColonyOrderResult(true, "", mother.id, mother.name, army.id, choice.x(), choice.z(),
                migrants, food, ESCORT_STRENGTH, choice.route().size());
    }

    String redirect(int polityId, int armyId, int x, int z) {
        Army army = this.state.armies.get(armyId);
        String blocked = waitingOrderBlocked(polityId, army);
        if (blocked != null) {
            return blocked;
        }
        ColonyExpedition expedition = this.state.colonyExpeditions.get(armyId);
        if (!this.site.colonyLandingOpen(x, z, armyId, polityId) || this.site.foreignProtected(polityId, x, z)) {
            return "指定坐标不是合法空地，或处在外方城池保护范围内";
        }
        if (SiteSelector.squaredDistance(expedition.homeX, expedition.homeZ, x, z)
                > (long) expedition.radius * expedition.radius) {
            return "指定坐标超出母城原供给范围";
        }
        List<Point> route = this.site.colonyRouteTo(army, expedition, new Point(x, z), Integer.MAX_VALUE);
        if (route == null) {
            return "开拓队无法在母城原供给范围内沿陆路抵达指定坐标";
        }
        this.sim.army.fronts.withdraw(army.id);
        expedition.siteX = x;
        expedition.siteZ = z;
        expedition.waitMillis = 0;
        expedition.route = new ArrayDeque<>(route);
        expedition.remainingSteps = route.size();
        army.marching = true;
        this.sim.missions.expeditionChanged(armyId);
        return "";
    }

    String recall(int polityId, int armyId) {
        Army army = this.state.armies.get(armyId);
        String blocked = waitingOrderBlocked(polityId, army);
        if (blocked != null) {
            return blocked;
        }
        this.sim.army.fronts.withdraw(army.id);
        turnColonyBack(army, this.state.colonyExpeditions.get(armyId));
        army.marching = true;
        return "";
    }

    void withdrawMissionExpedition(int armyId) {
        Army army = this.state.armies.get(armyId);
        ColonyExpedition expedition = this.state.colonyExpeditions.get(armyId);
        if (army != null && expedition != null && !expedition.returning) turnColonyBack(army, expedition);
    }

    List<Point> alternatives(int armyId) {
        Army army = this.state.armies.get(armyId);
        return army == null || waitingOrderBlocked(army.polityId, army) != null ? List.of()
                : this.site.colonyAlternatives(army, this.state.colonyExpeditions.get(armyId));
    }

    private String waitingOrderBlocked(int polityId, Army army) {
        if (!this.sim.trialFrontier) {
            return "只有试赛可以改道或召回开拓队";
        }
        if (this.state.ending != null) {
            return "本局已经结束";
        }
        if (army == null || army.strength <= 0 || !army.settling || army.polityId != polityId) {
            return "本国没有这支开拓队";
        }
        ColonyExpedition expedition = this.state.colonyExpeditions.get(army.id);
        if (expedition == null || expedition.returning || expedition.waitMillis <= 0) {
            return "开拓队只有在停候时可以改道或召回";
        }
        if (ownedHome(army) == null || this.state.pendingEliminations.containsKey(polityId)) {
            return "开拓队已失去母城";
        }
        return null;
    }

    void onCityFounded(City city, int winningArmyId) {
        for (var entry : this.state.colonyExpeditions.entrySet()) {
            ColonyExpedition expedition = entry.getValue();
            if (entry.getKey() == winningArmyId || expedition.returning || expedition.waitMillis > 0) {
                continue;
            }
            Army army = this.state.armies.get(entry.getKey());
            if (army != null && army.strength > 0 && army.settling && ownedHome(army) != null
                    && this.site.cityClosesColonySite(city, army.polityId, expedition.siteX, expedition.siteZ)) {
                stopAtSafeTile(army, expedition);
            }
        }
    }

    private void stopAtSafeTile(Army army, ColonyExpedition expedition) {
        if (!expedition.voyage.isEmpty()) {
            beginReturnVoyage(army, expedition);
            return;
        }
        boolean canReplan = expedition.autonomous && sim.autonomousRealm() && !sim.missions.expeditionPaused(army.id);
        if (canReplan) expedition.waitMillis = 0;
        if (this.site.foreignProtected(army.polityId, army.x, army.z)) {
            List<Point> route = this.site.colonyEscapeRoute(army, expedition);
            if (route == null) {
                turnColonyBack(army, expedition);
            } else {
                expedition.route = new EscapeRoute(route);
                expedition.remainingSteps = route.size();
                army.marching = true;
            }
            return;
        }
        if (canReplan) {
            if (!replanHomestead(army, expedition)) {
                turnColonyBack(army, expedition);
                sim.frontierNotice(army.polityId, expeditionName(expedition) + "找不到安全且能耕种的替代城址，已折返。");
            }
            return;
        }
        expedition.waitMillis = ColonyExpedition.MAX_WAIT_MILLIS;
        expedition.route = null;
        army.marching = false;
        this.sim.missions.expeditionChanged(army.id);
    }

    private boolean replanHomestead(Army army, ColonyExpedition expedition) {
        if (sim.homestead == null) return false;
        for (Point point : site.colonyAlternatives(army, expedition)) {
            if (!Homestead.safeAt(sim, point.x(), point.z())
                    || sim.homeCenter != null && !sim.homeCenter.suitable(point.x(), point.z(), expedition.population)
                    || !sim.homestead.suitable(point.x(), point.z(), expedition.population)) continue;
            var route = site.colonyRouteTo(army, expedition, point, Integer.MAX_VALUE);
            if (route == null || !Homestead.safeRoute(sim, route)) continue;
            expedition.siteX = point.x();
            expedition.siteZ = point.z();
            expedition.route = new ArrayDeque<>(route);
            expedition.remainingSteps = route.size();
            army.marching = !route.isEmpty();
            sim.missions.expeditionChanged(army.id);
            sim.frontierNotice(army.polityId, expeditionName(expedition) + "已改往（"
                    + point.x() + "，" + point.z() + "）继续开拓。");
            return true;
        }
        return false;
    }

    private boolean colonySiteTaken(Army army, ColonyExpedition expedition) {
        return this.site.tooCloseToOtherCity(expedition.siteX, expedition.siteZ)
                || this.site.foreignProtected(army.polityId, expedition.siteX, expedition.siteZ);
    }

    private static final class EscapeRoute extends ArrayDeque<Point> {
        private static final long serialVersionUID = 1L;

        EscapeRoute(List<Point> route) {
            super(route);
        }
    }

    Point nextColonyStep(Army army) {
        ColonyExpedition expedition = this.state.colonyExpeditions.get(army.id);
        if (expedition == null) {
            army.settling = false;
            army.marching = false;
            return null;
        }
        City home = ownedHome(army);
        if (!expedition.voyage.isEmpty()) return nextVoyageStep(army, expedition, home);
        if (sim.trialFrontier && (expedition.returning || !canReceive(army, home))) {
            return nextWithdrawalStep(army, expedition, home);
        }
        if (home == null) {
            finishColony(army);
            return null;
        }
        if (this.sim.missions.expeditionPaused(army.id)) {
            army.marching = false;
            return null;
        }
        if (this.sim.trialFrontier) {
            if (expedition.waitMillis > 0) {
                if (expedition.autonomous && sim.autonomousRealm()) stopAtSafeTile(army, expedition);
                return null;
            }
            if (expedition.route instanceof EscapeRoute) {
                Point step = expedition.route.peekFirst();
                if (this.site.colonyEscapeStepOpen(army, step)) {
                    return step;
                }
                stopAtSafeTile(army, expedition);
                return null;
            }
        }
        if (army.x == expedition.destinationX() && army.z == expedition.destinationZ()) {
            return null;
        }
        if (expedition.route == null || expedition.route.isEmpty()
                || !stepOpen(army, expedition.route.peekFirst(), expedition.autonomous)) {
            if (this.sim.trialFrontier && !expedition.returning && colonySiteTaken(army, expedition)) {
                stopAtSafeTile(army, expedition);
                return null;
            }
            var route = this.site.colonyRouteFrom(army, expedition);
            if (route == null || expedition.autonomous && !Homestead.safeRoute(sim, route)) {
                if (expedition.autonomous && sim.autonomousRealm()) stopAtSafeTile(army, expedition);
                else turnColonyBack(army, expedition);
                return null;
            }
            expedition.route = new ArrayDeque<>(route);
            if (this.sim.trialFrontier) {
                expedition.remainingSteps = route.size();
            }
        }
        return expedition.route.peekFirst();
    }

    private Point nextVoyageStep(Army army, ColonyExpedition expedition, City home) {
        if (!expedition.returning && (!canReceive(army, home) || state.ending != null
                || state.pendingEliminations.containsKey(army.polityId) || colonySiteTaken(army, expedition)
                || !site.isSiteLegal(expedition.siteX, expedition.siteZ)
                || !Homestead.safeAt(sim, expedition.siteX, expedition.siteZ))) {
            beginReturnVoyage(army, expedition);
        }
        if (!expedition.returning && sim.missions.expeditionPaused(army.id)) {
            army.marching = false;
            return null;
        }
        if (army.x == expedition.destinationX() && army.z == expedition.destinationZ()) {
            if (expedition.returning && !canReceive(army, home)) {
                expedition.voyage = List.of();
                return sim.trialFrontier ? nextWithdrawalStep(army, expedition, home) : null;
            }
            return null;
        }
        Point next = maritime.next(army, expedition);
        if (next == null && !expedition.returning) {
            beginReturnVoyage(army, expedition);
            next = maritime.next(army, expedition);
        }
        if (next == null && expedition.returning && !canReceive(army, home)
                && !maritime.water(new Point(army.x, army.z)) && sim.trialFrontier) {
            expedition.voyage = List.of();
            return nextWithdrawalStep(army, expedition, home);
        }
        if (next == null && expedition.remainingSteps > 0 && army.marching) {
            sim.frontierNotice(army.polityId, expeditionName(expedition) + "的返航路线暂时受阻，队伍已停下等待通行。");
        }
        army.marching = next != null;
        return next;
    }

    private void beginReturnVoyage(Army army, ColonyExpedition expedition) {
        if (expedition.returning) return;
        turnColonyBack(army, expedition);
        sim.frontierNotice(army.polityId, expeditionName(expedition) + "无法继续前往落点，已沿航线折返。");
    }

    private boolean stepOpen(Army army, Point point, boolean autonomous) {
        return this.site.isSiteLegal(point.x(), point.z()) && !this.site.foreignProtected(army.polityId, point.x(), point.z())
                && (!autonomous || Homestead.safeAt(sim, point.x(), point.z()));
    }

    void movedColony(Army army) {
        ColonyExpedition expedition = this.state.colonyExpeditions.get(army.id);
        if (!expedition.voyage.isEmpty()) {
            var point = new Point(army.x, army.z);
            int index = expedition.voyage.indexOf(point);
            if (maritime.water(point)) expedition.food--;
            expedition.remainingSteps = expedition.returning ? index + 1 : expedition.voyage.size() - index - 1;
            if (sim.trialFrontier) sim.checkFrontier(army);
            return;
        }
        boolean escaping = this.sim.trialFrontier && expedition.route instanceof EscapeRoute;
        expedition.route.removeFirst();
        expedition.remainingSteps--;
        if (this.sim.trialFrontier) {
            this.sim.checkFrontier(army);
            if (escaping && expedition.route.isEmpty()) {
                stopAtSafeTile(army, expedition);
            }
        }
    }

    void settleColonyArrival(Army army) {
        ColonyExpedition expedition = this.state.colonyExpeditions.get(army.id);
        if (expedition == null) return;
        if (sim.trialFrontier && expedition.returning) {
            City shelter = withdrawalDestination(army, expedition);
            if (shelter != null && army.x == shelter.x && army.z == shelter.z) returnTo(army, expedition, shelter);
            return;
        }
        if (this.sim.missions.expeditionPaused(army.id)
                || army.x != expedition.destinationX() || army.z != expedition.destinationZ()) {
            return;
        }
        City home = ownedHome(army);
        if (sim.trialFrontier && !canReceive(army, home)) {
            turnColonyBack(army, expedition);
            return;
        }
        if (home == null) {
            finishColony(army);
            return;
        }
        if (this.sim.trialFrontier && (expedition.waitMillis > 0 || expedition.route instanceof EscapeRoute)) {
            return;
        }
        if (expedition.returning) {
            returnTo(army, expedition, home);
            return;
        }
        if (this.state.ending != null || this.state.pendingEliminations.containsKey(army.polityId)
                || this.state.cities.size() >= maxCities() || !canAllocateCity(expedition.residents.isEmpty() ? expedition.population : 0)) {
            turnColonyBack(army, expedition);
            return;
        }
        if (this.sim.trialFrontier && colonySiteTaken(army, expedition)) {
            stopAtSafeTile(army, expedition);
            return;
        }
        int competingPolityId = this.sim.trialFrontier ? army.polityId : 0;
        if (this.site.foreignProtected(army.polityId, army.x, army.z)
                || !this.site.colonyLandingOpen(army.x, army.z, army.id, competingPolityId)
                || expedition.autonomous && (!Homestead.safeAt(sim, army.x, army.z)
                        || sim.homestead == null || !sim.homestead.suitable(army.x, army.z, expedition.population))) {
            if (expedition.autonomous && sim.autonomousRealm()) stopAtSafeTile(army, expedition);
            else turnColonyBack(army, expedition);
            return;
        }
        int cityId = this.sim.foundCityInternal(army.polityId, army.x, army.z, expedition.population, null, true, army.id);
        City city = this.state.cities.get(cityId);
        city.food = expedition.food;
        city.troops = Math.min(city.troops, army.strength);
        this.sim.roster.syncDuties(city);
        this.state.lastExpandDay.put(cityId, this.state.day);
        this.state.newColonies.add(cityId);
        this.state.cityTrends.expansion(city);
        if (expedition.autonomous) this.state.cityTrends.cause(city, CityTrend.Cause.MIGRATION);
        this.state.growthQueue.add(new CityGrowth(cityId, 0, city.population, 0, city.tier));
        this.state.lastExpansionChoice = ColonyChoice.COLONY;
        if (expedition.autonomous) sim.frontierNotice(city.polityId,
                "「" + home.name + "」的" + expeditionName(expedition) + "一行 " + expedition.population
                        + " 人在（" + city.x + "，" + city.z + "）建起了「" + city.name + "」。" + expedition.reason);
        this.sim.missions.expeditionLanded(army.id, city);
        finishColony(army);
    }

    private void turnColonyBack(Army army, ColonyExpedition expedition) {
        if (!sim.trialFrontier && (expedition.returning || ownedHome(army) == null)) {
            finishColony(army);
            return;
        }
        if (expedition.returning) return;
        expedition.returning = true;
        if (sim.trialFrontier) {
            expedition.siteX = expedition.homeX;
            expedition.siteZ = expedition.homeZ;
        }
        expedition.waitMillis = 0;
        expedition.remainingSteps = expedition.voyage.isEmpty() ? expedition.radius
                : expedition.voyage.indexOf(new Point(army.x, army.z)) + 1;
        expedition.route = null;
        this.sim.missions.expeditionChanged(army.id);
    }

    private Point nextWithdrawalStep(Army army, ColonyExpedition expedition, City home) {
        turnColonyBack(army, expedition);
        City planned = withdrawalDestination(army, expedition);
        if (planned != null && army.x == planned.x && army.z == planned.z) return null;
        Point next = expedition.route == null ? null : expedition.route.peekFirst();
        if (planned != null && next != null && site.colonyEscapeStepOpen(army, next)
                && Homestead.safeAt(sim, next.x(), next.z())) return next;
        if (strandedSince.getOrDefault(expedition, -1L) == state.day) return null;

        List<City> destinations = state.cities.values().stream().filter(city -> canReceive(army, city))
                .sorted(Comparator.<City>comparingInt(city -> city == planned ? 0 : city == home ? 1 : 2)
                        .thenComparingLong(city -> SiteSelector.squaredDistance(army.x, army.z, city.x, city.z))
                        .thenComparingInt(city -> city.id)).toList();
        for (City city : destinations) {
            Point destination = new Point(city.x, city.z);
            long distance = SiteSelector.squaredDistance(army.x, army.z, city.x, city.z);
            int range = (int) Math.ceil(Math.sqrt(distance)) + expedition.radius;
            var access = site.refugeAccess(city, range, new Point(army.x, army.z), destination);
            if (!access.reaches(destination)) continue;
            var route = access.pathTo(destination);
            expedition.siteX = city.x;
            expedition.siteZ = city.z;
            expedition.route = new ArrayDeque<>(route);
            expedition.remainingSteps = route.size();
            army.marching = !route.isEmpty();
            strandedSince.remove(expedition);
            if (city != home && city != planned) {
                sim.frontierNotice(army.polityId, expeditionName(expedition) + "无法回到母城，正撤往「" + city.name + "」。");
            }
            return expedition.route.peekFirst();
        }
        expedition.route = null;
        if (expedition.remainingSteps > 0) {
            sim.frontierNotice(army.polityId, expeditionName(expedition) + "找不到可走的回城路，已在（"
                    + army.x + "，" + army.z + "）停留，队伍和随行粮仍在。后续会继续找路。");
        }
        expedition.remainingSteps = 0;
        army.marching = false;
        strandedSince.put(expedition, state.day);
        return null;
    }

    private City withdrawalDestination(Army army, ColonyExpedition expedition) {
        for (City city : state.cities.values()) {
            if (city.x == expedition.siteX && city.z == expedition.siteZ && canReceive(army, city)) return city;
        }
        return null;
    }

    private boolean canReceive(Army army, City city) {
        return city != null && city.polityId == army.polityId && !sim.relocating(city.id)
                && site.isSiteLegal(city.x, city.z) && Homestead.safeAt(sim, city.x, city.z)
                && !site.foreignProtected(army.polityId, city.x, city.z);
    }

    private void returnTo(Army army, ColonyExpedition expedition, City city) {
        if (expedition.residents.isEmpty() && !hasResidentIds(expedition.population)) {
            if (sim.trialFrontier) {
                army.marching = false;
            } else {
                finishColony(army);
            }
            return;
        }
        int previousPopulation = city.population;
        this.sim.roster.settleExpedition(city, expedition);
        if (expedition.autonomous || sim.trialFrontier && city.id != army.homeCityId) {
            sim.frontierNotice(army.polityId, expeditionName(expedition) + "带着乡亲到了「" + city.name + "」，已在城里安顿。");
        }
        this.state.cityTrends.expansion(city);
        if (expedition.autonomous || sim.trialFrontier && city.id != army.homeCityId) {
            this.state.cityTrends.cause(city, CityTrend.Cause.MIGRATION);
        }
        city.food = (int) Math.min((long) city.food + expedition.food, Integer.MAX_VALUE);
        city.troops += army.strength;
        String result = city.id == army.homeCityId ? "开拓队已返回母城，未建立城市"
                : "开拓队已在「" + city.name + "」安顿，未建立城市";
        this.sim.missions.expeditionFailed(army.id, result);
        finishColony(army);
        refreshAfterPopulationChange(city, previousPopulation);
    }

    private static String expeditionName(ColonyExpedition expedition) {
        return expedition.residents.isEmpty() ? "开拓队" : expedition.residents.getFirst().name;
    }

    private City ownedHome(Army army) {
        City home = this.state.cities.get(army.homeCityId);
        return home != null && home.polityId == army.polityId ? home : null;
    }

    private void finishColony(Army army) {
        strandedSince.remove(this.state.colonyExpeditions.remove(army.id));
        army.strength = 0;
        army.settling = false;
        army.marching = false;
        this.sim.missions.expeditionChanged(army.id);
    }

    boolean newColonyMustMature(City city) {
        return this.state.newColonies.contains(city.id)
                && this.state.day - city.foundedDay < expansionCooldown(city);
    }

    boolean canAllocateCity(int population) {
        return this.state.nextCityId != Integer.MAX_VALUE && hasResidentIds(population);
    }

    private boolean hasResidentIds(int population) {
        return (long) this.state.nextResidentId + population <= Integer.MAX_VALUE;
    }

    private String expansionBlocked(City city, int migrants, boolean playerOrdered) {
        Polity owner = state.polities.get(city.polityId);
        if (owner != null && owner.expansionPaused) return "王国已暂停外出建城，须先恢复开拓";
        if (!playerOrdered && !SimRules.allowsAutoExpand(city.policy)) {
            return "守城城策禁止分城";
        }
        if (city.population < SimRules.EXPAND_MIN_POPULATION) {
            return "人口至少需要 " + SimRules.EXPAND_MIN_POPULATION + "，当前 " + city.population;
        }
        long requiredFood = (long) (city.population - migrants) * SimRules.EXPAND_MIN_FOOD_DAYS
                + (long) migrants * SimRules.START_FOOD_DAYS;
        if (city.food < requiredFood) {
            if (playerOrdered) {
                int stock = Math.max(0, city.food);
                return "粮库至少需要 " + requiredFood + " 粮，库存 " + stock + "，还差 " + (requiredFood - stock) + " 粮";
            }
            return "粮库至少需要 " + requiredFood + "，当前 " + city.food;
        }
        Long last = this.state.lastExpandDay.get(city.id);
        if (last == null) {
            return null;
        }
        long remaining = expansionCooldown(city) - (this.state.day - last);
        return remaining > 0 ? "分城还需冷却 " + remaining + " 天" : null;
    }

    private int expansionCooldown(City city) {
        int cooldown = SimRules.expandCooldownDays(city.policy);
        Polity owner = this.state.polities.get(city.polityId);
        if (owner != null) {
            cooldown = SimRules.doctrineExpandCooldownDays(cooldown, owner.doctrine);
        }
        cooldown = SimRules.difficultyExpandCooldownDays(cooldown, this.state.diplomacy.difficulty);
        return sim.autonomousRealm() ? Math.ceilDiv(cooldown, AUTONOMOUS_COOLDOWN_DIVISOR) : cooldown;
    }

    static int migrantsFrom(City city) {
        int share = (int) ((long) city.population * SimRules.EXPAND_SHARE_PERCENT / 100);
        return Math.max(1, Math.min(share, city.population - 1));
    }

    private void foundExpansion(City mother, int x, int z, int migrants, ColonyChoice source) {
        this.sim.removeResidents(mother.id, migrants, "分城迁出");
        int newId = this.sim.foundCityInternal(mother.polityId, x, z, migrants,
                SimRules.cityName(config.seed(), this.state.nextCityId), false);
        City newCity = this.state.cities.get(newId);
        this.state.cityTrends.expansion(mother);
        this.state.cityTrends.expansion(newCity);
        this.state.growthQueue.add(new CityGrowth(newId, 0, newCity.population, 0, newCity.tier));
        this.state.lastExpandDay.put(mother.id, this.state.day);
        this.state.expandRequested.remove(mother.id);
        this.state.lastExpansionChoice = source;
    }

    private void refreshAfterPopulationChange(City city, int previousPopulation) {
        int previousTier = city.tier;
        city.tier = SimRules.tierForPopulation(city.population);
        city.walls = Math.min(city.walls, SimRules.wallsForTier(city.tier));
        if (!sim.usesPhysicalFood()) {
            city.food = (int) Math.min(city.food, (long) city.population * SimRules.FOOD_STORE_MAX_DAYS);
        }
        if (city.tier != previousTier) {
            this.state.growthQueue.add(new CityGrowth(city.id, previousPopulation, city.population,
                    previousTier, city.tier));
        }
        this.sim.roster.syncDuties(city);
        this.sim.recomputePolityTroops();
    }

    /**
     * 城数上限：{@code max(16, size² / 8192)}。1024 沙盘 = 128 座，256 测试盘 = 16 座。
     * 上限是为了让「自动分城」不会把整个棋盘铺满、也压住 tick 的耗时分母。
     */
    int maxCities() {
        return Math.max(16, (int) ((long) config.size() * config.size() / 8192L));
    }

public void orderExpand(SandboxSim sim, int cityId) { sim.requireCity(cityId); sim.state.expandRequested.add(cityId); }
}
