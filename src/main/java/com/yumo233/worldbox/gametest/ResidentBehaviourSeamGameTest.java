package com.yumo233.worldbox.gametest;

import java.util.List;
import java.util.Locale;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.levelgen.Heightmap;

import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.entity.HumanResident;
import com.yumo233.worldbox.entity.ResidentEntityTypes;

/**
 * A3：行为层 → 模拟层 → 实体跟随这条缝在真机上确实接通。
 *
 * <p>单测只能钉死模拟层（选哪个行为、路径点序列是否可重放）；「实体真的照着走」必须进游戏验。
 * 两条用例各钉一半：</p>
 *
 * <ul>
 *   <li>{@code a3b1}：给了目的地之后位置真的推进，且<b>走路动画被喂</b>（腿在摆）；</li>
 *   <li>{@code a3b2}：<b>不给位移只给朝向</b>时 yaw 也会推出去且原地不动——ADR 0023 要求
 *   <li>{@code a3b3}：<b>死亡瞬间仍在跟随路径上</b>时，尸体不得被跟随器继续驱动，且死亡流程
 *       照常走完——死亡后 {@code serverAiStep()} 不调、{@code goalSelector} 不 tick，没人替我们清任务。</li>
 * </ul>
 *
 * <p>两条用例都先清空 {@code goalSelector}，免得行为层自己的决策插进来盖掉断言对象；
 * 也都先空跑一段等重力落地，再记起点，免得把下落算成位移。</p>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class ResidentBehaviourSeamGameTest {

    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-gametest");

    /** 落地稳定用的空跑 tick 数。 */
    private static final int SETTLE_TICKS = 10;

    /** 探针最长的走位（a3b3 走 4 格）；拿来判断区块内 +X 还剩多少余量。 */
    private static final int MAX_WALK_BLOCKS = 4;

    /** 给目的地 → 位置推进 + 走路动画有速度 + 朝向跟着位移方向。 */
    @GameTest(template = "empty", timeoutTicks = 200, batch = "a3b1")
    public static void a3b1_walk_animation_is_fed(GameTestHelper helper) {
        HumanResident resident = spawn(helper);
        helper.runAfterDelay(SETTLE_TICKS, () -> {
            double startX = resident.getX();
            double startY = resident.getY();
            double startZ = resident.getZ();
            resident.setYRot(0.0f);

            // 空路径 = 两点直线（IDLE 微动走的就是这条），3 格远；0.3 格/tick，10 tick 内走完。
            resident.setSimDestination(startX + 3.0d, startZ, List.of(), 1.0d);

            // 步速要在还在路上时读数：等走到位再读，读到的是走路动画衰减的尾巴。
            float[] speedWhileWalking = { 0.0f };
            helper.runAfterDelay(4, () -> speedWhileWalking[0] = resident.walkAnimation.speed());

            helper.runAfterDelay(20, () -> {
                double moved = Math.sqrt(resident.distanceToSqr(startX, startY, startZ));
                logLine("a3b1 moved", String.format(Locale.ROOT, "%.3f", moved));
                check(moved > 0.5d, "位置没推进：20 tick 只走了 " + moved + " 格");

                float speedWalking = speedWhileWalking[0];
                logLine("a3b1 walk speed", String.format(Locale.ROOT, "%.3f", speedWalking));
                check(speedWalking > 0.0f, "走路动画没被喂（腿不摆）：speed=" + speedWalking);

                // 只作诊断：此刻已经站住了，读到的是衰减尾巴，不当判据。
                logLine("a3b1 walk speed tail",
                        String.format(Locale.ROOT, "%.3f", resident.walkAnimation.speed()));

                double yaw = resident.getYRot();
                logLine("a3b1 yaw", String.format(Locale.ROOT, "%.2f", yaw));
                check(Math.abs(Mth.wrapDegrees(yaw - (-90.0f))) < 10.0d,
                        "往 +X 走，yaw 应接近 -90，实际 " + yaw);
                helper.succeed();
            });
        });
    }

    /** 只给朝向、不给目的地 → yaw 推出去，位置不动。 */
    @GameTest(template = "empty", timeoutTicks = 200, batch = "a3b2")
    public static void a3b2_turn_without_moving(GameTestHelper helper) {
        HumanResident resident = spawn(helper);
        helper.runAfterDelay(SETTLE_TICKS, () -> {
            double startX = resident.getX();
            double startY = resident.getY();
            double startZ = resident.getZ();
            resident.setYRot(0.0f);

            // 没有目的地，只有朝向：IDLE 关掉微动、只留转身时就是这种状态。
            resident.clearSimDestination();
            resident.setSimFacing(90.0f);

            helper.runAfterDelay(10, () -> {
                double moved = Math.sqrt(resident.distanceToSqr(startX, startY, startZ));
                logLine("a3b2 moved", String.format(Locale.ROOT, "%.4f", moved));
                check(moved < 0.05d, "只转身不该挪窝，实际走了 " + moved + " 格");

                double yaw = resident.getYRot();
                logLine("a3b2 yaw", String.format(Locale.ROOT, "%.2f", yaw));
                check(Math.abs(Mth.wrapDegrees(yaw - 90.0f)) < 1.0d,
                        "朝向没被推出去：期望 90，实际 " + yaw);
                helper.succeed();
            });
        });
    }

    /**
     * 死亡瞬间仍在跟随路径上 → 尸体不再被驱动，且死亡流程照常走完（被移除）。
     *
     * <p>死亡时 {@code isImmobile()} 就是 {@code isDeadOrDying()}，{@code serverAiStep()} 不调，
     * {@code goalSelector} 不 tick，所以没有东西会替我们清 {@code follower}；不拦就会每 tick
     * 被 {@code setPos} 挪一段。这条用例先证明跟随器真在推进，再让它带着任务死。</p>
     */
    @GameTest(template = "empty", timeoutTicks = 200, batch = "a3b3")
    public static void a3b3_dead_resident_not_driven(GameTestHelper helper) {
        HumanResident resident = spawn(helper);
        helper.runAfterDelay(SETTLE_TICKS, () -> {
            double startX = resident.getX();
            double startZ = resident.getZ();
            // 4 格直线，让跟随器真的在推进。
            resident.setSimDestination(startX + 4.0d, startZ, List.of(), 1.0d);

            helper.runAfterDelay(10, () -> {
                double liveMoved = Math.sqrt(resident.distanceToSqr(startX, resident.getY(), startZ));
                logLine("a3b3 live moved", String.format(Locale.ROOT, "%.3f", liveMoved));
                check(liveMoved > 0.2d, "跟随器没在推进，用例前提不成立：" + liveMoved);

                // 带着未完成的路径任务死亡：这正是可能驱动尸体的状态。
                double deadX = resident.getX();
                double deadZ = resident.getZ();
                resident.kill();
                logLine("a3b3 dead at", String.format(Locale.ROOT, "%.3f, %.3f", deadX, deadZ));

                // 先等 10 tick 让击退/重力落定，再量「后续 30 tick 有没有被驱动」：
                // 没守卫的话这个窗口里每 tick 会走 0.06 格（deathTime 到 20 就 remove，之后 aiStep 根本不调），
                // 量级远超 0.05。
                helper.runAfterDelay(10, () -> {
                    double settledX = resident.getX();
                    double settledZ = resident.getZ();
                    helper.runAfterDelay(30, () -> {
                        // 只看水平：applySimTransform 只写 X/Z，Y 受重力影响，拿来判「被驱动」是噪声。
                        double drift = Math.sqrt(resident.distanceToSqr(settledX, resident.getY(), settledZ));
                        logLine("a3b3 corpse drift", String.format(Locale.ROOT, "%.4f", drift));
                        check(drift < 0.05d, "尸体被跟随器驱动了：" + drift + " 格");
                        boolean removed = resident.isRemoved();
                        logLine("a3b3 removed", String.valueOf(removed));
                        check(removed, "死亡流程没走完：40 tick 后仍未被移除");
                        helper.succeed();
                    });
                });
            });
        });
    }


    private static HumanResident spawn(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos base = helper.absolutePos(new BlockPos(0, 1, 0));
        // GameTest 只给结构所在的那一个区块挂 tick 票：实体一旦走出这个区块就不再被 tick，
        // 位移、朝向、死亡计时会同时冻住（表现像「走两 tick 就不动了」）。
        // 所以 +X 余量不够时把起点挪回区块内侧；够就留在结构原位，别乱动。
        int localX = Math.floorMod(base.getX(), 16);
        int x = (localX + MAX_WALK_BLOCKS <= 15) ? base.getX() : base.getX() - localX + 1;
        int z = base.getZ();
        // 用高度图取地面：模板自带地板，别自己猜高度，也别让人从空中掉下来。
        int feetY = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
        HumanResident resident = new HumanResident(ResidentEntityTypes.HUMAN_RESIDENT.get(), level);
        resident.moveTo(x + 0.5d, feetY, z + 0.5d, 0.0f, 0.0f);
        // 清空 AI 目标：断言的是「模拟层给了什么，实体就照做」，别被行为层自己的决策盖掉。
        resident.goalSelector.removeAllGoals(goal -> true);
        check(level.addFreshEntity(resident), "居民没进世界");
        logLine("spawned", resident.position().toString());
        return resident;
    }

    private static void logLine(String what, String value) {
        String line = "[a3seam] " + what + " = " + value;
        LOGGER.info(line);
        System.out.println(line);
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
