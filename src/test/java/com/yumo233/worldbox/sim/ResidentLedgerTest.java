package com.yumo233.worldbox.sim;

import com.yumo233.worldbox.sim.internal.ResidentNames;
import com.yumo233.worldbox.sim.internal.SandboxSim;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;


/**
 * 居民名册（ADR 0018 / Item 110 分期 A1）的账本不变量。
 *
 * <p>这一期不画人、不走动，唯一的承诺是：模拟里真的有一群人，人口数就是名册里活人的个数，
 * 存档进出一圈之后还是同一群人、编号不撞。这里把这几条钉死在单测里。</p>
 */
class ResidentLedgerTest {

    private static final int SIZE = 512;
    private static final long SEED = 20261206L;

    private static SandboxSim fresh() {
        return new SandboxSim(SEED, SIZE, SimTerrain.allLand());
    }

    // ---------------------------------------------------------------- 名字

    @Test
    void name_is_deterministic_for_same_arguments() {
        String first = ResidentNames.name(SEED, 7, 42);
        assertEquals(first, ResidentNames.name(SEED, 7, 42), "同参数重复调用必须同名");
        assertEquals(first, ResidentNames.name(SEED, 7, 42), "再来一次也必须同名");
        assertFalse(first.isBlank());
        assertTrue(first.length() == 2 || first.length() == 3, "名字应是两字或三字，实际：" + first);
    }

    @Test
    void names_are_at_least_90_percent_distinct_across_city_and_serial() {
        Set<String> byCity = new HashSet<>();
        for (int cityId = 1; cityId <= 100; cityId++) {
            byCity.add(ResidentNames.name(SEED, cityId, 0));
        }
        assertTrue(byCity.size() >= 90, "100 个不同城、同序号至少 90% 不同，实际 " + byCity.size());

        Set<String> bySerial = new HashSet<>();
        for (int serial = 0; serial < 100; serial++) {
            bySerial.add(ResidentNames.name(SEED, 1, serial));
        }
        assertTrue(bySerial.size() >= 90, "同城 100 个序号至少 90% 不同，实际 " + bySerial.size());

        // 同城同序号、只换世界种子：不要求 100% 不同，但至少要大面积不同。
        Set<String> bySeed = new HashSet<>();
        for (long seed = 1; seed <= 100; seed++) {
            bySeed.add(ResidentNames.name(seed, 1, 0));
        }
        assertTrue(bySeed.size() >= 90, "100 个不同种子至少 90% 不同，实际 " + bySeed.size());

        assertNotEquals(ResidentNames.name(SEED, 1, 1), ResidentNames.name(SEED, 1, 2),
                "相邻序号不该总是同名");
    }

    // ---------------------------------------------------------------- 出生

    @Test
    void founding_a_city_spawns_one_resident_per_population() {
        SandboxSim sim = fresh();
        int polity = sim.foundPolity("甲", 0xFF112233);
        int cityId = sim.foundCityForce(polity, 100, 100, 40, "一城");

        City city = sim.city(cityId);
        List<Resident> roster = sim.residentsOf(cityId);
        assertEquals(40, city.population, "建城人口原样落地");
        assertEquals(40, roster.size(), "名册人数 = 人口");
        assertEquals(40, sim.residentCount());

        Set<Integer> ids = new HashSet<>();
        for (int i = 0; i < roster.size(); i++) {
            Resident resident = roster.get(i);
            assertEquals(i + 1, resident.id, "编号从 1 起连续发放");
            assertEquals(cityId, resident.cityId);
            assertEquals(ResidentDuty.CITIZEN, resident.duty, "A1 只产生 CITIZEN");
            assertEquals(sim.day(), resident.bornDay, "出生日 = 建城那天");
            assertEquals(ResidentNames.name(SEED, cityId, resident.id), resident.name,
                    "名字按 (seed, cityId, 编号) 确定性生成");
            assertTrue(ids.add(resident.id), "编号不能重复：" + resident.id);
        }
        assertEquals(41, sim.nextResidentId(), "下一个编号是 41");

        // population 0 也应至少落 1 个人：City 的老下限是 1，名册跟着守这条线。
        int emptyId = sim.foundCityForce(polity, 300, 300, 0, "空城");
        assertEquals(1, sim.city(emptyId).population);
        assertEquals(1, sim.residentsOf(emptyId).size());
    }

    // ---------------------------------------------------------------- 饥荒

