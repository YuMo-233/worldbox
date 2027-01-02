package com.yumo233.worldbox.sim.internal;

import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CityTrend.Cause;
import com.yumo233.worldbox.sim.HousingCapacity;
import com.yumo233.worldbox.sim.Polity;
import com.yumo233.worldbox.sim.Resident;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.SimEvent;
import com.yumo233.worldbox.sim.SimEventKind;
import com.yumo233.worldbox.sim.SimRules;

import java.util.Comparator;
import java.util.List;

/** 试炼中因治理承压而改组辖地，或由真实迁入者重开衰亡王国的旧城。 */
final class KingdomContinuity {
    private static final int REVIEW_PERIOD = SimRules.AI_DIPLOMACY_PERIOD;
    private static final int ESTABLISHED_DAYS = 6 * REVIEW_PERIOD;
    private static final int MIN_LOCAL_POPULATION = 24;
    private static final int MIN_DONOR_POPULATION = 2 * MIN_LOCAL_POPULATION;
    private static final int RESETTLERS = 6;
    private static final int SETTLER_RATION_DAYS = 6;

    private KingdomContinuity() {}

    static boolean enabled(SandboxSim sim) {
        return sim.autonomousRealm() && sim.state.playerPolities.size() <= 1;
    }

    static void settle(SandboxSim sim) {
        if (!enabled(sim) || sim.day() < ESTABLISHED_DAYS || sim.day() % REVIEW_PERIOD != 0) return;
        if (!resettle(sim)) split(sim);
    }

    private static void split(SandboxSim sim) {
        for (Polity parent : sim.state.polities.values()) {
            City capital = sim.city(parent.capitalCityId);
            if (capital == null || capital.population <= 0 || capital.polityId != parent.id
                    || parent.vassalOf != 0 || parent.cityIds.size() < 2 || sim.isAtWar(parent.id)
                    || sim.relocating(capital.id) || sim.state.colonyTargets.containsKey(parent.id)) continue;
            boolean vacancy = sim.roster.residentsOf(capital.id).stream()
                    .noneMatch(resident -> resident.duty == ResidentDuty.KING);
            City seat = parent.cityIds.stream().map(sim::city)
                    .filter(city -> city != null && city.id != capital.id && city.polityId == parent.id)
                    .filter(city -> wantsLocalRule(sim, city, capital, vacancy))
                    .min(Comparator.comparingInt((City city) -> city.happiness).thenComparingInt(city -> city.id))
                    .orElse(null);
            if (seat == null) continue;

            // 人与驻军仍住原城，城籍、设施和在途货物随城归属一并保留。
            int id = sim.foundPolity(seat.name + "王国", parent.colorArgb ^ 0x00303030);
            Polity successor = sim.polity(id);
            parent.cityIds.remove(seat.id);
            successor.cityIds.add(seat.id);
            successor.capitalCityId = seat.id;
            seat.polityId = id;
            sim.civic().transferCity(seat, parent.id);
            sim.startTruceBetween(parent.id, id);
            sim.recomputePolityTroops();
            String reason = vacancy ? "都城王位空缺，远城民心承压" : "远城治理不便，地方民心低落";
            sim.emitChronicleEvent(SimEventKind.KINGDOM_SPLIT, id, parent.id, seat.x, seat.z,
                    SimEvent.KEY_KINGDOM_SPLIT, successor.name + "从" + parent.name + "和平分立。" + reason + "。",
                    successor.name, parent.name, seat.name);
            return;
        }
    }

    private static boolean wantsLocalRule(SandboxSim sim, City city, City capital, boolean vacancy) {
        long administrativeReach = 3L * sim.settleMinDistance();
        int localContentment = Math.min(SandboxSim.HAPPINESS_START,
                SimRules.happinessCapFor(sim.foodYieldAt(city.x, city.z)));
        int localDiscontent = localContentment - city.happiness;
        return city.population >= MIN_LOCAL_POPULATION && sim.day() - city.foundedDay >= ESTABLISHED_DAYS
                && localDiscontent >= (vacancy ? 8 : 14)
                && (vacancy || capital.happiness - city.happiness >= 10)
                && city.food >= CityGrowth.seedReserve(city.population)
                && SiteSelector.squaredDistance(city.x, city.z, capital.x, capital.z)
                >= administrativeReach * administrativeReach
                && !sim.relocating(city.id) && Homestead.safeAt(sim, city.x, city.z)
                && !sim.state.expandRequested.contains(city.id)
                && militaryClear(sim, city);
    }

