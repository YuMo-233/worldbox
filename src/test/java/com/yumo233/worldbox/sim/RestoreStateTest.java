package com.yumo233.worldbox.sim;

import com.yumo233.worldbox.sim.internal.SandboxSim;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;


/**
 * 存档恢复（M6-3 / M6-6 的纯数据半场）：{@code currentState()} → {@code restoreState()} 后状态一致，
 * 且 {@code next*Id} 严格按存档值走（恢复后立刻开城不会撞 id）。
 */
class RestoreStateTest {

    private static final int SIZE = 512;

    private static SandboxSim fresh() {
        return new SandboxSim(424242L, SIZE, SimTerrain.allLand());
    }

    /** 造一个有点内容的局：两个王国、三座城（其中一座故意改成 tier4 施工中）、一支军队。 */
    private static SandboxSim populated() {
        SandboxSim sim = fresh();
        int a = sim.foundPolity("甲", 0xFF112233);
        int b = sim.foundPolity("乙", 0xFF445566);
        int c1 = sim.foundCityForce(a, 100, 100, 60, "一城");
        sim.foundCityForce(a, 300, 300, 120, "二城");
        sim.foundCityForce(b, 150, 350, 90, "三城");
        sim.setSpeed(2);
        sim.setSettleMinDistance(88);
        sim.setMarchSpeed(7);
        sim.setTechFoodThreshold(250);
        sim.setPlayerPolity(a);

        // 注意顺序：每 tick 会把驻军重算成 population/10，所以「手改存档值」必须放在 tick 之后
        for (int i = 0; i < 12; i++) {
            sim.tick();
        }
        City first = sim.city(c1);
        first.tier = 4;
        first.troops = 41;
        first.tech = 77;

        sim.spawnArmy(c1, 20);
        return sim;
    }

    @Test
    void round_trip_keeps_everything() {
        SandboxSim original = populated();
        SimStateRecord state = original.currentState();

        SandboxSim restored = fresh();
        restored.restoreState(SimStateRecord.decode(state.encode()));

        assertEquals(original.day(), restored.day(), "day 必须一致");
        assertEquals(original.speed(), restored.speed(), "speed 必须一致");
        assertEquals(original.cities().size(), restored.cities().size());
        assertEquals(original.armies().size(), restored.armies().size());
        assertEquals(original.polities().size(), restored.polities().size());
        assertEquals(original.settleMinDistance(), restored.settleMinDistance());
        assertEquals(original.marchSpeed(), restored.marchSpeed());
        assertEquals(original.techFoodThreshold(), restored.techFoodThreshold());
        assertEquals(original.playerPolityId(), restored.playerPolityId());
        assertEquals(original.nextCityId(), restored.nextCityId());
        assertEquals(original.nextArmyId(), restored.nextArmyId());
        assertEquals(original.nextPolityId(), restored.nextPolityId());

        for (City city : original.cities()) {
            City other = restored.city(city.id);
            assertEquals(city.polityId, other.polityId);
            assertEquals(city.x, other.x);
            assertEquals(city.z, other.z);
            assertEquals(city.name, other.name);
            assertEquals(city.population, other.population, "城 #" + city.id + " 人口");
            assertEquals(city.food, other.food);
            assertEquals(city.happiness, other.happiness);
            assertEquals(city.tech, other.tech);
            assertEquals(city.tier, other.tier, "城的 tier 存档值要保住，不能按人口重算");
            assertEquals(city.walls, other.walls);
            assertEquals(city.troops, other.troops, "城的驻军存档值要保住");
            assertEquals(city.foundedDay, other.foundedDay);
        }
    }

    @Test
    void legacy_wall_count_is_read_but_stays_disabled_after_restore() {
        SandboxSim original = populated();
        City city = original.cities().iterator().next();
        city.walls = 3;
        SimStateRecord legacy = original.currentState();
        legacy.dataVersion = 17;

        SimStateRecord decoded = SimStateRecord.decode(legacy.encode());
        assertEquals(17, decoded.dataVersion);
        assertEquals(3, decoded.cities.getFirst().walls(), "旧版城墙字段仍应可读");

        SandboxSim restored = fresh();
        restored.restoreState(decoded);
        assertEquals(0, restored.city(city.id).walls, "旧版城墙数不能启用现行机制中的城墙");
        SimStateRecord resaved = SimStateRecord.decode(restored.currentState().encode());
        assertEquals(0, resaved.cities.getFirst().walls(), "再次存档应写入已归零的城墙数");
    }

    @Test
    void city_materials_survive_snapshot_and_save_round_trip() {
        SandboxSim original = fresh();
        int polityId = original.foundPolity("甲", 0xFF112233);
        int cityId = original.foundCityForce(polityId, 100, 100, 60, "一城");
        City city = original.city(cityId);
        assertEquals(List.of(1, 1, 0, 0, 0), materials(city));
        assertFalse(city.hasSavedMaterials);

        city.wood = 0;
        city.stone = 21;
        city.coal = 13;
        city.iron = 8;
        city.diamond = 5;
        List<Integer> expected = List.of(0, 21, 13, 8, 5);
        City snapshot = original.snapshot().city(cityId);
        assertEquals(expected, materials(snapshot));
        assertFalse(snapshot.hasSavedMaterials);

        SandboxSim restored = fresh();
        restored.restoreState(SimStateRecord.decode(original.currentState().encode()));
        assertEquals(expected, materials(restored.city(cityId)));
        assertTrue(restored.city(cityId).hasSavedMaterials);
        assertTrue(restored.snapshot().city(cityId).hasSavedMaterials);
    }