    @Test
    void famine_removes_residents_and_never_reuses_ids() {
        SimTerrain dryUpland = new SimTerrain() {
            @Override
            public boolean isSettleable(int x, int z) { return false; }

            @Override
            public double foodYield(int x, int z) { return x == 100 ? 0.79d : 0.0d; }
        };
        SandboxSim sim = new SandboxSim(SEED, SIZE, dryUpland);
        int polity = sim.foundPolity("甲", 0xFF112233);
        int cityId = sim.foundCityForce(polity, 100, 100, 500, "饥荒城");
        City city = sim.city(cityId);
        city.food = 0; // 粮仓为空且当天收成不足。

        sim.tick();

        int expectedLoss = Math.max(1, 500 / SimRules.FAMINE_DIVISOR);
        assertEquals(500 - expectedLoss, city.population, "饥荒按老公式减人");
        assertEquals(city.population, sim.residentsOf(cityId).size(), "人口 = 名册人数");
        assertEquals(490, sim.residentsOf(cityId).size(), "减掉的正好是最晚出生的那批");
        assertEquals(490, sim.maxResidentId(), "活人最大编号缩到 490");
        assertEquals(501, sim.nextResidentId(), "发出去的编号不回收，下一个仍是 501");

        // 减人只从尾部拿，剩下的编号必须还是 1..490
        List<Resident> roster = sim.residentsOf(cityId);
        for (int i = 0; i < roster.size(); i++) {
            assertEquals(i + 1, roster.get(i).id);
        }

        // 名册至少留 1 个人（和 City.population 的老下限一致），不能被清空。
        // 两人的城被真实缺粮减到 1 人，名册同步守住底线。
        SandboxSim starved = new SandboxSim(SEED, SIZE, dryUpland);
        int polity2 = starved.foundPolity("乙", 0xFF112233);
        int lonely = starved.foundCityForce(polity2, 200, 200, 2, "孤城");
        starved.city(lonely).food = 0;
        starved.tick();
        assertEquals(1, starved.residentsOf(lonely).size(), "饥荒再狠也至少留 1 个居民");
        assertEquals(1, starved.city(lonely).population, "人口与名册一致，不会掉到 0");
    }

    // ---------------------------------------------------------------- tick 不变量

    @Test
    void every_tick_keeps_population_equal_to_roster_size() {
        SandboxSim sim = fresh();
        int polity = sim.foundPolity("甲", 0xFF112233);
        sim.foundCityForce(polity, 100, 100, 60, "一城");
        sim.foundCityForce(polity, 300, 300, 120, "二城");
        sim.foundCityForce(polity, 150, 350, 90, "三城");

        for (int day = 0; day < 30; day++) {
            sim.tick();
            int totalByCities = 0;
            for (City city : new ArrayList<>(sim.cities())) {
                int roster = sim.residentsOf(city.id).size();
                assertEquals(roster, city.population,
                        "第" + sim.day() + "天 城#" + city.id + " 人口 " + city.population
                                + " != 名册 " + roster);
                assertTrue(roster >= 1, "名册至少 1 人");
                totalByCities += city.population;
            }
            assertEquals(totalByCities, sim.residentCount(),
                    "第" + sim.day() + "天 名册总人数必须等于各城人口之和");
        }
    }

    // ---------------------------------------------------------------- 存盘

    @Test
    void save_round_trip_keeps_roster_and_next_id() {
        SandboxSim original = fresh();
        int polity = original.foundPolity("甲", 0xFF112233);
        int first = original.foundCityForce(polity, 100, 100, 60, "一城");
        int second = original.foundCityForce(polity, 300, 300, 120, "二城");
        for (int i = 0; i < 15; i++) {
            original.tick();
        }

        List<Resident> beforeFirst = original.residentsOf(first);
        List<Resident> beforeSecond = original.residentsOf(second);
        int beforeNextId = original.nextResidentId();
        int beforeMaxId = original.maxResidentId();
        SimStateRecord state = original.currentState();

        SandboxSim restored = fresh();
        restored.restoreState(SimStateRecord.decode(state.encode()));

        assertEquals(original.residentCount(), restored.residentCount(), "总人数一致");
        assertEquals(beforeNextId, restored.nextResidentId(), "nextResidentId 按存档恢复");
        assertEquals(beforeMaxId, restored.maxResidentId(), "最大编号一致");
        assertEquals(beforeFirst.size(), restored.residentsOf(first).size());
        assertEquals(beforeSecond.size(), restored.residentsOf(second).size());

        Map<Integer, Resident> byId = new HashMap<>();
        for (Resident resident : restored.residentsOf(first)) {
            byId.put(resident.id, resident);
        }
        for (Resident expected : beforeFirst) {
            Resident actual = byId.get(expected.id);
            assertNotNull(actual, "编号 " + expected.id + " 的居民必须原样回来");
            assertEquals(expected.cityId, actual.cityId);
            assertEquals(expected.name, actual.name, "名字原样回来");
            assertEquals(expected.duty, actual.duty);
            assertEquals(expected.bornDay, actual.bornDay);
        }

        // 恢复后立刻建新城：新居民的编号从保存的发号起点开始。
        Set<Integer> oldIds = new HashSet<>();
        for (Resident resident : restored.residentsOf(first)) {
            oldIds.add(resident.id);
        }
        for (Resident resident : restored.residentsOf(second)) {
            oldIds.add(resident.id);
        }
        int third = restored.foundCityForce(polity, 400, 400, 5, "新城");
        for (Resident resident : restored.residentsOf(third)) {
            assertTrue(resident.id > beforeMaxId, "新编号必须大于旧最大编号：" + resident.id);
            assertFalse(oldIds.contains(resident.id), "编号撞了：" + resident.id);
        }
        assertEquals(beforeNextId + 5, restored.nextResidentId());
    }

