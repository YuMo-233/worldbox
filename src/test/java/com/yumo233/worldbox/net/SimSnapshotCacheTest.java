package com.yumo233.worldbox.net;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.sim.CreatureSpecies;
import com.yumo233.worldbox.sim.ResidentActivity;
import com.yumo233.worldbox.sim.CreatureState;
import com.yumo233.worldbox.sim.ResidentJob;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.Stance;
import com.yumo233.worldbox.sim.internal.SandboxSim;

class SimSnapshotCacheTest {
    private static final UUID FIRST = new UUID(0, 1);
    private static final UUID SECOND = new UUID(0, 2);
    private static final List<String> RECENTS = List.of("settle", "rain");
    private static final List<SimControl.Point> CENTERS = List.of(new SimControl.Point(150, 150));

    private static SandboxSim board(int population) {
        SandboxSim sim = new SandboxSim(8888, 1024);
        int north = sim.foundPolity("北国", 0xff3366cc);
        int south = sim.foundPolity("南国", 0xffcc6633);
        sim.foundCity(north, 150, 150, population, "北城");
        sim.foundCity(south, 350, 150, population, "南城");
        sim.setSpeed(0);
        return sim;
    }

    private static SimSnapshot fresh(SandboxSim sim, List<SimControl.Point> centers, int phase, List<String> recents) {
        return SimSyncService.baseWorld(sim.snapshot(), phase, recents,
                SimSyncService.activeResidentInfos(sim, centers), SimSyncService.activeCreatureInfos(sim));
    }

    @Test
    void pausedWorldAndPlayerViewsAreReusedWhileSettingsAndPermissionStayPersonal() {
        SandboxSim sim = board(20);
        sim.addCreature(CreatureSpecies.SHEEP, 190, 120);
        var state = new SimSyncService.ServerState();
        SimSnapshot first = state.update(sim, CENTERS, SimSnapshot.PHASE_RUNNING, RECENTS);
        assertTrue(state.cache.assembled);
        var firstView = state.playerView(FIRST, false);
        var secondView = state.playerView(SECOND, false);

        for (int tick = 1; tick < 240; tick++) {
            assertSame(first, state.update(sim, CENTERS, SimSnapshot.PHASE_RUNNING, RECENTS));
            assertFalse(state.cache.assembled);
            assertSame(firstView, state.playerView(FIRST, false));
        }

        var settings = state.store.forPlayer(FIRST);
        settings.selectedKind = SimSnapshot.SELECT_CITY;
        settings.selectedId = 1;
        settings.setFlag("labels", false);
        settings.setTerritoryMode("outline");
        assertSame(first, state.update(sim, CENTERS, SimSnapshot.PHASE_RUNNING, RECENTS));
        SimSnapshot changed = state.playerView(FIRST, true).snapshot;
        assertEquals(1, changed.selectedId());
        assertTrue(changed.godAllowed());
        assertFalse(changed.labels());
        assertTrue(changed.territoryOutline());
        assertSame(secondView, state.playerView(SECOND, false));
        assertFalse(state.playerView(FIRST, false).snapshot.godAllowed());
    }

    @Test
    void stationaryResidentActionRefreshesCachedPositionsAndReleaseShowsReturnHome() {
        SandboxSim sim = board(20);
        var city = sim.city(1);
        var resident = sim.residentsOf(1).getFirst();
        var state = new SimSyncService.ServerState();
        assertTrue(sim.nearby().trackResident(resident, city, 5, 245, 64, 150, 0, ResidentActivity.RESTING));
        SimSnapshot resting = state.update(sim, CENTERS, SimSnapshot.PHASE_RUNNING, RECENTS);
        assertEquals(ResidentActivity.RESTING, activityOf(resting, resident.id));

        assertTrue(sim.nearby().trackResident(resident, city, 5, 245, 64, 150, 0, ResidentActivity.COOKING));
        SimSnapshot cooking = state.update(sim, CENTERS, SimSnapshot.PHASE_RUNNING, RECENTS);
        assertNotEquals(resting.signature(), cooking.signature());
        assertEquals(ResidentActivity.COOKING, activityOf(cooking, resident.id));

        sim.nearby().releaseResident(resident.id, 5);
        SimSnapshot released = state.update(sim, CENTERS, SimSnapshot.PHASE_RUNNING, RECENTS);
        assertEquals(ResidentActivity.GOING_HOME, activityOf(released, resident.id));
    }

