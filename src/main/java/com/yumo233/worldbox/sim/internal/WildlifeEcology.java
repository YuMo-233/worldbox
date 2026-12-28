package com.yumo233.worldbox.sim.internal;

import java.util.ArrayList;
import java.util.List;

import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.Creature;
import com.yumo233.worldbox.sim.CreatureSpecies;
import com.yumo233.worldbox.sim.SimHazardRules;
import com.yumo233.worldbox.sim.SimRules;

/** 一日内的种群结算。跨日只依赖名册里已有的生命值、出生日和位置。 */
final class WildlifeEcology {
    private static final int PURPOSE_NEST = 51;
    private static final int SITE_ATTEMPTS = 8;
    private static final double PATCH = SimRules.CREATURE_SIGHT_RADIUS;
    private static final double RANGE = 3 * PATCH;

    private final SandboxSim sim;
    private final CreatureLedger ledger;
    private final long day;
    private final boolean winter;

    WildlifeEcology(SandboxSim sim, CreatureLedger ledger, long day) {
        this.sim = sim;
        this.ledger = ledger;
        this.day = day;
        this.winter = Math.floorMod(day, SimRules.DAYS_PER_YEAR) >= 3 * SimRules.DAYS_PER_YEAR / 4;
    }

    void survive() {
        List<Creature> animals = ledger.all();
        for (Creature c : animals) {
            if (!c.species.residentBeast()) {
                continue;
            }
            int x = (int) Math.floor(c.x);
            int z = (int) Math.floor(c.z);
            SimHazardRules.Kind hazard = sim.hazard.hazardAt(x, z);
            String cause = "worldbox.log.cause.starvation";
            if (hazard != SimHazardRules.Kind.SAFE) {
                c.health = SimRules.applyHit(c.health, SimHazardRules.hitDamage(hazard));
                cause = hazard.label();
            } else if (c.species.eatsCrops()) {
                // 灾害投放的蝗群即使有粮也会衰退。老存档里蝗虫的出生日可能恒为 0。
                City city = sim.nearestCity(c.x, c.z, SimRules.CREATURE_LOCUST_EAT_RADIUS);
                boolean fed = city != null && city.food > 0;
                c.health = SimRules.applyHit(c.health, fed && !winter ? 0.25f : 1.0f);
                cause = "worldbox.log.cause.swarm_end";
            } else if (!c.species.prey().isEmpty()) {
                // 失去附近猎物后逐渐挨饿，成功捕食才回血。
                if (!hasPrey(c.species, c.x, c.z, animals)) {
                    c.health = SimRules.applyHit(c.health, winter ? 1.0f : 0.5f);
                }
            } else {
                int grass = pasture(x, z);
                if (grass == 0 || crowded(c.species, c.x, c.z, animals, grass + 1)) {
                    c.health = SimRules.applyHit(c.health, 0.5f);
                } else if (c.health > 0) {
                    c.health = Math.min(c.species.maxHealth(), c.health + 0.5f);
                }
            }
            if (c.isDead() && ledger.remove(c.id, cause)) {
                sim.emitCreatureKilled(c, cause, c.x, c.z);
            }
        }
    }