    @Test
    void save_round_trip_keeps_parent_ids_and_birth_cooldown() {
        SandboxSim original = fresh();
        int polity = original.foundPolity("甲", 0xFF112233);
        int city = original.foundCityForce(polity, 100, 100, 3, "一城");
        List<Resident> residents = original.residentsOf(city);
        Resident firstParent = residents.getFirst();
        Resident secondParent = residents.get(1);
        Resident child = residents.getLast();
        child.parentA = firstParent.id;
        child.parentB = secondParent.id;
        child.job = ResidentJob.WARRIOR;
        firstParent.lastBirthDay = original.day();
        secondParent.lastBirthDay = original.day();

        SandboxSim restored = fresh();
        restored.restoreState(SimStateRecord.decode(original.currentState().encode()));

        List<Resident> restoredResidents = restored.residentsOf(city);
        Resident restoredChild = restoredResidents.getLast();
        assertEquals(firstParent.id, restoredChild.parentA);
        assertEquals(secondParent.id, restoredChild.parentB);
        assertEquals(firstParent.lastBirthDay, restoredResidents.getFirst().lastBirthDay);
        assertEquals(secondParent.lastBirthDay, restoredResidents.get(1).lastBirthDay);
        assertEquals(-1L, restoredChild.lastBirthDay);
        assertTrue(restoredChild.childAt(restored.day()));
        assertEquals(ResidentJob.CHILD, restoredChild.job);
    }

    @Test
    void v18_stream_restores_recent_residents_as_adults_without_birth_cooldown() {
        SandboxSim original = fresh();
        int polity = original.foundPolity("甲", 0xFF112233);
        int city = original.foundCityForce(polity, 100, 100, 3, "一城");
        List<Resident> residents = original.residentsOf(city);
        Resident child = residents.getLast();
        child.parentA = residents.getFirst().id;
        child.parentB = residents.get(1).id;
        residents.getFirst().lastBirthDay = original.day();
        SimStateRecord legacyState = original.currentState();
        legacyState.dataVersion = SimStateRecord.CITY_STOCK_VERSION;

        SandboxSim restored = fresh();
        restored.restoreState(SimStateRecord.decode(legacyState.encode()));

        List<Resident> restoredResidents = restored.residentsOf(city);
        assertEquals(residents.size(), restoredResidents.size());
        assertEquals(child.bornDay, restoredResidents.getLast().bornDay);
        for (Resident resident : restoredResidents) {
            assertEquals(0, resident.parentA);
            assertEquals(0, resident.parentB);
            assertEquals(-1L, resident.lastBirthDay);
            assertFalse(resident.childAt(restored.day()));
        }
    }

    /**
     * G200-4：v3 字节流（没有居民块）仍能读，读进来按人口补齐名册。
     *
     * <p>造法：正常打到 v4，把 {@code dataVersion} 改成 3 再 {@code encode()} —— 编码器按版本号
     * 跳过居民块，产出的就是一份货真价实的 v3 字节流。</p>
     */
    @Test
    void v3_stream_is_read_and_roster_is_backfilled() {
        SandboxSim original = fresh();
        int polity = original.foundPolity("甲", 0xFF112233);
        original.foundCityForce(polity, 100, 100, 37, "一城");
        original.foundCityForce(polity, 300, 300, 12, "二城");
        for (int i = 0; i < 5; i++) {
            original.tick();
        }

        SimStateRecord v4 = original.currentState();
        assertFalse(v4.residents.isEmpty(), "先确认 v4 状态里真的有居民");
        v4.dataVersion = 3;
        byte[] v3Bytes = v4.encode();

        SimStateRecord v3 = SimStateRecord.decode(v3Bytes);
        assertEquals(3, v3.dataVersion);
        assertTrue(v3.residents.isEmpty(), "v3 字节流里没有居民块");

        SandboxSim restored = fresh();
        restored.restoreState(v3);

        int total = 0;
        for (SimStateRecord.CityRecord city : v3.cities) {
            List<Resident> roster = restored.residentsOf(city.id());
            assertEquals(city.population(), roster.size(),
                    "城#" + city.id() + " 按旧人口补齐名册");
            for (int i = 0; i < roster.size(); i++) {
                Resident resident = roster.get(i);
                assertEquals(ResidentNames.name(SEED, city.id(), i), resident.name,
                        "补齐的名字按 (seed, cityId, 序号) 确定性生成");
                assertEquals(Math.max(0L, v3.day - (i % 20)), resident.bornDay,
                        "补齐的生日是 day - (序号 % 20)，不早于第 0 天");
                assertEquals(ResidentDuty.CITIZEN, resident.duty);
            }
            total += roster.size();
        }
        assertEquals(total, restored.residentCount());
        assertEquals(total + 1, restored.nextResidentId(), "补齐后下一个编号接在最大编号后面");

        // 补齐完成后再 tick：不变量照旧成立，新出生的人不会和旧编号撞。
        int maxBefore = restored.maxResidentId();
        for (int i = 0; i < 10; i++) {
            restored.tick();
        }
        for (City city : restored.cities()) {
            assertEquals(city.population, restored.residentsOf(city.id).size(),
                    "v3 补齐后 tick 仍满足 人口 == 名册人数");
        }
        assertTrue(restored.maxResidentId() >= maxBefore);
    }

