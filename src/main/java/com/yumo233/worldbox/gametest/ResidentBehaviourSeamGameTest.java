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
 *       「转身仍可用，即使位移关掉」，这条只能在这一层验。</li>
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

    /** 给目的地 → 位置推进 + 走路动画有速度 + 朝向跟着位移方向。 */
    @GameTest(template = "empty", timeoutTicks = 200, batch = "a3b1")
    public static void a3b1_walk_animation_is_fed(GameTestHelper helper) {
        HumanResident resident = spawn(helper);
        helper.runAfterDelay(SETTLE_TICKS, () -> {
            double startX = resident.getX();
            double startY = resident.getY();
            double startZ = resident.getZ();
            resident.setYRot(0.0f);

            // 空路径 = 两点直线（IDLE 微动走的就是这条），3 格远，20 tick ≈ 1.2 格。
            resident.setSimDestination(startX + 3.0d, startZ, List.of(), 1.0d);

            helper.runAfterDelay(20, () -> {
                double moved = Math.sqrt(resident.distanceToSqr(startX, startY, startZ));
                logLine("a3b1 moved", String.format(Locale.ROOT, "%.3f", moved));
                check(moved > 0.5d, "位置没推进：20 tick 只走了 " + moved + " 格");

                float speed = resident.walkAnimation.speed();
                logLine("a3b1 walk speed", String.format(Locale.ROOT, "%.3f", speed));
                check(speed > 0.0f, "走路动画没被喂（腿不摆）：speed=" + speed);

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

    private static HumanResident spawn(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos base = helper.absolutePos(new BlockPos(0, 1, 0));
        int x = base.getX();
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
