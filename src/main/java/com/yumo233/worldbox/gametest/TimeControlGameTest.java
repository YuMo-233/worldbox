package com.yumo233.worldbox.gametest;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;

/**
 * 时间加速的 GameTest（工单「时间加速」验收 2）：真发指令，读回速度档与模拟日。
 *
 * <p>覆盖 {@code /worldbox speed 0|4|8}、{@code /worldbox time jump 1d|7d}、非法参数不推进、
 * 以及「暂停后服务端照常 tick，但模拟日不动」。最后一条要真等 40 个服务端 tick，所以用
 * {@link GameTestHelper#runAfterDelay(int, Runnable)} 收尾。</p>
 *
 * <p>本用例会改全局模拟核心的速度与天数，收尾按 M6 的套路清存档 + 重新自动开局；
 * 挂在自己的 batch 上，避免跟别的用例并行互相踩。</p>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class TimeControlGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-gametest");

    @GameTest(template = "empty", timeoutTicks = 1200, batch = "m6e")
    public static void speed_and_jump_commands_work(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        sandboxLevel(helper);
        CityBuilder.setPersistenceEnabled(false);
        CityBuilder.resetTracking(server);
        CityBuilder.forceActive(server, true);

        SimControl sim = SimHost.control(server);
        if (sim == null) {
            throw new AssertionError("时间加速测试：模拟核心没起来");
        }
        if (sim.cities().isEmpty()) {
            throw new AssertionError("时间加速测试：自动开局没造出城，没法测时间");
        }

        // 先暂停，免得测试体里被后台 tick 搅乱账目。
        run(server, "worldbox speed 0");
        require(sim.speed() == 0, "speed 0 之后读回速度是 " + sim.speed());

        // 非房主（权限 0）改不动速度（和 setup go 同一道门）。
        runAs(server, 0, "worldbox speed 4");
        require(sim.speed() == 0, "非房主 speed 4 之后速度被改成了 " + sim.speed());

        // 工单验收：/worldbox speed 4 → 读回 4。
        run(server, "worldbox speed 4");
        require(sim.speed() == 4, "speed 4 之后读回速度是 " + sim.speed());

        run(server, "worldbox speed 8");
        require(sim.speed() == 8, "speed 8 之后读回速度是 " + sim.speed());

        // 工单验收：/worldbox time jump 1d → 模拟日 +1（同步推进，指令返回前就生效）。
        run(server, "worldbox speed 0");
        long before = sim.day();
        run(server, "worldbox time jump 1d");
        require(sim.day() == before + 1, "jump 1d 后日应从 " + before + " 变 " + (before + 1)
                + "，实际 " + sim.day());

        // 非法参数（0 天）不推进。
        run(server, "worldbox time jump 0d");
        require(sim.day() == before + 1, "jump 0d 不该推进，实际第 " + sim.day() + " 天");

        // 天/年两种单位都走同一条解析：7d + 1y。1 年超过 20 天的即时额度，
        // 所以指令返回时先推 20 天，剩下 345 天排队，由后续服务端 tick 补完。
        run(server, "worldbox time jump 7d");
        require(sim.day() == before + 8, "jump 7d 后应是第 " + (before + 8) + " 天，实际 " + sim.day());
        run(server, "worldbox time jump 1y");
        require(sim.day() == before + 28, "jump 1y 应该先同步推 20 天，实际到第 " + sim.day() + " 天");
        require(sim.pendingJumpDays() == 345, "jump 1y 应余下 345 天排队，实际 " + sim.pendingJumpDays());

        // /worldbox info 要走 peek，不该抛。
        try {
            run(server, "worldbox info");
        } catch (RuntimeException e) {
            throw new AssertionError("/worldbox info 抛了异常：" + e, e);
        }

        // 排队部分由服务端 tick 补完（暂停也照推），补完后再验「暂停不自动推进」。
        helper.runAfterDelay(60, () -> {
            if (sim.day() != before + 373) {
                helper.fail("jump 1y 排队部分没补完：应在第 " + (before + 373) + " 天，实际 " + sim.day());
                return;
            }
            if (sim.pendingJumpDays() != 0) {
                helper.fail("jump 1y 补完后队列还有 " + sim.pendingJumpDays() + " 天");
                return;
            }

            // 工单验收：/worldbox speed 0 后，服务端照常 tick，但模拟日不再推进。
            run(server, "worldbox speed 0");
            long pausedDay = sim.day();
            helper.runAfterDelay(40, () -> {
                if (sim.speed() != 0) {
                    helper.fail("暂停 40 tick 后速度变成了 " + sim.speed());
                    return;
                }
                if (sim.day() != pausedDay) {
                    helper.fail("暂停 40 tick 后模拟日从 " + pausedDay + " 走到了 " + sim.day());
                    return;
                }
                restoreAutoStart(server);
                LOGGER.info("[worldbox-gametest] PASS speed_and_jump_commands_work pausedDay={}", pausedDay);
                helper.succeed();
            });
        });
    }

    // ------------------------------------------------------------ 工具

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError("时间加速测试：" + message);
        }
    }

    private static void run(MinecraftServer server, String command) {
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), command);
    }

    private static void runAs(MinecraftServer server, int permission, String command) {
        server.getCommands().performPrefixedCommand(
                server.createCommandSourceStack().withPermission(permission).withSuppressedOutput(),
                command);
    }

    private static ServerLevel sandboxLevel(GameTestHelper helper) {
        ServerLevel level = SandboxLevelFixture.get(helper.getLevel().getServer());
        if (level == null) {
            throw new IllegalStateException("沙盘维度 " + SandboxDimension.ID + " 没注册出来");
        }
        return level;
    }

    /** 收尾：清掉盘上存档 + 内存核心，重新走自动开局，别把速度和天数留给下一批用例。 */
    private static void restoreAutoStart(MinecraftServer server) {
        // 跳了 373 天，城里已经铺进世界的方块要还原，否则后面的地形类门禁会把城墙当地形。
        CityBuilder.clearAll(server);
        SimHost.clearSaved(server);
        SimHost.reset(server);
        SimControl sim = SimHost.control(server);
        if (sim == null || sim.cities().isEmpty()) {
            throw new IllegalStateException("时间加速测试收尾没把自动开局造回来");
        }
    }
}