package com.yumo233.worldbox.gametest;

import java.util.Locale;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.levelgen.Heightmap;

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
 * <p>同步单元测试：自己 {@code tick()}，不塞进世界、不等服务器 tick。这样既不受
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

    /**
     * 同一套动作对任意 {@link SimAgentEntity} 跑一遍，日志与断言都带 {@code kind} 前缀。
     *
     * <p>动作序列：放到地面 → 目标设到 7 格开外（小于 SNAP_DISTANCE 8，一步一步走）→
     * 走 5 tick 读摆动相位 → 再走 1 tick 读摆动相位 → 走 40 tick 到位站住读朝向 →
     * 再站 20 tick 读朝向（不许变）→ 目标换到反方向走 20 tick 读朝向（必须掉头）。</p>
     */
    private static void probe(GameTestHelper helper, String kind, SimAgentEntity agent) {
        ServerLevel level = helper.getLevel();
        BlockPos base = helper.absolutePos(new BlockPos(0, 1, 0));
        double x = base.getX() + 0.5d;
        double z = base.getZ() + 0.5d;
        double y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                base.getX(), base.getZ());

        // 探针本身就是唯一的位移作者：先清空 goalSelector。
        // 居民那边注册了行为层 goal（{@code ResidentBehaviourGoal}），它也会往同一个 sim 目标上写；
        // 不摘掉就会在探针走位途中另下一个目标，把断言对象换掉。
        agent.goalSelector.removeAllGoals(goal -> true);
        agent.moveTo(x, y, z, 0.0f, 0.0f);
        // 目标 7 格开外、仍小于 SNAP_DISTANCE(8)：一步一步走过去，不是瞬移。
        // 7 / 0.3 ≈ 24 tick 才走完，读摆动相位时它一定还在路上。
        double startX = agent.getX();
        agent.setSimTarget(x + 7.0d, z);

        for (int i = 0; i < 5; i++) {
            agent.tick();
        }
        float swing0 = agent.walkAnimation.position();
        float yawWalking = agent.getYRot();
        agent.tick();
        float swing1 = agent.walkAnimation.position();
        logLine(kind + "_legs", String.format(Locale.ROOT,
                "相邻两 tick：walkAnimation.position %.5f → %.5f（差 %.5f）· 行走中 yRot=%.2f 位置=(%.2f,%.2f)",
                swing0, swing1, swing1 - swing0, yawWalking, agent.getX(), agent.getZ()));

        // 再走 40 tick 走到位并站住
        for (int i = 0; i < 40; i++) {
            agent.tick();
            traceTick(kind, i, agent);
        }
        float yawStand1 = agent.getYRot();
        double standX = agent.getX();
        for (int i = 0; i < 20; i++) {
            agent.tick();
            traceTick(kind, i, agent);
        }
        float yawStand2 = agent.getYRot();
        logLine(kind + "_legs", String.format(Locale.ROOT,
                "站定 20 tick：yRot %.2f → %.2f · 位置=(%.2f,%.2f) 目标 x=%.2f",
                yawStand1, yawStand2, agent.getX(), agent.getZ(), x + 7.0d));

        // 目标换到反方向，逼它掉头
        agent.setSimTarget(agent.getX() - 5.0d, agent.getZ());
        for (int i = 0; i < 20; i++) {
            agent.tick();
            traceTick(kind, i, agent);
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

    /**
     * 逐 tick 追一次读数：位置 / sim 目标 / 距离 / 期望朝向 / 当前朝向。
     *
     * <p>只读，不写任何状态。{@code desired} 是在测试侧按 {@code applySimTransform} 的同一套算法重算的
     * （{@code simTargetYaw} 为 NaN 时走 {@code yawToward}，否则用给定的 yaw），
     * 这样「模拟层以为该朝哪」和「真身实际朝哪」就能逐 tick 对上。</p>
     */
    private static void traceTick(String kind, int i, SimAgentEntity agent) {
        double dx = agent.simTargetX() - agent.getX();
        double dz = agent.simTargetZ() - agent.getZ();
        double dist = Math.sqrt(dx * dx + dz * dz);
        float simYaw = agent.simTargetYaw();
        String desired = Float.isNaN(simYaw)
                ? String.format(Locale.ROOT, "yawToward(%.2f)", Math.atan2(dz, dx) * 180.0d / Math.PI - 90.0d)
                : String.format(Locale.ROOT, "simYaw(%.2f)", simYaw);
        logLine(kind + "_trace", String.format(Locale.ROOT,
                "t%02d 位置=(%.4f,%.4f) 目标=(%.4f,%.4f) dist=%.6f desired=%s yRot=%.2f",
                i, agent.getX(), agent.getZ(), agent.simTargetX(), agent.simTargetZ(),
                dist, desired, agent.getYRot()));
    }
}