    private static boolean resettle(SandboxSim sim) {
        for (City ruin : sim.state.cities.values()) {
            Polity owner = sim.polity(ruin.polityId);
            double fertility = sim.foodYieldAt(ruin.x, ruin.z);
            int population = ruin.population;
            if (owner == null || owner.vassalOf != 0 || sim.isAtWar(owner.id)
                    || sim.rosterSize(ruin.id) != population || sim.relocating(ruin.id)
                    || !needsResettlement(sim, ruin, owner)
                    || !Homestead.safeAt(sim, ruin.x, ruin.z) || !militaryClear(sim, ruin)
                    || !Double.isFinite(fertility) || fertility <= 0
                    || SimRules.capacityFor(fertility) < population + RESETTLERS
                    || !roomForSettlers(sim, ruin)) continue;

            long localRange = Math.min((long) sim.size(), 3L * sim.settleMinDistance());
            var donors = sim.state.cities.values().stream()
                    .filter(city -> city.population >= MIN_DONOR_POPULATION && !sim.relocating(city.id))
                    .filter(city -> SiteSelector.squaredDistance(city.x, city.z, ruin.x, ruin.z)
                            <= localRange * localRange)
                    .sorted(Comparator.comparingLong((City city) ->
                            SiteSelector.squaredDistance(city.x, city.z, ruin.x, ruin.z))
                            .thenComparingInt(city -> city.id)).toList();
            for (City donor : donors) {
                if (sendSettlers(sim, donor, ruin, owner)) return true;
            }
        }
        return false;
    }

    private static boolean needsResettlement(SandboxSim sim, City city, Polity owner) {
        return city.population == 0 || sim.usesPhysicalFood() && city.population == 1 && city.food < 0
                && owner.cityIds.size() == 1 && owner.cityIds.contains(city.id);
    }

    private static boolean roomForSettlers(SandboxSim sim, City ruin) {
        int population = ruin.population + RESETTLERS;
        if (ruin.population > 0 && TrialHousing.surveyed(sim, ruin)
                && TrialHousing.capacity(sim, ruin) < population) return false;
        if (sim.refugeHomestead != null) {
            return sim.refugeHomestead.suitable(ruin.id, ruin.x, ruin.z, population);
        }
        return sim.homestead == null || sim.homestead.suitable(ruin.x, ruin.z, population);
    }

    private static boolean sendSettlers(SandboxSim sim, City donor, City ruin, Polity owner) {
        int supply = RESETTLERS * SETTLER_RATION_DAYS;
        if (sim.isAtWar(donor.polityId) || donor.food - (long) supply < CityGrowth.seedReserve(donor.population)
                || !Homestead.safeAt(sim, donor.x, donor.z)) return false;
        boolean needsLand = sim.life().hasHousingSurvey(donor.id)
                && donor.population > (long) HousingCapacity.PER_HOME * sim.life().completedHomes(donor.id);
        if (!needsLand && donor.population < SimRules.capacityFor(sim.foodYieldAt(donor.x, donor.z)) * 0.8d) {
            return false;
        }
        List<Resident> settlers = sim.roster.expeditionPassengers(donor.id, RESETTLERS, 0);
        if (settlers.isEmpty() || settlers.stream().anyMatch(resident -> sim.nearby().hasResident(resident.id))) {
            return false;
        }
        var route = sim.site.grainRoute(donor.polityId, owner.id, new SiteSelector.Point(donor.x, donor.z),
                new SiteSelector.Point(ruin.x, ruin.z));
        if (route == null) return false;

        boolean vacant = ruin.population == 0;
        sim.roster.departExpedition(donor.id, settlers);
        ruin.tier = SimRules.tierForPopulation(ruin.population + settlers.size());
        sim.roster.settlePassengers(ruin, settlers);
        donor.food -= supply;
        ruin.food = vacant ? supply : Math.max(0, ruin.food) + supply;
        ruin.happiness = Math.min(donor.happiness, SimRules.happinessCapFor(sim.foodYieldAt(ruin.x, ruin.z)));
        sim.life().setLastRelocationDay(ruin.id, sim.day());
        sim.state.cityTrends.loss(donor, Cause.MIGRATION);
        sim.state.cityTrends.loss(ruin, Cause.MIGRATION);
        if (vacant) {
            sim.emitChronicleEvent(SimEventKind.RUIN_RESETTLED, owner.id, donor.polityId, ruin.x, ruin.z,
                    SimEvent.KEY_RUIN_RESETTLED, donor.name + "的居民在" + ruin.name + "旧址复居，恢复了" + owner.name + "。",
                    donor.name, settlers.size(), ruin.name, owner.name);
        } else {
            sim.emitChronicleEvent(SimEventKind.RESIDENT_RELOCATED, owner.id, donor.polityId, ruin.x, ruin.z,
                    SimEvent.KEY_RESIDENT_RELOCATED, ChronicleText.names(donor.name, ruin.name),
                    donor.name, ruin.name, settlers.size());
        }
        return true;
    }

    private static boolean militaryClear(SandboxSim sim, City city) {
        return sim.state.armies.values().stream().noneMatch(army -> army.homeCityId == city.id
                || army.targetCityId == city.id)
                && sim.state.pendingAttacks.values().stream().noneMatch(order -> order.targetCityId() == city.id);
    }
}
