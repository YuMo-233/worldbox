package com.yumo233.worldbox.sim;

import com.yumo233.worldbox.sim.internal.CreatureLedger;
import com.yumo233.worldbox.sim.internal.SandboxSim;
import com.yumo233.worldbox.sim.internal.SimRandom;
import com.yumo233.worldbox.sim.internal.WeightedDraw;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * 野兽表（ADR 0024）的账本不变量。
 *
 * <p>这一批的承诺都很短，但每条都是后面 GameTest 与读数的地基：编号只增不复用、上限挡得住、
 * 活跃集半径正确、补种有节奏、抽签确定且分层、存档往返逐字段相等、老档读进来不炸。
 * 纯 Java，不碰 Minecraft，所以能在 {@code gradlew test} 里秒级跑完。</p>
 */
class CreatureLedgerTest {

    private static final int SIZE = 512;
    private static final long SEED = 20261206L;

    private static SandboxSim fresh() {
        return new SandboxSim(SEED, SIZE, SimTerrain.allLand());
    }

    private static CreatureLedger ledger() {
        return new CreatureLedger();
    }

    // ---------------------------------------------------------------- 1. 发号

    @Test
    void add_count_byId_and_ids_are_never_reused() {
        CreatureLedger ledger = ledger();
        assertNull(ledger.byId(1), "空表里不该有 1 号");

        Creature first = ledger.add(CreatureSpecies.SHEEP, 10.0d, 10.0d);
        assertNotNull(first, "第一头应该加得进去");
        assertEquals(1, ledger.count(), "加一头之后应该有 1 头");
        assertEquals(1, first.id, "第一头编号从 1 起");
        assertEquals(first, ledger.byId(first.id), "byId 应该取回同一头");

        Creature second = ledger.add(CreatureSpecies.WOLF, 20.0d, 20.0d);
        assertNotNull(second);
        assertEquals(2, second.id, "第二头编号是 2");

        // 删掉 1 号再补一头：新的一头拿不到 1 号（号段只增不复用）。
        assertTrue(ledger.remove(first.id, "测试"), "删得掉");
        assertEquals(1, ledger.count());
        Creature third = ledger.add(CreatureSpecies.SHEEP, 30.0d, 30.0d);
        assertNotNull(third);
        assertNotEquals(first.id, third.id, "被删掉的编号不许再发出去");
        assertEquals(3, third.id, "应当是下一个没被用过的编号");
        assertNull(ledger.byId(first.id), "删掉的那头查不回来");
    }

    // ---------------------------------------------------------------- 2. 上限

    @Test
    void roster_cap_refuses_extra_creatures() {
        CreatureLedger ledger = ledger();
        ledger.configure(5, 8, 2, true, 30, 60);

        for (int i = 0; i < 5; i++) {
            assertNotNull(ledger.add(CreatureSpecies.SHEEP, i, i), "还没到上限，第 " + (i + 1) + " 头应该加得进去");
        }
        assertEquals(5, ledger.count());

        assertNull(ledger.add(CreatureSpecies.WOLF, 99.0d, 99.0d), "到上限之后必须拒绝");
        assertEquals(5, ledger.count(), "被拒绝的那头不许悄悄挤进表里");
        assertEquals(5, ledger.rosterCap(), "上限读数要对得上配置");
    }

    // ---------------------------------------------------------------- 3. 活跃集

    @Test
    void active_spots_respects_radius_and_limit() {
        CreatureLedger ledger = ledger();
        Creature inside = ledger.add(CreatureSpecies.SHEEP, 100.0d, 100.0d);
        Creature alsoInside = ledger.add(CreatureSpecies.WOLF, 105.0d, 100.0d);
        Creature outside = ledger.add(CreatureSpecies.SHEEP, 500.0d, 500.0d);
        assertNotNull(inside);
        assertNotNull(alsoInside);
        assertNotNull(outside);

        List<SandboxSim.Spot> centers = List.of(new SandboxSim.Spot(100.0d, 100.0d));
        List<CreatureLedger.CreatureSpot> hit = ledger.activeSpots(centers, 10.0d, 10);
        assertEquals(2, hit.size(), "半径内应有两头，实际 " + hit.size());
        for (CreatureLedger.CreatureSpot spot : hit) {
            assertNotEquals(outside.id, spot.creature().id, "半径外的那头不许出现在活跃集里");
        }

        List<CreatureLedger.CreatureSpot> limited = ledger.activeSpots(centers, 10.0d, 1);
        assertEquals(1, limited.size(), "limit 要生效");
        assertEquals(inside.id, limited.get(0).creature().id, "limit 截断后按编号升序，取 1 号");
    }

