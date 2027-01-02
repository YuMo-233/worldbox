package com.yumo233.worldbox.sim.internal;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.Creature;
import com.yumo233.worldbox.sim.CreatureSpecies;
import com.yumo233.worldbox.sim.CreatureState;
import com.yumo233.worldbox.sim.SimHazardRules;
import com.yumo233.worldbox.sim.SimRules;

/** 一日内的种群结算。跨日只依赖名册里已有的生命值、出生日和位置。 */
final class WildlifeEcology {
    private static final int PURPOSE_NEST = 51;
    private static final int SITE_ATTEMPTS = 8;
    private static final double PATCH = SimRules.CREATURE_SIGHT_RADIUS;
    private static final double RANGE = 3 * PATCH;
    private static final int PURPOSE_FORAGE = 0x464F5247;
    private static final double ALARM_RADIUS = 12.0;
    private static final double HERD_RADIUS = 6.0;
    private static final double FARM_RADIUS = 24.0;
    private static final int MAX_RAT_LOSS = 8;
    private static final double[] SAFE_TURNS = {0, 0.25, -0.25, 0.5, -0.5};

    private final SandboxSim sim;
    private final CreatureLedger ledger;
    private final long day;
    private final boolean winter;
    private final EcologyGrid<Creature> neighbors = new EcologyGrid<>();
    private EcologyGrid<City> farms;
    private final Map<City, List<Creature>> foragingRats = new LinkedHashMap<>();

    WildlifeEcology(SandboxSim sim, CreatureLedger ledger, long day) {
        this.sim = sim;
        this.ledger = ledger;
        this.day = day;
        this.winter = Math.floorMod(day, SimRules.DAYS_PER_YEAR) >= 3 * SimRules.DAYS_PER_YEAR / 4;
    }

    void index(Creature creature) {
        neighbors.add(creature, creature.x, creature.z);
    }

    void trackMove(Creature creature, double oldX, double oldZ) {
        neighbors.move(creature, oldX, oldZ, creature.x, creature.z);
    }

    /** 健康兽群也会躲捕食者。威胁消失后再找草场或城边的粮。 */
    boolean guide(Creature creature) {
        if (creature.species == CreatureSpecies.SHEEP || creature.species == CreatureSpecies.RAT) {
            Creature predator = alarm(creature);
            if (predator != null) {
                double away = Math.atan2(creature.z - predator.z, creature.x - predator.x);
                return steer(creature, CreatureState.FLEE, away);
            }
            if (creature.species == CreatureSpecies.RAT && seekFarm(creature)) {
                return true;
            }
            if (creature.herdCityId != 0 && guideHerd(creature)) {
                return true;
            }
            if (seekPasture(creature)) {
                return true;
            }
            if (creature.state == CreatureState.FLEE) {
                setCourse(creature, CreatureState.IDLE, 0);
                return true;
            }
        } else if (!creature.species.prey().isEmpty()
                && creature.state != CreatureState.HUNT && creature.state != CreatureState.FLEE
                && creature.health > creature.species.maxHealth() * SimRules.CREATURE_FLEE_HEALTH_RATIO
                && creature.health < creature.species.maxHealth() * 0.9f) {
            // 远处的猎物只提供方向。进入视距后仍用原来的捕猎和接触结算。
            Creature prey = nearestPrey(creature, 2 * PATCH);
            if (prey != null && !near(prey, creature.x, creature.z, PATCH)) {
                return steer(creature, CreatureState.WANDER,
                        Math.atan2(prey.z - creature.z, prey.x - creature.x));
            }
        }
        return false;
    }

    Creature nearestPrey(Creature hunter, double radius) {
        if (hunter.species.prey().isEmpty()) {
            return null;
        }
        Creature best = null;
        double bestSq = radius * radius;
        for (Creature candidate : neighbors.candidates(hunter.x, hunter.z, radius)) {
            if (candidate == hunter || candidate.isDead() || !hunter.species.prey().contains(candidate.species.key())) {
                continue;
            }
            double distSq = distanceSq(candidate.x, candidate.z, hunter.x, hunter.z);
            // 与原捕猎查找一致，同距选较晚编号。
            if (distSq < bestSq || (distSq == bestSq && (best == null || candidate.id > best.id))) {
                best = candidate;
                bestSq = distSq;
            }
        }
        return best;
    }

