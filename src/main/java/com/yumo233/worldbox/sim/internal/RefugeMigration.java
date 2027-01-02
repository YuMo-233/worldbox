package com.yumo233.worldbox.sim.internal;

import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.worldbox.sim.CityTrend.Cause;
import com.yumo233.worldbox.sim.CivicBook;
import com.yumo233.worldbox.sim.CivicFood;
import com.yumo233.worldbox.sim.CivicJob;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.SimEvent;
import com.yumo233.worldbox.sim.SimEventKind;
import com.yumo233.worldbox.sim.SimHazardRules;
import com.yumo233.worldbox.sim.SimResidentDeath;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.TrialLifeState.RefugeJourney;
import com.yumo233.worldbox.sim.internal.SiteSelector.LandAccess;
import com.yumo233.worldbox.sim.internal.SiteSelector.Point;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** 试玩撤离。登记、粮仓和名册仍挂原城，只有安顿后才改城址或合并名册。 */
final class RefugeMigration {
    private static final int RECOVERY_DAYS = 12;
    private static final int NEAREST_CHECKS = 8;
    private static final int DAILY_ALTERNATIVE_CHECKS = 40;
    private static final int RESIDENTS_PER_HOME = com.yumo233.worldbox.sim.HousingCapacity.PER_HOME;
    private static final String TRAVEL_FAMINE = "迁居途中饥荒";

    private record Landing(int cityId, Point point) {}
    private record Farmland(Point point, long distance, double yield) {}
    private static final Comparator<Farmland> PREFERRED_FARMLAND = Comparator
            .comparing((Farmland site) -> site.yield() < 1.0)
            .thenComparingLong(Farmland::distance).thenComparingDouble(site -> -site.yield())
            .thenComparingInt(site -> site.point().z()).thenComparingInt(site -> site.point().x());

    private RefugeMigration() {}

    static boolean isTraveling(SandboxSim sim, int cityId) {
        return activeJourney(sim, cityId) != null;
    }

    static Point position(SandboxSim sim, int cityId) {
        var journey = activeJourney(sim, cityId);
        return journey == null ? null : new Point(journey.currentX(), journey.currentZ());
    }

    private static RefugeJourney activeJourney(SandboxSim sim, int cityId) {
        if (!sim.trialFrontier) return null;
        RefugeJourney journey = sim.life().refuge(cityId);
        City city = sim.city(cityId);
        return journey != null && city != null && city.polityId == journey.polityId() ? journey : null;
    }

    /** 先让赈济解决粮荒。产地持续缺粮且本地无法恢复时，才考虑整城出发。 */
    static void depart(SandboxSim sim, List<DayLedger.Harvest> harvests) {
        if (!sim.trialFrontier || sim.speed() <= 0) return;
        for (var harvest : harvests) {
            City city = harvest.city();
            if (isTraveling(sim, city.id) || sim.rosterSize(city.id) == 0 || mustHold(sim, city)
                    || sim.countArmiesFrom(city.id) > 0 || !needsRefuge(sim, harvest)
                    || !sim.civic().readyToRelocate(city.id) || waitingForFoodRelief(sim, city)) continue;
            Point current = new Point(city.x, city.z);
            Landing landing = findLanding(sim, city, current);
            if (landing == null) continue;
            sim.life().setRefuge(journey(city, landing, current));
            sim.nearby().invalidateResidentSample();
            sim.state.cityTrends.cause(city, Cause.MIGRATION);
            sim.frontierNotice(city.polityId, city.name + "缺粮或遭灾，居民已踏上撤离路线。");
        }
    }

    private static boolean waitingForFoodRelief(SandboxSim sim, City city) {
        if (city.food < CivicFood.dailyNeed(city) || ResidentMigration.disasterDamage(sim, city)) return false;
        var hunt = sim.civic().huntPursuit(city.id);
        return hunt != null && hunt.owner() == city.polityId && !hunt.recalled()
                || sim.civic().jobs().stream().anyMatch(job -> job.cityId == city.id && job.owner == city.polityId
                        && job.assigned() && (CivicBook.harvest(job) || job.urgent && job.kind == CivicJob.Kind.FARM));
    }