    // ---------------------------------------------------------------- 4. 空表不炸

    @Test
    void active_spots_on_empty_input_returns_empty_list() {
        CreatureLedger ledger = ledger();
        assertTrue(ledger.activeSpots(List.of(), 10.0d, 10).isEmpty(), "没有圆心应返回空表");
        assertTrue(ledger.activeSpots(null, 10.0d, 10).isEmpty(), "圆心为 null 应返回空表");
        ledger.add(CreatureSpecies.SHEEP, 1.0d, 1.0d);
        assertTrue(ledger.activeSpots(List.of(new SandboxSim.Spot(0, 0)), 10.0d, 0).isEmpty(),
                "limit 是 0 应返回空表");

        CreatureLedger empty = ledger();
        assertTrue(empty.activeSpots(List.of(new SandboxSim.Spot(0, 0)), 10.0d, 10).isEmpty(),
                "空表应返回空表而不是抛异常");
    }

    // ---------------------------------------------------------------- 5. 补种节奏

    @Test
    void daily_respawn_stops_at_zero_per_day_and_at_cap() {
        SandboxSim sim = fresh();
        sim.foundPolity("测试王国", 0xFF00FF00);
        sim.foundCityForce(1, 100, 100, 40, "测试城");

        CreatureLedger zero = ledger();
        zero.dailyRespawn(sim, 0, 128, 1L);
        assertEquals(0, zero.count(), "perDay=0 时一头都不加");

        // 名册总上限 32 时，写死的期望值：羊上限 20、狼上限 8（份额 5/8 与 2/8）。
        CreatureLedger capped = ledger();
        capped.configure(32, 8, 2, true, 30, 60);
        capped.dailyRespawn(sim, 2, 32, 1L);
        assertEquals(2, capped.countOf("sheep"), "第 1 天羊应补 2 头");
        assertEquals(2, capped.countOf("wolf"), "第 1 天狼也应补 2 头（不共用名额）");

        for (long day = 2; day <= 20; day++) {
            capped.dailyRespawn(sim, 2, 32, day);
        }
        assertEquals(20, capped.countOf("sheep"), "羊到自己的上限 20 就停");
        assertEquals(8, capped.countOf("wolf"), "狼到自己的上限 8 就停");
        assertEquals(28, capped.count(), "总数 20 + 8 = 28，不是共享一张 32 的名额表");

        // 再到量之后也加不进。
        capped.dailyRespawn(sim, 2, 32, 21L);
        assertEquals(20, capped.countOf("sheep"), "羊到量后再补无效");
        assertEquals(8, capped.countOf("wolf"), "狼到量后再补无效");
    }

    // ---------------------------------------------------------------- 5b. 分物种上限（Item 320）

    @Test
    void sheep_at_cap_does_not_steal_wolf_slots() {
        SandboxSim sim = fresh();
        sim.foundPolity("测试王国", 0xFF00FF00);
        sim.foundCityForce(1, 100, 100, 40, "测试城");

        CreatureLedger ledger = ledger();
        ledger.configure(32, 8, 2, false, 30, 60);
        // 先把羊塞到写死的上限 20 头，模拟老问题里「羊占满名额」的局面。
        for (int i = 0; i < 20; i++) {
            assertNotNull(ledger.add(CreatureSpecies.SHEEP, 10.0d + i, 10.0d), "预置第 " + (i + 1) + " 头羊");
        }
        assertEquals(20, ledger.countOf("sheep"), "预置后应有 20 头羊");

        for (long day = 1; day <= 5; day++) {
            ledger.dailyRespawn(sim, 2, 32, day);
        }
        assertEquals(20, ledger.countOf("sheep"), "羊已到上限 20，不该再占新名额");
        assertEquals(8, ledger.countOf("wolf"), "羊满额不影响狼补到自己的上限 8");
        assertEquals(28, ledger.count(), "总数应为 20 羊 + 8 狼");
    }

