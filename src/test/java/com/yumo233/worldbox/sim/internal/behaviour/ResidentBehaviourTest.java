package com.yumo233.worldbox.sim.internal.behaviour;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * A3 行为层单测（ADR 0023 验收口径第 2 条）。纯 Java，不碰 Minecraft。
 *
 * <p>覆盖：候选集过滤（四条门控各自负例）、权重抽签的分布与确定性、冷却生效与过期、
 * 优先级层不被低层盖过。</p>
 */
class ResidentBehaviourTest {

    // ---------------------------------------------------------------- 门控负例

    /** 战斗中：进食 / 回家 / 求职被挡，随机移动与逃命不受影响。 */
    @Test
    void gate_combat_blocks_eat_home_work() {
        ResidentBehaviourState combat = new ResidentBehaviourState(
                true, true, false, true, true, false, /*inCombat*/ true,
                false, false, false);
        assertTrue(ResidentGates.blocked(ResidentBehaviour.EAT, combat), "战斗中不能进食");
        assertTrue(ResidentGates.blocked(ResidentBehaviour.GO_HOME, combat), "战斗中不能回家");
        assertTrue(ResidentGates.blocked(ResidentBehaviour.SEEK_WORK, combat), "战斗中不能求职");
        assertFalse(ResidentGates.blocked(ResidentBehaviour.WANDER, combat), "战斗中仍可随机移动");
        assertFalse(ResidentGates.blocked(ResidentBehaviour.FLEE, combat), "战斗中逃命不被挡");
    }

    /** 有不可取消任务：所有换目标的行为被挡，逃命作为生存反射放行。 */
    @Test
    void gate_task_blocks_all_target_changes() {
        ResidentBehaviourState task = new ResidentBehaviourState(
                true, true, false, true, true, true, false,
                /*hasUncancellableTask*/ true, false, false);
        assertTrue(ResidentGates.blocked(ResidentBehaviour.WANDER, task), "任务中不能随机移动");
        assertTrue(ResidentGates.blocked(ResidentBehaviour.GO_HOME, task), "任务中不能回家");
        assertTrue(ResidentGates.blocked(ResidentBehaviour.SEEK_WORK, task), "任务中不能求职");
        assertTrue(ResidentGates.blocked(ResidentBehaviour.EAT, task), "任务中不能进食");
        assertFalse(ResidentGates.blocked(ResidentBehaviour.FLEE, task), "任务中逃命作为反射放行");
    }

    /** 睡觉：除逃命外全挡。 */
    @Test
    void gate_sleep_blocks_everything_but_flee() {
        ResidentBehaviourState sleep = new ResidentBehaviourState(
                true, true, false, true, true, true, false, false,
                /*sleeping*/ true, false);
        for (ResidentBehaviour behaviour : ResidentBehaviour.values()) {
            if (behaviour == ResidentBehaviour.FLEE) {
                assertFalse(ResidentGates.blocked(behaviour, sleep), "睡觉时逃命不被挡");
            } else {
                assertTrue(ResidentGates.blocked(behaviour, sleep), "睡觉时应挡掉 " + behaviour);
            }
        }
    }

    /** 震惊：除逃命外全挡。 */
    @Test
    void gate_shock_blocks_everything_but_flee() {
        ResidentBehaviourState shock = new ResidentBehaviourState(
                true, true, false, true, true, true, false, false, false,
                /*shocked*/ true);
        for (ResidentBehaviour behaviour : ResidentBehaviour.values()) {
            if (behaviour == ResidentBehaviour.FLEE) {
                assertFalse(ResidentGates.blocked(behaviour, shock), "震惊时逃命不被挡");
            } else {
                assertTrue(ResidentGates.blocked(behaviour, shock), "震惊时应挡掉 " + behaviour);
            }
        }
    }

    /** 门控是候选集过滤：全被挡住时抽签返回 null，而不是「抽中了再取消」。 */
    @Test
    void gate_filters_candidate_set_before_draw() {
        // 睡觉 + 只有非逃命行为可触发（无威胁）→ 候选集空。
        ResidentBehaviourState sleepNoThreat = new ResidentBehaviourState(
                true, true, false, true, true, false, false, false, true, false);
        BehaviourCooldowns cd = new BehaviourCooldowns();
        ResidentBehaviour picked = ResidentBehaviourSelector.select(
                sleepNoThreat, cd, 0L, new BehaviourRandom(1L));
        assertNull(picked, "睡觉且无威胁时候选集应为空，抽签返回 null");
    }

    // ---------------------------------------------------------------- 优先级层