    private static boolean mustHold(SandboxSim sim, City city) {
        return city.policy == CityPolicy.DEFEND || sim.missions.floor(city) > 0;
    }

    private static boolean maySettleNewSite(SandboxSim sim, City city) {
        var owner = sim.polity(city.polityId);
        return owner != null && !owner.expansionPaused;
    }

    private static boolean needsRefuge(SandboxSim sim, DayLedger.Harvest harvest) {
        City city = harvest.city();
        if (ResidentMigration.disasterDamage(sim, city)) return true;
        if (harvest.foodBalance() >= 0 || recovering(sim, city)) return false;
        // 明知旧址无法耕种，就在还有路粮时撤离。
        if (!supportsFarms(sim, city, new Point(city.x, city.z), harvest.fertility())) return true;
        // 有田的城等两天的实际断粮证据，避免两次收成之间一缺粮就抛弃田地。
        var history = sim.state.cityTrends.history().getOrDefault(city.id, List.of());
        if (history.size() < 2) return false;
        var previous = history.getLast();
        var earlier = history.get(history.size() - 2);
        return previous.polityId() == city.polityId && earlier.polityId() == city.polityId
                && previous.value().day() == sim.day() - 1 && earlier.value().day() == sim.day() - 2
                && previous.value().food() < 0 && earlier.value().food() < 0;
    }

    private static boolean recovering(SandboxSim sim, City city) {
        long lastMove = sim.life().lastRelocationDay(city.id);
        return lastMove >= 0 && sim.day() - lastMove < RECOVERY_DAYS;
    }

    /** 每个已推进的模拟日最多走行军格数。路被截断时从当前位置重查。 */
    static void advance(SandboxSim sim) {
        if (!sim.trialFrontier || sim.speed() <= 0) return;
        for (RefugeJourney journey : sim.life().refuges().values()) {
            City city = sim.city(journey.cityId());
            if (city == null || city.polityId != journey.polityId()) {
                sim.life().removeRefuge(journey.cityId());
                sim.nearby().invalidateResidentSample();
                continue;
            }
            if (sim.rosterSize(city.id) > 0) advance(sim, city, journey);
        }
    }

    /** 出发和落户当日走城市粮账，仍在途的这一天只消耗随身库存。 */
    static void settleInTransit(SandboxSim sim) {
        if (!sim.trialFrontier || sim.speed() <= 0) return;
        for (RefugeJourney journey : sim.life().refuges().values()) {
            City city = sim.city(journey.cityId());
            if (city == null || city.polityId != journey.polityId()) continue;
            int population = sim.rosterSize(city.id);
            if (population == 0) continue;
            int needed = CivicFood.dailyNeed(city);
            city.food = Math.max(0, city.food) - needed;
            sim.state.cityTrends.harvest(city, 0, needed);
            if (city.food < 0) {
                sim.state.cityTrends.cause(city, Cause.FAMINE);
                city.happiness = SimRules.clampHappiness(city.happiness + SimRules.HAPPINESS_FAMINE_LOSS);
                loseHungryTravelers(sim, city, journey, population);
            }
            sim.state.cityTrends.settled(city);
        }
    }

    private static void loseHungryTravelers(SandboxSim sim, City city, RefugeJourney journey, int population) {
        long minimum = settlementPopulation(sim, city);
        int losses = (int) Math.min(population - minimum, Math.max(1, population / SimRules.FAMINE_DIVISOR));
        if (losses <= 0) return;
        for (var resident : sim.residentsOf(city.id).reversed()) {
            if (resident.duty != ResidentDuty.CITIZEN || sim.roster.protectsLivelihood(resident)
                    || sim.roster.removeResident(resident.id, SimResidentDeath.Cause.STARVATION) == null) continue;
            sim.emitChronicleEvent(SimEventKind.ENVIRONMENT_HAZARD, city.polityId, 0,
                    journey.currentX(), journey.currentZ(), SimEvent.KEY_ENVIRONMENT_HAZARD,
                    ChronicleText.names(city.name, resident.name, TRAVEL_FAMINE),
                    city.name, resident.name, TRAVEL_FAMINE);
            if (--losses == 0) break;
        }
    }