    @Test
    void small_roster_cap_still_leaves_wolf_a_slot() {
        SandboxSim sim = fresh();
        sim.foundPolity("测试王国", 0xFF00FF00);
        sim.foundCityForce(1, 100, 100, 40, "测试城");

        // 写死的期望值：名册上限 3 时份额向下取整本是羊 1 / 狼 0，保底后为羊 1 / 狼 1。
        CreatureLedger tiny = ledger();
        tiny.configure(3, 8, 2, false, 30, 60);
        for (long day = 1; day <= 10; day++) {
            tiny.dailyRespawn(sim, 2, 3, day);
        }
        assertEquals(1, tiny.countOf("sheep"), "名册上限 3 时羊 1 头");
        assertEquals(1, tiny.countOf("wolf"), "名册上限 3 时狼也应保底 1 头");
        assertEquals(2, tiny.count(), "总数 1 + 1 = 2，不超总上限 3");

        // 写死的期望值：名册上限 4 时羊 2、狼 1。
        CreatureLedger four = ledger();
        four.configure(4, 8, 2, false, 30, 60);
        for (long day = 1; day <= 10; day++) {
            four.dailyRespawn(sim, 2, 4, day);
        }
        assertEquals(2, four.countOf("sheep"), "名册上限 4 时羊 2 头");
        assertEquals(1, four.countOf("wolf"), "名册上限 4 时狼 1 头");
        assertEquals(3, four.count(), "总数 2 + 1 = 3");
    }

    @Test
    void wolves_still_replenish_after_days_of_simulation() {
        SandboxSim sim = fresh();
        int polity = sim.foundPolity("测试王国", 0xFF00FF00);
        sim.foundCityForce(polity, 100, 100, 40, "测试城");
        sim.setPlayerPolity(polity);
        // 名册总上限 32：写死的各物种上限 = 羊 20、狼 8，每天各补 2 头；关掉袭城只看补种。
        sim.creatures().configure(32, 8, 2, false, 30, 60);

        for (int day = 0; day < 60; day++) {
            sim.tick();
        }
        int sheepAfter60 = sim.creatures().countOf("sheep");
        int wolfAfter60 = sim.creatures().countOf("wolf");
        assertTrue(sheepAfter60 > 0, "60 天后羊不该是 0，实际 " + sheepAfter60);
        assertTrue(sheepAfter60 <= 20, "60 天后羊不该超过自己的上限 20，实际 " + sheepAfter60);
        assertTrue(wolfAfter60 > 0, "60 天后狼不该是 0（能补回来），实际 " + wolfAfter60);
        assertTrue(wolfAfter60 <= 8, "60 天后狼不该超过自己的上限 8，实际 " + wolfAfter60);

        // 把狼全清空（相当于被驻军打光），再跑 10 天必须补回来。
        for (Creature creature : List.copyOf(sim.creatures().all())) {
            if (creature.species == CreatureSpecies.WOLF) {
                sim.creatures().remove(creature.id, "测试清空");
            }
        }
        assertEquals(0, sim.creatures().countOf("wolf"), "清空后狼数为 0");
        for (int day = 0; day < 10; day++) {
            sim.tick();
        }
        int wolfAfterRefill = sim.creatures().countOf("wolf");
        assertTrue(wolfAfterRefill > 0, "清空后 10 天内狼应补回来，实际 " + wolfAfterRefill);
        assertTrue(wolfAfterRefill <= 8, "补回来的狼不超过自己的上限 8，实际 " + wolfAfterRefill);
    }

    @Test
    void item320_measure_same_seed() {
        // 名册总上限 64：写死的各物种上限 = 羊 40、狼 16。
        SandboxSim sim = fresh();
        sim.foundPolity("测试王国", 0xFF00FF00);
        sim.foundCityForce(1, 100, 100, 40, "测试城");
        CreatureLedger ledger = ledger();
        ledger.configure(64, 8, 2, false, 30, 60);
        for (long day = 1; day <= 60; day++) {
            ledger.dailyRespawn(sim, 2, 64, day);
        }
        int respawnSheep = ledger.countOf("sheep");
        int respawnWolf = ledger.countOf("wolf");
        System.out.println("[item320][respawn] seed=" + SEED + " days=60 cap=64 perDay=2 sheep="
                + respawnSheep + " wolf=" + respawnWolf + " total=" + ledger.count());
        assertEquals(40, respawnSheep, "纯补种 60 天后羊应恰为上限 40");
        assertEquals(16, respawnWolf, "纯补种 60 天后狼应恰为上限 16");

        for (int days : new int[]{30, 60, 120, 200, 400, 600}) {
            SandboxSim world = fresh();
            world.foundPolity("测试王国", 0xFF00FF00);
            world.foundCityForce(1, 100, 100, 40, "测试城");
            world.creatures().configure(64, 8, 2, false, 30, 60);
            for (int d = 0; d < days; d++) {
                world.tick();
            }
            int sheep = world.creatures().countOf("sheep");
            int wolf = world.creatures().countOf("wolf");
            System.out.println("[item320][tick] seed=" + SEED + " days=" + days + " cap=64 perDay=2 sheep="
                    + sheep + " wolf=" + wolf + " total=" + world.creatures().count());
            assertTrue(wolf > 0, days + " 天后狼不该是 0，实际 " + wolf);
            assertTrue(wolf <= 16, days + " 天后狼不该超过自己的上限 16，实际 " + wolf);
            assertTrue(sheep <= 40, days + " 天后羊不该超过自己的上限 40，实际 " + sheep);
        }
    }

