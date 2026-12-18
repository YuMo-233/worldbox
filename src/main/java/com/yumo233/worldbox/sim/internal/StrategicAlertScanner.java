package com.yumo233.worldbox.sim.internal;

import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.SimEvent;
import com.yumo233.worldbox.sim.SimEventKind;
import com.yumo233.worldbox.sim.SimRules;

/**
 * Item 373：战略急报扫描器（包私有，纯模拟逻辑，不碰 net.minecraft）。
 *
 * <p>每天日结跑一次：把「驻军太薄」的城挑出来算一个战略价值，取最高且够分量的一条
 * 报给玩家，并给这城开一个限时窗口 —— 窗口内守城方城防打折，攻方更容易打穿，
 * 等于「先示警、再放行」。冷却期内最多一条，免得刷屏。</p>
 */
final class StrategicAlertScanner {

    private final SandboxSim sim;
    private final SimState state;

    StrategicAlertScanner(SandboxSim sim) {
        this.sim = sim;
        this.state = sim.state;
    }

    /** 每天一次：冷却过了才扫，扫到就发急报并开窗口。 */
    void tick() {
        if (this.state.lastAlertDay != Long.MIN_VALUE
                && this.state.day - this.state.lastAlertDay < SimRules.STRATEGIC_ALERT_COOLDOWN_DAYS) {
            return;
        }
        City best = null;
        int bestValue = 0;
        for (City city : this.state.cities.values()) {
            if (city.polityId <= 0) {
                continue;
            }
            if (city.troops > SimRules.STRATEGIC_ALERT_WEAK_TROOPS) {
                continue;
            }
            int value = valueOf(city);
            if (value < SimRules.STRATEGIC_ALERT_MIN_VALUE) {
                continue;
            }
            if (best == null || value > bestValue || (value == bestValue && city.id < best.id)) {
                best = city;
                bestValue = value;
            }
        }
        if (best == null) {
            return;
        }
        this.state.alertCityId = best.id;
        this.state.alertUntilDay = this.state.day + SimRules.STRATEGIC_ALERT_WINDOW_DAYS;
        this.state.lastAlertDay = this.state.day;
        this.sim.emit(SimEventKind.STRATEGIC_ALERT, best.polityId, 0, best.x, best.z,
                SimEvent.KEY_STRATEGIC_ALERT, best.name, bestValue, SimRules.STRATEGIC_ALERT_WINDOW_DAYS);
    }

    /** 城的分量：人口、档位、城墙、驻军缺口加权 —— 越肥越薄的城越值得报。 */
    private static int valueOf(City city) {
        int deficit = Math.max(0, SimRules.garrisonForPopulation(city.population) - city.troops);
        return city.population / 4 + city.tier * 10 + city.walls * 5 + deficit;
    }
}
