package com.yumo233.worldbox.sim.internal;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.Creature;
import com.yumo233.worldbox.sim.CreatureRaid;
import com.yumo233.worldbox.sim.CreatureSpecies;
import com.yumo233.worldbox.sim.Resident;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.SimResidentDeath;
import com.yumo233.worldbox.sim.SimEvent;
import com.yumo233.worldbox.sim.SimEventKind;
import com.yumo233.worldbox.sim.SimHazardRules;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.SimTerrain;
import com.yumo233.worldbox.sim.SimWorldProbe;
import com.yumo233.worldbox.sim.internal.behaviour.SimPathGrid;

/**
 * 野兽表的读取入口、远景接触伤亡、最近居民及城镇查询，以及野兽与袭城事件。
 */
final class CreatureService {
    private static final double CONTACT_HEIGHT = 0.75;
    private static final double MAX_CONTACT_STEP = 1.5;

    private final SandboxSim sim;
    private final SimState state;
    private final SimWorldProbe probe;
    private SimPathGrid raidGrid;
    private final Map<Long, Double> raidSurfaces = new HashMap<>();

    CreatureService(SandboxSim sim) {
        this.sim = sim;
        this.state = sim.state;
        SimWorldProbe configuredProbe = sim.worldProbe();
        this.probe = configuredProbe == null ? SimWorldProbe.SAFE : configuredProbe;
    }

    /** 野兽表（羊 / 狼 / 袭城强盗）。生成、决策、袭城都从这一张表走。 */
    CreatureLedger creatures() {
        return this.state.creatures;
    }

    Resident biteResident(int cityId, float damage) {
        City city = this.state.cities.get(cityId);
        List<Resident> roster = this.state.residentsByCity.get(cityId);
        if (city == null || roster == null || roster.isEmpty()) return null;
        return hitResident(spot(city, roster.getLast()), damage / SimRules.RESIDENT_HIT_POINTS,
                SimResidentDeath.Cause.BEAST_ATTACK);
    }

    Resident killSoldier(int cityId) {
        City city = this.state.cities.get(cityId);
        if (city == null || city.troops <= 0) return null;
        for (Resident resident : this.sim.residentsOf(cityId)) {
            if (resident.duty == ResidentDuty.SOLDIER) {
                Resident victim = hitResident(spot(city, resident), 1.0f, SimResidentDeath.Cause.BEAST_ATTACK);
                if (victim != null) return victim;
            }
        }
        return null;
    }

    /** 远景按居民满血比例结算，只在血尽时摘名册；死因由调用方按实际凶手传入。 */
    Resident hitResident(SandboxSim.ResidentSpot spot, float woundFraction, SimResidentDeath.Cause cause) {
        Resident victim = spot.resident();
        City city = this.state.cities.get(victim.cityId);
        if (!(woundFraction > 0) || city == null || this.sim.resident(victim.id) != victim
                || combatProtected(spot)) return null;
        float health = SimRules.applyHit(victim.hazardHealth, woundFraction * SimHazardRules.RESIDENT_ENV_HEALTH);
        if (health > 0) {
            victim.hazardHealth = health;
            return null;
        }
        if (city.population <= 1) return null;
        // 远距离击杀不经过实体伤害链，必须在摘名册时按实际凶手补死亡记录，否则统计里凭空少人。
        Resident killed = this.sim.roster.removeResident(victim.id, cause);
        if (killed != null) {
            killed.hazardHealth = 0;
            if (killed.duty == ResidentDuty.SOLDIER) city.troops = Math.max(0, city.troops - 1);
        }
        return killed;
    }

    boolean combatProtected(SandboxSim.ResidentSpot spot) {
        return this.sim.nearby().hasResident(spot.resident().id) || creatures().isObserved(spot.x(), spot.z());
    }

    SandboxSim.ResidentSpot nearestContact(int cityId, Creature creature, double radius, boolean guardsOnly) {
        return nearestResident(cityId, creature.x, creature.z, radius, guardsOnly, spot ->
                (!guardsOnly || !spot.resident().childAt(sim.day())) && !combatProtected(spot)
                        && clearContact(creature, spot.x(), sim.nearby().residentFeet(spot.resident()), spot.z()));
    }