    // ---------------------------------------------------------------- 6. 确定性随机

    @Test
    void sim_random_is_stable_and_seq_sensitive() {
        long first = SimRandom.bits(SEED, 7, 1, 3);
        assertEquals(first, SimRandom.bits(SEED, 7, 1, 3), "同参数两次必须相同");
        assertNotEquals(first, SimRandom.bits(SEED, 7, 1, 4), "换序号应换结果");
        assertNotEquals(first, SimRandom.bits(SEED, 8, 1, 3), "换编号应换结果");
        assertNotEquals(first, SimRandom.bits(SEED + 1, 7, 1, 3), "换种子应换结果");
        assertNotEquals(first, SimRandom.bits(SEED, 7, 2, 3), "换用途应换结果");

        for (int i = 0; i < 200; i++) {
            double unit = SimRandom.unit(SEED, i, 1, i);
            assertTrue(unit >= 0.0d && unit < 1.0d, "unit 必须落在 [0,1)，实际 " + unit);
        }
    }

    // ---------------------------------------------------------------- 7. 抽签分层

    @Test
    void weighted_draw_prefers_higher_tier_and_returns_null_when_all_disabled() {
        // 低层权重再高也盖不过高层：抽 200 次必须一次都不出 LOW。
        List<WeightedDraw.Candidate> candidates = List.of(
                new WeightedDraw.Candidate("LOW", 0, 100.0d, true),
                new WeightedDraw.Candidate("HIGH", 3, -100.0d, true));
        for (int i = 0; i < 200; i++) {
            String pick = WeightedDraw.draw(candidates, SimRandom.bits(SEED, i, 1, i));
            assertEquals("HIGH", pick, "高层必须压过低层（第 " + i + " 次抽到 " + pick + "）");
        }

        // 同层按 exp(权重) 归一化：权重大量大于 +3（约 e^3 倍）时应几乎总被选中。
        List<WeightedDraw.Candidate> sameTier = List.of(
                new WeightedDraw.Candidate("LIGHT", 1, 0.0d, true),
                new WeightedDraw.Candidate("HEAVY", 1, 6.0d, true));
        int heavy = 0;
        for (int i = 0; i < 400; i++) {
            if ("HEAVY".equals(WeightedDraw.draw(sameTier, SimRandom.bits(SEED, i, 2, i)))) {
                heavy++;
            }
        }
        assertTrue(heavy > 380, "同层内权重 +6（约 e^6 倍）应占绝大多数，实际 " + heavy + "/400");

        // 全不可用返回 null，而不是抛异常。
        List<WeightedDraw.Candidate> none = List.of(
                new WeightedDraw.Candidate("A", 0, 1.0d, false),
                new WeightedDraw.Candidate("B", 2, 1.0d, false));
        assertNull(WeightedDraw.draw(none, 12345L), "全部不可用应返回 null");
        assertNull(WeightedDraw.draw(List.of(), 12345L), "空候选表应返回 null");
        assertNull(WeightedDraw.draw(null, 12345L), "候选表为 null 应返回 null");
    }

    // ---------------------------------------------------------------- 8. 存档往返

