package com.yumo233.worldbox.sim.internal;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CivicFood;
import com.yumo233.worldbox.sim.Creature;
import com.yumo233.worldbox.sim.CreatureSpecies;
import com.yumo233.worldbox.sim.CreatureState;
import com.yumo233.worldbox.sim.HuntPursuit;
import com.yumo233.worldbox.sim.Resident;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.ResidentJob;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHazardRules;
import com.yumo233.worldbox.sim.SimRules;

/** 驯养、饲喂和淘汰只作用于模拟名册里的羊。 */
final class SheepHusbandry {
    static final double KEEP_RADIUS = 12;
    private static final double TAME_RADIUS = 16;
    private static final double HANDLE_RADIUS = 8;
    private static final int CITY_HERD_CAP = 8;
    private static final int BREEDING_STOCK = 3;
    private static final int MATURITY = 6;
    private static final int SEASON_LENGTH = SimRules.DAYS_PER_YEAR / 4;

    private final SandboxSim sim;
    private final CreatureLedger ledger;
    private final WildlifeEcology ecology;
    private final long day;
    private final int season;
    private final Set<Integer> busy = new HashSet<>();
    private final Set<Integer> pursued = new HashSet<>();

    private record Keeper(Resident resident, double x, double feet, double z) {}

    SheepHusbandry(SandboxSim sim, CreatureLedger ledger, WildlifeEcology ecology, long day) {
        this.sim = sim;
        this.ledger = ledger;
        this.ecology = ecology;
        this.day = day;
        this.season = Math.floorMod(day, SimRules.DAYS_PER_YEAR) / SEASON_LENGTH;
    }

    void settle() {
        if (day <= 0 || sim.cities().isEmpty()) return;
        var animals = ledger.all();
        Map<City, List<Creature>> herds = new LinkedHashMap<>();
        for (Creature sheep : animals) {
            if (sheep.species != CreatureSpecies.SHEEP || sheep.isDead() || sheep.herdCityId == 0) continue;
            City city = sim.city(sheep.herdCityId);
            if (city == null) sheep.herdCityId = 0;
            else herds.computeIfAbsent(city, ignored -> new ArrayList<>()).add(sheep);
        }
        for (City city : sim.cities()) {
            var pursuit = sim.civic().huntPursuit(city.id);
            if (pursuit != null) {
                busy.add(pursuit.worker());
                pursued.add(pursuit.prey());
            }
            var cargo = sim.civic().huntCargo(city.id);
            if (cargo != null) busy.add(cargo.worker());
            var fishing = sim.civic().fishingOrder(city.id);
            if (fishing != null) busy.add(fishing.worker());
            var waiting = sim.civic().sites.waiting(city.id);
            if (waiting != null && waiting.owner == city.polityId && !waiting.delivered) {
                busy.add(waiting.worker);
                pursued.add(waiting.prey);
            }
        }

        var population = WildlifeEcology.indexPopulation(animals);
        for (var entry : herds.entrySet()) {
            City city = entry.getKey();
            List<Creature> herd = entry.getValue();
            List<Creature> parents = feed(city, herd, population);
            if (!sim.relocating(city.id)) {
                breed(city, herd, parents, population);
                harvest(city, herd, parents);
            }
        }

        Set<Integer> tamedToday = new HashSet<>();
        for (Creature sheep : animals) {
            if (sheep.species != CreatureSpecies.SHEEP || sheep.isDead() || sheep.herdCityId != 0
                    || sheep.state == CreatureState.FLEE || pursued.contains(sheep.id) || !adult(sheep)
                    || !safe(sheep.x, sheep.z)) continue;
            City city = sim.nearestCity(sheep.x - 0.5, sheep.z - 0.5, TAME_RADIUS);
            if (city == null || sim.relocating(city.id) || tamedToday.contains(city.id) || !surplus(city)) continue;
            var herd = herds.computeIfAbsent(city, ignored -> new ArrayList<>());
            if (herd.size() >= CITY_HERD_CAP || keeper(city, sheep, false) == null) continue;
            city.food--;
            sheep.herdCityId = city.id;
            herd.add(sheep);
            tamedToday.add(city.id);
        }
    }

    private List<Creature> feed(City city, List<Creature> herd, EcologyGrid<Creature> population) {
        List<Creature> parents = new ArrayList<>();
        for (Creature sheep : herd) {
            if (!safe(sheep.x, sheep.z)) continue;
            int capacity = ecology.pasture((int) Math.floor(sheep.x), (int) Math.floor(sheep.z));
            double radius = SimRules.CREATURE_SIGHT_RADIUS;
            for (Creature grazer : population.candidates(sheep.x, sheep.z, radius)) {
                if (grazer.species == CreatureSpecies.SHEEP && !grazer.isDead()
                        && within(grazer.x, grazer.z, sheep.x, sheep.z, radius)) capacity--;
            }
            boolean fed = capacity >= 0;
            if (!fed && surplus(city) && atHome(city, sheep) && !sim.relocating(city.id)) {
                city.food--;
                fed = true;
            }
            if (!ledger.combatProtected(sim, sheep)) {
                float change = fed ? 0.5f : season == 3 ? -1.0f : -0.5f;
                ledger.setHealth(sheep, Math.max(0, Math.min(sheep.species.maxHealth(), sheep.health + change)));
                if (sheep.isDead() && ledger.remove(sheep.id, "worldbox.log.cause.starvation")) {
                    sim.emitCreatureKilled(sheep, "worldbox.log.cause.starvation", sheep.x, sheep.z);
                }
            }
            if (fed && adult(sheep) && atHome(city, sheep) && !pursued.contains(sheep.id)) parents.add(sheep);
        }
        herd.removeIf(Creature::isDead);
        return parents;
    }