    private static ResidentActivity activityOf(SimSnapshot snapshot, int residentId) {
        return snapshot.residents().stream().filter(row -> row.id() == residentId).findFirst().orElseThrow().activity();
    }

    @Test
    void repeatedPausedRequestsSendOnlyToTheRequesterAndKeepExactAnimalRows() {
        SandboxSim sim = board(20);
        sim.creatures().configure(512, 8, 0, false, 1, 1);
        List<CreatureSpecies> species = CreatureSpecies.ALL;
        for (int i = 0; i < 512; i++) {
            sim.creatures().add(species.get(i % species.size()), i, i + 1);
        }
        var state = new SimSyncService.ServerState();
        SimSnapshot world = state.update(sim, CENTERS, SimSnapshot.PHASE_RUNNING, RECENTS);
        assertEquals(512, world.creatures().size());
        assertEquals(species, world.creatures().stream().map(SimSnapshot.CreatureInfo::species).distinct().toList());
        assertEquals(512, world.creatures().getLast().id());
        var settings = state.store.forPlayer(FIRST);
        settings.selectedKind = SimSnapshot.SELECT_CITY;
        settings.selectedId = 1;
        SimSnapshot firstSend = state.forSend(FIRST, true, true, 100);
        assertEquals(100L, firstSend.nextTickInMillis());
        assertEquals(world.creatures(), SimSnapshot.decode(firstSend.encode()).creatures());
        state.forSend(SECOND, false, false, 100);
        state.markSent(FIRST);
        state.markSent(SECOND);

        for (int request = 0; request < 5; request++) {
            assertSame(world, state.update(sim, CENTERS, SimSnapshot.PHASE_RUNNING, RECENTS));
            assertFalse(state.cache.assembled);
            assertArrayEquals(firstSend.encode(), state.forSend(FIRST, true, true, 100).encode());
            assertNull(state.forSend(SECOND, false, false, 100));
        }
    }

    @Test
    void selectedCityStockIsPrivateAndRefreshesWithoutRebuildingTheWorld() {
        SandboxSim sim = board(20);
        sim.bindPlayerPolity(FIRST.toString(), 1);
        sim.bindPlayerPolity(SECOND.toString(), 2);
        sim.setStance(1, 2, Stance.ALLIANCE);
        var city = sim.city(1);
        city.wood = 51;
        city.stone = 43;
        city.coal = 7;
        city.iron = 0;
        city.diamond = 2;
        var state = new SimSyncService.ServerState();
        UUID spectator = new UUID(0, 3);
        for (UUID player : List.of(FIRST, SECOND, spectator)) {
            var settings = state.store.forPlayer(player);
            settings.selectedKind = SimSnapshot.SELECT_CITY;
            settings.selectedId = 1;
        }
        SimSnapshot world = state.update(sim, CENTERS, SimSnapshot.PHASE_RUNNING, RECENTS);
        assertNull(world.selectedCityStock(1));
        SimSnapshot owner = state.forSend(FIRST, false, false, 100);
        assertEquals(new SimSnapshot.CityStock(51, 43, 7, 0, 2), SimSnapshot.decode(owner.encode()).selectedCityStock(1));
        assertNull(state.forSend(SECOND, true, false, 100).selectedCityStock(1));
        assertNull(state.forSend(spectator, false, false, 100).selectedCityStock(1));
        state.markSent(FIRST);
        state.markSent(SECOND);
        state.markSent(spectator);

        city.iron = 8;
        assertSame(world, state.update(sim, CENTERS, SimSnapshot.PHASE_RUNNING, RECENTS));
        assertFalse(state.cache.assembled);
        SimSnapshot changed = state.forSend(FIRST, false, false, 100);
        assertEquals(new SimSnapshot.CityStock(51, 43, 7, 8, 2), SimSnapshot.decode(changed.encode()).selectedCityStock(1));
        assertNull(state.forSend(SECOND, true, false, 100));
        assertNull(state.forSend(spectator, false, false, 100));
        state.markSent(FIRST);
        assertNull(state.forSend(FIRST, false, false, 100));

        sim.bindPlayerPolity(FIRST.toString(), 2);
        state.update(sim, CENTERS, SimSnapshot.PHASE_RUNNING, RECENTS);
        SimSnapshot permissionRevoked = state.forSend(FIRST, false, false, 100);
        assertNull(SimSnapshot.decode(permissionRevoked.encode()).selectedCityStock(1));
    }