    @Test
    void state_round_trip_keeps_creatures_and_next_id() {
        SandboxSim sim = fresh();
        sim.foundPolity("测试王国", 0xFF00FF00);
        sim.foundCityForce(1, 100, 100, 40, "测试城");
        Creature sheep = sim.creatures().add(CreatureSpecies.SHEEP, 120.5d, 99.25d, 3L);
        Creature wolf = sim.creatures().add(CreatureSpecies.WOLF, 130.0d, 140.0d, 4L);
        assertNotNull(sheep);
        assertNotNull(wolf);
        wolf.health = 12.5F;
        wolf.state = CreatureState.HUNT;
        wolf.targetCreatureId = sheep.id;

        SimStateRecord state = sim.currentState();
        assertNotNull(state.creatures, "存档里应带野兽块");
        assertEquals(2, state.creatures.size(), "野兽块应有两条");

        SandboxSim restored = fresh();
        restored.restoreState(state);
        assertEquals(2, restored.creatures().count(), "读回来还是两头");

        Creature back = restored.creatures().byId(wolf.id);
        assertNotNull(back, "读回来找得到那头狼");
        assertEquals(CreatureSpecies.WOLF.key(), back.species.key(), "物种要一致");
        assertEquals(130.0d, back.x, 1.0e-9d, "x 要一致");
        assertEquals(140.0d, back.z, 1.0e-9d, "z 要一致");
        assertEquals(12.5F, back.health, 1.0e-6F, "血量要一致");
        assertEquals(CreatureState.HUNT, back.state, "状态要一致");
        assertEquals(sheep.id, back.targetCreatureId, "追猎目标要一致");
        assertEquals(4L, back.bornDay, "出生日要一致");

        // 编号不撞：读回来之后再补一头，拿到的号必须比存档里最大的还大。
        Creature next = restored.creatures().add(CreatureSpecies.BANDIT, 5.0d, 5.0d, 9L);
        assertNotNull(next);
        assertTrue(next.id > wolf.id, "新号的编号必须大于读档前用过的最大号，实际 " + next.id);
    }

    // ---------------------------------------------------------------- 9. 老档兼容

    @Test
    void old_state_without_creature_block_reads_back_empty() {
        SandboxSim sim = fresh();
        sim.foundPolity("测试王国", 0xFF00FF00);
        sim.foundCityForce(1, 100, 100, 40, "测试城");

        SimStateRecord state = sim.currentState();
        // 手工降版到 v4（还没有野兽块）：编码出来就是一份老档。
        state.dataVersion = 4;
        byte[] bytes = state.encode();
        SimStateRecord decoded =
                SimStateRecord.decode(bytes);
        assertEquals(4, decoded.dataVersion, "老档版本号要读回来");

        SandboxSim restored = fresh();
        restored.restoreState(decoded);
        assertEquals(0, restored.creatures().count(), "老档没有野兽块，读进来野兽表应为空");
        assertTrue(restored.cities().size() >= 1, "其余字段照常恢复");
        assertEquals(40, restored.city(1).population, "城的人口也要照常恢复");
    }

    // ---------------------------------------------------------------- 附：袭城不改旗

    @Test
    void raid_never_captures_the_city() {
        SandboxSim sim = fresh();
        int polity = sim.foundPolity("测试王国", 0xFF00FF00);
        int cityId = sim.foundCityForce(polity, 100, 100, 60, "测试城");
        sim.setPlayerPolity(polity);

        CreatureRaid raid = sim.creatures().startRaid(sim, cityId, SimRules.CREATURE_RAID_SIZE);
        assertNotNull(raid, "袭城应能发起");
        assertTrue(raid.remaining > 0, "队伍里应有人");
        int battlesBefore = sim.battleTotal();

        for (int i = 0; i < 400 && !raid.over(); i++) {
            sim.tick();
        }

        assertTrue(raid.over(), "400 天内袭城应该打完（阶段 " + raid.stage + " 余 " + raid.remaining + "）");
        assertEquals(polity, sim.city(cityId).polityId, "袭城不许改城旗");
        assertEquals(battlesBefore, sim.battleTotal(), "袭城不许产生 Battle");
        assertTrue(sim.drainBattles().isEmpty(), "袭城不许往战斗队列里塞东西");
        assertNotEquals(CreatureRaid.RaidOutcome.NONE, raid.outcome, "已经出兵的袭城应有明确结局");
        // 事件日志里两条都要有。
        boolean started = false;
        boolean ended = false;
        for (SimEvent event : sim.recentEvents(200)) {
            if (event.kind() == SimEventKind.RAID_STARTED) {
                started = true;
            }
            if (event.kind() == SimEventKind.RAID_ENDED) {
                ended = true;
            }
        }
        assertTrue(started, "事件日志里应有 RAID_STARTED");
        assertTrue(ended, "事件日志里应有 RAID_ENDED");
    }

