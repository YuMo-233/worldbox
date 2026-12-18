package com.yumo233.worldbox.gametest;

import java.util.List;
import java.util.UUID;

import com.mojang.authlib.GameProfile;
import io.netty.channel.embedded.EmbeddedChannel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.far.SandboxHeightmapSender;
import com.yumo233.worldbox.game.GamePhase;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.god.GodTools;
import com.yumo233.worldbox.god.SculptPlan;
import com.yumo233.worldbox.god.SculptService;
import com.yumo233.worldbox.sandbox.SandboxHeightmap;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;

/**
 * Item 430 世界鲁棒性盘点：原版实体接入、断线重连、崩溃恢复、破坏性操作、模拟直觉。
 *
 * <p>只做复现，不改产品代码。每条对应 431-435 一项；能红的就是缺陷复现，
 * 绿的就是该条在当前实现下没发现问题。失败消息里写清缺了哪条口径。</p>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class Item430RobustnessGameTest {

    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-gametest");

    private static final int SPOT_STEP = 8;

    /**
     * 431：召唤凋零到居民城旁边，推进游戏时间。原版凋零若真在打居民，名册人数该掉、
     * 或至少留下死亡/事件记录；模拟层对原版威胁一无所知的话，这条会红在「一个人都没少」。
     */
    @GameTest(template = "empty", timeoutTicks = 2000, batch = "item430_wither")
    public static void wither_near_residents_should_produce_feedback(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        prepare(server);
        SimControl sim = SimHost.control(server);
        GameTestSupport.check(sim != null, "沙盘模拟核心没起来");

        int[] spot = flatPad(sandbox, SandboxHeightmapSender.map(sandbox), 4);
        int polity = sim.foundPolity("凋零试验国", 0xFFAA3333);
        sim.foundCityForce(polity, spot[0], spot[1], 20, "试验城");
        sim.setSpeed(0);
        int before = sim.residentCount();
        List<SimControl.ResidentPin> pins = sim.boardResidentPins(20, 50);
        GameTestSupport.check(!pins.isEmpty(), "城里一个居民都没有，测不了凋零反馈");
        SimControl.ResidentPin pin = pins.get(0);

        String summon = GameTestSupport.run(server, fakeSource(sandbox, server),
                "summon minecraft:wither " + Math.round(pin.x()) + " " + (surfaceY(sandbox, pin.x(), pin.z()) + 2) + " " + Math.round(pin.z()));
        GameTestSupport.logLine("凋零-召唤", summon);
        GameTestSupport.check(summon.contains("Summoned new"), "凋零没召出来：" + summon);

        helper.runAfterDelay(200, () -> {
            try {
                int after = sim.residentCount();
                GameTestSupport.logLine("凋零-结果", "居民 " + before + " -> " + after);
                GameTestSupport.check(after < before,
                        "凋零在居民旁跑了 200 tick，居民一个没少（" + before + " -> " + after + "）——原版威胁没进模拟，431 要求的「凋零打居民有正常反馈」不成立");
                cleanup(server);
                helper.succeed();
            } catch (AssertionError error) {
                cleanup(server);
                helper.fail("凋零打居民没有反馈：" + error.getMessage());
            }
        });
    }

    /**
     * 431：召唤末影龙进沙盘，跑一段服务器 tick。只要求「不崩、不卡、服务端还活着」；
     * 模拟层认不认识它是另一条（见凋零那条）。
     */
    @GameTest(template = "empty", timeoutTicks = 2000, batch = "item430_dragon")
    public static void ender_dragon_summon_should_not_break_server(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        prepare(server);
        SimControl sim = SimHost.control(server);

        int[] spot = flatPad(sandbox, SandboxHeightmapSender.map(sandbox), 4);
        int polity = sim.foundPolity("末影龙试验国", 0xFF3333AA);
        sim.foundCityForce(polity, spot[0], spot[1], 20, "龙试验城");
        sim.setSpeed(0);

        String summon = GameTestSupport.run(server, fakeSource(sandbox, server),
                "summon minecraft:ender_dragon " + spot[0] + " " + (surfaceY(sandbox, spot[0], spot[1]) + 8) + " " + spot[1]);
        GameTestSupport.logLine("末影龙-召唤", summon);
        GameTestSupport.check(summon.contains("Summoned new"), "末影龙没召出来：" + summon);

        helper.runAfterDelay(120, () -> {
            try {
                GameTestSupport.check(SimHost.control(server) != null, "末影龙跑完后模拟核心没了，服务端可能已崩");
                GameTestSupport.check(sim.day() >= 0, "末影龙在场时模拟天数异常");
                GameTestSupport.logLine("末影龙-结果", "服务端存活，模拟天数 " + sim.day());
                cleanup(server);
                helper.succeed();
            } catch (AssertionError error) {
                cleanup(server);
                helper.fail("末影龙接入把服务端搞坏了：" + error.getMessage());
            }
        });
    }

    /**
     * 435：居民寻路网格默认「全都走得通」。在起点终点之间横一道岩浆墙，
     * 路径若直接穿过去，就说明寻路对岩浆/水/悬崖一视同仁，玩家直觉不成立。
     */
    @GameTest(template = "empty", timeoutTicks = 800, batch = "item430_lava_path")
    public static void pathfinding_should_avoid_lava(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        prepare(server);
        SimControl sim = SimHost.control(server);

        int[] spot = flatPad(sandbox, SandboxHeightmapSender.map(sandbox), 6);
        int cx = spot[0], cz = spot[1];
        int wallY = surfaceY(sandbox, cx, cz);
        for (int dz = -3; dz <= 3; dz++) {
            sandbox.setBlock(new BlockPos(cx, wallY + dz, cz), Blocks.LAVA.defaultBlockState(), 2);
        }

        SimControl.ResidentBrain brain = new SimControl.ResidentBrain(20, 40, 6, 20, 40);
        List<SimControl.Point> path = brain.findPath(cx - 6, cz, cx + 6, cz);
        GameTestSupport.logLine("岩浆寻路", "路径点数 " + path.size());
        GameTestSupport.check(!path.isEmpty(), "寻路直接返回空，测不出绕不绕岩浆");

        boolean crossesLava = false;
        for (SimControl.Point pt : path) {
            if (Math.round(pt.x()) == cx && Math.abs(pt.z() - cz) <= 3) {
                crossesLava = true;
                break;
            }
        }
        cleanup(server);
        GameTestSupport.check(!crossesLava,
                "寻路路径直接穿过岩浆墙（x=" + cx + " 那一列），SimPathGrid 默认全通，435 要求的「寻路避开岩浆」不成立");
        helper.succeed();
    }

    /**
     * 435：把居民城整片铺上岩浆，推进几天。模拟核心不读方块，居民不会因岩浆掉血，
     * 名册人数该纹丝不动 —— 这条会红在「没人死」，正是「人进岩浆该烧死」没被建模的证据。
     */
    @GameTest(template = "empty", timeoutTicks = 1200, batch = "item430_lava_kill")
    public static void lava_should_kill_residents_in_sim(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        prepare(server);
        SimControl sim = SimHost.control(server);

        int[] spot = flatPad(sandbox, SandboxHeightmapSender.map(sandbox), 6);
        int polity = sim.foundPolity("岩浆试验国", 0xFFFF6600);
        sim.foundCityForce(polity, spot[0], spot[1], 20, "岩浆城");
        sim.setSpeed(0);
        int before = sim.residentCount();
        GameTestSupport.check(before > 0, "城里没居民，测不了岩浆烧人");

        int laid = 0;
        for (int dz = -8; dz <= 8; dz++) {
            for (int dx = -8; dx <= 8; dx++) {
                if (dx * dx + dz * dz > 64) continue;
                int x = spot[0] + dx, z = spot[1] + dz;
                int y = surfaceY(sandbox, x, z);
                sandbox.setBlock(new BlockPos(x, y, z), Blocks.LAVA.defaultBlockState(), 2);
                laid++;
            }
        }
        GameTestSupport.logLine("岩浆-铺设", "铺了 " + laid + " 格，居民 " + before + " 人");

        for (int day = 0; day < 3; day++) {
            SimHost.advance(server, 1);
        }
        int after = sim.residentCount();
        cleanup(server);
        GameTestSupport.check(after < before,
                "岩浆铺满居民城并推进 3 天，居民数没降（" + before + " -> " + after + "）——模拟层不读方块，435 要求的「人进岩浆该烧死」没被建模");
        helper.succeed();
    }

    /**
     * 434：在城里连放几组点燃的 TNT，跑一段服务器 tick。只要求服务端不崩、模拟还活着、
     * 寻路机制没失效；爆炸把地形炸成什么样是另一条账（见报告）。
     */
    @GameTest(template = "empty", timeoutTicks = 2000, batch = "item430_tnt")
    public static void tnt_barrage_should_not_crash_or_stall(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        prepare(server);
        SimControl sim = SimHost.control(server);

        int[] spot = drySpot(sandbox, SandboxHeightmapSender.map(sandbox));
        int polity = sim.foundPolity("TNT试验国", 0xFF888888);
        sim.foundCityForce(polity, spot[0], spot[1], 20, "TNT城");
        sim.setSpeed(0);

        GameTestSupport.FakeSource source = fakeSource(sandbox, server);
        int placed = 0;
        for (int dz = -4; dz <= 4; dz += 2) {
            for (int dx = -4; dx <= 4; dx += 2) {
                int x = spot[0] + dx, z = spot[1] + dz;
                int y = surfaceY(sandbox, x, z) + 1;
                String out = GameTestSupport.run(server, source,
                        "summon minecraft:tnt " + x + " " + y + " " + z + " {fuse:20}");
                if (out.contains("Summoned new")) placed++;
            }
        }
        GameTestSupport.logLine("TNT-布置", "放了 " + placed + " 组 TNT");
        GameTestSupport.check(placed > 0, "一组 TNT 都没召出来，测不了乱炸");

        helper.runAfterDelay(160, () -> {
            try {
                GameTestSupport.check(SimHost.control(server) != null, "TNT 乱炸后模拟核心没了，服务端可能已崩");
                List<SimControl.Point> path = new SimControl.ResidentBrain(20, 40, 6, 20, 40)
                        .findPath(spot[0] - 6, spot[1], spot[0] + 6, spot[1]);
                GameTestSupport.check(!path.isEmpty(), "TNT 乱炸后寻路机制失效（返回空路径）");
                GameTestSupport.logLine("TNT-结果", "服务端存活，寻路仍可用（" + path.size() + " 点）");
                cleanup(server);
                helper.succeed();
            } catch (AssertionError error) {
                cleanup(server);
                helper.fail("TNT 乱炸把服务端搞坏了：" + error.getMessage());
            }
        });
    }

    /**
     * 432/433：选点阶段玩家被切成旁观者，「原来是什么模式」只记在 GameService.PREVIOUS_MODES
     * 这个静态 Map 里，不落盘。模拟服务器崩溃重开（内存缓存清空、盘上对局状态还在），
     * 玩家 .dat 里存的是旁观者；重开后进 RUNNING，restoreModes 找不到记录，玩家永远挂在旁观里。
     * 这条会红在「重启后玩家仍是旁观者」。
     */
    @GameTest(template = "empty", timeoutTicks = 1600, batch = "item430_restart_mode")
    public static void restart_during_placing_should_restore_player_mode(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        prepare(server);

        ServerPlayer a = detachedPlayer(server, sandbox, "item430-mode");
        GameService.setParticipantsForTesting(server, List.of(a));
        GameService.setRule(server, "startPopulation", "20");
        GameService.setRule(server, "wildAiPolities", "0");
        GameTestSupport.run(server, fakeSource(sandbox, server), "worldbox game start");
        GameTestSupport.check(GameService.state(server).phase() == GamePhase.PLACING,
                "开局后应进入选点阶段，实际 " + GameService.state(server).phase());

        GameTestSupport.check(a.gameMode.getGameModeForPlayer() == GameType.SPECTATOR,
                "选点阶段玩家应是旁观者，实际 " + a.gameMode.getGameModeForPlayer());

        simulateCrash(server);
        GameService.setParticipantsForTesting(server, List.of(a));
        GameTestSupport.check(GameService.state(server).phase() == GamePhase.PLACING,
                "重开后应仍是选点阶段，实际 " + GameService.state(server).phase());

        a.setGameMode(GameType.SPECTATOR);

        GameService.Outcome running = GameService.beginRunning(server);
        GameTestSupport.check(running.ok(), "重开后开跑应成功，回了：" + running.message());

        GameType mode = a.gameMode.getGameModeForPlayer();
        cleanup(server);
        GameTestSupport.check(mode != GameType.SPECTATOR,
                "崩溃重开后玩家应恢复游戏模式，实际仍是旁观者 —— PREVIOUS_MODES 只存内存不落盘，432/433 要求的「重开后能正常恢复」不成立");
        helper.succeed();
    }

    private static void prepare(MinecraftServer server) {
        GameService.resetForTesting(server);
        SimHost.clearSaved(server);
        SimHost.reset(server);
        SimHost.startEmpty(server);
        CityBuilder.setPersistenceEnabled(false);
        CityBuilder.clearAll(server);
        CityBuilder.resetTracking(server);
        CityBuilder.forceActive(server, true);
        if (SimHost.control(server) == null) {
            throw new AssertionError("沙盘维度没准备好，SimHost.get 返回 null");
        }
    }

    private static void cleanup(MinecraftServer server) {
        CityBuilder.clearAll(server);
        CityBuilder.forceActive(server, false);
        GameService.resetForTesting(server);
        GameService.resetClockForTesting();
        SimHost.clearSaved(server);
        SimHost.reset(server);
        SimHost.control(server);
    }

    private static ServerLevel sandboxLevel(GameTestHelper helper) {
        ServerLevel sandbox = SandboxLevelFixture.get(helper.getLevel().getServer());
        if (sandbox == null) {
            throw new AssertionError("沙盘维度没注册出来");
        }
        return sandbox;
    }

    private static GameTestSupport.FakeSource fakeSource(ServerLevel level, MinecraftServer server) {
        return GameTestSupport.fakeSource(level, server, Vec3.ZERO);
    }

    private static int surfaceY(ServerLevel sandbox, double x, double z) {
        return SandboxHeightmapSender.map(sandbox).topSolidAt((int) Math.round(x), (int) Math.round(z));
    }

    private static ServerPlayer detachedPlayer(MinecraftServer server, ServerLevel level, String name) {
        GameProfile profile = new GameProfile(UUID.randomUUID(), name);
        CommonListenerCookie cookie = CommonListenerCookie.createInitial(profile, false);
        ServerPlayer player = new ServerPlayer(server, level, profile, cookie.clientInformation());
        Connection connection = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(connection);
        new ServerGamePacketListenerImpl(server, connection, player, cookie);
        return player;
    }

    private static int[] drySpot(ServerLevel sandbox, SandboxHeightmap map) {
        int size = SandboxParams.get().size();
        int minTop = GodTools.minSurfaceY();
        int maxTop = GodTools.maxSurfaceY();
        int margin = 6;
        for (int z = margin; z < size - margin; z += SPOT_STEP) {
            for (int x = margin; x < size - margin; x += SPOT_STEP) {
                int base = map.topSolidAt(x, z);
                if (base < minTop + 12 || base > maxTop - 12) continue;
                if (solidDry(sandbox, x, z, base)) return new int[] {x, z};
            }
        }
        throw new AssertionError("找不到一块干的实心陆地，size=" + size);
    }

    private static int[] flatPad(ServerLevel sandbox, SandboxHeightmap map, int radius) {
        MinecraftServer server = sandbox.getServer();
        for (int i = 0; i < 200 && SculptService.pending(server) > 0; i++) {
            SculptService.flush(server, 1);
        }
        for (int r = radius; r >= 3; r--) {
            int[] spot = tryFlatPad(sandbox, map, r);
            if (spot != null) {
                return spot;
            }
        }
        throw new AssertionError("造不出半径 " + radius + "（回退到 3）的平地，size=" + SandboxParams.get().size());
    }

    private static int[] tryFlatPad(ServerLevel sandbox, SandboxHeightmap map, int radius) {
        int size = SandboxParams.get().size();
        int minTop = GodTools.minSurfaceY();
        int maxTop = GodTools.maxSurfaceY();
        int margin = radius + 4;
        MinecraftServer server = sandbox.getServer();
        for (int z = margin; z < size - margin; z += SPOT_STEP) {
            for (int x = margin; x < size - margin; x += SPOT_STEP) {
                int base = map.topSolidAt(x, z);
                if (base < minTop + 12 || base > maxTop - 12) continue;
                if (!solidDry(sandbox, x, z, base)) continue;
                SculptService.Submission submission = SculptService.submit(server.createCommandSourceStack(),
                        x, z, radius + 2, SculptPlan.Mode.FLATTEN, 0);
                if (!submission.ok()) continue;
                for (int i = 0; i < 128 && SculptService.pending(server) > 0; i++) {
                    SculptService.flush(server, 1);
                }
                if (flatEnough(sandbox, SandboxHeightmapSender.map(sandbox), x, z, radius, minTop, maxTop)) {
                    return new int[] {x, z};
                }
            }
        }
        return null;
    }

    private static boolean flatEnough(ServerLevel sandbox, SandboxHeightmap map, int cx, int cz,
                                      int radius, int minTop, int maxTop) {
        int base = map.topSolidAt(cx, cz);
        if (base < minTop + 8 || base > maxTop - 12) return false;
        for (int dz = -radius; dz <= radius; dz++) {
            for (int dx = -radius; dx <= radius; dx++) {
                if (dx * dx + dz * dz > radius * radius) continue;
                if (map.topSolidAt(cx + dx, cz + dz) != base) return false;
                BlockPos pos = new BlockPos(cx + dx, base, cz + dz);
                BlockState state = sandbox.getBlockState(pos);
                if (!state.isSolid() || state.liquid()) return false;
                if (!sandbox.getBlockState(pos.above()).isAir()) return false;
            }
        }
        return true;
    }

    private static boolean solidDry(ServerLevel sandbox, int x, int z, int base) {
        BlockState state = sandbox.getBlockState(new BlockPos(x, base, z));
        return state.isSolid() && !state.liquid() && sandbox.getBlockState(new BlockPos(x, base + 1, z)).isAir();
    }

    /**
     * 模拟服务器崩溃重开：把 GameService 的内存缓存（STATES / PREVIOUS_MODES）清掉，
     * 盘上的对局状态原样保留 —— 等价于进程被杀后重新开服。反射只动本模组自己的私有
     * 静态字段（无 module-info，走 classpath，未命名模块里 setAccessible 可用）。
     */
    private static void simulateCrash(MinecraftServer server) {
        try {
            java.lang.reflect.Field statesField = GameService.class.getDeclaredField("STATES");
            statesField.setAccessible(true);
            @SuppressWarnings("unchecked")
            java.util.Map<MinecraftServer, Object> states =
                    (java.util.Map<MinecraftServer, Object>) statesField.get(null);
            states.remove(server);

            java.lang.reflect.Field modesField = GameService.class.getDeclaredField("PREVIOUS_MODES");
            modesField.setAccessible(true);
            @SuppressWarnings("unchecked")
            java.util.Map<Object, Object> modes = (java.util.Map<Object, Object>) modesField.get(null);
            modes.clear();
        } catch (ReflectiveOperationException error) {
            throw new AssertionError("模拟崩溃重开失败（反射被拦）：" + error);
        }
    }
}