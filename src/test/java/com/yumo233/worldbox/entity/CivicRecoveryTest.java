package com.yumo233.worldbox.entity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CivicArea;
import com.yumo233.worldbox.sim.CivicBook;
import com.yumo233.worldbox.sim.CivicJob;
import com.yumo233.worldbox.sim.Resident;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.SimControl;

class CivicRecoveryTest {
    @Test
    void harvestSpaceAccountsForCargoAlreadyReturningToTheSameWarehouse() {
        var city = new City(1, 1, 32, 48, "测试城", 10, 30, 50, 0, 0L);
        var book = new CivicBook();
        var returning = book.post(city, CivicJob.Kind.ORE, CivicArea.near(city), false, false);
        assertTrue(book.claim(returning, 17));
        returning.item = "IRON";
        returning.amount = 1;
        book.change(returning, CivicJob.Stage.RETURNING, "");
        var next = book.post(city, CivicJob.Kind.ORE, CivicArea.near(city), false, false);
        var sim = (SimControl) Proxy.newProxyInstance(SimControl.class.getClassLoader(),
                new Class<?>[]{SimControl.class}, (proxy, method, args) -> {
                    if (method.getName().equals("civic")) return book;
                    throw new UnsupportedOperationException(method.getName());
                });

        city.iron = 15;
        city.coal = 15;
        assertEquals(0, CivicRecovery.availableForHarvest(sim, city, next, "IRON"));
        assertEquals(1, CivicRecovery.availableForHarvest(sim, city, next, "COAL"));
        city.iron--;
        assertEquals(1, CivicRecovery.availableForHarvest(sim, city, next, "IRON"));
        returning.amount = 0;
        book.close(returning, false, "已取消");
        assertEquals(2, CivicRecovery.availableForHarvest(sim, city, next, "IRON"));
    }

    @Test
    void restoredCarrierRequiresSourceCheckAndTheCargoCanOnlyBeDepositedOnce() {
        var city = new City(1, 1, 32, 48, "测试城", 10, 30, 50, 0, 0L);
        var resident = new Resident(17, city.id, "测试居民", ResidentDuty.CITIZEN, 0);
        var book = new CivicBook();
        var job = book.post(city, CivicJob.Kind.ORE, CivicArea.near(city), false, false);
        assertTrue(book.claim(job, resident.id));
        job.item = "IRON";
        job.amount = 3;
        job.sourceBlocks = new long[]{1L, 2L, 3L};
        book.change(job, CivicJob.Stage.RETURNING, "");

        var restored = new CivicBook();
        restored.restore(book.encode());
        var returning = restored.worker(resident.id);
        var sim = (SimControl) Proxy.newProxyInstance(SimControl.class.getClassLoader(),
                new Class<?>[]{SimControl.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "city" -> city;
                    case "resident" -> resident;
                    case "civic" -> restored;
                    case "day" -> 0L;
                    case "trialTime" -> 0;
                    default -> throw new UnsupportedOperationException(method.getName());
                });
        city.iron = 0;
        assertTrue(returning.verifySource);
        assertEquals(0, CivicRecovery.deposit(sim, city, returning));
        assertEquals(0, city.iron);
        assertEquals(3, returning.amount);

        // 模拟现场完成核查后的工单，检查入库边界独立于远近景表示。
        returning.verifySource = false;
        assertEquals(3, CivicRecovery.deposit(sim, city, returning));
        assertEquals(0, CivicRecovery.deposit(sim, city, returning));
        assertEquals(3, city.iron);
        assertEquals(3, restored.town(city.id).iron);
        assertEquals(3, returning.delivered);
    }
}
