package com.yumo233.worldbox.sim;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.yumo233.worldbox.sim.internal.SandboxSim;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

import org.junit.jupiter.api.Test;

/**
 * 存档编解码（M6-3）：往返一致 + 坏档不许崩。
 *
 * <p>这里刻意不引 Gson 测一遍——字节流是落盘的权威路径；Gson 只用来「外部灌数据」，
 * 字段名是固定的 record 组件名，没有需要验证的技巧。覆盖三种规模：空军队、500 城、乱码。</p>
 */
class SimStateRecordTest {

    private static SimStateRecord sample() {
        List<SimStateRecord.PolityRecord> polities = new ArrayList<>();
        polities.add(new SimStateRecord.PolityRecord(1, "玩家部落", 0xFF4FA3FF, 1));
        polities.add(new SimStateRecord.PolityRecord(2, "曹", 0xFFFF6B4A, 2));
        List<SimStateRecord.CityRecord> cities = new ArrayList<>();
        cities.add(new SimStateRecord.CityRecord(1, 1, 512, 512, "云起城", 60, 300, 6, 50, 0, 2, 1, 0L,
                "expand", 0, 0.375d));
        List<SimStateRecord.ArmyRecord> armies = new ArrayList<>();
        armies.add(new SimStateRecord.ArmyRecord(1, 2, 2, 600, 500, 30, 3, true));
        return new SimStateRecord(SimStateRecord.DATA_VERSION, 12345L, 1200L, 1, 100, 4, 100, 1, 2, 2, 3, polities, cities, armies);
    }

    @Test
    void round_trip_keeps_every_field() {
        SimStateRecord original = sample();
        original.nextResidentId = 501;
        SimStateRecord back = SimStateRecord.decode(original.encode());

        assertEquals(SimStateRecord.DATA_VERSION, back.dataVersion);
        assertEquals(12345L, back.seed);
        assertEquals(1200L, back.day);
        assertEquals(1, back.speed);
        assertEquals(100, back.settleMinDistance);
        assertEquals(4, back.marchSpeedBlocksPerDay);
        assertEquals(100, back.techFoodThreshold);
        assertEquals(1, back.playerPolityId);
        assertEquals(2, back.nextCityId);
        assertEquals(2, back.nextArmyId);
        assertEquals(3, back.nextPolityId);
        assertEquals(501, back.nextResidentId);
        assertEquals(1, back.cityCount());
        assertEquals(1, back.armyCount());

        SimStateRecord.PolityRecord polity = back.polities.get(0);
        assertEquals(1, polity.id());
        assertEquals("玩家部落", polity.name());
        assertEquals(0xFF4FA3FF, polity.colorArgb());
        assertEquals(1, polity.capitalCityId());

        SimStateRecord.CityRecord city = back.cities.get(0);
        assertEquals(1, city.id());
        assertEquals(1, city.polityId());
        assertEquals(512, city.x());
        assertEquals(512, city.z());
        assertEquals("云起城", city.name());
        assertEquals(60, city.population());
        assertEquals(300, city.food());
        assertEquals(6, city.troops());
        assertEquals(50, city.happiness());
        assertEquals(0, city.tech());
        assertEquals(2, city.tier());
        assertEquals(1, city.walls());
        assertEquals(0L, city.foundedDay());
        assertEquals(0.375d, city.growthResidue(), "人口增长零头要原样读回来");

        SimStateRecord.ArmyRecord army = back.armies.get(0);
        assertEquals(1, army.id());
        assertEquals(2, army.polityId());
        assertEquals(2, army.homeCityId());
        assertEquals(600, army.x());
        assertEquals(500, army.z());
        assertEquals(30, army.strength());
        assertEquals(3, army.targetCityId());
        assertEquals(true, army.marching());
    }