    private Creature alarm(Creature animal) {
        double radius = ALARM_RADIUS + HERD_RADIUS;
        List<Creature> local = neighbors.candidates(animal.x, animal.z, radius);
        Creature predator = null;
        double nearest = radius * radius;
        for (Creature candidate : local) {
            if (candidate == animal || candidate.isDead() || !candidate.species.prey().contains(animal.species.key())) {
                continue;
            }
            double distSq = distanceSq(candidate.x, candidate.z, animal.x, animal.z);
            if (distSq < nearest || (distSq == nearest && (predator == null || candidate.id < predator.id))) {
                predator = candidate;
                nearest = distSq;
            }
        }
        if (predator == null || nearest <= ALARM_RADIUS * ALARM_RADIUS) {
            return predator;
        }
        for (Creature companion : local) {
            if (companion != animal && companion.species == animal.species && !companion.isDead()
                    && near(companion, animal.x, animal.z, HERD_RADIUS)
                    && near(companion, predator.x, predator.z, ALARM_RADIUS)) {
                return predator;
            }
        }
        return null;
    }

    private boolean guideHerd(Creature sheep) {
        City city = sim.city(sheep.herdCityId);
        if (city == null || sim.relocating(city.id)) return false;
        double x = city.x + 0.5, z = city.z + 0.5;
        if (near(sheep, x, z, SheepHusbandry.KEEP_RADIUS) && safeLand(sheep.x, sheep.z)) {
            setCourse(sheep, CreatureState.IDLE, 0);
            return true;
        }
        return steer(sheep, CreatureState.WANDER, Math.atan2(z - sheep.z, x - sheep.x));
    }

    private boolean seekPasture(Creature animal) {
        int capacity = pasture((int) Math.floor(animal.x), (int) Math.floor(animal.z));
        int best = capacity - grazersAt(animal, animal.x, animal.z);
        if (capacity > 0 && best > 0) {
            return false;
        }
        // 几个固定方向只采样邻近草场。每一步都按物种速度走，每天重评。
        double start = SimRandom.unit(sim.seed(), animal.id, PURPOSE_FORAGE, (int) (day / 8)) * Math.PI * 2;
        double direction = Double.NaN;
        for (int i = 0; i < SITE_ATTEMPTS; i++) {
            double angle = start + i * (Math.PI * 2 / SITE_ATTEMPTS);
            double x = animal.x + Math.cos(angle) * PATCH;
            double z = animal.z + Math.sin(angle) * PATCH;
            if (!safeLand(x, z) || !canStep(animal, angle)) {
                continue;
            }
            int available = pasture((int) Math.floor(x), (int) Math.floor(z));
            int score = available - grazersAt(animal, x, z);
            if (available > 0 && score > best) {
                best = score;
                direction = angle;
            }
        }
        if (Double.isNaN(direction)) {
            return false;
        }
        setCourse(animal, CreatureState.WANDER, direction);
        return true;
    }

    private int grazersAt(Creature animal, double x, double z) {
        int count = 0;
        for (Creature other : neighbors.candidates(x, z, PATCH)) {
            if (other != animal && other.species == animal.species && !other.isDead() && near(other, x, z, PATCH)) {
                count++;
            }
        }
        return count;
    }