    boolean clearContact(Creature creature, double x, double feet, double z) {
        if (probe == SimWorldProbe.SAFE) return true;
        double startY = feetAt(creature.x, sim.nearby().creatureFeet(creature), creature.z);
        double endY = feetAt(x, feet, z);
        return Math.abs(startY - endY) <= MAX_CONTACT_STEP && clearLine(creature, startY, x, endY, z);
    }

    boolean clearTravel(Creature creature, double x, double z) {
        if (probe == SimWorldProbe.SAFE) return true;
        double startY = feetAt(creature.x, sim.nearby().creatureFeet(creature), creature.z);
        double endY = feetAt(x, Double.NaN, z);
        return clearLine(creature, startY, x, endY, z);
    }

    /** 先找城心；有墙或陡坡时，允许从到城心六格内的陆地接战。 */
    List<SimPathGrid.Point> raidPathToCity(double x, double z, City city) {
        List<SimPathGrid.Point> path = raidPath(x, z, city.x, city.z);
        if (!path.isEmpty()) return path;
        for (int direction = 0; direction < 4; direction++) {
            double angle = direction * Math.PI / 2.0;
            int gateX = city.x + (int) Math.round(6 * Math.cos(angle));
            int gateZ = city.z + (int) Math.round(6 * Math.sin(angle));
            path = raidPath(x, z, gateX, gateZ);
            if (!path.isEmpty()) return path;
        }
        return List.of();
    }

    List<SimPathGrid.Point> raidPath(double x, double z, double targetX, double targetZ) {
        if (raidGrid == null) {
            raidGrid = new SimPathGrid(new SimPathGrid.Passable() {
                @Override
                public boolean passable(int gx, int gz) {
                    return Double.isFinite(raidSurface(gx, gz));
                }

                @Override
                public boolean stepOk(int fx, int fz, int gx, int gz) {
                    if (fx != gx && fz != gz
                            && (!passable(fx, gz) || !passable(gx, fz))) return false;
                    double start = raidSurface(fx, fz);
                    double end = raidSurface(gx, gz);
                    if (Math.abs(start - end) > MAX_CONTACT_STEP) return false;
                    double y = Math.max(start, end) + CONTACT_HEIGHT;
                    return probe == SimWorldProbe.SAFE || probe.clearContactLine(fx + 0.5, y, fz + 0.5,
                            gx + 0.5, y, gz + 0.5);
                }
            });
        }
        return raidGrid.find(x, z, targetX, targetZ);
    }

    private double raidSurface(int x, int z) {
        if (x < 0 || z < 0 || x >= sim.size() || z >= sim.size()) return Double.NaN;
        long key = ((long) x << 32) | (z & 0xffffffffL);
        return raidSurfaces.computeIfAbsent(key, ignored -> {
            SimTerrain terrain = sim.config.terrain();
            if (terrain.isNavigableWater(x, z)) return Double.NaN;
            SimHazardRules.Kind hazard = probe.hazardAt(x, z);
            if (hazard != null && hazard.blocksPath()) return Double.NaN;
            double terrainFeet = terrain.surfaceFeet(x, z);
            if (!Double.isFinite(terrainFeet) && !terrain.isSettleable(x, z)) return Double.NaN;
            double feet = probe == SimWorldProbe.SAFE ? terrainFeet : probe.contactFeet(x, z);
            if (Double.isFinite(feet)) return feet;
            return Double.isFinite(terrainFeet) ? terrainFeet : 0.0;
        });
    }

    private double feetAt(double x, double feet, double z) {
        return Double.isFinite(feet) ? feet : probe.contactFeet(floor(x), floor(z));
    }

    private boolean clearLine(Creature creature, double startY, double x, double endY, double z) {
        return Double.isFinite(startY) && Double.isFinite(endY) && probe.clearContactLine(
                creature.x, startY + CONTACT_HEIGHT, creature.z, x, endY + CONTACT_HEIGHT, z);
    }