    @Test
    void sameDayNewArmyOrderAndDiplomacyMatchFreshProjection() {
        SandboxSim sim = board(200);
        sim.setStance(1, 2, Stance.WAR);
        int army = sim.spawnArmy(1, 15);
        assertTrue(army > 0);
        var cache = new SimSyncService.SnapshotCache();
        SimSnapshot before = cache.update(sim, CENTERS, SimSnapshot.PHASE_RUNNING, RECENTS);
        sim.orderArmy(army, 2);
        SimSnapshot ordered = cache.update(sim, CENTERS, SimSnapshot.PHASE_RUNNING, RECENTS);
        assertEquals(before.day(), ordered.day());
        assertEquals(2, ordered.army(army).targetCityId());
        assertNotEquals(before.signature(), ordered.signature());
        assertArrayEquals(fresh(sim, CENTERS, SimSnapshot.PHASE_RUNNING, RECENTS).encode(), ordered.encode());

        sim.setStance(1, 2, Stance.ALLIANCE);
        List<String> recents = List.of("lightning");
        SimSnapshot changed = cache.update(sim, CENTERS, SimSnapshot.PHASE_ENDED, recents);
        assertArrayEquals(fresh(sim, CENTERS, SimSnapshot.PHASE_ENDED, recents).encode(), changed.encode());
    }

    @Test
    void residentCentersBodyMovementAndAnimalsRefreshDuringPause() {
        SandboxSim sim = board(300);
        var sheep = sim.addCreature(CreatureSpecies.SHEEP, 260, 250);
        var cache = new SimSyncService.SnapshotCache();
        SimSnapshot first = cache.update(sim, CENTERS, SimSnapshot.PHASE_RUNNING, RECENTS);
        List<SimControl.Point> movedCenters = List.of(new SimControl.Point(350, 150));
        SimSnapshot moved = cache.update(sim, movedCenters, SimSnapshot.PHASE_RUNNING, RECENTS);
        assertFalse(cache.assembled);
        assertNotEquals(first.residents(), moved.residents());
        assertArrayEquals(fresh(sim, movedCenters, SimSnapshot.PHASE_RUNNING, RECENTS).encode(), moved.encode());

        var resident = sim.residentsOf(2).getFirst();
        assertTrue(sim.nearby().trackResident(resident, sim.city(2), 4, 355, 154, 0));
        assertTrue(sim.nearby().trackCreature(sheep, 5, 270, 250, 0));
        SimSnapshot bodies = cache.update(sim, movedCenters, SimSnapshot.PHASE_RUNNING, RECENTS);
        assertFalse(cache.assembled);
        assertEquals(List.of(new SimSnapshot.CreatureInfo(sheep.id, CreatureSpecies.SHEEP,
                CreatureState.IDLE, sheep.health, 270, 250)), bodies.creatures());
        assertArrayEquals(fresh(sim, movedCenters, SimSnapshot.PHASE_RUNNING, RECENTS).encode(), bodies.encode());

        sim.removeCreature(sheep.id, "test");
        var wolf = sim.addCreature(CreatureSpecies.WOLF, 270, 250);
        SimSnapshot differentAnimal = cache.update(sim, movedCenters, SimSnapshot.PHASE_RUNNING, RECENTS);
        assertEquals(List.of(new SimSnapshot.CreatureInfo(wolf.id, CreatureSpecies.WOLF,
                CreatureState.IDLE, wolf.health, 270, 250)), differentAnimal.creatures());
        assertNotEquals(bodies.signature(), differentAnimal.signature());
        assertSame(differentAnimal, cache.update(sim, movedCenters, SimSnapshot.PHASE_RUNNING, RECENTS));
    }