    @Test
    void v17_sim_save_defaults_missing_city_materials() {
        SandboxSim original = populated();
        City city = original.cities().iterator().next();
        city.wood = 21;
        city.stone = 13;
        city.coal = 8;
        city.iron = 5;
        city.diamond = 3;

        SimStateRecord legacy = original.currentState();
        legacy.dataVersion = 17;
        SimStateRecord decoded = SimStateRecord.decode(legacy.encode());
        assertEquals(17, decoded.dataVersion);
        assertEquals(legacy.armies, decoded.armies);

        SandboxSim restored = fresh();
        restored.restoreState(decoded);
        for (City restoredCity : restored.cities()) {
            assertEquals(List.of(1, 1, 0, 0, 0), materials(restoredCity));
            assertFalse(restoredCity.hasSavedMaterials);
        }
    }

    private static List<Integer> materials(City city) {
        return List.of(city.wood, city.stone, city.coal, city.iron, city.diamond);
    }

    @Test
    void next_city_id_comes_from_the_record() {
        SandboxSim original = populated();
        SimStateRecord state = original.currentState();
        // 手改一个明显更大的 next id：恢复后必须用它，不是重新数
        state.nextCityId = 900;

        SandboxSim restored = fresh();
        restored.restoreState(state);

        assertEquals(900, restored.nextCityId());
        int polity = restored.foundPolity("丙", 0xFF778899);
        int newCity = restored.foundCityForce(polity, 400, 100, 60, "新城");
        assertEquals(900, newCity, "恢复后新开的城要接着存档里的 nextCityId 走");
        assertEquals(901, restored.nextCityId());
        assertEquals(1L, restored.cities().stream().filter(city -> city.id == newCity).count(),
                "新 id 不该和已有的城撞");
    }

    @Test
    void duplicate_ids_in_record_are_not_fatal() {
        SimStateRecord state = populated().currentState();
        state.nextCityId = 1; // 故意写小：实现会取 max(存档值, 现有最大 + 1)
        SandboxSim restored = fresh();
        restored.restoreState(state);
        int maxExisting = restored.cities().stream().mapToInt(city -> city.id).max().orElse(0);
        assertTrue(restored.nextCityId() > maxExisting,
                "nextCityId 至少要大于现有最大 id，实际 " + restored.nextCityId());
    }

    @Test
    void unknown_version_is_rejected() {
        SimStateRecord state = populated().currentState();
        state.dataVersion = 99;
        assertThrows(IllegalArgumentException.class, () -> fresh().restoreState(state));
    }

    @Test
    void null_state_resets_to_empty() {
        SandboxSim sim = populated();
        sim.restoreState(null);
        assertEquals(0, sim.cities().size());
        assertEquals(0, sim.polities().size());
        assertEquals(0, sim.armies().size());
        assertEquals(0L, sim.day());
        assertEquals(0, sim.speed());
        assertEquals(1, sim.nextCityId());
        assertEquals(1, sim.nextArmyId());
        assertEquals(1, sim.nextPolityId());
    }

    @Test
    void restore_replaces_previous_world_instead_of_merging() {
        SandboxSim sim = populated();
        SimStateRecord state = new SimStateRecord();
        state.seed = sim.seed();
        state.day = 5;
        state.speed = 1;
        state.settleMinDistance = 100;
        state.marchSpeedBlocksPerDay = 4;
        state.techFoodThreshold = 100;
        state.nextCityId = 7;
        state.nextArmyId = 1;
        state.nextPolityId = 2;
        List<SimStateRecord.PolityRecord> polities = new ArrayList<>();
        polities.add(new SimStateRecord.PolityRecord(1, "独国", 0xFF00FF00, 5));
        state.polities = polities;
        List<SimStateRecord.CityRecord> cities = new ArrayList<>();
        cities.add(new SimStateRecord.CityRecord(5, 1, 64, 64, "独城", 60, 300, 6, 50, 0, 2, 1, 0L));
        state.cities = cities;

        sim.restoreState(state);

        assertEquals(1, sim.cities().size(), "旧局的三座城要全被替换掉");
        assertEquals(1, sim.polities().size());
        assertEquals(0, sim.armies().size());
        assertEquals(5, sim.city(5).id);
        assertEquals("独国", sim.polity(1).name);
        assertEquals(1, sim.polity(1).cityIds.size(), "王国的城列表要从城的归属重建");
        assertEquals(5, sim.polity(1).capitalCityId, "首都没了就落到第一座城上");
        assertEquals(7, sim.nextCityId());
    }

    @Test
    void restoration_does_not_need_builder_state() {
        // 存档只记模拟层；恢复后城照样能被查询、被 tick（方块由建造器按新表重铺）
        SandboxSim restored = fresh();
        restored.restoreState(populated().currentState());
        long before = restored.day();
        restored.tick();
        assertEquals(before + 1, restored.day());
        for (City city : restored.cities()) {
            assertTrue(restored.city(city.id) != null);
        }
    }
}