    private SandboxSim.ResidentSpot spot(City city, Resident resident) {
        return new SandboxSim.ResidentSpot(resident, this.sim.nearby().residentX(city, resident),
                this.sim.nearby().residentZ(city, resident));
    }

    /**
     * 离 {@code (x, z)} 最近、且在 {@code radius} 格内的居民及其当前模拟坐标。
     */
    SandboxSim.ResidentSpot nearestResident(double x, double z, double radius) {
        return nearestResident(0, x, z, radius, false);
    }

    SandboxSim.ResidentSpot nearestResident(int cityId, double x, double z, double radius, boolean soldiersOnly) {
        return nearestResident(cityId, x, z, radius, soldiersOnly, spot -> true);
    }

    private SandboxSim.ResidentSpot nearestResident(int cityId, double x, double z, double radius, boolean soldiersOnly,
                                                   Predicate<SandboxSim.ResidentSpot> eligible) {
        double range = Math.max(0.0d, radius);
        double radiusSq = range * range;
        SandboxSim.ResidentSpot best = null;
        double bestSq = Double.MAX_VALUE;
        for (City city : this.state.cities.values()) {
            if ((cityId > 0 && city.id != cityId) || (soldiersOnly && city.troops <= 0)) continue;
            double reach = range + sim.nearby().residentReach(city);
            double cityDx = city.x - x;
            double cityDz = city.z - z;
            if (cityDx * cityDx + cityDz * cityDz > reach * reach) {
                continue;
            }
            List<Resident> roster = this.state.residentsByCity.get(city.id);
            if (roster == null || roster.isEmpty()) {
                continue;
            }
            for (Resident resident : roster) {
                if (soldiersOnly && resident.duty != ResidentDuty.SOLDIER) continue;
                double rx = sim.nearby().residentX(city, resident);
                double rz = sim.nearby().residentZ(city, resident);
                double dx = rx - x;
                double dz = rz - z;
                double distSq = dx * dx + dz * dz;
                if (distSq > radiusSq) {
                    continue;
                }
                if (distSq < bestSq) {
                    SandboxSim.ResidentSpot candidate = new SandboxSim.ResidentSpot(resident, rx, rz);
                    if (!eligible.test(candidate)) continue;
                    bestSq = distSq;
                    best = candidate;
                }
            }
        }
        return best;
    }

    /** 离 {@code (x, z)} 最近、且在 {@code radius} 格内的城；没有返回 {@code null}。 */
    City nearestCity(double x, double z, double radius) {
        double radiusSq = Math.max(0.0d, radius) * Math.max(0.0d, radius);
        City best = null;
        double bestSq = Double.MAX_VALUE;
        for (City city : this.state.cities.values()) {
            double dx = city.x - x;
            double dz = city.z - z;
            double distSq = dx * dx + dz * dz;
            if (distSq <= radiusSq && distSq < bestSq) {
                bestSq = distSq;
                best = city;
            }
        }
        return best;
    }

    /** 补种：一天、一个物种一条，别每头一条刷屏。 */
    void emitCreatureSpawned(CreatureSpecies species, int count) {
        this.sim.emit(SimEventKind.CREATURE_SPAWNED, 0, 0, SimEvent.NO_POS, SimEvent.NO_POS,
                SimEvent.KEY_CREATURE_SPAWNED, speciesKey(species), count);
    }

    /** 每日同种合并为一条日志，点击时定位到第一头新生或迁入个体。 */
    void emitCreatureSpawned(Creature first, int count) {
        this.sim.emit(SimEventKind.CREATURE_SPAWNED, 0, 0, floor(first.x), floor(first.z),
                SimEvent.KEY_CREATURE_SPAWNED, speciesKey(first.species), count);
    }