    @Test
    void animalHealthAndStateRefreshAndSendWithoutMovementOrNewDay() {
        SandboxSim sim = board(20);
        sim.creatures().configure(512, 8, 0, false, 1, 1);
        var locust = sim.addCreature(CreatureSpecies.LOCUST, 900, 900);
        var bandit = sim.addCreature(CreatureSpecies.BANDIT, 840, 840);
        assertTrue(sim.nearby().trackCreature(bandit, 5, 840, 840, 0));
        var state = new SimSyncService.ServerState();
        SimSnapshot initial = state.update(sim, CENTERS, SimSnapshot.PHASE_RUNNING, RECENTS);
        state.forSend(FIRST, false, false, 100);
        state.markSent(FIRST);

        // 0 与两只动物的编号不同相，蝗虫自然衰退，不做移动决策。
        sim.creatures().tick(sim, 0);
        SimSnapshot injured = state.update(sim, CENTERS, SimSnapshot.PHASE_RUNNING, RECENTS);
        var injuredLocust = injured.creatures().getFirst();
        assertFalse(state.cache.assembled);
        assertEquals(initial.day(), injured.day());
        assertEquals(new SimSnapshot.CreatureInfo(locust.id, CreatureSpecies.LOCUST,
                CreatureState.IDLE, locust.health, 900, 900), injuredLocust);
        assertTrue(injuredLocust.health() < initial.creatures().getFirst().health());
        assertEquals(injured.creatures(), SimSnapshot.decode(state.forSend(FIRST, false, false, 100).encode()).creatures());
        state.markSent(FIRST);

        // 强盗进入游荡，真身位置不变。
        sim.creatures().tick(sim, bandit.id);
        SimSnapshot wandering = state.update(sim, CENTERS, SimSnapshot.PHASE_RUNNING, RECENTS);
        assertFalse(state.cache.assembled);
        assertEquals(injured.day(), wandering.day());
        assertEquals(injuredLocust, wandering.creatures().getFirst());
        assertEquals(new SimSnapshot.CreatureInfo(bandit.id, CreatureSpecies.BANDIT,
                CreatureState.WANDER, bandit.health, 840, 840), wandering.creatures().getLast());
        assertEquals(wandering.creatures(), SimSnapshot.decode(state.forSend(FIRST, false, false, 100).encode()).creatures());
        assertSame(wandering, state.update(sim, CENTERS, SimSnapshot.PHASE_RUNNING, RECENTS));
    }

    @Test
    void residentJobChangesRefreshCachedSnapshotAndSendWhilePaused() {
        SandboxSim sim = board(20);
        var state = new SimSyncService.ServerState();
        var initial = state.update(sim, CENTERS, SimSnapshot.PHASE_RUNNING, RECENTS);
        var before = initial.residents().stream().filter(row -> row.duty() == 0).findFirst().orElseThrow();
        state.forSend(FIRST, false, false, 100);
        state.markSent(FIRST);

        sim.resident(before.id()).job = ResidentJob.CHILD;
        sim.nearby().invalidateResidentSample();
        var updated = state.update(sim, CENTERS, SimSnapshot.PHASE_RUNNING, RECENTS);
        assertFalse(state.cache.assembled);
        assertEquals(initial.day(), updated.day());
        assertNotEquals(initial.signature(), updated.signature());
        var sent = state.forSend(FIRST, false, false, 100);
        var after = SimSnapshot.decode(sent.encode()).residents().stream()
                .filter(row -> row.id() == before.id()).findFirst().orElseThrow();
        assertEquals(new SimSnapshot.ResidentInfo(before.id(), before.cityId(), before.duty(),
                before.x(), before.z(), ResidentJob.CHILD, before.appearance(), before.activity()), after);
    }

    @Test
    void resumeAdvancesAndRoundResetDropsPriorSendState() {
        SandboxSim sim = board(20);
        var state = new SimSyncService.ServerState();
        SimSnapshot first = state.update(sim, CENTERS, SimSnapshot.PHASE_RUNNING, RECENTS);
        state.lastSentSignature.put(FIRST, first.signature());
        sim.setSpeed(8);
        SimSnapshot resumed = state.update(sim, CENTERS, SimSnapshot.PHASE_RUNNING, RECENTS);
        assertEquals(8, resumed.speed());
        assertEquals(first.day(), resumed.day());
        sim.tick();
        SimSnapshot day = state.update(sim, CENTERS, SimSnapshot.PHASE_RUNNING, RECENTS);
        assertEquals(first.day() + 1, day.day());
        assertTrue(state.lastSentSignature.containsKey(FIRST));

        var oldView = state.playerView(FIRST, true);
        sim.resetToEmpty();
        SimSnapshot nextRound = state.update(sim, CENTERS, SimSnapshot.PHASE_IDLE, RECENTS);
        assertTrue(state.lastSentSignature.isEmpty());
        assertEquals(0, nextRound.day());
        assertTrue(nextRound.cities().isEmpty());
        assertNotSame(oldView, state.playerView(FIRST, false));
    }
}
