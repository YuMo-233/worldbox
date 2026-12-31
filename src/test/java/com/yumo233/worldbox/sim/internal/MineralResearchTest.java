package com.yumo233.worldbox.sim.internal;

import com.yumo233.worldbox.sim.City;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MineralResearchTest {
    @Test void spendsOnlyUsefulBatches() {
        City city = new City(1, 1, 50, 50, "矿镇", 12, 100, 90, 95, 0L);
        city.coal = 3;
        DayLedger.useResearchMaterials(city, 100);
        assertEquals(95, city.tech);
        assertEquals(3, city.coal);
        city.diamond = 2;
        city.iron = 3;
        DayLedger.useResearchMaterials(city, 100);
        assertEquals(98, city.tech);
        assertEquals(1, city.diamond);
        for (int i = 0; i < 4; i++) DayLedger.useResearchMaterials(city, 100);
        assertEquals(100, city.tech);
        assertEquals(1, city.coal);
        assertEquals(1, city.iron);
        assertEquals(1, city.diamond);
    }
}