    private boolean seekFarm(Creature rat) {
        if (sim.usesPhysicalFood() || ledger.combatProtected(sim, rat)) return false;
        if (farms == null) {
            farms = new EcologyGrid<>();
            for (City city : sim.cities()) {
                farms.add(city, city.x, city.z);
            }
        }
        City best = null;
        double nearest = RANGE * RANGE;
        for (City city : farms.candidates(rat.x, rat.z, RANGE)) {
            if (city.food <= 0 || ledger.isObserved(city.x, city.z)) {
                continue;
            }
            double dist = distanceSq(rat.x, rat.z, city.x, city.z);
            if (dist < nearest || (dist == nearest && (best == null || city.id < best.id))) {
                nearest = dist;
                best = city;
            }
        }
        if (best == null) {
            return false;
        }
        if (nearest <= FARM_RADIUS * FARM_RADIUS && safeLand(rat.x, rat.z)) {
            foragingRats.computeIfAbsent(best, ignored -> new ArrayList<>()).add(rat);
            setCourse(rat, CreatureState.IDLE, 0);
            return true;
        }
        return steer(rat, CreatureState.WANDER, Math.atan2(best.z - rat.z, best.x - rat.x));
    }

    /** 远景抽象粮库每天合并结算鼠群损耗，驻军巡守会抵掉一部分损耗。 */
    void settleCropLoss() {
        if (sim.usesPhysicalFood()) return;
        for (var entry : foragingRats.entrySet()) {
            City city = entry.getKey();
            if (ledger.isObserved(city.x, city.z)) continue;
            List<Creature> feeders = entry.getValue().stream()
                    .filter(rat -> !rat.isDead() && rat.state == CreatureState.IDLE
                            && !ledger.combatProtected(sim, rat)
                            && near(rat, city.x, city.z, FARM_RADIUS) && safeLand(rat.x, rat.z))
                    .toList();
            int patrol = Math.max(0, city.troops) / 3;
            int loss = Math.min(city.food, Math.min(MAX_RAT_LOSS, feeders.size() - 1 - patrol));
            if (loss > 0) {
                city.food -= loss;
                float fed = 0.5f * loss / feeders.size();
                for (Creature rat : feeders) {
                    ledger.setHealth(rat, Math.min(rat.species.maxHealth(), rat.health + fed));
                }
            }
        }
    }

    private boolean steer(Creature creature, CreatureState state, double direction) {
        for (double turn : SAFE_TURNS) {
            double heading = direction + turn * Math.PI;
            if (canStep(creature, heading)) {
                setCourse(creature, state, heading);
                return true;
            }
        }
        if (state == CreatureState.FLEE) {
            setCourse(creature, CreatureState.IDLE, 0);
            return true;
        }
        return false;
    }

    // 远景一天能走过好几格，不能只检查终点。绕行时保留追猎目标。
    boolean crossesHeat(Creature animal, double x, double z) {
        if (sim.config.hazardProbe() == null) return false;
        double dx = x - animal.x, dz = z - animal.z;
        int steps = (int) Math.ceil(Math.hypot(dx, dz) * 2);
        for (int i = 1; i <= steps; i++) {
            int bx = (int) Math.floor(animal.x + dx * i / steps);
            int bz = (int) Math.floor(animal.z + dz * i / steps);
            if (bx == (int) Math.floor(animal.x) && bz == (int) Math.floor(animal.z)) continue;
            if (hot(bx, bz)) return true;
        }
        return false;
    }

    boolean hot(int x, int z) {
        var hazard = sim.hazard.hazardAt(x, z);
        return hazard == SimHazardRules.Kind.FIRE || hazard == SimHazardRules.Kind.LAVA;
    }

    double detour(Creature animal, double heading, double speed) {
        for (double turn : SAFE_TURNS) {
            if (turn == 0) continue;
            double angle = heading + turn * Math.PI;
            double x = animal.x + Math.cos(angle) * speed;
            double z = animal.z + Math.sin(angle) * speed;
            if (safeLand(x, z) && !crossesHeat(animal, x, z)) return angle;
        }
        return Double.NaN;
    }

    private boolean canStep(Creature creature, double heading) {
        double speed = creature.species.moveSpeed();
        int steps = (int) Math.ceil(speed);
        for (int step = 1; step <= steps; step++) {
            double distance = speed * step / steps;
            if (!safeLand(creature.x + Math.cos(heading) * distance, creature.z + Math.sin(heading) * distance)) {
                return false;
            }
        }
        return true;
    }

