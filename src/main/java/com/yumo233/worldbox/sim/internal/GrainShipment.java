package com.yumo233.worldbox.sim.internal;

/** 已从粮仓出库的货物。返程仍保留最初的发粮和收粮身份。 */
public record GrainShipment(int sourceCityId, int sourcePolityId, int targetCityId, int targetPolityId,
                            int currentX, int currentZ, int amount, boolean returning, boolean repayingHelp) {
    GrainShipment moveTo(SiteSelector.Point point, int cargo, boolean returnTrip) {
        return new GrainShipment(sourceCityId, sourcePolityId, targetCityId, targetPolityId,
                point.x(), point.z(), cargo, returnTrip, repayingHelp);
    }
}