    @Test
    void blockedRaidWithdrawsAfterReloadAndAutomaticRaidsResume() {
        class Road implements SimWorldProbe {
            boolean open = true;

            @Override
            public SimHazardRules.Kind hazardAt(int x, int z) {
                return SimHazardRules.Kind.SAFE;
            }

            @Override
            public boolean clearContactLine(double x, double y, double z, double targetX, double targetY, double targetZ) {
                return open;
            }
        }
        Road blockedRoad = new Road();
        SandboxSim sim = new SandboxSim(SEED, SIZE, SimTerrain.allLand(), blockedRoad);
        int polity = sim.foundPolity("测试王国", 0xFF00FF00);
        int firstCity = sim.foundCityForce(polity, 100, 100, 60, "第一城");
        int secondCity = sim.foundCityForce(polity, 400, 400, 60, "第二城");
        sim.setPlayerPolity(polity);
        sim.creatures().configure(64, 8, 0, true, SimRules.CREATURE_RAID_MIN_DAY, SimRules.CREATURE_RAID_INTERVAL_DAYS);

        for (int i = 0; i < SimRules.CREATURE_RAID_MIN_DAY; i++) sim.tick();
        CreatureRaid warning = sim.creatures().activeRaid();
        assertNotNull(warning);
        assertEquals(firstCity, warning.targetCityId);
        assertEquals(SimRules.CREATURE_RAID_MIN_DAY, warning.startDay);
        assertTrue(warning.mustering());
        assertEquals(0, sim.creatures().count());

        for (int i = 0; i < SimRules.CREATURE_RAID_WARN_DAYS; i++) sim.tick();
        assertEquals(CreatureRaid.RaidStage.APPROACH, warning.stage);
        assertEquals(SimRules.CREATURE_RAID_SIZE, warning.remaining);
        blockedRoad.open = false;
        for (int i = 0; i < 24; i++) sim.tick();
        assertEquals(CreatureRaid.RaidStage.APPROACH, warning.stage);

        SandboxSim restored = new SandboxSim(SEED, SIZE, SimTerrain.allLand(), blockedRoad);
        restored.restoreState(SimStateRecord.decode(sim.currentState().encode()));
        restored.creatures().configure(64, 8, 0, true, SimRules.CREATURE_RAID_MIN_DAY, SimRules.CREATURE_RAID_INTERVAL_DAYS);
        CreatureRaid first = restored.creatures().activeRaid();
        assertNotNull(first);
        assertEquals(CreatureRaid.RaidStage.APPROACH, first.stage);
        long nextWarningDay = first.startDay + SimRules.CREATURE_RAID_INTERVAL_DAYS;
        while (restored.day() < nextWarningDay - 1) restored.tick();
        assertEquals(CreatureRaid.RaidOutcome.WITHDREW, first.outcome);
        assertEquals(0, first.remaining);
        assertNull(restored.creatures().activeRaid());
        assertFalse(restored.creatures().all().stream().anyMatch(c -> c.species == CreatureSpecies.BANDIT));
        assertEquals(1L, restored.recentEvents(200).stream().filter(e -> e.kind() == SimEventKind.RAID_ENDED).count());

        restored.tick();
        CreatureRaid second = restored.creatures().activeRaid();
        assertNotNull(second);
        assertEquals(nextWarningDay, second.startDay);
        assertEquals(secondCity, second.targetCityId);
        assertTrue(second.mustering());
        blockedRoad.open = true;
        for (int i = 0; i < SimRules.CREATURE_RAID_WARN_DAYS; i++) restored.tick();
        assertEquals(CreatureRaid.RaidStage.APPROACH, second.stage);
        assertEquals(SimRules.CREATURE_RAID_SIZE, second.remaining);
    }