    private boolean safeLand(double x, double z) {
        int bx = (int) Math.floor(x);
        int bz = (int) Math.floor(z);
        return bx >= sim.worldMinBlock() + 1 && bx < sim.worldMaxBlock()
                && bz >= sim.worldMinBlock() + 1 && bz < sim.worldMaxBlock()
                && sim.config.terrain().isSettleable(bx, bz)
                && sim.hazard.hazardAt(bx, bz) == SimHazardRules.Kind.SAFE;
    }

    private void setCourse(Creature creature, CreatureState state, double heading) {
        ledger.setState(creature, state);
        creature.targetCreatureId = 0;
        creature.targetCityId = 0;
        creature.heading = heading;
    }

    void survive() {
        List<Creature> animals = ledger.all();
        EcologyGrid<Creature> population = indexPopulation(animals);
        for (Creature c : animals) {
            // 在场和玩家观察范围内不使用远景生态的伤势结算。
            if (!c.species.residentBeast() || ledger.combatProtected(sim, c)) continue;
            int x = (int) Math.floor(c.x);
            int z = (int) Math.floor(c.z);
            SimHazardRules.Kind hazard = sim.hazard.hazardAt(x, z);
            String cause = "worldbox.log.cause.starvation";
            if (hazard != SimHazardRules.Kind.SAFE) {
                ledger.setHealth(c, SimRules.applyHit(c.health, SimHazardRules.hitDamage(hazard)));
                cause = "worldbox.log.cause." + hazard.id();
            } else if (c.species.eatsCrops()) {
                // 灾害投放的蝗群即使有粮也会衰退。老存档里蝗虫的出生日可能恒为 0。
                City city = sim.nearestCity(c.x, c.z, SimRules.CREATURE_LOCUST_EAT_RADIUS);
                boolean fed = city != null && city.food > 0;
                ledger.setHealth(c, SimRules.applyHit(c.health, fed && !winter ? 0.25f : 1.0f));
                cause = "worldbox.log.cause.swarm_end";
            } else if (!c.species.prey().isEmpty()) {
                // 失去附近猎物后逐渐挨饿，成功捕食才回血。
                if (!hasPrey(c, population)) {
                    ledger.setHealth(c, SimRules.applyHit(c.health, winter ? 1.0f : 0.5f));
                }
            } else {
                if (c.herdCityId != 0 && sim.city(c.herdCityId) != null) continue;
                int grass = pasture(x, z);
                if (grass == 0 || crowded(c.species, c.x, c.z, population, (long) grass + 1)) {
                    ledger.setHealth(c, SimRules.applyHit(c.health, 0.5f));
                } else if (c.health > 0) {
                    ledger.setHealth(c, Math.min(c.species.maxHealth(), c.health + 0.5f));
                }
            }
            if (c.isDead() && ledger.remove(c.id, cause)) {
                sim.emitCreatureKilled(c, cause, c.x, c.z);
            }
        }
    }