    void repopulate(CreatureSpecies species, int budget, int share) {
        int count = ledger.countOf(species.key());
        if (count >= share || (winter && count >= 2)) {
            return;
        }
        List<Creature> animals = ledger.all();
        List<Creature> parents = new ArrayList<>();
        List<Creature> targets = new ArrayList<>();
        int maturity = species == CreatureSpecies.RAT ? 2 : species.hostile() ? 6 : 3;
        for (Creature c : animals) {
            if (species.prey().contains(c.species.key()) && !c.isDead()) {
                targets.add(c);
            }
            if (c.species == species && day - c.bornDay >= maturity
                    && c.health >= species.maxHealth() * 0.75f) {
                parents.add(c);
            }
        }
        if (!species.prey().isEmpty()) {
            // 猎物足够时最多每两头猎物供养一头捕食者，稀少时允许一对先驱迁入。
            share = Math.min(share, targets.isEmpty() ? 0 : Math.max(2, targets.size() / 2));
        }
        int limit = Math.min(budget, share - count);
        if (limit <= 0) {
            return;
        }
        // 每对每天至多产一头，按日轮换起点。新生个体只计入密度，不进入当天亲本池。
        if (!parents.isEmpty()) {
            java.util.Collections.rotate(parents, Math.floorMod(day, parents.size()));
        }
        List<Creature> population = new ArrayList<>(animals);
        Creature first = null;
        int born = 0;
        for (int i = 0; i < parents.size() && born < limit; i++) {
            Creature a = parents.get(i);
            for (int j = i + 1; j < parents.size(); j++) {
                Creature b = parents.get(j);
                if (!near(b, a.x, a.z, 2 * PATCH)) {
                    continue;
                }
                Creature child = spawn(species, a.x, a.z, a.id, false, population);
                if (child != null) {
                    population.add(child);
                    parents.remove(j);
                    if (first == null) first = child;
                    born++;
                }
                break;
            }
        }
        // 猎物充裕时，邻近的捕食者也会追随猎物迁来。孤立的兽群每隔一段时间可补一头。
        int founding = species.prey().isEmpty() ? 2 : Math.min(8, share);
        int migrants = Math.min(founding - count - born, limit - born);
        if (migrants <= 0 && born == 0 && day % 12 == 0) {
            migrants = 1;
        }
        if (migrants > 0) {
            List<City> cities = List.copyOf(sim.cities());
            for (int i = 0; i < migrants; i++) {
                City city = cities.isEmpty() ? null : cities.get(Math.floorMod(day, cities.size()));
                double x = city == null ? sim.size() / 2.0 : city.x;
                double z = city == null ? sim.size() / 2.0 : city.z;
                if (!targets.isEmpty()) {
                    Creature target = targets.get(Math.floorMod(day + i, targets.size()));
                    x = target.x;
                    z = target.z;
                }
                Creature migrant = spawn(species, x, z, i, true, population);
                if (migrant != null) {
                    population.add(migrant);
                    if (first == null) first = migrant;
                    born++;
                }
            }
        }
        if (first != null) {
            sim.beasts.emitCreatureSpawned(first, born);
        }
    }

    private Creature spawn(CreatureSpecies species, double cx, double cz, int index, boolean migrant,
                           List<Creature> animals) {
        int salt = species.key().hashCode() * 31 + index;
        for (int attempt = 0; attempt < SITE_ATTEMPTS; attempt++) {
            int seq = (int) day * (SITE_ATTEMPTS * 2) + attempt * 2;
            double angle = SimRandom.unit(sim.seed(), salt, PURPOSE_NEST, seq) * Math.PI * 2;
            double roll = SimRandom.unit(sim.seed(), salt, PURPOSE_NEST, seq + 1);
            double radius = migrant ? SimRules.CREATURE_SPAWN_RING_MIN + roll
                    * (SimRules.CREATURE_SPAWN_RING_MAX - SimRules.CREATURE_SPAWN_RING_MIN) : 1 + roll * 3;
            double x = cx + Math.cos(angle) * radius;
            double z = cz + Math.sin(angle) * radius;
            int bx = (int) Math.floor(x);
            int bz = (int) Math.floor(z);
            if (bx < sim.worldMinBlock() || bz < sim.worldMinBlock()
                    || bx >= sim.worldMaxBlock() || bz >= sim.worldMaxBlock()) {
                continue;
            }
            int capacity = pasture(bx, bz);
            if (capacity == 0 || crowded(species, x, z, animals, capacity)) {
                continue;
            }
            if (!species.prey().isEmpty() && !hasPrey(species, x, z, animals)) {
                continue;
            }
            if (sim.hazard.hazardAt(bx, bz) == SimHazardRules.Kind.SAFE) {
                return ledger.add(species, x, z, day);
            }
        }
        return null;
    }

    private int pasture(int x, int z) {
        if (!sim.config.terrain().isSettleable(x, z)) {
            return 0;
        }
        double yield = sim.foodYieldAt(x, z);
        return (int) Math.floor(Math.max(0, yield) * (winter ? 6 : 12));
    }

    private static boolean crowded(CreatureSpecies species, double x, double z,
                                   List<Creature> animals, int capacity) {
        for (Creature c : animals) {
            if (c.species == species && !c.isDead() && near(c, x, z, PATCH) && --capacity <= 0) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasPrey(CreatureSpecies species, double x, double z, List<Creature> animals) {
        for (Creature c : animals) {
            if (!c.isDead() && species.prey().contains(c.species.key()) && near(c, x, z, RANGE)) {
                return true;
            }
        }
        return false;
    }

    private static boolean near(Creature c, double x, double z, double radius) {
        double dx = c.x - x;
        double dz = c.z - z;
        return dx * dx + dz * dz <= radius * radius;
    }
}
