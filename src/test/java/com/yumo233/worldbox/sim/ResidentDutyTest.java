package com.yumo233.worldbox.sim;

import com.yumo233.worldbox.sim.internal.ResidentPlacement;
import com.yumo233.worldbox.sim.internal.SandboxSim;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * A2 的两条服务端规矩：兵民分工（{@link SandboxSim#syncResidentDuties()}）与活跃集
 * （{@link SandboxSim#activeResidentSpots}），外加「人站哪」的确定性就算
 * （{@link ResidentPlacement}）。
 *
 * <p>这不碰 Minecraft：模拟与坐标全是纯 Java。</p>
 */
class ResidentDutyTest {

    private static final int SIZE = 512;
    private static final long SEED = 20261207L;

    private static SandboxSim fresh() {
        return new SandboxSim(SEED, SIZE, SimTerrain.allLand());
    }

    // ---------------------------------------------------------------- 兵民分工

    /** 前 troops 个人（按 id 升序）是兵，首都的一位平民任国王；连算两次兵员一致。 */
    @Test
    void duties_follow_troops_and_are_idempotent() {
        SandboxSim sim = fresh();
        int polity = sim.foundPolity("甲", 0xFF112233);
        int cityId = sim.foundCityForce(polity, 200, 200, 600, "大城");
        sim.tick();

        City city = sim.city(cityId);
        int troops = Math.min(city.troops, sim.residentsOf(cityId).size());
        assertTrue(city.troops > 0, "600 人的城该有驻军，实际 " + city.troops);

        List<Integer> soldiers = soldierIds(sim, cityId);
        assertEquals(troops, soldiers.size(), "当兵的人数必须等于驻军数（夹到名册大小）");

        // 按 id 升序，前 troops 个恰好是兵
        List<Resident> roster = new ArrayList<>(sim.residentsOf(cityId));
        roster.sort((a, b) -> Integer.compare(a.id, b.id));
        for (int i = 0; i < troops; i++) {
            assertEquals(ResidentDuty.SOLDIER, roster.get(i).duty, "第 " + i + " 个人应当是驻军");
        }
        assertEquals(roster.size() - troops - 1,
                roster.stream().filter(resident -> resident.duty == ResidentDuty.CITIZEN).count());
        assertEquals(1, roster.stream().filter(resident -> resident.duty == ResidentDuty.KING).count());

        // 幂等：再同步一次，职业表一字不差
        List<Integer> before = soldierIds(sim, cityId);
        sim.syncResidentDuties();
        sim.syncResidentDuties();
        assertEquals(before, soldierIds(sim, cityId), "同一天算两次结果必须一样");
    }

    /** 驻军为 0 的城：一人任国王，其余都是平民。 */
    @Test
    void no_troops_leaves_one_king_and_other_citizens() {
        SandboxSim sim = fresh();
        int polity = sim.foundPolity("乙", 0xFF223344);
        int cityId = sim.foundCityForce(polity, 300, 300, 5, "小村");
        sim.tick();
        assertEquals(0, sim.city(cityId).troops, "5 人的村子没有驻军");
        assertTrue(soldierIds(sim, cityId).isEmpty(), "没有驻军时名册中没有士兵");
        List<Resident> roster = sim.residentsOf(cityId);
        assertEquals(roster.size() - 1,
                roster.stream().filter(resident -> resident.duty == ResidentDuty.CITIZEN).count());
        assertEquals(1, roster.stream().filter(resident -> resident.duty == ResidentDuty.KING).count());
    }

    private static List<Integer> soldierIds(SandboxSim sim, int cityId) {
        List<Integer> out = new ArrayList<>();
        for (Resident resident : sim.residentsOf(cityId)) {
            if (resident.duty == ResidentDuty.SOLDIER) {
                out.add(resident.id);
            }
        }
        out.sort(Integer::compareTo);
        return out;
    }

    // ---------------------------------------------------------------- 活跃集

    @Test
    void active_set_is_empty_without_players() {
        SandboxSim sim = fresh();
        int polity = sim.foundPolity("丙", 0xFF334455);
        sim.foundCityForce(polity, 256, 256, 80, "孤城");

        assertTrue(sim.activeResidentSpots(List.of(), SandboxSim.ACTIVE_RADIUS,
                com.yumo233.worldbox.net.SimSnapshot.MAX_RESIDENTS_IN_SNAPSHOT).isEmpty(),
                "沙盘里没有玩家时活跃集必须为空，不许退回全图全量");
    }

    @Test
    void active_set_takes_union_around_players() {
        SandboxSim sim = fresh();
        int polity = sim.foundPolity("丁", 0xFF445566);
        int near = sim.foundCityForce(polity, 200, 200, 60, "近城");
        int far = sim.foundCityForce(polity, 420, 420, 40, "远城");

        List<SandboxSim.ResidentSpot> spots = sim.activeResidentSpots(
                List.of(new SandboxSim.Spot(200.5, 200.5)), SandboxSim.ACTIVE_RADIUS,
                com.yumo233.worldbox.net.SimSnapshot.MAX_RESIDENTS_IN_SNAPSHOT);
        assertFalse(spots.isEmpty());
        for (SandboxSim.ResidentSpot spot : spots) {
            assertEquals(near, spot.resident().cityId, "只该收近处那座城的人");
        }
        // 并集：再给一个远城的玩家，两边都在
        List<SandboxSim.ResidentSpot> both = sim.activeResidentSpots(
                List.of(new SandboxSim.Spot(200.5, 200.5), new SandboxSim.Spot(420.5, 420.5)),
                SandboxSim.ACTIVE_RADIUS, com.yumo233.worldbox.net.SimSnapshot.MAX_RESIDENTS_IN_SNAPSHOT);
        boolean hasNear = both.stream().anyMatch(s -> s.resident().cityId == near);
        boolean hasFar = both.stream().anyMatch(s -> s.resident().cityId == far);
        assertTrue(hasNear && hasFar, "两处玩家的并集要同时包含两座城的人");

        // 玩家离得太远：人在城里，活跃集里没有
        assertTrue(sim.activeResidentSpots(List.of(new SandboxSim.Spot(30.0, 30.0)),
                SandboxSim.ACTIVE_RADIUS, com.yumo233.worldbox.net.SimSnapshot.MAX_RESIDENTS_IN_SNAPSHOT)
                .isEmpty(), "96 格外的城不该出现在活跃集里");
    }

    @Test
    void active_set_respects_limit_and_sorts_by_id() {
        SandboxSim sim = fresh();
        int polity = sim.foundPolity("戊", 0xFF556677);
        sim.foundCityForce(polity, 256, 256, 300, "大城");

        List<SandboxSim.ResidentSpot> all = sim.activeResidentSpots(
                List.of(new SandboxSim.Spot(256.5, 256.5)), SandboxSim.ACTIVE_RADIUS, 4096);
        assertTrue(all.size() > 32, "城里人该远多于 32，实际 " + all.size());

        List<SandboxSim.ResidentSpot> cut = sim.activeResidentSpots(
                List.of(new SandboxSim.Spot(256.5, 256.5)), SandboxSim.ACTIVE_RADIUS, 32);
        assertEquals(32, cut.size(), "上限必须生效");
        for (int i = 1; i < cut.size(); i++) {
            assertTrue(cut.get(i - 1).resident().id < cut.get(i).resident().id, "活跃集必须按 id 升序");
        }
        assertEquals(all.get(0).resident().id, cut.get(0).resident().id, "截断保留的是 id 最小的那批");
    }

    // ---------------------------------------------------------------- 站哪

    /** 同参数同坐标、落在城中心半径 min(12, 领地半径 × 0.3) 以内、并且人人不重叠。 */
    @Test
    void placement_is_deterministic_and_inside_radius() {
        int cityX = 500;
        int cityZ = 510;
        int territoryRadius = 20;
        double radius = ResidentPlacement.radius(territoryRadius);
        assertEquals(6.0, radius, 1e-9, "min(12, 20 × 0.3) = 6");

        for (int id = 1; id <= 50; id++) {
            double x = ResidentPlacement.x(3, id, cityX, territoryRadius);
            double z = ResidentPlacement.z(3, id, cityZ, territoryRadius);
            assertEquals(x, ResidentPlacement.x(3, id, cityX, territoryRadius), "同一档读出来必须一样");
            assertEquals(z, ResidentPlacement.z(3, id, cityZ, territoryRadius), "同一档读出来必须一样");
            double dx = x - cityX;
            double dz = z - cityZ;
            assertTrue(Math.sqrt(dx * dx + dz * dz) <= radius + 1e-9,
                    "第 " + id + " 个人撒到半径外了：" + dx + "," + dz);
        }
    }

    /** 领地半径变大时，撒开的范围跟着变大但不超过 12 格。 */
    @Test
    void placement_radius_is_capped_at_twelve() {
        assertEquals(0.0, ResidentPlacement.radius(0), 1e-9);
        assertEquals(3.0, ResidentPlacement.radius(10), 1e-9);
        assertEquals(12.0, ResidentPlacement.radius(40), 1e-9);
        assertEquals(12.0, ResidentPlacement.radius(1000), 1e-9);
        assertEquals(0.0, ResidentPlacement.radius(-5), 1e-9, "负半径按 0 处理");
    }
}
