package com.yumo233.worldbox.sim.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.yumo233.worldbox.sim.CivicFood;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.worldbox.sim.MailStatus;
import com.yumo233.worldbox.sim.MailType;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.SimStateRecord;
import com.yumo233.worldbox.sim.SimTerrain;
import com.yumo233.worldbox.sim.Stance;
import org.junit.jupiter.api.Test;

class GrainShipmentsTest {
    @Test
    void dailySettlementDispatchesOnceAndMovesAtMarchSpeed() {
        SandboxSim sim = scene(SimTerrain.allLand());
        int owner = polity(sim, "河谷");
        City source = town(sim, owner, 32, 400);
        City target = town(sim, owner, 72, 0);
        sim.setCityPolicy(target.id, CityPolicy.DEFEND);
        int openingNeed = CivicFood.dailyNeed(source);
        int cargo = source.population;

        sim.tick();

        GrainShipment dispatched = shipments(sim).snapshot().getFirst();
        assertEquals(source.id, dispatched.sourceCityId());
        assertEquals(target.id, dispatched.targetCityId());
        assertEquals(source.x, dispatched.currentX());
        assertEquals(cargo, dispatched.amount());
        assertEquals(400 - openingNeed - cargo, source.food);
        assertTrue(target.food < 0);

        sim.tick();

        GrainShipment moved = shipments(sim).snapshot().getFirst();
        assertEquals(1, shipments(sim).snapshot().size());
        assertEquals(source.x + sim.marchSpeed(), moved.currentX());
        assertEquals(cargo, moved.amount());
        assertTrue(target.food < 0);
    }

    @Test
    void alliedCargoSurvivesSaveAndOnlyArrivalCreatesMemory() {
        SandboxSim sim = scene(SimTerrain.allLand());
        int donor = polity(sim, "援国");
        int recipient = polity(sim, "困国");
        City source = town(sim, donor, 32, 500);
        City target = town(sim, recipient, 56, 0);
        sim.setCityPolicy(target.id, CityPolicy.DEFEND);
        sim.polity(donor).renown = SimRules.ALLIANCE_RENOWN_MIN;
        var offer = sim.diplomacy().send(sim, donor, recipient, MailType.ALLIANCE, "");
        assertTrue(offer.ok());
        assertTrue(sim.diplomacy().respond(sim, offer.mail().id, recipient, MailStatus.ACCEPTED, null).ok());

        sim.tick();
        sim.tick();

        assertEquals(0, aidReceived(sim, donor, recipient));
        GrainShipment courier = shipments(sim).snapshot().getFirst();
        assertEquals(source.x + sim.marchSpeed(), courier.currentX());
        SandboxSim restored = scene(SimTerrain.allLand());
        restored.restoreState(SimStateRecord.decode(sim.currentState().encode()));
        assertEquals(shipments(sim).snapshot(), shipments(restored).snapshot());

        for (int day = 0; day < 2; day++) {
            sim.tick();
            restored.tick();
            assertEquals(shipments(sim).snapshot(), shipments(restored).snapshot());
            assertEquals(target.food, restored.city(target.id).food);
        }

        assertTrue(shipments(restored).snapshot().isEmpty());
        assertEquals(courier.amount(), aidReceived(sim, donor, recipient));
        assertEquals(courier.amount(), aidReceived(restored, donor, recipient));
        assertEquals(1, restored.recentEvents(20).stream()
                .filter(event -> DiplomaticMemory.KEY_RELIEF.equals(event.messageKey())).count());
    }

