package com.yumo233.worldbox.sim.internal;

import java.util.List;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.Creature;
import com.yumo233.worldbox.sim.CreatureRaid;
import com.yumo233.worldbox.sim.CreatureSpecies;
import com.yumo233.worldbox.sim.Resident;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.SimEvent;
import com.yumo233.worldbox.sim.SimEventKind;
import com.yumo233.worldbox.sim.SimRules;

/**
 * 野兽表的读取入口、远景接触伤亡、最近居民及城镇查询，以及野兽与袭城事件。
 */
final class CreatureService {

    private final SandboxSim sim;
    private final SimState state;

    CreatureService(SandboxSim sim) {
        this.sim = sim;
        this.state = sim.state;
    }

    /** 野兽表（羊 / 狼 / 袭城强盗）。生成、决策、袭城都从这一张表走。 */
    CreatureLedger creatures() {
        return this.state.creatures;
    }

    Resident biteResident(int cityId, float damage) {
        City city = this.state.cities.get(cityId);
        List<Resident> roster = this.state.residentsByCity.get(cityId);
        if (city == null || roster == null || roster.isEmpty()) return null;
        return biteResident(spot(city, roster.getLast()), damage);
    }

    Resident killSoldier(int cityId) {
        City city = this.state.cities.get(cityId);
        if (city == null || city.troops <= 0) return null;
        for (Resident resident : this.sim.residentsOf(cityId)) {
            if (resident.duty == ResidentDuty.SOLDIER) {
                Resident victim = biteResident(spot(city, resident), SimRules.RESIDENT_HIT_POINTS);
                if (victim != null) return victim;
            }
        }
        return null;
    }

    /** 只摘掉接触到的居民，真身和观察范围里的角色交由实体战斗。 */
    Resident biteResident(SandboxSim.ResidentSpot spot, float damage) {
        Resident victim = spot.resident();
        City city = this.state.cities.get(victim.cityId);
        if (damage < SimRules.RESIDENT_HIT_POINTS || city == null || city.population <= 1
                || combatProtected(spot)) return null;
        Resident killed = this.sim.removeResident(victim.id);
        if (killed != null && killed.duty == ResidentDuty.SOLDIER) {
            city.troops = Math.max(0, city.troops - 1);
        }
        return killed;
    }

    boolean combatProtected(SandboxSim.ResidentSpot spot) {
        return this.sim.nearby().hasResident(spot.resident().id) || creatures().isObserved(spot.x(), spot.z());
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
                    bestSq = distSq;
                    best = new SandboxSim.ResidentSpot(resident, rx, rz);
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

    /** 强盗袭城结束（结果：击退 / 被抢）。城已不在时坐标记成不适用。 */
    void emitRaidEnded(CreatureRaid raid, City city) {
        this.sim.emit(SimEventKind.RAID_ENDED, city == null ? 0 : this.sim.cityPolity(city.id), 0,
                city == null ? SimEvent.NO_POS : city.x,
                city == null ? SimEvent.NO_POS : city.z,
                SimEvent.KEY_RAID_ENDED, city == null ? "worldbox.log.no_city" : city.name,
                raidOutcomeKey(raid.outcome));
    }

    /** 强盗在袭城里打死居民：仍走「野兽咬死居民」这一条记账。 */
    void emitRaidResidentKilled(CreatureRaid raid, Resident victim, City city) {
        this.sim.emit(SimEventKind.CREATURE_KILLED_RESIDENT, this.sim.cityPolity(victim.cityId), 0, city.x, city.z,
                SimEvent.KEY_CREATURE_KILLED_RESIDENT, speciesKey(CreatureSpecies.BANDIT), victim.name,
                city.name);
    }
}
