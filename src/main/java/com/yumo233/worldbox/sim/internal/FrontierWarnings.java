package com.yumo233.worldbox.sim.internal;

import com.yumo233.worldbox.advisor.Direction;
import com.yumo233.worldbox.sim.Army;
import com.yumo233.worldbox.sim.City;

/** 试赛中，开拓队接近外国城池时给当地王国发预警。 */
final class FrontierWarnings {
    private static final int WARNING_BUFFER = 40;

    private FrontierWarnings() {}

    static void check(SandboxSim sim, Army army, ColonyExpedition expedition) {
        if (!sim.trialFrontier) {
            return;
        }
        for (City city : sim.cities()) {
            if (city.polityId == army.polityId || expedition.warnedPolities.contains(city.polityId)) {
                continue;
            }
            // 与 SiteSelector 的外方城池保护范围同口径。
            long protectionRadius = Math.max(city.territoryRadius(), sim.settleMinDistance());
            long warningRadius = protectionRadius + WARNING_BUFFER;
            long distanceSquared = SiteSelector.squaredDistance(city.x, city.z, army.x, army.z);
            if (distanceSquared < protectionRadius * protectionRadius
                    || distanceSquared > warningRadius * warningRadius) {
                continue;
            }
            Direction.Dir direction = Direction.of(army.x - city.x, army.z - city.z);
            expedition.warnedPolities.add(city.polityId);
            sim.frontierNotice(city.polityId,
                    "边境预警：「" + sim.polityName(army.polityId) + "」的开拓队出现在" + direction.label() + "侧边境附近。");
        }
    }
}
