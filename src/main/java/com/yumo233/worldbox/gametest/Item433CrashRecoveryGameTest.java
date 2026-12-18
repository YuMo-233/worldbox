package com.yumo233.worldbox.gametest;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import com.mojang.authlib.GameProfile;
import io.netty.channel.embedded.EmbeddedChannel;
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
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.game.GamePhase;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.sandbox.AtomicSave;
import com.yumo233.worldbox.sandbox.SimSaveRecovery;
import com.yumo233.worldbox.sandbox.SimSavedData;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.sim.SimStateRecord;

/**
 * Item 433 崩溃恢复判据：选点阶段（玩家被切成旁观者）崩服重开后，玩家原游戏模式应能恢复。
 *
 * <p>复现取自 Item 430 鲁棒性盘点里的 restart 一条，断言原文不动。别的条不属本任务；S7 的落盘对齐另有一条。</p>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class Item433CrashRecoveryGameTest {

    /**
     * 432/433：选点阶段玩家被切成旁观者，「原来是什么模式」只记在 GameService.PREVIOUS_MODES
     * 这个静态 Map 里，不落盘。模拟服务器崩溃重开（内存缓存清空、盘上对局状态还在），
     * 玩家 .dat 里存的是旁观者；重开后进 RUNNING，restoreModes 找不到记录，玩家永远挂在旁观里。
     * 这条会红在「重启后玩家仍是旁观者」。
     */
    @GameTest(template = "empty", timeoutTicks = 1600, batch = "item433_restart_mode")
    public static void restart_during_placing_should_restore_player_mode(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        prepare(server);

        ServerPlayer a = detachedPlayer(server, sandbox, "item433-mode");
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

    /**
     * 433 S7：模拟存档落盘必须「同一刻」带上账本，并且写一份 CRC 校验过的原子副本；
     * 主存档被写坏（崩在写入中途）时，坏档救援要先从副本回滚，而不是按空档开局。
     */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "item433_save_point")
    public static void sim_save_is_atomic_and_flushes_ledger(GameTestHelper helper) throws IOException {
        MinecraftServer server = helper.getLevel().getServer();
        prepare(server, true);
        Path root = server.getWorldPath(LevelResource.ROOT);
        Path file = SimSaveRecovery.dataFile(root);
        Path mirror = SimSaveRecovery.mirrorFile(root);
        byte[] original = Files.isRegularFile(file) ? Files.readAllBytes(file) : null;
        try {
            long syncBefore = CityBuilder.ledgerSyncCount();
            int cities = SimHost.saveNow(server);
            GameTestSupport.check(cities >= 0, "模拟核心没就绪，saveNow 回了 " + cities);

            SimStateRecord saved = SimHost.savedState(server);
            GameTestSupport.check(saved != null, "saveNow 之后内存档里没有模拟状态");
            GameTestSupport.check(CityBuilder.ledgerSyncCount() > syncBefore,
                    "模拟落盘没有触发账本统一落盘 —— SimHost 的账本钩子没接上，崩服后两份存档会错位");

            AtomicSave.Read read = AtomicSave.readChecked(mirror);
            GameTestSupport.check(!read.rolledBack(), "刚写完的原子副本不该回滚");
            SimStateRecord fromMirror = SimStateRecord.decode(read.data());
            GameTestSupport.check(fromMirror.day == saved.day,
                    "原子副本和内存档不是同一代：day " + fromMirror.day + " vs " + saved.day);

            // 模拟「崩在写入中途」：主存档只剩垃圾字节。救援必须先回滚，不能悄悄按空档开局。
            Files.write(file, new byte[] {'w', 'o', 'r', 'l', 'd', 'b', 'o', 'x', 0, 0, 0, 99});
            String notice = SimSavedData.salvage(server);
            GameTestSupport.check(notice.contains("回滚"),
                    "主存档坏了应先从原子副本回滚，实际提示：" + notice);
        } finally {
            if (original == null) {
                Files.deleteIfExists(file);
            } else {
                Files.write(file, original);
            }
            CityBuilder.setPersistenceEnabled(false);
            cleanup(server);
        }
        helper.succeed();
    }
    private static void prepare(MinecraftServer server) {
        prepare(server, false);
    }

    private static void prepare(MinecraftServer server, boolean persistLedger) {
        GameService.resetForTesting(server);
        SimHost.clearSaved(server);
        SimHost.reset(server);
        SimHost.startEmpty(server);
        CityBuilder.setPersistenceEnabled(false);
        CityBuilder.clearAll(server);
        CityBuilder.resetTracking(server);
        CityBuilder.forceActive(server, true);
        CityBuilder.setPersistenceEnabled(persistLedger);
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

    private static ServerPlayer detachedPlayer(MinecraftServer server, ServerLevel level, String name) {
        GameProfile profile = new GameProfile(UUID.randomUUID(), name);
        CommonListenerCookie cookie = CommonListenerCookie.createInitial(profile, false);
        ServerPlayer player = new ServerPlayer(server, level, profile, cookie.clientInformation());
        Connection connection = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(connection);
        new ServerGamePacketListenerImpl(server, connection, player, cookie);
        return player;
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