    @Test
    void legacy_and_invalid_cursors_fall_back_to_the_largest_resident_id() {
        SandboxSim sim = fresh();
        int polity = sim.foundPolity("甲", 0xFF112233);
        int city = sim.foundCityForce(polity, 100, 100, 12, "一城");
        SimStateRecord state = sim.currentState();
        List<Resident> living = sim.residentsOf(city);

        state.dataVersion = SimStateRecord.CAMPAIGN_VERSION;
        state.nextResidentId = 1000;
        sim.restoreState(SimStateRecord.decode(state.encode()));
        assertEquals(13, sim.nextResidentId());

        state.dataVersion = SimStateRecord.DATA_VERSION;
        for (int badCursor : new int[]{Integer.MIN_VALUE, 0, 1}) {
            state.nextResidentId = badCursor;
            sim.restoreState(SimStateRecord.decode(state.encode()));
            assertEquals(13, sim.nextResidentId());
            assertEquals(living.stream().map(r -> r.id).toList(),
                    sim.residentsOf(city).stream().map(r -> r.id).toList());
        }
    }

    @Test
    void invalid_resident_ids_are_rejected_before_replacing_the_world() {
        SandboxSim sim = fresh();
        int polity = sim.foundPolity("甲", 0xFF112233);
        int city = sim.foundCityForce(polity, 100, 100, 12, "一城");

        for (int badId : new int[]{0, -1, 1, Integer.MAX_VALUE}) {
            SimStateRecord state = sim.currentState();
            state.residents.set(11, new SimStateRecord.ResidentRecord(badId, city, "重名", 0, 0));

            assertThrows(IllegalArgumentException.class, () -> sim.restoreState(state));
            assertEquals(12, sim.residentCount());
            assertEquals(13, sim.nextResidentId());
        }
    }

    @Test
    void backfill_starts_at_the_saved_cursor_and_cannot_overflow_it() {
        SandboxSim sim = fresh();
        int polity = sim.foundPolity("甲", 0xFF112233);
        int city = sim.foundCityForce(polity, 100, 100, 12, "一城");
        SimStateRecord state = sim.currentState();
        state.residents.removeLast();
        state.nextResidentId = Integer.MAX_VALUE - 1;

        sim.restoreState(SimStateRecord.decode(state.encode()));

        assertEquals(Integer.MAX_VALUE - 1, sim.residentsOf(city).getLast().id);
        assertEquals(Integer.MAX_VALUE, sim.nextResidentId());
        state.nextResidentId = Integer.MAX_VALUE;
        assertThrows(IllegalArgumentException.class, () -> sim.restoreState(state));
        assertEquals(Integer.MAX_VALUE - 1, sim.residentsOf(city).getLast().id);
        assertEquals(Integer.MAX_VALUE, sim.nextResidentId());
    }

    // ---------------------------------------------------------------- 只读视图

    @Test
    void residents_of_is_a_copy() {
        SandboxSim sim = fresh();
        int polity = sim.foundPolity("甲", 0xFF112233);
        int cityId = sim.foundCityForce(polity, 100, 100, 12, "一城");

        List<Resident> view = sim.residentsOf(cityId);
        assertThrows(UnsupportedOperationException.class, view::clear,
                "对外只给不可变视图，改不动内部名册");
        assertEquals(12, sim.residentsOf(cityId).size(), "外部改动动不到内部名册");
        assertEquals(12, sim.residentCount());
        assertTrue(sim.residentsOf(9999).isEmpty(), "不存在的城返回空表，不抛异常");
    }
}