    static EcologyGrid<Creature> indexPopulation(List<Creature> animals) {
        EcologyGrid<Creature> population = new EcologyGrid<>();
        for (Creature animal : animals) {
            if (!animal.isDead()) {
                population.add(animal, animal.x, animal.z);
            }
        }
        return population;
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
            if (c.species == species && c.herdCityId == 0 && day - c.bornDay >= maturity
                    && c.health >= species.maxHealth() * 0.75f) {
                parents.add(c);
            }
        }
        if (!species.prey().isEmpty()) {
            share = Math.min(share, predatorCapacity(targets.size()));
        }
        int limit = Math.min(budget, share - count);
        if (limit <= 0) {
            return;
        }
        // 每对每天至多产一头，按日轮换起点。新生个体只计入密度，不进入当天亲本池。
        EcologyGrid<Creature> population = indexPopulation(animals);
        EcologyGrid<Creature> mates = new EcologyGrid<>();
        // 分桶只缩小范围，亲本选择仍按轮换后的顺序。
        Map<Creature, Integer> parentOrder = new HashMap<>();
        if (!parents.isEmpty()) {
            Collections.rotate(parents, Math.floorMod(day, parents.size()));
            for (int i = 0; i < parents.size(); i++) {
                Creature parent = parents.get(i);
                mates.add(parent, parent.x, parent.z);
                parentOrder.put(parent, i);
            }
        }
        Creature first = null;
        int born = 0;
        for (int i = 0; i < parents.size() && born < limit; i++) {
            Creature a = parents.get(i);
            if (!parentOrder.containsKey(a)) {
                continue;
            }
            Creature mate = null;
            int firstRank = parents.size();
            for (Creature candidate : mates.candidates(a.x, a.z, 2 * PATCH)) {
                Integer rank = parentOrder.get(candidate);
                if (rank != null && rank > i && rank < firstRank && near(candidate, a.x, a.z, 2 * PATCH)) {
                    firstRank = rank;
                    mate = candidate;
                }
            }
            if (mate != null) {
                Creature child = spawn(species, a.x, a.z, a.id, false, population);
                if (child != null) {
                    parentOrder.remove(mate);
                    if (first == null) first = child;
                    born++;
                }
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
                    if (first == null) first = migrant;
                    born++;
                }
            }
        }
        if (first != null) {
            sim.beasts.emitCreatureSpawned(first, born);
        }
    }

    Creature spawn(CreatureSpecies species, double cx, double cz, int index, boolean migrant,
                           EcologyGrid<Creature> population) {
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
            if (capacity == 0 || crowded(species, x, z, population, capacity)) {
                continue;
            }
            if (!species.prey().isEmpty() && !hasPredatorRoom(species, x, z, population)) {
                continue;
            }
            if (sim.hazard.hazardAt(bx, bz) != SimHazardRules.Kind.SAFE) {
                continue;
            }
            Creature child = ledger.add(species, x, z, day);
            if (child != null) {
                population.add(child, x, z);
            }
            return child;
        }
        return null;
    }

    int pasture(int x, int z) {
        double yield = sim.config.terrain().pastureYield(x, z);
        return (int) Math.floor(Math.max(0, yield) * (winter ? 6 : 12));
    }

    private static boolean crowded(CreatureSpecies species, double x, double z,
                                   EcologyGrid<Creature> population, long capacity) {
        for (Creature c : population.candidates(x, z, PATCH)) {
            if (c.species == species && !c.isDead() && near(c, x, z, PATCH) && --capacity <= 0) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasPrey(Creature predator, EcologyGrid<Creature> population) {
        for (Creature c : population.candidates(predator.x, predator.z, RANGE)) {
            if (!c.isDead() && predator.species.prey().contains(c.species.key())
                    && near(c, predator.x, predator.z, RANGE)) {
                return true;
            }
        }
        return false;
    }

    private static int predatorCapacity(int prey) {
        // 每个捕食物种用一头猎物容纳一头先驱，有两头猎物时保留旧实验的起始一对。
        return prey < 2 ? prey : Math.max(2, prey / 2);
    }

    private static boolean hasPredatorRoom(CreatureSpecies species, double x, double z,
                                           EcologyGrid<Creature> population) {
        int prey = 0;
        int predators = 0;
        for (Creature c : population.candidates(x, z, RANGE)) {
            if (c.isDead() || !near(c, x, z, RANGE)) {
                continue;
            }
            if (species.prey().contains(c.species.key())) {
                prey++;
            } else if (c.species == species) {
                predators++;
            }
        }
        return predators < predatorCapacity(prey);
    }

    private static boolean near(Creature c, double x, double z, double radius) {
        return distanceSq(c.x, c.z, x, z) <= radius * radius;
    }

    private static double distanceSq(double ax, double az, double bx, double bz) {
        double dx = ax - bx;
        double dz = az - bz;
        return dx * dx + dz * dz;
    }
}