    @Test
    void allianceBrokenInTransitDoesNotCreateAnAidReceipt() {
        SandboxSim sim = scene(SimTerrain.allLand());
        int donor = polity(sim, "援国");
        int recipient = polity(sim, "困国");
        City source = town(sim, donor, 32, 500);
        City target = town(sim, recipient, 72, 0);
        sim.setStance(donor, recipient, Stance.ALLIANCE);
        sim.diplomacy().sendEmergencyRelief(sim, sim.diplomacy().memory());
        GrainShipments shipments = shipments(sim);
        assertEquals(480, source.food);
        shipments.advance(sim);
        assertEquals(40, shipments.snapshot().getFirst().currentX());

        sim.setStance(donor, recipient, Stance.WAR);
        shipments.advance(sim);

        assertEquals(500, source.food);
        assertEquals(0, target.food);
        assertEquals(0, aidReceived(sim, donor, recipient));
        assertTrue(shipments.snapshot().isEmpty());
    }

    @Test
    void blockedLandRouteTurnsBackWithoutCreditingTheReceiver() {
        class CutRoad implements SimTerrain {
            boolean cut;

            @Override
            public boolean isSettleable(int x, int z) { return !cut || x != 48; }

            @Override
            public double foodYield(int x, int z) { return 1.0; }
        }
        CutRoad terrain = new CutRoad();
        SandboxSim sim = scene(terrain);
        int owner = polity(sim, "河谷");
        City source = town(sim, owner, 32, 300);
        City target = town(sim, owner, 72, 0);
        GrainShipments shipments = shipments(sim);
        assertTrue(shipments.canDispatch(sim, source, target));
        shipments.dispatch(sim, source, target, 20, false);
        shipments.advance(sim);
        assertEquals(40, shipments.snapshot().getFirst().currentX());
        terrain.cut = true;

        shipments.advance(sim);

        assertEquals(0, target.food);
        assertEquals(300, source.food);
        assertTrue(shipments.snapshot().isEmpty());
    }

    @Test
    void warehouseUnloadsOnlyAvailableRoomAndHoldsOverflowUntilItCanReturn() {
        SandboxSim sim = scene(SimTerrain.allLand());
        int owner = polity(sim, "河谷");
        City source = town(sim, owner, 32, 500);
        City target = town(sim, owner, 40, 0);
        int capacity = source.population * SimRules.FOOD_STORE_MAX_DAYS;
        GrainShipments shipments = shipments(sim);
        assertTrue(shipments.canDispatch(sim, source, target));
        shipments.dispatch(sim, source, target, 20, false);
        source.food = capacity;
        target.food = capacity - 3;

        shipments.advance(sim);

        assertEquals(capacity, target.food);
        assertTrue(shipments.snapshot().getFirst().returning());
        assertEquals(17, shipments.snapshot().getFirst().amount());
        assertEquals(target.x, shipments.snapshot().getFirst().currentX());

        shipments.advance(sim);

        assertEquals(capacity, source.food);
        assertEquals(source.x, shipments.snapshot().getFirst().currentX());
        assertEquals(17, shipments.snapshot().getFirst().amount());
        source.food -= 17;
        shipments.advance(sim);
        shipments.advance(sim);
        assertEquals(capacity, source.food);
        assertTrue(shipments.snapshot().isEmpty());
    }

    private static int aidReceived(SandboxSim sim, int donor, int recipient) {
        return sim.diplomacy().memory().between(donor, recipient).aidSent().food();
    }

    private static SandboxSim scene(SimTerrain terrain) {
        SandboxSim sim = new SandboxSim(411L, 160, terrain);
        sim.setAutoDisasterEnabled(false);
        sim.setTrialFrontier(true);
        sim.setMarchSpeed(8);
        return sim;
    }

    private static int polity(SandboxSim sim, String name) {
        int id = sim.foundPolity(name, 0xFFAABBCC);
        sim.polity(id).expansionPaused = true;
        return id;
    }

    private static City town(SandboxSim sim, int owner, int x, int food) {
        City city = sim.city(sim.foundCityForce(owner, x, 64, 20, "镇" + x));
        city.food = food;
        return city;
    }

    private static GrainShipments shipments(SandboxSim sim) {
        return sim.diplomacy().grainShipments;
    }
}