    /** 高层候选在场时，低层即便权重更高也抽不到。 */
    @Test
    void priority_layer_beats_weight() {
        // 候选：WANDER（低层，权重 10）+ EAT（高层，权重 8）。层先于权重 → 只会抽到 EAT。
        List<ResidentBehaviour> candidates = List.of(ResidentBehaviour.WANDER, ResidentBehaviour.EAT);
        Map<ResidentBehaviour, Double> weights = new EnumMap<>(ResidentBehaviour.class);
        weights.put(ResidentBehaviour.WANDER, 1000.0); // 把低层权重抬到极高
        for (int i = 0; i < 500; i++) {
            ResidentBehaviour picked = ResidentBehaviourBrain.decide(
                    candidates, weights, new BehaviourRandom(0x1234L + i));
            assertEquals(ResidentBehaviour.EAT, picked,
                    "高层（进食）在场时低层（随机移动）哪怕权重 1000 也不能被抽中");
        }
    }

    /** 逃命（关键层）压过一切：有威胁时永远先逃。 */
    @Test
    void critical_layer_dominates() {
        List<ResidentBehaviour> candidates = List.of(
                ResidentBehaviour.WANDER, ResidentBehaviour.GO_HOME,
                ResidentBehaviour.EAT, ResidentBehaviour.FLEE);
        for (int i = 0; i < 300; i++) {
            ResidentBehaviour picked = ResidentBehaviourBrain.decide(
                    candidates, Map.of(), new BehaviourRandom(0xABCDL + i));
            assertEquals(ResidentBehaviour.FLEE, picked, "关键层（逃命）必须压过其它所有层");
        }
    }

    // ---------------------------------------------------------------- 权重分布

    /** 同层两条行为按权重比抽：权重 3:1 时，前者约 75%。 */
    @Test
    void weighted_draw_follows_weight_ratio() {
        List<ResidentBehaviour> candidates = List.of(ResidentBehaviour.GO_HOME, ResidentBehaviour.SEEK_WORK);
        Map<ResidentBehaviour, Double> weights = new EnumMap<>(ResidentBehaviour.class);
        weights.put(ResidentBehaviour.GO_HOME, 3.0);   // 基础 6.0 × 3 = 18
        weights.put(ResidentBehaviour.SEEK_WORK, 0.2); // 基础 5.0 × 0.2 = 1 → 18:1
        int home = 0;
        int total = 20000;
        for (int i = 0; i < total; i++) {
            ResidentBehaviour picked = ResidentBehaviourBrain.decide(
                    candidates, weights, new BehaviourRandom(0x77L * (i + 1)));
            if (picked == ResidentBehaviour.GO_HOME) {
                home++;
            }
        }
        double ratio = home / (double) total;
        // 18:1 → 约 0.947；给宽一点的容差。
        assertTrue(ratio > 0.90 && ratio < 0.98,
                "回家:求职 权重 18:1，回家占比应约 0.947，实际 " + ratio);
    }

    /** 同种子同决策序号 → 同一串行为（确定性）；换决策序号 → 大概率不同。 */
    @Test
    void draw_is_deterministic_per_seed_and_sequence() {
        List<ResidentBehaviour> candidates = List.of(
                ResidentBehaviour.WANDER, ResidentBehaviour.GO_HOME, ResidentBehaviour.SEEK_WORK);
        long worldSeed = 20261211L;
        int residentId = 42;
        // 同一 (种子, 居民, 决策序号) 重放两次，结果必须一致。
        for (int seq = 0; seq < 50; seq++) {
            ResidentBehaviour a = ResidentBehaviourBrain.decide(candidates, Map.of(),
                    new BehaviourRandom(worldSeed, residentId, seq));
            ResidentBehaviour b = ResidentBehaviourBrain.decide(candidates, Map.of(),
                    new BehaviourRandom(worldSeed, residentId, seq));
            assertEquals(a, b, "同 (种子,居民,决策序号) 两次抽签必须一样，seq=" + seq);
        }
        // 不同决策序号应当产生变化（不是恒定一条）。
        boolean varied = false;
        ResidentBehaviour first = ResidentBehaviourBrain.decide(candidates, Map.of(),
                new BehaviourRandom(worldSeed, residentId, 0));
        for (int seq = 1; seq < 50; seq++) {
            ResidentBehaviour other = ResidentBehaviourBrain.decide(candidates, Map.of(),
                    new BehaviourRandom(worldSeed, residentId, seq));
            if (other != first) {
                varied = true;
                break;
            }
        }
        assertTrue(varied, "不同决策序号应能抽出不同行为（不是恒一条）");
    }