    @Test
    void guardedRaidWithdrawsIfCombatNeverResolves() {
        SandboxSim sim = fresh();
        int polity = sim.foundPolity("测试王国", 0xFF00FF00);
        int cityId = sim.foundCityForce(polity, 100, 100, 60, "测试城");
        sim.setPlayerPolity(polity);
        City city = sim.city(cityId);
        var ledger = sim.creatures();
        ledger.configure(64, 8, 0, true, 1, 1);
        ledger.setObservedPoints(List.of(new SimControl.Point(city.x, city.z)), 64);
        CreatureRaid raid = ledger.startRaid(sim, cityId, 2);
        assertNotNull(raid);
        for (Creature bandit : ledger.all()) {
            bandit.x = city.x;
            bandit.z = city.z;
        }

        sim.tick();
        assertTrue(city.troops > 0);
        assertEquals(CreatureRaid.RaidStage.ENGAGED, raid.stage);
        for (int i = 0; i < SimRules.CREATURE_RAID_INTERVAL_DAYS && !raid.over(); i++) sim.tick();

        assertEquals(CreatureRaid.RaidOutcome.WITHDREW, raid.outcome);
        assertTrue(ledger.all().stream().noneMatch(c -> c.targetCityId == cityId));
        CreatureRaid next = ledger.activeRaid();
        assertNotNull(next);
        assertTrue(next.mustering());
        assertEquals(sim.day(), next.startDay);
    }

    @Test
    void raidStartsOnLandAndMarchesAroundWater() {
        SimTerrain terrain = new SimTerrain() {
            @Override
            public boolean isSettleable(int x, int z) {
                return !isNavigableWater(x, z);
            }

            @Override
            public boolean isNavigableWater(int x, int z) {
                return x >= 105 && x <= 109 && z >= 80 && z <= 120;
            }
        };
        SandboxSim sim = new SandboxSim(SEED, SIZE, terrain);
        int polity = sim.foundPolity("测试王国", 0xFF00FF00);
        int cityId = sim.foundCityForce(polity, 100, 100, 60, "测试城");
        var ledger = sim.creatures();
        assertNotNull(ledger.startRaid(sim, cityId, 1));
        Creature bandit = ledger.all().getFirst();
        assertTrue(bandit.x >= 0 && bandit.x < SIZE && bandit.z >= 0 && bandit.z < SIZE);
        assertFalse(terrain.isNavigableWater((int) bandit.x, (int) bandit.z));
        bandit.x = 120.5;
        bandit.z = 100.5;

        for (int i = 0; i < 6 && bandit.x >= 105; i++) {
            ledger.tick(sim, i);
            assertFalse(terrain.isNavigableWater((int) bandit.x, (int) bandit.z));
        }
        assertTrue(bandit.x < 105, "队伍应绕过水域后到达目标城一侧");
    }

    @Test
    void isolatedCityWarningExpiresWithoutSpawningBandits() {
        SimTerrain island = (x, z) -> Math.abs(x - 100) < 3 && Math.abs(z - 100) < 3;
        SandboxSim sim = new SandboxSim(SEED, SIZE, island);
        int polity = sim.foundPolity("测试王国", 0xFF00FF00);
        int cityId = sim.foundCityForce(polity, 100, 100, 60, "测试城");
        CreatureRaid raid = sim.creatures().warnRaid(sim, cityId, 6);
        assertNotNull(raid);
        for (int day = 0; day < SimRules.CREATURE_RAID_INTERVAL_DAYS && !raid.over(); day++) {
            sim.tick();
            assertEquals(0, sim.creatures().count());
        }
        assertTrue(raid.over());
        assertEquals(CreatureRaid.RaidOutcome.NONE, raid.outcome);
        assertTrue(sim.recentEvents(200).stream().noneMatch(event -> event.kind() == SimEventKind.RAID_STARTED));
    }

