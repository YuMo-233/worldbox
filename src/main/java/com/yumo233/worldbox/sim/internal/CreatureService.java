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
 * 野兽层（ADR 0028 S5 / ADR 0024）：野兽表的读取入口、咬人 / 杀兵、最近居民 / 城查询，
 * 以及野兽与袭城的各类事件记账。
 *
 * <p>方法体与原来逐行一致，只把对 {@link SandboxSim} 的调用改成 {@code this.sim.*}，
 * 可见性收成包内可见（对外契约仍走 {@link SandboxSim} 的同名委托）。</p>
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

    /**
     * 野兽咬死一个居民（ADR 0024 第 3 节：落名册，同步人口）。
     *
     * <p>走名册的唯一入口 {@link SandboxSim#removeResidents}，**不许**任何代码绕过它直接改
     * {@code city.population}。咬到士兵时一并扣该城驻军，让「兵死了但兵还在」不发生。</p>
     *
     * @param damage 这次命中的伤害；够不上 {@link SimRules#RESIDENT_HIT_POINTS} 就不算咬死
     * @return 被咬死的那个居民；咬不死（伤害不够 / 城里只剩最后一个人）返回 {@code null}
     */
    Resident biteResident(int cityId, float damage) {
        if (damage < SimRules.RESIDENT_HIT_POINTS) {
            return null;
        }
        List<Resident> roster = this.state.residentsByCity.get(cityId);
        if (roster == null || roster.size() <= 1) {
            return null; // 名册底线：城再空也留一个人
        }
        Resident victim = roster.get(roster.size() - 1);
        this.sim.removeResidents(cityId, 1, "被野兽咬死");
        City city = this.state.cities.get(cityId);
        if (city != null && victim.duty == ResidentDuty.SOLDIER) {
            city.troops = Math.max(0, city.troops - 1);
        }
        return victim;
    }

    /**
     * 驻军打死一个士兵（野兽 / 强盗的击杀是要付代价的：ADR 0024 第 3 节）。
     *
     * <p>同样走名册入口（{@link SandboxSim#removeResident}，它内部调 {@code syncPopulation}），
     * 再按被杀者的军人身份扣该城驻军。</p>
     *
     * @return 被杀的士兵；城没兵或名册里没有士兵时返回 {@code null}
     */
    Resident killSoldier(int cityId) {
        City city = this.state.cities.get(cityId);
        if (city == null || city.troops <= 0) {
            return null;
        }
        List<Resident> roster = this.state.residentsByCity.get(cityId);
        if (roster == null) {
            return null;
        }
        for (Resident resident : roster) {
            if (resident.duty != ResidentDuty.SOLDIER) {
                continue;
            }
            Resident victim = this.sim.removeResident(resident.id);
            if (victim != null) {
                city.troops = Math.max(0, city.troops - 1);
                return victim;
            }
        }
        return null;
    }

    /**
     * 离 {@code (x, z)} 最近、且在 {@code radius} 格内的居民（含他的固定撒点坐标）。
     *
     * <p>位置照 {@link ResidentPlacement} 的口径从城中心撒出来，跟
     * {@link SandboxSim#activeResidentSpots} 是同一套数，所以「野兽看到的」和「发给客户端的」是同一处。</p>
     */
    SandboxSim.ResidentSpot nearestResident(double x, double z, double radius) {
        double radiusSq = Math.max(0.0d, radius) * Math.max(0.0d, radius);
        // 先用城中心筛一遍：居民离城中心最多 ResidentPlacement.MAX_OFFSET，够不着整座城就不用逐个算。
        double reach = Math.max(0.0d, radius) + ResidentPlacement.MAX_OFFSET;
        double reachSq = reach * reach;
        SandboxSim.ResidentSpot best = null;
        double bestSq = Double.MAX_VALUE;
        for (City city : this.state.cities.values()) {
            double cityDx = city.x - x;
            double cityDz = city.z - z;
            if (cityDx * cityDx + cityDz * cityDz > reachSq) {
                continue;
            }
            List<Resident> roster = this.state.residentsByCity.get(city.id);
            if (roster == null || roster.isEmpty()) {
                continue;
            }
            int territory = city.territoryRadius();
            for (Resident resident : roster) {
                double rx = ResidentPlacement.x(city.id, resident.id, city.x, territory);
                double rz = ResidentPlacement.z(city.id, resident.id, city.z, territory);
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
        this.sim.emit(SimEventKind.CREATURE_KILLED_RESIDENT, this.sim.cityPolity(victim.cityId), 0,
                this.sim.cityX(victim.cityId), this.sim.cityZ(victim.cityId),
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