    // ---------------------------------------------------------------- 冷却

    /** 抽中后进入冷却，冷却期内不进候选集；过期后重新可抽。 */
    @Test
    void cooldown_blocks_then_expires() {
        BehaviourCooldowns cd = new BehaviourCooldowns();
        ResidentBehaviour behaviour = ResidentBehaviour.EAT;
        assertTrue(cd.isReady(behaviour, 0L), "从没抽过随时可抽");
        cd.markUsed(behaviour, 100L);
        int cooldown = behaviour.cooldownTicks();
        assertFalse(cd.isReady(behaviour, 100L), "刚抽中当 tick 应在冷却");
        assertFalse(cd.isReady(behaviour, 100L + cooldown - 1), "冷却未到期仍在冷却");
        assertTrue(cd.isReady(behaviour, 100L + cooldown), "冷却到期后重新可抽");
    }

    /** 冷却中的行为被 selector 从候选集里剔除：只剩它可触发时抽签返回 null。 */
    @Test
    void cooldown_removes_from_candidate_set() {
        // 只有 EAT 可触发（饥饿），其余不触发。
        ResidentBehaviourState hungryOnly = new ResidentBehaviourState(
                false, false, true, false, true, false, false, false, false, false);
        BehaviourCooldowns cd = new BehaviourCooldowns();
        cd.markUsed(ResidentBehaviour.EAT, 0L);
        // WANDER 永远可触发，所以候选集里还有 WANDER，但绝不会是 EAT。
        for (int i = 0; i < 100; i++) {
            ResidentBehaviour picked = ResidentBehaviourSelector.select(
                    hungryOnly, cd, 1L, new BehaviourRandom(0x5A5AL + i));
            assertNotNull(picked, "随机移动永远可触发，候选集不该空");
            assertEquals(ResidentBehaviour.WANDER, picked, "进食在冷却中，只能抽到随机移动");
        }
        // 冷却过期后，进食（高层）重新可抽，会压过随机移动。
        long afterCooldown = ResidentBehaviour.EAT.cooldownTicks() + 1L;
        ResidentBehaviour picked = ResidentBehaviourSelector.select(
                hungryOnly, cd, afterCooldown, new BehaviourRandom(0x5A5AL));
        assertEquals(ResidentBehaviour.EAT, picked, "冷却过期后高层进食重新可抽并压过低层");
    }

    // ---------------------------------------------------------------- IDLE

    /** 关掉位移（间隔拉到很大）时转身仍生效。 */
    @Test
    void idle_turn_works_when_move_disabled() {
        // 位移间隔拉到极大（等于关掉位移），转身间隔正常。
        IdleMotion idle = IdleMotion.fromConfig(1_000_000, 1_000_000, 4, 20, 40);
        BehaviourRandom random = new BehaviourRandom(0x1DL);
        // 头几 tick 位移不触发（下一次位移在 1e6 tick 后）。
        assertFalse(idle.shouldStep(0L, random), "位移间隔极大时不该位移");
        // 转身按 20~40 tick 的间隔会触发。
        boolean turned = false;
        for (long t = 0; t < 60; t++) {
            if (idle.shouldTurn(t, random)) {
                turned = true;
                break;
            }
        }
        assertTrue(turned, "关掉位移时转身仍应生效");
    }

    /** 位移目标落在最大距离内；间隔到点才触发。 */
    @Test
    void idle_step_within_max_distance() {
        int maxDist = 4;
        IdleMotion idle = IdleMotion.fromConfig(10, 20, maxDist, 80, 200);
        BehaviourRandom random = new BehaviourRandom(0x2EL);
        boolean stepped = false;
        for (long t = 0; t < 100; t++) {
            if (idle.shouldStep(t, random)) {
                stepped = true;
                double dx = idle.pendingDx();
                double dz = idle.pendingDz();
                double dist = Math.sqrt(dx * dx + dz * dz);
                assertTrue(dist <= maxDist + 1e-9,
                        "位移目标距离 " + dist + " 超过最大距离 " + maxDist);
                break;
            }
        }
        assertTrue(stepped, "间隔到点应触发位移");
    }

    // ---------------------------------------------------------------- 模拟层网格寻路

    /** 同一起终点，两次求路径点序列逐字相同（确定性）。 */
    @Test
    void path_same_input_same_points() {
        SimPathGrid grid = new SimPathGrid();
        List<SimPathGrid.Point> a = grid.find(0.5, 0.5, 20.5, 13.5);
        List<SimPathGrid.Point> b = grid.find(0.5, 0.5, 20.5, 13.5);
        assertEquals(a, b, "同输入必须得到同一串路径点");
        assertFalse(a.isEmpty(), "开阔地应能求出路径");
    }

