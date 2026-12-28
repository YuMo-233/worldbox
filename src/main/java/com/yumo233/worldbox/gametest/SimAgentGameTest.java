package com.yumo233.worldbox.gametest;

import java.util.Locale;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;

import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.entity.AbstractResident;
import com.yumo233.worldbox.entity.CreatureEntity;
import com.yumo233.worldbox.entity.CreatureEntityTypes;
import com.yumo233.worldbox.entity.ResidentEntityTypes;
import com.yumo233.worldbox.entity.SimAgentEntity;

import static com.yumo233.worldbox.gametest.GameTestSupport.check;
import static com.yumo233.worldbox.gametest.GameTestSupport.logLine;

/**
 * {@link SimAgentEntity} 的验收：<b>人和兽各验一遍同样的三条</b>。
 *
 * <p>为什么人和兽要各验一遍：它们现在共用同一个基类的同一段代码，但「共用」这件事本身是
 * 结论，不是前提——只要有一边的子类把 {@code aiStep} 覆写掉、或者服务层忘了下发目标，
 * 那一边就又会站桩。所以两条判据必须分别落在真实的居民真身和真实的野兽真身上，
 * 不能只验基类、也不能只验一边。</p>
 *
 * <p>三条判据（每条都对人和兽各断言一次）：</p>
 * <ol>
 *   <li><b>腿在摆</b>：相邻两 tick 的 {@code walkAnimation.position()} 必须不同。
 *       它是原版按「本 tick 位置差」累加出来的相量，只有真的在走才会变；
 *       旧的 {@code moveTo} 写法下它恒为 0。</li>
 *   <li><b>转身跟着走的方向</b>：目标换到反方向之后 {@code yRot} 必须变；
 *       追上目标站住之后 {@code yRot} 必须<b>不再变</b>（不许原地乱转）。</li>
 *   <li><b>位置随模拟坐标变化</b>：{@code setSimTarget} 之后实体坐标必须真的朝目标挪过去。
 *       居民这条以前是零（服务层从不摆已在场的人），现在必须从无到有。</li>
 * </ol>
 *
 * <p>同步单元测试：调用 {@link ServerLevel#tickNonPassenger} 推进实体年龄与 AI，不塞进世界、不等服务器 tick。这样既不受
 * 「无玩家时第 20 tick 扫描会回收真身」的干扰，也不会被世界 tick 重复驱动。
 * 判的是实体自己的字段，不是像素、不是画面差分。</p>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class SimAgentGameTest {

    /** 居民真身：腿摆 / 转身 / 位置随模拟坐标变。 */
    @GameTest(template = "empty", timeoutTicks = 100, batch = "g211sim")
    public static void resident_walks_and_turns(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        AbstractResident human = ResidentEntityTypes.typeFor("human").create(level);
        check(human != null, "居民真身没造出来");
        human.setResidentId(9101);
        human.setCityId(1);
        human.setRaceKey("human");
        probe(helper, "resident", human);
    }

    /** 野兽真身：腿摆 / 转身 / 位置随模拟坐标变。 */
    @GameTest(template = "empty", timeoutTicks = 100, batch = "g211sim")
    public static void creature_walks_and_turns(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        CreatureEntity sheep = CreatureEntityTypes.typeFor("sheep").create(level);
        check(sheep != null, "羊真身没造出来");
        sheep.setCreatureId(9102);
        sheep.setSpeciesKey("sheep");
        sheep.setStateName("WANDER");
        probe(helper, "creature", sheep);
    }

    @GameTest(template = "empty", timeoutTicks = 120, batch = "closed_lane")
    public static void blocked_resident_releases_route(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos start = helper.absolutePos(new BlockPos(4, 2, 4));
        for (int x = -2; x <= 4; x++) {
            for (int z = -2; z <= 2; z++) {
                for (int y = -1; y <= 2; y++) {
                    boolean wall = Math.max(Math.abs(x), Math.abs(z)) == 1;
                    level.setBlockAndUpdate(start.offset(x, y, z), (wall || y == -1
                            ? net.minecraft.world.level.block.Blocks.STONE
                            : net.minecraft.world.level.block.Blocks.AIR).defaultBlockState());
                }
            }
        }
        AbstractResident human = ResidentEntityTypes.typeFor("human").create(level);
        check(human != null, "无法创建被围困的居民");
        human.goalSelector.removeAllGoals(goal -> true);
        double x = start.getX() + 0.5, z = start.getZ() + 0.5;
        try {
            human.moveTo(x, start.getY(), z, 0, 0);
            human.setOnGround(true);
            human.setSimDestination(x + 3, z, java.util.List.of(), 1);
            for (int tick = 0; tick < 85; tick++) level.tickNonPassenger(human);
            check(human.tickCount == 85, "同步推进必须包含原版实体时钟");
            check(!human.hasSimTask() && human.getNavigation().isDone(), "封死的目标应当放弃");
            check(human.distanceToSqr(x, start.getY(), z) < 0.3, "居民不应穿过封闭巷道");
            human.setSimDestination(x + 3, z, java.util.List.of(), 1);
            check(!human.hasSimTask(), "冷却期间不能反复挤向同一目标");
            human.setSimDestination(x - 2, z, java.util.List.of(), 1);
            check(human.hasSimTask(), "新目标不能被旧巷道拦住");
        } finally {
            human.discard();
        }
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 120, batch = "near_motion")
    public static void distant_target_requires_a_detour(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos start = helper.absolutePos(new BlockPos(1, 2, 4));
        for (int x = -1; x <= 13; x++) {
            for (int z = -4; z <= 4; z++) {
                for (int y = -1; y <= 3; y++) {
                    boolean solid = y == -1 || (x == 4 && Math.abs(z) <= 1 && y < 3);
                    level.setBlockAndUpdate(start.offset(x, y, z),
                            (solid ? net.minecraft.world.level.block.Blocks.STONE
                                    : net.minecraft.world.level.block.Blocks.AIR).defaultBlockState());
                }
            }
        }
        CreatureEntity sheep = CreatureEntityTypes.typeFor("sheep").create(level);
        check(sheep != null, "无法创建测试羊");
        sheep.setCreatureId(9103);
        sheep.setSpeciesKey("sheep");
        double sx = start.getX() + 0.5, sz = start.getZ() + 0.5;
        sheep.moveTo(sx, start.getY(), sz, 0, 0);
        sheep.setOnGround(true);
        sheep.setSimTarget(sx + 11, sz);
        double detour = 0;
        try {
            for (int tick = 0; tick < 180; tick++) {
                double px = sheep.getX(), pz = sheep.getZ();
                level.tickNonPassenger(sheep);
                double step = Math.hypot(sheep.getX() - px, sheep.getZ() - pz);
                check(step < 0.65, "前往远目标时瞬移，单刻位移 " + step);
                check(level.noCollision(sheep), "沿路穿入实体方块");
                check(Math.abs(sheep.getY() - start.getY()) < 0.05, "平地不应跳上墙顶或跌落");
                detour = Math.max(detour, Math.abs(sheep.getZ() - sz));
            }
            check(detour > 1.5 && sheep.distanceToSqr(sx + 11, start.getY(), sz) < 1,
                    "羊应绕开墙壁并抵达目标，当前位置 " + sheep.position());
        } finally {
            sheep.discard();
        }
        helper.succeed();
    }

    /**
     * 同一套动作对任意 {@link SimAgentEntity} 跑一遍，日志与断言都带 {@code kind} 前缀。
     *
     * <p>动作序列：放到地面 → 目标设到 7 格开外→
     * 走 5 tick 读摆动相位 → 再走 1 tick 读摆动相位 → 走 40 tick 到位站住读朝向 →
     * 再站 20 tick 读朝向（不许变）→ 目标换到反方向走 20 tick 读朝向（必须掉头）。</p>

     * <p>基准朝向在本方法里被 <b>显式钉死</b> 到 -90（朝 +X，与 arrival 目标 x+7 同向）：
     * 世界随机演化会让 creature 站定时停在 +99.68 一侧（≡ -260.32），那一侧本身已经朝着
     * 掉头方向，掉头目标与当前朝向只差 9.68°，"转 >90°" 按构造不可能成立。所以进入
     * "站着不许乱动" 之前先把它转到 -90 并断言收敛，掉头才有 -180° 可转。</p>
     */
    private static void probe(GameTestHelper helper, String kind, SimAgentEntity agent) {
        ServerLevel level = helper.getLevel();
        BlockPos base = helper.absolutePos(new BlockPos(0, 7, 0));
        // 相邻用例有结构方块。铺设独立的平地，保证测试直行和反向跑时不会误入障碍。
        for (int i = -1; i <= 8; i++) {
            for (int k = -1; k <= 1; k++) {
                level.setBlockAndUpdate(base.offset(i, -1, k), net.minecraft.world.level.block.Blocks.STONE.defaultBlockState());
            }
        }
        double x = base.getX() + 0.5d;
        double z = base.getZ() + 0.5d;
        double y = base.getY();

        // 探针本身就是唯一的位移作者：先清空 goalSelector。
        // 居民那边注册了行为层 goal（{@code ResidentBehaviourGoal}），它也会往同一个 sim 目标上写；
        // 不摘掉就会在探针走位途中另下一个目标，把断言对象换掉。
        agent.goalSelector.removeAllGoals(goal -> true);
        agent.moveTo(x, y, z, 0.0f, 0.0f);
        agent.setOnGround(true);
        // 目标 7 格开外：一步一步走过去，不是瞬移。
        double startX = agent.getX();
        agent.setSimTarget(x + 7.0d, z);

        for (int i = 0; i < 5; i++) {
            level.tickNonPassenger(agent);
        }
        float swing0 = agent.walkAnimation.position();
        float yawWalking = agent.getYRot();
        level.tickNonPassenger(agent);
        float swing1 = agent.walkAnimation.position();
        logLine(kind + "_legs", String.format(Locale.ROOT,
                "相邻两 tick：walkAnimation.position %.5f → %.5f（差 %.5f）· 行走中 yRot=%.2f 位置=(%.2f,%.2f)",
                swing0, swing1, swing1 - swing0, yawWalking, agent.getX(), agent.getZ()));

        // 再走 40 tick 走到位并站住
        for (int i = 0; i < 40; i++) {
            level.tickNonPassenger(agent);
        }
        // 显式指定朝向，避免把自然停步方向误当成对齐测试。
        agent.setSimTarget(agent.getX(), agent.getZ(), -90.0F);
        for (int i = 0; i < 20 && Math.abs(Mth.wrapDegrees(agent.getYRot() + 90.0f)) > 0.01f; i++) {
            level.tickNonPassenger(agent);
        }
        float yawPinned = agent.getYRot();
        check(Math.abs(Mth.wrapDegrees(yawPinned + 90.0f)) < 0.01f,
                kind + "：基准朝向没钉到 -90（实际 " + yawPinned + "）—— 掉头断言的前提不成立");
        logLine(kind + "_legs", String.format(Locale.ROOT, "钉基准朝向：yRot=%.2f（目标 -90）", yawPinned));

        float yawStand1 = agent.getYRot();
        double standX = agent.getX();
        for (int i = 0; i < 20; i++) {
            level.tickNonPassenger(agent);
        }
        float yawStand2 = agent.getYRot();
        logLine(kind + "_legs", String.format(Locale.ROOT,
                "站定 20 tick：yRot %.2f → %.2f · 位置=(%.2f,%.2f) 目标 x=%.2f",
                yawStand1, yawStand2, agent.getX(), agent.getZ(), x + 7.0d));

        // 目标换到反方向，逼它掉头
        agent.setSimTarget(agent.getX() - 5.0d, agent.getZ());
        for (int i = 0; i < 20; i++) {
            level.tickNonPassenger(agent);
        }
        float yawTurned = agent.getYRot();
        logLine(kind + "_legs", String.format(Locale.ROOT,
                "掉头 20 tick：yRot %.2f → %.2f（转了 %.1f 度）· 位置=(%.2f,%.2f)",
                yawStand2, yawTurned, Mth.wrapDegrees(yawTurned - yawStand2),
                agent.getX(), agent.getZ()));

        // 判据 1：相邻两 tick 摆动相位必须不同（= 腿在摆）
        check(Math.abs(swing1 - swing0) > 1.0e-4f,
                kind + "：相邻两 tick 的 walkAnimation.position 一样（" + swing0 + " vs " + swing1
                        + "）—— 腿没在摆，真身还是站着平移");

        // 判据 2：站定时朝向不许乱变
        check(Math.abs(yawStand2 - yawStand1) < 1.0e-3f,
                kind + "：追到目标站住之后 yRot 还在变（" + yawStand1 + " → " + yawStand2
                        + "）—— 静止时不该自己转");

        // 判据 3：位置必须真的朝模拟坐标挪过去
        check(Math.abs(standX - (x + 7.0d)) < 0.5d,
                kind + "：没走到目标就停了（x=" + standX + "，目标 " + (x + 7.0d) + "）");
        check(Math.abs(standX - startX) > 1.0d,
                kind + "：位置没随模拟坐标变（起点 " + startX + "，终点 " + standX + "）");

        // 判据 2（续）：方向反了必须转身
        check(Math.abs(Mth.wrapDegrees(yawTurned - yawStand2)) > 90.0f,
                kind + "：目标换到反方向之后 yRot 没跟着掉头（" + yawStand2 + " → " + yawTurned
                        + "，只转了 " + Mth.wrapDegrees(yawTurned - yawStand2) + " 度）");

        logLine(kind + "_legs", String.format(Locale.ROOT,
                "判决：摆动 %.5f→%.5f 有变 · 站定 yRot %.2f→%.2f 未变 · 位置 %.2f→%.2f 有挪 · 掉头 yRot %.2f→%.2f 转了 %.1f 度",
                swing0, swing1, yawStand1, yawStand2, startX, standX, yawStand2, yawTurned,
                Mth.wrapDegrees(yawTurned - yawStand2)));

        agent.discard();
        helper.succeed();
    }
}
