package com.yumo233.worldbox.sim.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.SimTerrain;
import com.yumo233.worldbox.sim.internal.IntercityTraffic.Cell;
import com.yumo233.worldbox.sim.internal.IntercityTraffic.Link;
import java.util.HashSet;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class IntercityTrafficTest {
    @Test
    void connectsSeparatedCitiesAndLosingTheDeckTurnsTheGrainBack() {
        SandboxSim sim = new SandboxSim(411L, 160, (x, z) -> x != 48);
        sim.setTrialFrontier(true);
        sim.setMarchSpeed(8);
        int owner = sim.foundPolity("河谷", 0xFFAABBCC);
        City source = town(sim, owner, 32, 400);
        City target = town(sim, owner, 72, 0);
        GrainShipments shipments = sim.diplomacy().grainShipments;
        assertFalse(shipments.canDispatch(sim, source, target));
        assertEquals(source.id, IntercityTraffic.demands(sim).getFirst().payerId());

        List<Cell> road = IntStream.rangeClosed(36, 68).mapToObj(x -> new Cell(x, 64)).toList();
        var paved = new HashSet<>(road);
        var network = IntercityTraffic.attach(sim, paved::contains);
        Link link = Link.of(source, target);
        network.opened(link, road);
        assertTrue(shipments.canDispatch(sim, source, target));
        shipments.dispatch(sim, source, target, 20, false);
        shipments.advance(sim);
        assertEquals(45, shipments.snapshot().getFirst().currentX());
        assertEquals(380, source.food);
        assertEquals(0, target.food);

        paved.remove(new Cell(48, 64));
        assertFalse(network.connected(sim, link));
        shipments.advance(sim);
        assertTrue(shipments.snapshot().getFirst().returning());
        shipments.advance(sim);
        assertEquals(400, source.food);
        assertEquals(0, target.food);
        assertTrue(shipments.snapshot().isEmpty());
        assertFalse(shipments.canDispatch(sim, source, target));

        paved.add(new Cell(48, 64));
        assertTrue(shipments.canDispatch(sim, source, target));
        shipments.dispatch(sim, source, target, 20, false);
        shipments.advance(sim);
        shipments.advance(sim);
        assertEquals(61, shipments.snapshot().getFirst().currentX());
        shipments.advance(sim);
        assertEquals(20, target.food);
        assertTrue(shipments.snapshot().isEmpty());
    }

    @Test
    void noWorkWithoutSamePolityGrainDemand() {
        SandboxSim sim = new SandboxSim(411L, 160, SimTerrain.allLand());
        sim.setTrialFrontier(true);
        int owner = sim.foundPolity("河谷", 0xFFAABBCC);
        int foreign = sim.foundPolity("对岸", 0xFFAABBCC);
        City source = town(sim, owner, 32, 400);
        City target = town(sim, owner, 72, 400);
        town(sim, foreign, 110, 0);
        assertTrue(IntercityTraffic.demands(sim).isEmpty());

        target.food = 0;
        var demands = IntercityTraffic.demands(sim);
        assertEquals(1, demands.size());
        assertEquals(Link.of(source, target), demands.getFirst().link());
        sim.diplomacy().grainShipments.dispatch(sim, source, target, 20, false);
        target.food = 400;
        assertEquals(20, IntercityTraffic.demands(sim).getFirst().amount());
    }

    private static City town(SandboxSim sim, int owner, int x, int food) {
        City city = sim.city(sim.foundCityForce(owner, x, 64, 20, "镇" + x));
        city.food = food;
        return city;
    }
}
