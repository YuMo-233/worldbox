package com.yumo233.worldbox.gametest;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;

import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.command.HostGate;
import com.yumo233.worldbox.game.GamePhase;
import com.yumo233.worldbox.game.GameRules;
import com.yumo233.worldbox.game.GameSavedData;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.game.GameState;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;

/**
 * 对局框架第一批的 GameTest：G82 ~ G88、G90、G91。
 *
 * <p>每个用例独占一个 batch：它们都会把模拟核心换成空局，跟别的用例同批并行会互相踩。
 * 用例开头统一 {@link #freshGame}，结尾统一 {@link #cleanup} 把自动开局造回来，免得后面的
 * 既有 GameTest 看到一个空沙盘或一个停着的时钟。</p>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class GameFrameworkGameTest {

    // ------------------------------------------------------------ G82

    /** G82：permission=0 且不带 god 的假玩家执行 game start 被拒；同一来源带 god 标签就能进。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g82")
    public static void g82_non_op_cannot_start_and_god_can(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        SimControl sim = freshGame(server);

        FakeSource nonOp = fakeSource(server, sandbox, 0, false);
        String out = run(server, nonOp, "worldbox game start");
        check(out.contains(HostGate.DENY_MESSAGE),
                "非 op 的 game start 应回拒绝文案「" + HostGate.DENY_MESSAGE + "」，实际：" + out);
        check(GameService.state(server).phase() == GamePhase.IDLE,
                "非 op 被拒后阶段应仍是 IDLE，实际：" + GameService.state(server).phase());

        FakeSource god = fakeSource(server, sandbox, 0, true);
        out = run(server, god, "worldbox game start");
        check(out.contains("进入选点阶段"), "带 god 标签的 game start 应成功，实际：" + out);
        check(GameService.state(server).phase() == GamePhase.PLACING,
                "带 god 标签执行后应在 PLACING，实际：" + GameService.state(server).phase());
        check(sim.speed() == 0, "PLACING 应把模拟速度压成 0，实际：" + sim.speed());

        cleanup(server);
        helper.succeed();
    }

    // ------------------------------------------------------------ G83

    /** G83：op 执行 game start 进 PLACING，模拟暂停。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g83")
    public static void g83_op_start_enters_placing_and_pauses(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        SimControl sim = freshGame(server);

        String out = run(server, fakeSource(server, sandbox, 4, false), "worldbox game start");
        check(out.contains("进入选点阶段"), "op 的 game start 应成功，实际：" + out);
        check(GameService.state(server).phase() == GamePhase.PLACING,
                "应在 PLACING，实际：" + GameService.state(server).phase());
        check(sim.speed() == 0, "PLACING 应把模拟速度压成 0，实际：" + sim.speed());

        cleanup(server);
        helper.succeed();
    }

    // ------------------------------------------------------------ G84

    /** G84：PLACING 下跑 100 tick，游戏内天数不变。 */
    @GameTest(template = "empty", timeoutTicks = 1200, batch = "g84")
    public static void g84_placing_does_not_advance_time(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        SimControl sim = freshGame(server);

        run(server, fakeSource(server, sandbox, 4, false), "worldbox game start");
        long dayBefore = sim.day();
        helper.runAfterDelay(100, () -> {
            check(sim.day() == dayBefore,
                    "PLACING 下 100 tick 后天数应从 " + dayBefore + " 不动，实际：" + sim.day());
            check(sim.speed() == 0, "PLACING 下速度应一直是 0，实际：" + sim.speed());
            cleanup(server);
            helper.succeed();
        });
    }

    // ------------------------------------------------------------ G85

    /** G85：RUNNING 下地图规则被拒，其他规则能改且真的热生效。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g85")
    public static void g85_map_rule_locked_but_hot_rules_apply(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        SimControl sim = freshGame(server);
        FakeSource op = fakeSource(server, sandbox, 4, false);

        run(server, op, "worldbox game start");
        GameService.beginRunning(server);
        check(GameService.state(server).phase() == GamePhase.RUNNING,
                "beginRunning 后应在 RUNNING，实际：" + GameService.state(server).phase());

        String out = run(server, op, "worldbox game rule worldSize 512");
        check(out.contains("地图已锁定，要改就重建世界"),
                "RUNNING 下改 worldSize 应回「地图已锁定，要改就重建世界」，实际：" + out);
        check(GameRules.WORLD_SIZE_DEFAULT == GameService.state(server).rules().worldSize(),
                "被拒的 worldSize 不应改变，实际：" + GameService.state(server).rules().worldSize());

        out = run(server, op, "worldbox game rule marchSpeedBlocksPerDay 8");
        // 回执是给玩家读的中文（「已改：行军速度 = 8」）：驼峰键名只活在命令与存档里，
        // 不再往状态行上糊——这里跟着改成按短名断言（2026-12-10 主人定）。
        check(out.contains("已改：行军速度 = 8"), "改行军速度应成功，实际：" + out);
        check(GameService.state(server).rules().marchSpeedBlocksPerDay() == 8,
                "规则值应变成 8，实际：" + GameService.state(server).rules().marchSpeedBlocksPerDay());
        check(sim.marchSpeed() == 8, "模拟层行军速度应热生效成 8，实际：" + sim.marchSpeed());

        out = run(server, op, "worldbox game rule settleMinDistance 64");
        check(out.contains("已改：最短建城距离 = 64"), "改新城间距应成功，实际：" + out);
        check(sim.settleMinDistance() == 64, "模拟层新城间距应热生效成 64，实际：" + sim.settleMinDistance());

        out = run(server, op, "worldbox game rule globalSpeed 4");
        check(out.contains("已改：游戏速度 = 4"), "改全局速度应成功，实际：" + out);
        check(sim.speed() == 4, "RUNNING 下全局速度应热生效成 4，实际：" + sim.speed());

        cleanup(server);
        helper.succeed();
    }

    // ------------------------------------------------------------ G86

    /** G86：越界规则被拒且旧值不变。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g86")
    public static void g86_out_of_range_rules_are_rejected(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        freshGame(server);
        FakeSource op = fakeSource(server, sandbox, 4, false);

        String out = run(server, op, "worldbox game rule worldSize 99999");
        check(out.contains("128~2048"), "worldSize 99999 应回 128~2048 的范围提示，实际：" + out);
        check(GameService.state(server).rules().worldSize() == GameRules.WORLD_SIZE_DEFAULT,
                "被拒的 worldSize 不应改变，实际：" + GameService.state(server).rules().worldSize());

        // 先把规则钉成一个已知的非默认值，再发越界值——这样「被拒后不变」的断言不依赖默认档
        // （默认档 2026-12-10 已从 0 改成 3，继续断言 ==0 会红）。
        GameService.setRule(server, "wildAiPolities", "5");
        out = run(server, op, "worldbox game rule wildAiPolities 99");
        check(out.contains("0~8"), "wildAiPolities 99 应回 0~8 的范围提示，实际：" + out);
        check(GameService.state(server).rules().wildAiPolities() == 5,
                "被拒的 wildAiPolities 应保持原值 5，实际：" + GameService.state(server).rules().wildAiPolities());

        cleanup(server);
        helper.succeed();
    }

    // ------------------------------------------------------------ G87

    /** G87：切到 RUNNING 并存盘，用新的 SavedData 实例读回，阶段与全部规则都对得上。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g87")
    public static void g87_state_survives_saved_data_round_trip(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        freshGame(server);
        FakeSource op = fakeSource(server, sandbox, 4, false);

        run(server, op, "worldbox game start");
        GameService.beginRunning(server);
        GameService.setRule(server, "startPopulation", "42");
        GameService.setRule(server, "settleMinDistance", "128");
        GameService.setRule(server, "marchSpeedBlocksPerDay", "7");
        GameService.setRule(server, "wildAiPolities", "3");
        GameService.setRule(server, "maxGameDays", "14400");
        GameService.setRule(server, "globalSpeed", "4");
        GameService.setRule(server, "godToolsEnabled", "true");

        GameState live = GameService.state(server);
        check(live.phase() == GamePhase.RUNNING, "存盘前应在 RUNNING，实际：" + live.phase());

        GameSavedData onDisk = GameSavedData.get(server);
        CompoundTag tag = onDisk.save(new CompoundTag(), server.registryAccess());
        GameSavedData reloaded = GameSavedData.load(tag, server.registryAccess());
        GameState loaded = reloaded.state();

        check(loaded.phase() == GamePhase.RUNNING,
                "读回的阶段应仍是 RUNNING，实际：" + loaded.phase());
        check(loaded.rules().summary().equals(live.rules().summary()),
                "读回的规则应与存盘前完全一致，存盘前：" + live.rules().summary()
                        + "，读回：" + loaded.rules().summary());

        cleanup(server);
        helper.succeed();
    }

    // ------------------------------------------------------------ G88

    /** G88：阶段流转每一条边都对。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g88")
    public static void g88_phase_transitions_are_correct(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        SimControl sim = freshGame(server);
        FakeSource op = fakeSource(server, sandbox, 4, false);

        String out = run(server, op, "worldbox game end");
        check(out.contains("没有进行中的局"), "IDLE 下 end 应回「没有进行中的局」，实际：" + out);
        check(GameService.state(server).phase() == GamePhase.IDLE, "IDLE 下 end 后应仍是 IDLE");

        out = run(server, op, "worldbox game start");
        check(out.contains("进入选点阶段"), "IDLE 下 start 应成功，实际：" + out);
        check(GameService.state(server).phase() == GamePhase.PLACING, "start 后应在 PLACING");

        out = run(server, op, "worldbox game next");
        check(out.contains("只有已结束的对局才能开下一局"), "PLACING 下 next 应被拒，实际：" + out);
        check(GameService.state(server).phase() == GamePhase.PLACING, "被拒的 next 不应改变阶段");

        out = run(server, op, "worldbox game end");
        check(out.contains("对局结束"), "PLACING 下 end 应成功，实际：" + out);
        check(GameService.state(server).phase() == GamePhase.ENDED, "end 后应在 ENDED");
        check(sim.speed() == 0, "ENDED 应把模拟速度压成 0，实际：" + sim.speed());

        out = run(server, op, "worldbox game next");
        check(out.contains("已重置天数和王国"), "ENDED 下 next 应成功，实际：" + out);
        check(GameService.state(server).phase() == GamePhase.PLACING, "next 后应在 PLACING");
        check(sim.day() == 0, "next 应重置天数，实际：" + sim.day());
        check(sim.polities().isEmpty(), "next 应清空王国，实际还有 " + sim.polities().size() + " 个");

        out = run(server, op, "worldbox game start");
        check(out.contains("已经在局中"), "PLACING 下 start 应回「已经在局中」，实际：" + out);

        run(server, op, "worldbox game end");
        out = run(server, op, "worldbox game start");
        check(out.contains("进入选点阶段"), "ENDED 下 start 应能再开一局，实际：" + out);
        check(GameService.state(server).phase() == GamePhase.PLACING, "ENDED 下 start 后应在 PLACING");

        cleanup(server);
        helper.succeed();
    }

    // ------------------------------------------------------------ G90

    /** G90：两个王国灭掉一个，存活检查连跑两次只公告一次，且不强制停局。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g90")
    public static void g90_last_survivor_announced_once(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        SimControl sim = freshGame(server);
        FakeSource op = fakeSource(server, sandbox, 4, false);

        // 本条手工造「甲国 / 乙国」两国：野生部落显式关掉，否则默认档（2026-12-10 起 3）
        // 会在开跑时多撒三个王国，「只剩一国」就永远等不到。
        GameService.setRule(server, "wildAiPolities", "0");
        run(server, op, "worldbox game start");
        GameService.beginRunning(server);

        int a = sim.foundPolity("甲国", 0xFFFF0000);
        int b = sim.foundPolity("乙国", 0xFF00FF00);
        int quarter = sim.size() / 4;
        int threeQuarters = sim.size() * 3 / 4;
        sim.foundCityForce(a, quarter, quarter, 20, "甲城");
        sim.foundCityForce(b, threeQuarters, threeQuarters, 20, "乙城");

        GameService.checkSurvivors(server);
        check(GameService.survivorAnnouncementCount(server) == 0,
                "两国都在时不应公告，实际次数：" + GameService.survivorAnnouncementCount(server));

        sim.polity(b).cityIds.clear();
        GameService.checkSurvivors(server);
        GameService.checkSurvivors(server);
        check(GameService.survivorAnnouncementCount(server) == 1,
                "只剩一国应恰好公告一次，实际次数：" + GameService.survivorAnnouncementCount(server));
        check(GameService.state(server).phase() == GamePhase.RUNNING,
                "只剩一国不应强制停局，实际阶段：" + GameService.state(server).phase());
        // 默认档 2026-12-10 起全局速度是 4×；这里断的是「没被暂停」而不是某个具体档位。
        check(sim.speed() == GameService.state(server).rules().globalSpeed(),
                "只剩一国不应暂停时间，实际速度：" + sim.speed());

        cleanup(server);
        helper.succeed();
    }

    // ------------------------------------------------------------ G91

    /** G91：时长上限到点只暂停一次、只公告一次，阶段仍是 RUNNING。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g91")
    public static void g91_time_limit_pauses_once(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        SimControl sim = freshGame(server);
        FakeSource op = fakeSource(server, sandbox, 4, false);

        long[] now = {1_000L};
        GameService.setClockForTesting(() -> now[0]);
        run(server, op, "worldbox game start");
        GameService.setRule(server, "maxGameDays", "2");
        GameService.beginRunning(server);
        sim.setSpeed(1);

        // 上限按游戏内天数判：走到第 1 天还不该暂停
        advanceToDay(sim, 1L);
        GameService.tick(server);
        check(GameService.timeLimitPauseCount(server) == 0,
                "没走满 2 天不该触发时长上限，实际次数：" + GameService.timeLimitPauseCount(server));

        advanceToDay(sim, 2L);
        GameService.tick(server);
        GameService.tick(server);

        check(sim.speed() == 0, "到点应暂停模拟，实际速度：" + sim.speed());
        check(GameService.timeLimitPauseCount(server) == 1,
                "到点只应暂停一次，实际次数：" + GameService.timeLimitPauseCount(server));
        check(GameService.timeLimitAnnouncementCount(server) == 1,
                "到点只应公告一次，实际次数：" + GameService.timeLimitAnnouncementCount(server));
        check(GameService.state(server).phase() == GamePhase.RUNNING,
                "时长上限只暂停、不应切到 ENDED，实际阶段：" + GameService.state(server).phase());

        cleanup(server);
        helper.succeed();
    }

    // ------------------------------------------------------------ 工具

    /** 把模拟推演到第 {@code target} 天；推不动就直接失败，别让循环空转到超时。 */
    private static void advanceToDay(SimControl sim, long target) {
        for (int guard = 0; guard < 200_000 && sim.day() < target; guard++) {
            if (sim.pollAdvance()) {
                sim.tick();
            }
        }
        check(sim.day() >= target, "推进不到第 " + target + " 天，卡在第 " + sim.day() + " 天");
    }


    /** 清空沙盘、重置对局状态，并让 CityBuilder 的测试模式就位。 */
    private static SimControl freshGame(MinecraftServer server) {
        GameService.resetForTesting(server);
        SimHost.clearSaved(server);
        SimHost.startEmpty(server);
        CityBuilder.setPersistenceEnabled(false);
        CityBuilder.clearAll(server);
        CityBuilder.resetTracking(server);
        CityBuilder.forceActive(server, true);
        SimControl sim = SimHost.control(server);
        if (sim == null) {
            throw new AssertionError("沙盘维度没准备好，SimHost.get 返回 null");
        }
        return sim;
    }

    /** 把棋盘恢复成自动开局 + IDLE，避免影响同一服务器上后面的既有 GameTest。 */
    private static void cleanup(MinecraftServer server) {
        // 世界是跨用例共用的：先把本用例铺进世界的东西还原，别把地形类门禁踩红。
        CityBuilder.clearAll(server);
        GameService.resetForTesting(server);
        GameService.resetClockForTesting();
        SimHost.clearSaved(server);
        SimHost.reset(server);
        SimHost.control(server);
    }

    private static ServerLevel sandboxLevel(GameTestHelper helper) {
        ServerLevel sandbox = SandboxLevelFixture.get(helper.getLevel().getServer());
        if (sandbox == null) {
            throw new AssertionError("沙盘维度 " + com.yumo233.worldbox.sandbox.SandboxDimension.ID + " 没注册出来");
        }
        return sandbox;
    }

    /**
     * 造一个「假玩家」来源：带实体（这样 god 标签有地方挂）、指定权限等级。
     * ArmorStand 不是 ServerPlayer，{@code HostCheck.isFirstOp} 会走「没有玩家 = 控制台」分支返回 true，
     * 所以它等价于「权限等级 + 是不是第一个 op」里的「第一个」侧，非常适合测权限矩阵。
     */
    private static FakeSource fakeSource(MinecraftServer server, ServerLevel level,
                                          int permission, boolean godTag) {
        Recorder recorder = new Recorder();
        ArmorStand stand = new ArmorStand(EntityType.ARMOR_STAND, level);
        stand.setPos(0.0, 100.0, 0.0);
        if (godTag) {
            stand.addTag("god");
        }
        CommandSourceStack stack = new CommandSourceStack(recorder, Vec3.ZERO, Vec2.ZERO, level, permission,
                "gametest", Component.literal("gametest"), server, stand);
        return new FakeSource(stack, recorder);
    }

    /** 执行一条指令并返回这次往来源里写的所有文本（成功与失败都算）。 */
    private static String run(MinecraftServer server, FakeSource source, String command) {
        source.recorder.messages.clear();
        server.getCommands().performPrefixedCommand(source.stack, command);
        return String.join("\n", source.recorder.messages);
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    /** 一个假来源：指令栈 + 它专用的收信器。 */
    private record FakeSource(CommandSourceStack stack, Recorder recorder) {
    }

    /** 把 sendSuccess / sendFailure 都收进列表的 CommandSource。 */
    private static final class Recorder implements CommandSource {
        private final List<String> messages = new ArrayList<>();

        @Override
        public void sendSystemMessage(Component component) {
            messages.add(component.getString());
        }

        @Override
        public boolean acceptsSuccess() {
            return true;
        }

        @Override
        public boolean acceptsFailure() {
            return true;
        }

        @Override
        public boolean shouldInformAdmins() {
            return false;
        }
    }
}