    /** 重放：把路径点序列序列化成字符串，两次逐字相同（证明不是原版寻路、可重放）。 */
    @Test
    void path_replay_byte_identical() {
        String first = serialize(new SimPathGrid().find(-7.5, 3.5, 40.5, -22.5));
        String second = serialize(new SimPathGrid().find(-7.5, 3.5, 40.5, -22.5));
        assertEquals(first, second, "同一存档重放，路径点序列逐字相同");
    }

    /** 路径首点贴近起点、末点贴近终点（确实连起来了）。 */
    @Test
    void path_connects_start_and_end() {
        SimPathGrid grid = new SimPathGrid();
        List<SimPathGrid.Point> path = grid.find(2.5, 2.5, 15.5, 9.5);
        assertFalse(path.isEmpty(), "应能求出路径");
        SimPathGrid.Point start = path.get(0);
        SimPathGrid.Point end = path.get(path.size() - 1);
        assertEquals(2.5, start.x(), 1e-9);
        assertEquals(2.5, start.z(), 1e-9);
        assertEquals(15.5, end.x(), 1e-9);
        assertEquals(9.5, end.z(), 1e-9);
    }

    /** 终点不可走：返回空路径（调用方按放弃处理，不退回原版寻路）。 */
    @Test
    void path_unroutable_when_target_blocked() {
        SimPathGrid grid = new SimPathGrid((gx, gz) -> !(gx == 5 && gz == 5));
        List<SimPathGrid.Point> path = grid.find(0.5, 0.5, 5.5, 5.5);
        assertTrue(path.isEmpty(), "终点被挡时应无解");
    }

    /** 把路径点序列化成稳定字符串（逐字比较用）。 */
    private static String serialize(List<SimPathGrid.Point> path) {
        StringBuilder sb = new StringBuilder();
        for (SimPathGrid.Point p : path) {
            sb.append(String.format(java.util.Locale.ROOT, "%.3f,%.3f;", p.x(), p.z()));
        }
        return sb.toString();
    }

    // ---------------------------------------------------------------- 路径跟随（模拟层每 tick 位置）

    /** 跟随器按固定步长推进，最终落在终点附近。 */
    @Test
    void follower_reaches_end() {
        List<SimPathGrid.Point> path = List.of(
                new SimPathGrid.Point(0.0, 0.0),
                new SimPathGrid.Point(10.0, 0.0));
        SimPathFollower follower = new SimPathFollower(path, 0.5d);
        int ticks = 0;
        while (!follower.done() && ticks < 1000) {
            follower.tick();
            ticks++;
        }
        assertTrue(follower.done(), "跟随器应走到终点");
        assertEquals(10.0, follower.x(), 1e-9);
        assertEquals(0.0, follower.z(), 1e-9);
    }

    /** 直线微动：不寻路、两点走完，每 tick 位移不超过步长。 */
    @Test
    void follower_straight_line_micro_step() {
        List<SimPathGrid.Point> line = SimPathFollower.straightLine(1.0, 2.0, 4.0, 2.0);
        SimPathFollower follower = new SimPathFollower(line, 0.1d);
        double prev = follower.x();
        follower.tick();
        double moved = Math.abs(follower.x() - prev);
        assertTrue(moved <= 0.1d + 1e-9, "单拍位移 " + moved + " 不该超过步长 0.1");
        assertEquals(2.0, follower.z(), 1e-9);
    }

    /** 同路径同速度：两遍跟随逐拍位置逐字相同（重放一致）。 */
    @Test
    void follower_replay_identical() {
        List<SimPathGrid.Point> path = new SimPathGrid().find(0.5, 0.5, 30.5, 18.5);
        StringBuilder first = new StringBuilder();
        StringBuilder second = new StringBuilder();
        SimPathFollower a = new SimPathFollower(path, 0.06d);
        SimPathFollower b = new SimPathFollower(path, 0.06d);
        for (int i = 0; i < 200; i++) {
            a.tick();
            b.tick();
            first.append(String.format(java.util.Locale.ROOT, "%.4f,%.4f;", a.x(), a.z()));
            second.append(String.format(java.util.Locale.ROOT, "%.4f,%.4f;", b.x(), b.z()));
        }
        assertEquals(first.toString(), second.toString(), "同路径同速度，重放逐拍位置应完全一致");
    }
}