    @Test
    void v10_keeps_campaign_fields_without_a_resident_cursor() {
        SimStateRecord original = sample();
        original.dataVersion = 10;
        original.nextResidentId = 501;
        original.armies.set(0, new SimStateRecord.ArmyRecord(1, 2, 2, 600, 500, 30, 3, true, true));
        original.relations.add(new SimStateRecord.RelationRecord(42, "WAR", 12, 5));
        original.conflicts.add(new SimStateRecord.ConflictRecord(42, 12, 0, "ACTIVE",
                1, 30, 20, 3, 4, 0, 0, 0, 0));
        original.vacancies.add(new SimStateRecord.VacancyRecord(2, "先王"));
        original.players.add(new SimStateRecord.PlayerRecord("player", 1));

        SimStateRecord restored = SimStateRecord.decode(original.encode());

        assertEquals(10, restored.dataVersion);
        assertEquals(1, restored.nextResidentId);
        assertEquals(original.armies, restored.armies);
        assertEquals(original.relations, restored.relations);
        assertEquals(original.conflicts, restored.conflicts);
        assertEquals(original.vacancies, restored.vacancies);
        assertEquals(original.players, restored.players);
    }

    @Test
    void round_trip_with_empty_armies() {
        SimStateRecord original = sample();
        original.armies = new ArrayList<>();
        SimStateRecord back = SimStateRecord.decode(original.encode());
        assertEquals(0, back.armies.size());
        assertEquals(1, back.cityCount());
    }

    @Test
    void round_trip_with_500_cities() {
        SimStateRecord original = new SimStateRecord();
        original.seed = 20251205L;
        original.day = 40L;
        original.speed = 0;
        original.nextCityId = 501;
        original.nextArmyId = 1;
        original.nextPolityId = 1;
        List<SimStateRecord.CityRecord> cities = new ArrayList<>(500);
        for (int i = 1; i <= 500; i++) {
            cities.add(new SimStateRecord.CityRecord(i, 1, 10 * i, 20 * i, "城" + i, 60 + i,
                    300, 6, 50, 0, 2, 1, i));
        }
        original.cities = cities;

        SimStateRecord back = SimStateRecord.decode(original.encode());
        assertEquals(500, back.cityCount());
        assertEquals(501, back.nextCityId, "nextCityId 要按存档里的值原样回来");
        assertEquals(560, back.cities.get(499).population(), "第 500 座城人口是 60+500");
        assertEquals("城500", back.cities.get(499).name());
        assertEquals(10 * 500, back.cities.get(499).x());
    }

    @Test
    void saved_orders_follow_the_world_but_v12_still_loads_without_them() {
        var state = sample();
        state.advisorOrders = new byte[] {1, 2, 3};
        assertArrayEquals(state.advisorOrders, SimStateRecord.decode(state.encode()).advisorOrders);
        state.dataVersion = SimStateRecord.EMPEROR_ORDERS_VERSION;
        var previous = SimStateRecord.decode(state.encode());
        assertEquals(0, previous.advisorOrders.length);
        assertEquals(state.cities, previous.cities);
        assertEquals(state.armies, previous.armies);
    }

    @Test
    void civic_jobs_follow_v28_sections_and_default_to_empty_in_the_previous_format() {
        var state = sample();
        state.dataVersion = SimStateRecord.CIVIC_JOBS_VERSION;
        state.civicJobs = new byte[] {11, 12, 13};
        state.advisorOrders = new byte[] {21, 22};
        state.expansionPauses.add(1);
        state.pendingAttacks.add(new SimStateRecord.PendingAttackRecord(1, 2, 1, 1234L));
        state.trialTime = SimControl.TRIAL_DAY_TICKS - 1;
        byte[] current = state.encode();

        var restored = SimStateRecord.decode(current);
        assertArrayEquals(state.civicJobs, restored.civicJobs);
        assertArrayEquals(state.advisorOrders, restored.advisorOrders);
        assertEquals(state.expansionPauses, restored.expansionPauses);
        assertEquals(state.pendingAttacks, restored.pendingAttacks);
        assertEquals(state.trialTime, restored.trialTime);

        state.dataVersion = 28;
        byte[] previous = state.encode();
        byte[] expectedPrefix = Arrays.copyOf(current, current.length - Integer.BYTES - state.civicJobs.length);
        ByteBuffer.wrap(expectedPrefix).putInt(Integer.BYTES, 28);
        assertArrayEquals(expectedPrefix, previous);

        var legacy = SimStateRecord.decode(previous);
        assertEquals(0, legacy.civicJobs.length);
        assertArrayEquals(state.advisorOrders, legacy.advisorOrders);
        assertEquals(state.expansionPauses, legacy.expansionPauses);
        assertEquals(state.pendingAttacks, legacy.pendingAttacks);
        assertEquals(state.trialTime, legacy.trialTime);
    }

