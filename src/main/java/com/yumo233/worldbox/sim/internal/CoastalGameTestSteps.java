package com.yumo233.worldbox.sim.internal;

/** 海岸 GameTest 逐格推进开拓队，避免日结改变待核对的库存。 */
public final class CoastalGameTestSteps {
    private CoastalGameTestSteps() {}

    public static String voyageDiagnosis(SandboxSim sim, com.yumo233.worldbox.sim.City city, int x, int z) {
        var target = new SiteSelector.Point(x, z);
        var trace = new StringBuilder("落点水域=").append(sim.config.terrain().isNavigableWater(x, z))
                .append(" 地形可建=").append(sim.site.isSiteLegal(x, z))
                .append(" 城距不足=").append(sim.site.tooCloseToOtherCity(x, z))
                .append(" 落点危险=").append(sim.hazard.settlementHazard(x, z));
        new MaritimeRoutes(sim).plan(city, target, ExpansionScheduler.migrantsFrom(city), false, trace);
        return trace.toString();
    }

    public static void march(SandboxSim sim) {
        sim.updateArmies();
    }
}