    private static long settlementPopulation(SandboxSim sim, City city) {
        int guards = Math.max(SimRules.MIN_HOME_GARRISON, Math.max(city.troops, sim.missions.floor(city)));
        return (long) guards + 2; // 王位和守军之外仍给安顿留一名居民。
    }

    private static void advance(SandboxSim sim, City city, RefugeJourney journey) {
        if (mustHold(sim, city)) return;
        Point current = new Point(journey.currentX(), journey.currentZ());
        City receiver = sim.city(journey.targetCityId());
        Point target = receiver == null ? new Point(journey.targetX(), journey.targetZ())
                : new Point(receiver.x, receiver.z);
        Landing landing = new Landing(journey.targetCityId(), target);
        List<Point> path = null;
        if (landingOpen(sim, city, landing)) {
            LandAccess access = sim.site.refugeAccess(city, radius(sim, city, current), current, target);
            if (access.reaches(target)) path = access.pathTo(target);
        }
        if (path == null || !provisionedLanding(sim, city, landing, path.size())) {
            LandAccess access = sim.site.refugeAccess(city, radius(sim, city, current), current, null);
            Landing alternative = findLanding(sim, city, access);
            if (alternative != null) {
                landing = alternative;
                path = access.pathTo(landing.point());
            }
            // 没有更有保障的落点时，仍走现存通路，避免受阻或旧档队伍困在途中。
            if (path == null) return;
        }
        if (path.size() <= sim.marchSpeed()) {
            arrive(sim, city, landing);
        } else {
            sim.life().setRefuge(journey(city, landing, path.get(sim.marchSpeed() - 1)));
            sim.nearby().invalidateResidentSample();
        }
    }

    private static RefugeJourney journey(City city, Landing landing, Point position) {
        return new RefugeJourney(city.id, city.polityId, landing.cityId(), landing.point().x(), landing.point().z(),
                position.x(), position.z());
    }

    private static int radius(SandboxSim sim, City city, Point current) {
        // 人口在途中改变时，搜索区仍覆盖已经走到的格子。
        int walked = (int) Math.ceil(Math.sqrt(SiteSelector.squaredDistance(city.x, city.z, current.x(), current.z())));
        return Math.max(walked, Math.min(sim.size(), Math.max(SiteSelector.expansionRadius(city),
                sim.settleMinDistance() * 2)));
    }

    private static Landing findLanding(SandboxSim sim, City city, Point current) {
        return findLanding(sim, city, sim.site.refugeAccess(city, radius(sim, city, current), current, null));
    }

