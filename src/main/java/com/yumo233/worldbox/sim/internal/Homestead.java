package com.yumo233.worldbox.sim.internal;

import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.Resident;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.ResidentJob;
import com.yumo233.worldbox.sim.internal.SiteSelector.OrderedSite;

/** 从真实居民里找发起人。轮换勘察方向，让同一座城能逐渐看到不同的河岸。 */
record Homestead(Resident leader, OrderedSite site, String reason) {
    static Homestead find(SandboxSim sim, City city, int migrants) {
        Resident woodcutter = null, farmer = null;
        for (Resident r : sim.residentsOf(city.id)) {
            if (r.duty != ResidentDuty.CITIZEN || r.childAt(sim.day()) || r.hazardHealth <= 0) continue;
            if (r.job == ResidentJob.WOODCUTTER && city.wood < 6 && woodcutter == null) woodcutter = r;
            if (r.job == ResidentJob.FARMER && (r.lastBirthDay >= 0 || city.population >= 90)
                    && (farmer == null || r.lastBirthDay > farmer.lastBirthDay)) farmer = r;
        }
        if (woodcutter == null && farmer == null) return null;
        int range = sim.site.supplyRange(city);
        var land = sim.site.landAccess(city.polityId, city.x, city.z, range, city.x, city.z, range);
        long minimum = (long) sim.settleMinDistance() * sim.settleMinDistance();
        var reachable = land.reachable();
        int length = reachable.length();
        if (length == 0) return null;
        int offset = Math.floorMod(sim.seed() + city.id * 7919L + sim.day() / 6 * 3571L, length);
        Homestead farmland = null;
        int sampled = 0, checked = 0;
        // 限制地利缓存和整片农田布局试算的成本。
        for (int i = 0; i < length && sampled < 128 && checked < 8; i++) {
            int index = (int) ((offset + i * 7919L) % length);
            if (!reachable.get(index)) continue;
            var point = land.pointAt(index);
            int x = point.x(), z = point.z();
            if (SiteSelector.squaredDistance(city.x, city.z, x, z) < minimum
                    || !sim.site.colonyLandingOpen(x, z, 0) || sim.site.foreignProtected(city.polityId, x, z)) continue;
            sampled++;
            var terrain = sim.siteResourcesAt(x, z);
            boolean forest = woodcutter != null && terrain.wallBonus() > 0;
            if (!forest && (farmer == null || farmland != null || terrain.waterDistance() < 1)) continue;
            checked++;
            if (!sim.homestead.suitable(x, z, migrants)) continue;
            var site = new OrderedSite(city, x, z, land.pathTo(point));
            if (forest) return new Homestead(woodcutter, site, "家乡缺木，伐木工想在林边安家，附近也有地可种。");
            farmland = new Homestead(farmer, site, farmer.lastBirthDay >= 0
                    ? "家里添了孩子，农户想去水边另开一片田。" : "城里人多了，农户想去水边另开一片田。");
            if (woodcutter == null) break;
        }
        return farmland;
    }
}