    @Test
    void sackStealsOnlyAvailableFoodAndRetreatContinuesAfterSave() {
        SandboxSim sim = fresh();
        int polity = sim.foundPolity("测试王国", 0xFF00FF00);
        int cityId = sim.foundCityForce(polity, 100, 100, 60, "测试城");
        City city = sim.city(cityId);
        var ledger = sim.creatures();
        CreatureRaid raid = ledger.startRaid(sim, cityId, 3);
        assertNotNull(raid);
        assertTrue(ledger.remove(ledger.all().getFirst().id, "worldbox.log.cause.soldier"));
        Creature survivor = ledger.all().getFirst();
        Resident victim = sim.removeResident(sim.residentsOf(cityId).getLast().id);
        assertNotNull(victim);
        sim.emitCreatureKilledResident(survivor, victim);
        city.troops = 0;
        city.food = 7;
        for (Creature bandit : ledger.all()) {
            bandit.x = city.x;
            bandit.z = city.z;
        }

        ledger.tick(sim, 0);
        assertEquals(CreatureRaid.RaidStage.RETREATING, raid.stage);
        assertEquals(CreatureRaid.RaidOutcome.SACKED, raid.outcome);
        assertEquals(0, city.food);
        assertEquals(7, raid.foodStolen);
        assertEquals(1, raid.banditDeaths);
        assertEquals(1, raid.residentDeaths);
        assertEquals(CreatureState.FLEE, survivor.state);
        assertTrue(Math.hypot(survivor.x - city.x, survivor.z - city.z) >= 5);
        assertTrue(sim.recentEvents(200).stream().noneMatch(event -> event.kind() == SimEventKind.RAID_ENDED));

        SandboxSim restored = fresh();
        restored.restoreState(SimStateRecord.decode(sim.currentState().encode()));
        CreatureRaid retreat = restored.activeCreatureRaid();
        assertNotNull(retreat);
        assertEquals(raid.retreatDay, retreat.retreatDay);
        assertEquals(CreatureRaid.RaidStage.RETREATING, retreat.stage);
        for (int day = 0; day < 8 && !retreat.over(); day++) restored.tick();
        assertTrue(retreat.over());
        assertEquals(0, restored.creatures().count());
        assertEquals(2, retreat.survivors);
        List<SimEvent> ends = restored.recentEvents(200).stream().filter(e -> e.kind() == SimEventKind.RAID_ENDED).toList();
        assertEquals(1, ends.size());
        SimEvent ended = ends.getFirst();
        assertEquals("worldbox.log.raid_ended_details", ended.messageKey());
        assertEquals(List.of(city.name, "worldbox.raid.outcome.sacked", 7, 1, 1, 2), List.of(ended.params()));
    }

    @Test
    void oldRaidRecordsKeepUnknownLossesAndOriginalPhase() {
        SandboxSim sim = fresh();
        int polity = sim.foundPolity("测试王国", 0xFF00FF00);
        int cityId = sim.foundCityForce(polity, 100, 100, 60, "测试城");
        CreatureRaid raid = sim.creatures().startRaid(sim, cityId, 1);
        assertNotNull(raid);
        SimStateRecord old = sim.currentState();
        old.dataVersion = SimStateRecord.WORLD_PROGRESS_VERSION;
        SandboxSim restored = fresh();
        restored.restoreState(SimStateRecord.decode(old.encode()));
        CreatureRaid legacy = restored.activeCreatureRaid();
        assertNotNull(legacy);
        assertEquals(raid.id, legacy.id);
        assertEquals(CreatureRaid.RaidStage.APPROACH, legacy.stage);
        assertEquals(-1, legacy.retreatDay);
        assertEquals(-1, legacy.foodStolen);
        assertEquals(-1, legacy.banditDeaths);
        assertEquals(-1, legacy.residentDeaths);

        assertTrue(restored.creatures().remove(restored.creatures().all().getFirst().id, "worldbox.log.cause.soldier"));
        restored.tick();
        assertEquals(CreatureRaid.RaidOutcome.REPELLED, legacy.outcome);
        SimEvent end = restored.recentEvents(200).stream().filter(e -> e.kind() == SimEventKind.RAID_ENDED)
                .findFirst().orElseThrow();
        assertEquals(0, end.params()[2]);
        assertEquals("worldbox.raid.unknown", end.params()[3]);
        assertEquals("worldbox.raid.unknown", end.params()[4]);
    }

    // ---------------------------------------------------------------- 附：人口不变量

    @Test
    void population_always_equals_roster_size_with_creatures_running() {
        SandboxSim sim = fresh();
        int polity = sim.foundPolity("测试王国", 0xFF00FF00);
        int cityId = sim.foundCityForce(polity, 100, 100, 60, "测试城");
        sim.setPlayerPolity(polity);
        sim.creatures().configure(64, 8, 2, false, 30, 60);
        // 城门口放一头狼，逼它咬人。
        sim.creatures().add(CreatureSpecies.WOLF, 104.0d, 100.0d, 0L);

        for (int i = 0; i < 120; i++) {
            sim.tick();
            for (City city : sim.cities()) {
                assertEquals(city.population, sim.residentsOf(city.id).size(),
                        "第 " + i + " 天：城 #" + city.id + " 的人口必须等于名册长度");
            }
        }
        assertFalse(sim.residentsOf(cityId).isEmpty(), "名册不该被清空（至少留 1 个人）");
    }
}