    private static Landing findLanding(SandboxSim sim, City city, LandAccess access) {
        // 已有住处与余粮的同国城优先，按实际道路长度选最近的一座。
        Landing best = null;
        int steps = Integer.MAX_VALUE;
        for (City candidate : sim.cities()) {
            Point point = new Point(candidate.x, candidate.z);
            if (!access.reaches(point)) continue;
            int distance = access.pathTo(point).size();
            if (distance < steps && canReceive(sim, city, candidate, transitRations(sim, city, distance))) {
                best = new Landing(candidate.id, point);
                steps = distance;
            }
        }
        if (best != null || !maySettleNewSite(sim, city) || recovering(sim, city)
                || sim.rosterSize(city.id) < settlementPopulation(sim, city)) return best;
        // 抵达当天走城市日账，落户后还需留下播种储备。粮随原城号携带，不另建库存。
        long landingRations = newSiteRations(city);
        if (city.food < landingRations) return null;

        var candidates = new ArrayList<Farmland>();
        var otherJourneys = sim.life().refuges().values();
        long minimum = (long) Math.min(sim.settleMinDistance(), city.territoryRadius());
        for (int i = access.reachable().nextSetBit(0); i >= 0; i = access.reachable().nextSetBit(i + 1)) {
            Point point = access.pointAt(i);
            long distance = SiteSelector.squaredDistance(city.x, city.z, point.x(), point.z());
            if (distance < minimum * minimum || !sim.site.refugeLandingOpen(city, point)) continue;
            if (city.food < landingRations + transitRations(sim, city, access.stepsTo(i))) continue;
            boolean reserved = otherJourneys.stream().anyMatch(other -> other.cityId() != city.id
                    && other.targetCityId() == 0 && SiteSelector.squaredDistance(point.x(), point.z(),
                    other.targetX(), other.targetZ()) < (long) sim.settleMinDistance() * sim.settleMinDistance());
            if (reserved) continue;
            double yield = sim.foodYieldAt(point.x(), point.z());
            if (!Double.isFinite(yield) || SimRules.capacityFor(yield) < city.population) continue;
            candidates.add(new Farmland(point, distance, yield));
        }
        candidates.sort(PREFERRED_FARMLAND);
        if (sim.refugeHomestead == null && sim.homestead == null) {
            return firstSuitable(sim, city, candidates);
        }
        int nearest = Math.min(NEAREST_CHECKS, candidates.size());
        Landing nearby = firstSuitable(sim, city, candidates.subList(0, nearest));
        if (nearby != null || nearest == candidates.size()) return nearby;

        // 实地布局试算较重。每天检查一批较远候选，免得每次都停在同一批坏地。
        int remaining = candidates.size() - nearest;
        int batches = Math.ceilDiv(remaining, DAILY_ALTERNATIVE_CHECKS);
        int start = nearest + Math.floorMod(sim.day(), batches) * DAILY_ALTERNATIVE_CHECKS;
        int end = Math.min(candidates.size(), start + DAILY_ALTERNATIVE_CHECKS);
        return firstSuitable(sim, city, candidates.subList(start, end));
    }

    private static Landing firstSuitable(SandboxSim sim, City city, List<Farmland> candidates) {
        for (Farmland candidate : candidates) {
            if (supportsFarms(sim, city, candidate.point(), candidate.yield())) {
                return new Landing(0, candidate.point());
            }
        }
        return null;
    }

    private static boolean supportsFarms(SandboxSim sim, City city, Point point, double yield) {
        if (sim.refugeHomestead != null) {
            return sim.refugeHomestead.suitable(city.id, point.x(), point.z(), city.population);
        }
        if (sim.homestead != null) return sim.homestead.suitable(point.x(), point.z(), city.population);
        return yield * sim.siteResourcesAt(point.x(), point.z()).foodMultiplier() * SimRules.FOOD_PER_CAPITA
                >= SimRules.FOOD_CONSUMPTION_PER_CAPITA * SimRules.foodConsumptionMultiplier(city.policy);
    }

    private static boolean provisionedLanding(SandboxSim sim, City city, Landing landing, int steps) {
        long travelFood = transitRations(sim, city, steps);
        if (landing.cityId() != 0) return canReceive(sim, city, sim.city(landing.cityId()), travelFood);
        return city.food >= newSiteRations(city) + travelFood;
    }

    private static long newSiteRations(City city) {
        return CivicFood.dailyNeed(city) + CityGrowth.seedReserve(city.population);
    }

    private static long transitRations(SandboxSim sim, City city, int steps) {
        // 启程当天的口粮已经扣除，抵达当天由落脚地支付。
        return (long) Math.max(0, Math.ceilDiv(steps, sim.marchSpeed()) - 1) * CivicFood.dailyNeed(city);
    }

    private static boolean landingOpen(SandboxSim sim, City city, Landing landing) {
        Point point = landing.point();
        if (landing.cityId() != 0) return canReceive(sim, city, sim.city(landing.cityId()), 0);
        if (!maySettleNewSite(sim, city) || !sim.site.refugeLandingOpen(city, point)) return false;
        double yield = sim.foodYieldAt(point.x(), point.z());
        return Double.isFinite(yield) && SimRules.capacityFor(yield) >= city.population
                && supportsFarms(sim, city, point, yield);
    }