    @Test
    void civic_jobs_reject_an_invalid_length_or_a_truncated_payload() {
        var state = sample();
        state.dataVersion = SimStateRecord.CIVIC_JOBS_VERSION;
        state.civicJobs = new byte[] {11, 12, 13};
        byte[] bytes = state.encode();
        assertThrows(IllegalArgumentException.class,
                () -> SimStateRecord.decode(Arrays.copyOf(bytes, bytes.length - 1)));

        int lengthOffset = bytes.length - Integer.BYTES - state.civicJobs.length;
        ByteBuffer.wrap(bytes).putInt(lengthOffset, SimStateRecord.MAX_CIVIC_JOBS_BYTES + 1);
        assertThrows(IllegalArgumentException.class, () -> SimStateRecord.decode(bytes));
    }

    @Test
    void trial_life_resumes_housing_and_refuge_from_the_simulation_snapshot() {
        var sim = new SandboxSim(12345L, 1024);
        sim.restoreState(sample());
        sim.setTrialFrontier(true);
        sim.life().setCompletedHomes(1, 0);
        sim.life().setHousingShortageDays(1, 4);
        sim.life().setLastRelocationDay(1, 1170L);
        var journey = new TrialLifeState.RefugeJourney(1, 1, 0, 810, 512, 640, 514);
        sim.life().setRefuge(journey);

        var saved = sim.currentState();
        sim.life().completeHome(1);
        sim.life().removeRefuge(1);
        sim.restoreState(SimStateRecord.decode(saved.encode()));

        assertTrue(sim.life().hasHousingSurvey(1));
        assertEquals(0, sim.life().completedHomes(1));
        assertEquals(4, sim.life().housingShortageDays(1));
        assertEquals(1170L, sim.life().lastRelocationDay(1));
        assertEquals(journey, sim.life().refuge(1));
        assertEquals(saved.trialLife, sim.currentState().trialLife);

        sim.life().clearHousingSurvey(1);
        assertFalse(sim.life().hasHousingSurvey(1));
        assertEquals(0, sim.life().housingShortageDays(1));
        assertEquals(1170L, sim.life().lastRelocationDay(1));
        sim.resetToEmpty();
        assertEquals(-1L, sim.life().lastRelocationDay(1));
        assertNull(sim.life().refuge(1));
    }

    @Test
    void v30_appends_trial_life_after_the_v29_civic_jobs_block() {
        var state = sample();
        state.civicJobs = new byte[] {11, 12, 13};
        state.trialTime = SimControl.TRIAL_DAY_TICKS - 1;
        state.trialLife = new TrialLifeState.Snapshot(
                List.of(new TrialLifeState.CityEntry(1, new TrialLifeState.CityProgress(3, 5, 1190L))), List.of());
        byte[] current = state.encode();
        assertEquals(state.trialLife, SimStateRecord.decode(current).trialLife);

        state.dataVersion = 29;
        byte[] previous = state.encode();
        byte[] prefix = Arrays.copyOf(current, previous.length);
        ByteBuffer.wrap(prefix).putInt(Integer.BYTES, 29);
        assertArrayEquals(previous, prefix);

        var legacy = SimStateRecord.decode(previous);
        assertArrayEquals(state.civicJobs, legacy.civicJobs);
        assertEquals(state.trialTime, legacy.trialTime);
        assertEquals(TrialLifeState.Snapshot.EMPTY, legacy.trialLife);

        assertThrows(IllegalArgumentException.class,
                () -> SimStateRecord.decode(Arrays.copyOf(current, current.length - 1)));
        ByteBuffer.wrap(current).putInt(previous.length, Integer.MAX_VALUE);
        assertThrows(IllegalArgumentException.class, () -> SimStateRecord.decode(current));
    }