    /** 野兽死亡。坐标用世界格（浮点），写进事件时取整。 */
    void emitCreatureKilled(Creature creature, String cause, double x, double z) {
        this.sim.emit(SimEventKind.CREATURE_KILLED, 0, 0, floor(x), floor(z),
                SimEvent.KEY_CREATURE_KILLED, speciesKey(creature.species), cause);
    }

    /** 世界格坐标取整成事件里的格坐标。 */
    private static int floor(double value) {
        return (int) Math.floor(value);
    }

    /** 野兽咬死了居民：带城与被咬者名字。 */
    void emitCreatureKilledResident(Creature creature, Resident victim) {
        emitCreatureKilledResident(creature, victim, this.sim.cityX(victim.cityId), this.sim.cityZ(victim.cityId));
    }

    void emitCreatureKilledResident(Creature creature, Resident victim, double x, double z) {
        if (creature.species.raider() && creature.targetCityId == victim.cityId) {
            creatures().recordRaidResidentDeath(victim.cityId);
        }
        this.sim.emit(SimEventKind.CREATURE_KILLED_RESIDENT, this.sim.cityPolity(victim.cityId), 0,
                floor(x), floor(z),
                SimEvent.KEY_CREATURE_KILLED_RESIDENT, speciesKey(creature.species), victim.name,
                this.sim.cityName(victim.cityId));
    }

    /** 野兽种类的语言键（item 296：日志参数传键，客户端翻成人话）。 */
    static String speciesKey(CreatureSpecies species) {
        return "worldbox.species." + species.key();
    }

    /** 袭城结果的语言键（击退 / 被抢 / 没打起来）。 */
    static String raidOutcomeKey(CreatureRaid.RaidOutcome outcome) {
        return "worldbox.raid.outcome." + outcome.name().toLowerCase(java.util.Locale.ROOT);
    }

    /** 强盗袭城预警：城被点了名，队伍还没到（{@link SimRules#CREATURE_RAID_WARN_DAYS} 天后才上路）。 */
    void emitRaidWarned(CreatureRaid raid, City city) {
        this.sim.emit(SimEventKind.RAID_WARNED, this.sim.cityPolity(city.id), 0, city.x, city.z,
                SimEvent.KEY_RAID_WARNED, city.name, SimRules.CREATURE_RAID_WARN_DAYS);
    }

    /** 强盗袭城开始（队伍上路了）。 */
    void emitRaidStarted(CreatureRaid raid, City city) {
        this.sim.emit(SimEventKind.RAID_STARTED, this.sim.cityPolity(city.id), 0, city.x, city.z,
                SimEvent.KEY_RAID_STARTED, city.name, raid.remaining);
    }

    /** 袭城结局使用新键；旧事件仍保留两参数的文案。 */
    void emitRaidEnded(CreatureRaid raid, City city) {
        this.sim.emit(SimEventKind.RAID_ENDED, city == null ? 0 : this.sim.cityPolity(city.id), 0,
                city == null ? SimEvent.NO_POS : city.x,
                city == null ? SimEvent.NO_POS : city.z,
                "worldbox.log.raid_ended_details", city == null ? "worldbox.log.no_city" : city.name,
                raidOutcomeKey(raid.outcome), raidCount(raid.foodStolen), raidCount(raid.banditDeaths),
                raidCount(raid.residentDeaths), raidCount(raid.survivors));
    }

    private static Object raidCount(int value) {
        return value >= 0 ? Integer.valueOf(value) : "worldbox.raid.unknown";
    }

    /** 强盗在袭城里打死居民：仍走「野兽咬死居民」这一条记账。 */
    void emitRaidResidentKilled(CreatureRaid raid, Resident victim, City city) {
        if (raid.targetCityId == victim.cityId) creatures().recordRaidResidentDeath(victim.cityId);
        this.sim.emit(SimEventKind.CREATURE_KILLED_RESIDENT, this.sim.cityPolity(victim.cityId), 0, city.x, city.z,
                SimEvent.KEY_CREATURE_KILLED_RESIDENT, speciesKey(CreatureSpecies.BANDIT), victim.name,
                city.name);
    }
}
