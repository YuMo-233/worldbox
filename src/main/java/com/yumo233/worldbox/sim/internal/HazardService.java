package com.yumo233.worldbox.sim.internal;

import java.util.ArrayList;
import java.util.List;

import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.Resident;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.SimEvent;
import com.yumo233.worldbox.sim.SimEventKind;
import com.yumo233.worldbox.sim.SimHazardRules;
import com.yumo233.worldbox.sim.SimWorldProbe;

/**
 * Item 435：日结环境危害。未激活的居民按模拟位置查方块危害，
 * 按 {@link SimHazardRules} 扣模拟血 / 直接死亡，并留下 {@link SimEventKind#ENVIRONMENT_HAZARD} 事件。
 * 已激活的居民由真身处理方块碰撞、溺水和坠落。
 */
final class HazardService {

    private final SandboxSim sim;
    private final SimState state;
    private final SimConfig config;

    HazardService(SandboxSim sim) {
        this.sim = sim;
        this.state = sim.state;
        this.config = sim.config;
    }

    /** 野外的出生地筛选与日伤害使用同一份环境探针。 */
    SimHazardRules.Kind hazardAt(int x, int z) {
        SimWorldProbe probe = config.hazardProbe();
        SimHazardRules.Kind kind = probe == null ? null : probe.hazardAt(x, z);
        return kind == null ? SimHazardRules.Kind.SAFE : kind;
    }

    /** 只用于聚落与队伍选址。居民脚下的伤害仍由 hazardAt 判定。 */
    SimHazardRules.Kind settlementHazard(int x, int z) {
        var probe = config.hazardProbe();
        if (probe == null) return SimHazardRules.Kind.SAFE;
        var kind = probe.settlementHazardAt(x, z);
        return kind == null ? SimHazardRules.Kind.SAFE : kind;
    }

    void dailySweep() {
        SimWorldProbe probe = this.config.hazardProbe();
        if (probe == null) {
            return;
        }
        List<City> cities = new ArrayList<>(this.state.cities.values());
        for (City city : cities) {
            if (sim.relocating(city.id)) continue; // 迁居只检查途经地，不能继续受原城火灾伤害。
            List<Resident> roster = this.state.residentsByCity.get(city.id);
            if (roster == null || roster.isEmpty()) {
                continue;
            }
            List<Resident> snapshot = new ArrayList<>(roster);
            for (Resident resident : snapshot) {
                if (sim.nearby().hasResident(resident.id)) continue;
                double rx = sim.nearby().residentX(city, resident);
                double rz = sim.nearby().residentZ(city, resident);
                int bx = (int) Math.floor(rx);
                int bz = (int) Math.floor(rz);
                SimHazardRules.Kind kind = hazardAt(bx, bz);
                if (kind == SimHazardRules.Kind.SAFE) {
                    continue;
                }
                float damage = SimHazardRules.hitDamage(kind);
                if (damage <= 0.0f && !kind.lethal()) {
                    continue;
                }
                resident.hazardHealth = kind.lethal() ? 0.0f : Math.max(0.0f, resident.hazardHealth - damage);
                if (!kind.lethal() && resident.hazardHealth > 0.0f) {
                    continue;
                }
                Resident removed = this.sim.removeResident(resident.id);
                if (removed == null) {
                    continue;
                }
                if (removed.duty == ResidentDuty.SOLDIER) {
                    city.troops = Math.max(0, city.troops - 1);
                }
                this.sim.emit(SimEventKind.ENVIRONMENT_HAZARD, city.polityId, 0, bx, bz,
                        SimEvent.KEY_ENVIRONMENT_HAZARD, city.name, resident.name, kind.label());
            }
        }
    }
}