    @Test
    void only_a_started_trial_keeps_an_identified_expedition_after_it_loses_its_home() {
        var state = sample();
        var passenger = new SimStateRecord.ResidentRecord(75, 4, "江小苗", 0, 1180L, 12, 13, -1L,
                ResidentAppearance.founder(75).packed());
        state.armies.set(0, new SimStateRecord.ArmyRecord(1, 1, 4, 600, 500, 3, 0, true));
        state.colonyExpeditions.add(new SimStateRecord.ColonyExpeditionRecord(1, 590, 500, 100, 640, 500,
                1, 24, true, 12, 0L, List.of(), List.of(passenger), true, "旧城失守"));
        state.trialTime = 0;

        var sim = new SandboxSim(12345L, 1024);
        sim.restoreState(SimStateRecord.decode(state.encode()));
        var restored = sim.currentState();
        assertEquals(state.colonyExpeditions, restored.colonyExpeditions);
        assertEquals(state.armies, restored.armies);

        state.trialTime = -1;
        sim.restoreState(SimStateRecord.decode(state.encode()));
        assertTrue(sim.currentState().colonyExpeditions.isEmpty());
        assertTrue(sim.currentState().armies.isEmpty());
    }

    @Test
    void only_a_trial_return_can_restore_more_steps_than_the_original_supply_area_allows() {
        var state = sample();
        state.armies.set(0, new SimStateRecord.ArmyRecord(1, 1, 1, 600, 512, 3, 0, true));
        int mapSize = 1024;
        int mapStepLimit = mapSize * mapSize - 1;
        var returning = new SimStateRecord.ColonyExpeditionRecord(1, 512, 512, 32, 800, 512,
                1, 24, true, mapStepLimit);
        state.colonyExpeditions.add(returning);
        state.trialTime = 0;

        var sim = new SandboxSim(12345L, mapSize);
        sim.restoreState(SimStateRecord.decode(state.encode()));
        assertEquals(List.of(returning), sim.currentState().colonyExpeditions);

        state.trialTime = -1;
        sim.restoreState(SimStateRecord.decode(state.encode()));
        assertTrue(sim.currentState().colonyExpeditions.isEmpty());

        state.trialTime = 0;
        state.colonyExpeditions.set(0, new SimStateRecord.ColonyExpeditionRecord(1, 512, 512, 32, 800, 512,
                1, 24, false, mapStepLimit));
        sim.restoreState(SimStateRecord.decode(state.encode()));
        assertTrue(sim.currentState().colonyExpeditions.isEmpty());

        state.colonyExpeditions.set(0, new SimStateRecord.ColonyExpeditionRecord(1, 512, 512, 32, 800, 512,
                1, 24, true, mapStepLimit + 1));
        sim.restoreState(SimStateRecord.decode(state.encode()));
        assertTrue(sim.currentState().colonyExpeditions.isEmpty());
    }

    @Test
    void unknown_data_version_is_rejected_without_crash() {
        byte[] bytes = sample().encode();
        // 魔数占前 4 字节，第 5~8 字节是 dataVersion（writeInt 大端，低字节在末尾）
        bytes[7] = 99;
        SimStateRecord.UnsupportedVersionException ex =
                assertThrows(SimStateRecord.UnsupportedVersionException.class, () -> SimStateRecord.decode(bytes));
        assertTrue(ex.getMessage().contains("99"));
    }

    @Test
    void garbage_bytes_are_rejected_not_crashing() {
        byte[] randomBytes = new byte[64];
        new Random(7L).nextBytes(randomBytes);
        assertThrows(IllegalArgumentException.class, () -> SimStateRecord.decode(randomBytes));
    }

    @Test
    void too_short_bytes_are_rejected() {
        assertThrows(IllegalArgumentException.class, () -> SimStateRecord.decode(new byte[4]));
        assertThrows(IllegalArgumentException.class, () -> SimStateRecord.decode(null));
    }

    @Test
    void wrong_magic_is_rejected() {
        byte[] bytes = sample().encode();
        bytes[0] = (byte) 0xDE;
        bytes[1] = (byte) 0xAD;
        assertThrows(IllegalArgumentException.class, () -> SimStateRecord.decode(bytes));
    }

    @Test
    void summary_is_one_line() {
        String summary = sample().summary();
        assertEquals("day=1200 speed=1 cities=1 armies=1 version=" + SimStateRecord.DATA_VERSION, summary);
    }

    @Test
    void encoded_bytes_only_depend_on_values() {
        assertArrayEquals(sample().encode(), sample().encode(), "同一份数据两次编码必须逐字节相同");
    }
}