    private void breed(City city, List<Creature> herd, List<Creature> parents, EcologyGrid<Creature> population) {
        if (season >= 2 || day % (season == 0 ? 4 : 8) != 0 || herd.size() >= CITY_HERD_CAP
                || ledger.countOf(CreatureSpecies.SHEEP.key()) >= ledger.speciesCap(CreatureSpecies.SHEEP)) return;
        for (int i = 0; i < parents.size(); i++) {
            Creature first = parents.get(i);
            for (int j = i + 1; j < parents.size(); j++) {
                Creature second = parents.get(j);
                if (!within(first.x, first.z, second.x, second.z, HANDLE_RADIUS)) continue;
                Creature lamb = ecology.spawn(first.species, first.x, first.z, first.id, false, population);
                if (lamb != null) {
                    lamb.herdCityId = city.id;
                    herd.add(lamb);
                    sim.beasts.emitCreatureSpawned(lamb, 1);
                    return;
                }
            }
        }
    }

    private void harvest(City city, List<Creature> herd, List<Creature> parents) {
        int interval = season == 2 ? 3 : season == 1 ? 6 : 0;
        if (interval == 0 || day % interval != 0 || parents.size() <= BREEDING_STOCK
                || city.food >= (long) city.population * SimRules.FOOD_STORE_MAX_DAYS
                || city.food == Integer.MAX_VALUE) return;
        var town = sim.civic().town(city.id);
        if (town != null && town.owner == city.polityId && town.stopHunt) return;
        boolean physical = sim.usesPhysicalFood();
        if (physical && (sim.civic().huntPursuit(city.id) != null || sim.civic().huntCargo(city.id) != null
                || sim.civic().fishingOrder(city.id) != null)) return;
        for (Creature sheep : parents) {
            if (!physical && ledger.combatProtected(sim, sheep)) continue;
            Keeper keeper = keeper(city, sheep, physical);
            if (keeper == null) continue;
            if (physical) {
                // 沿用实地猎获：原居民实际抵达并取得猎获，再按现有规则送入仓库。
                long deadline = (day + 3) * SimControl.TRIAL_DAY_TICKS;
                sim.civic().putHuntPursuit(new HuntPursuit(city.id, city.polityId, keeper.resident().id, sheep.id,
                        deadline, false, false, true, keeper.x(), keeper.feet(), keeper.z()));
                busy.add(keeper.resident().id);
                pursued.add(sheep.id);
            } else if (ledger.remove(sheep.id, "worldbox.log.cause.hunted")) {
                ledger.setHealth(sheep, 0);
                herd.remove(sheep);
                sim.emitCreatureKilled(sheep, "worldbox.log.cause.hunted", sheep.x, sheep.z);
                city.food = Math.max(0, city.food) + 1;
            }
            return;
        }
    }

    private Keeper keeper(City city, Creature sheep, boolean physicalHarvest) {
        for (Resident resident : sim.residentsOf(city.id)) {
            if (resident.hazardHealth <= 0 || resident.duty != ResidentDuty.CITIZEN || resident.childAt(day)
                    || resident.job == ResidentJob.CHILD || resident.job == ResidentJob.WARRIOR
                    || busy.contains(resident.id) || sim.civic().worker(resident.id) != null) continue;
            double x = sim.nearby().residentX(city, resident), z = sim.nearby().residentZ(city, resident);
            if (!within(x, z, sheep.x, sheep.z, HANDLE_RADIUS) || !safe(x, z)) continue;
            double feet = sim.nearby().residentFeet(resident);
            if (physicalHarvest && !Double.isFinite(feet)) {
                if (sim.nearby().hasResident(resident.id)) continue;
                feet = sim.config.terrain().surfaceFeet((int) Math.floor(x), (int) Math.floor(z));
                if (!Double.isFinite(feet)) continue;
            }
            return new Keeper(resident, x, feet, z);
        }
        return null;
    }

    private boolean adult(Creature sheep) {
        return day - sheep.bornDay >= MATURITY && sheep.health >= sheep.species.maxHealth() * 0.75f;
    }

    private static boolean surplus(City city) {
        return city.food > Math.max(0, CivicFood.dailyNeed(city));
    }

    private static boolean atHome(City city, Creature sheep) {
        return within(sheep.x, sheep.z, city.x + 0.5, city.z + 0.5, TAME_RADIUS);
    }

    private boolean safe(double x, double z) {
        int bx = (int) Math.floor(x), bz = (int) Math.floor(z);
        return bx >= sim.worldMinBlock() && bx < sim.worldMaxBlock() && bz >= sim.worldMinBlock()
                && bz < sim.worldMaxBlock() && sim.config.terrain().isSettleable(bx, bz)
                && sim.hazard.hazardAt(bx, bz) == SimHazardRules.Kind.SAFE;
    }

    private static boolean within(double x, double z, double tx, double tz, double radius) {
        return (x - tx) * (x - tx) + (z - tz) * (z - tz) <= radius * radius;
    }
}