    private static boolean canReceive(SandboxSim sim, City from, City to, long transitRations) {
        if (to == null || to.id == from.id || to.polityId != from.polityId || isTraveling(sim, to.id)
                || sim.rosterSize(to.id) == 0
                || sim.site.foreignProtected(to.polityId, to.x, to.z) || ResidentMigration.disasterDamage(sim, to)
                || !Homestead.safeAt(sim, to.x, to.z)) return false;
        long population = (long) from.population + to.population;
        long carriedOnArrival = Math.max(0, from.food) - transitRations;
        if (population > SimRules.capacityFor(sim.foodYieldAt(to.x, to.z))
                || carriedOnArrival < 0 || to.food + carriedOnArrival < CityGrowth.seedReserve((int) population)
                || to.food < CivicFood.dailyNeed(to)) return false;
        if (sim.life().hasHousingSurvey(to.id)
                && population > (long) sim.life().completedHomes(to.id) * RESIDENTS_PER_HOME) return false;
        return sim.countArmiesFrom(from.id) == 0 && fitsInventory(from, to);
    }

    private static boolean fitsInventory(City from, City to) {
        return (long) to.food + Math.max(0, from.food) <= Integer.MAX_VALUE
                && (long) to.wood + from.wood <= Integer.MAX_VALUE
                && (long) to.stone + from.stone <= Integer.MAX_VALUE
                && (long) to.coal + from.coal <= Integer.MAX_VALUE
                && (long) to.iron + from.iron <= Integer.MAX_VALUE
                && (long) to.diamond + from.diamond <= Integer.MAX_VALUE;
    }

    private static void arrive(SandboxSim sim, City city, Landing landing) {
        City receiver = sim.city(landing.cityId());
        String origin = city.name;
        int travelers = sim.rosterSize(city.id);
        if (receiver == null) {
            origin += "旧址";
            city.x = landing.point().x();
            city.z = landing.point().z();
            city.pass = SimRules.isPassTile(sim.config.terrain(), city.x, city.z);
            city.walls = 0;
            sim.civic().extraFields(city.id, 0);
            sim.life().clearHousingSurvey(city.id);
            receiver = city;
        } else {
            merge(sim, city, receiver);
        }
        sim.life().removeRefuge(city.id);
        sim.life().setLastRelocationDay(receiver.id, sim.day());
        sim.state.cityTrends.loss(receiver, Cause.MIGRATION);
        sim.nearby().invalidateResidentSample();
        sim.emitChronicleEvent(SimEventKind.RESIDENT_RELOCATED, city.polityId, 0, receiver.x, receiver.z,
                SimEvent.KEY_RESIDENT_RELOCATED, ChronicleText.names(origin, receiver.name),
                origin, receiver.name, travelers);
        sim.frontierNotice(city.polityId, origin + "的居民已在" + receiver.name + "安顿。");
    }

    private static void merge(SandboxSim sim, City from, City to) {
        var owner = sim.polity(from.polityId);
        sim.roster.transferRefuge(from.id, to.id);
        sim.state.royalSuccession.refugeMerged(sim, owner, from, to);
        to.food += Math.max(0, from.food);
        to.wood += from.wood;
        to.stone += from.stone;
        to.coal += from.coal;
        to.iron += from.iron;
        to.diamond += from.diamond;
        to.hasSavedMaterials = true;
        to.tech = Math.max(to.tech, from.tech);
        to.tributeDelta = (int) Math.clamp((long) to.tributeDelta + from.tributeDelta,
                Integer.MIN_VALUE, Integer.MAX_VALUE);
        sim.addManpowerDebt(to.id, sim.manpowerDebtOf(from.id));
        owner.cityIds.remove(from.id);
        sim.civic().retireCity(from.id, "原城已合并，矿场停工。");
        sim.state.cities.remove(from.id);
        sim.state.residentsByCity.remove(from.id);
        sim.state.lastExpandDay.remove(from.id);
        sim.state.expandRequested.remove(from.id);
        sim.state.newColonies.remove(from.id);
        sim.state.manpowerDebt.remove(from.id);
        sim.state.growthQueue.removeIf(change -> change.cityId() == from.id);
        sim.deliveries.remove(from.id);
        sim.life().removeCity(from.id);
    }
}
