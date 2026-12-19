package com.yumo233.worldbox.gametest;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import com.mojang.authlib.GameProfile;

import io.netty.channel.embedded.EmbeddedChannel;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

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

import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.game.GamePhase;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.net.SimSyncService;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sandbox.SetupService;
import com.yumo233.worldbox.sandbox.SetupSites;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.sim.SimView;

/**
 * Item 432 判据：玩家登出 / 重连、反复进出沙盘后，首包状态快照必须重新发送；
 * 对局阶段、城市、人口、疆域等状态在重连与进出前后保持一致，不重复落城、不丢数据。
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class Item432ReconnectGameTest {

    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-gametest");
    private static final AtomicLong CLOCK = new AtomicLong(System.currentTimeMillis() + 10_000_000L);

    private Item432ReconnectGameTest() {}

    /** 登出清掉发包签名；同 UUID 重连后的下一 tick 首包重新走发送路径。 */
    @GameTest(template = "empty", timeoutTicks = 400, batch = "item432-logout")
    public static void item432_logout_then_login_resends_first_snapshot(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(server);
        freshGame(server);
        ServerPlayer player = null;
        ServerPlayer relogged = null;
        try {
            player = detachedPlayer(server, sandbox, new GameProfile(UUID.randomUUID(), "item432-logout"));
            GameService.setParticipantsForTesting(server, List.of(player));
            long now = nextNow();
            SimSnapshot first = SimSyncService.tickWithPlayers(server, now, List.of(player));
            check(first != null, "首 tick 应组装快照");
            Map<UUID, Long> firstSigs = sentSignatures(server);
            check(firstSigs != null && firstSigs.containsKey(player.getUUID()),
                    "首 tick 后应记下发包签名");
            long sig = firstSigs.get(player.getUUID());

            SimSnapshot second = SimSyncService.tickWithPlayers(server, now + 100L, List.of(player));
            check(second != null, "状态不变的第二 tick 也应正常返回快照");
            Map<UUID, Long> secondSigs = sentSignatures(server);
            check(secondSigs != null && Long.valueOf(sig).equals(secondSigs.get(player.getUUID())),
                    "世界状态没变时签名应保持不变");

            NeoForge.EVENT_BUS.post(new PlayerEvent.PlayerLoggedOutEvent(player));
            Map<UUID, Long> afterLogout = sentSignatures(server);
            check(afterLogout != null, "登出后服务器状态应还在");
            check(!afterLogout.containsKey(player.getUUID()),
                    "玩家登出后仍留着旧发包签名，重连首包会被跳过");

            relogged = detachedPlayer(server, sandbox, player.getGameProfile());
            GameService.setParticipantsForTesting(server, List.of(relogged));
            SimSnapshot reconnected = SimSyncService.tickWithPlayers(server, now + 200L, List.of(relogged));
            check(reconnected != null, "重连后的首 tick 应组装快照");
            Map<UUID, Long> afterLogin = sentSignatures(server);
            check(afterLogin != null && afterLogin.containsKey(relogged.getUUID()),
                    "重连后首包没有重新走发送路径（签名没写回）");
            logLine("item432.logout_login", "sig=" + sig + " reconnected_day=" + reconnected.day());
        } finally {
            GameService.clearParticipantsForTesting(server);
            if (player != null) {
                player.discard();
            }
            if (relogged != null) {
                relogged.discard();
            }
            cleanup(server);
        }
        helper.succeed();
    }

    /** 进出沙盘维度（离开 / 再进来）都会让签名作废，再进沙盘的第一份快照照发。 */
    @GameTest(template = "empty", timeoutTicks = 400, batch = "item432-dim")
    public static void item432_dimension_change_resends_first_snapshot(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(server);
        freshGame(server);
        ServerPlayer player = null;
        try {
            player = detachedPlayer(server, sandbox, new GameProfile(UUID.randomUUID(), "item432-dim"));
            GameService.setParticipantsForTesting(server, List.of(player));
            long now = nextNow();
            SimSnapshot first = SimSyncService.tickWithPlayers(server, now, List.of(player));
            check(first != null, "首 tick 应组装快照");
            Map<UUID, Long> firstSigs = sentSignatures(server);
            check(firstSigs != null && firstSigs.containsKey(player.getUUID()),
                    "首 tick 后应记下发包签名");

            NeoForge.EVENT_BUS.post(new PlayerEvent.PlayerChangedDimensionEvent(
                    player, SandboxDimension.KEY, server.overworld().dimension()));
            Map<UUID, Long> afterLeave = sentSignatures(server);
            check(afterLeave != null && !afterLeave.containsKey(player.getUUID()),
                    "离开沙盘后旧签名应作废，否则再进沙盘会跳过首包");

            NeoForge.EVENT_BUS.post(new PlayerEvent.PlayerChangedDimensionEvent(
                    player, server.overworld().dimension(), SandboxDimension.KEY));
            Map<UUID, Long> afterEnter = sentSignatures(server);
            check(afterEnter != null && !afterEnter.containsKey(player.getUUID()),
                    "进入沙盘后旧签名应作废，首包必须重发");

            SimSnapshot again = SimSyncService.tickWithPlayers(server, now + 200L, List.of(player));
            check(again != null, "重进沙盘后的首 tick 应组装快照");
            Map<UUID, Long> afterTick = sentSignatures(server);
            check(afterTick != null && afterTick.containsKey(player.getUUID()),
                    "重进沙盘后首包没有重新走发送路径（签名没写回）");
            logLine("item432.dimension_change", "sig_after=" + afterTick.get(player.getUUID()));
        } finally {
            GameService.clearParticipantsForTesting(server);
            if (player != null) {
                player.discard();
            }
            cleanup(server);
        }
        helper.succeed();
    }

    /** 反复 /worldbox leave → enter：签名作废、首包重发，且对局/城市/人口/疆域/模式前后一致。 */
    @GameTest(template = "empty", timeoutTicks = 1200, batch = "item432-cycle")
    public static void item432_repeated_enter_leave_keeps_state_and_resends(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(server);
        freshGame(server);
        ServerPlayer player = null;
        try {
            player = detachedPlayer(server, server.overworld(), new GameProfile(UUID.randomUUID(), "item432-cycle"));
            player.setPos(8.5d, 100.0d, 8.5d);
            GameService.setParticipantsForTesting(server, List.of(player));
            GameService.Outcome started = GameService.start(server);
            check(started.ok(), "开始对局应成功，实际：" + started.message());
            check(GameService.phase(server) == GamePhase.PLACING, "开始后应进入选点阶段");
            SimControl sim = SimHost.control(server);
            check(sim != null, "模拟核心没建出来");
            int[] spot = settleableSpot(server, sim, sim.size() / 2, sim.size() / 2, null);
            GameService.Outcome placed = GameService.placePlayer(player, spot[0], spot[1]);
            check(placed.ok(), "玩家落子应成功，实际：" + placed.message());
            check(GameService.phase(server) == GamePhase.RUNNING, "全员落子后应进入 RUNNING");
            check(SandboxDimension.isSandbox(player.level()), "落子后玩家应在沙盘维度");

            SimView before = SimHost.view(server);
            check(before != null, "落子后应能读到模拟视图");
            List<City> beforeCities = new ArrayList<>(before.cities());
            check(!beforeCities.isEmpty(), "落子后应有一座城");
            City firstCity = beforeCities.get(0);
            int round = GameService.round(server);
            long day = before.day();
            int speed = before.speed();
            int cityCount = beforeCities.size();
            int polityCount = before.polities().size();
            int armyCount = before.armies().size();
            int population = firstCity.population;
            int territoryRadius = before.territoryRadius(firstCity.id);
            int cityId = firstCity.id;
            String cityName = firstCity.name;

            long now = nextNow();
            SimSnapshot seeded = SimSyncService.tickWithPlayers(server, now, List.of(player));
            check(seeded != null, "进沙盘后的首 tick 应组装快照");
            Map<UUID, Long> seededSigs = sentSignatures(server);
            check(seededSigs != null && seededSigs.containsKey(player.getUUID()),
                    "首 tick 后应记下发包签名");

            for (int cycle = 0; cycle < 2; cycle++) {
                runAsLenient(player, "worldbox leave");
                check(!SandboxDimension.isSandbox(player.level()),
                        "第 " + (cycle + 1) + " 次 leave 后应在主世界，实际：" + player.level().dimension().location());
                check(player.gameMode.getGameModeForPlayer() == GameType.SURVIVAL,
                        "第 " + (cycle + 1) + " 次 leave 后模式应还原为生存，实际："
                                + player.gameMode.getGameModeForPlayer());
                Map<UUID, Long> afterLeave = sentSignatures(server);
                check(afterLeave != null && !afterLeave.containsKey(player.getUUID()),
                        "第 " + (cycle + 1) + " 次 leave 后旧签名应作废，否则再进会跳过首包");

                runAsLenient(player, "worldbox enter");
                check(SandboxDimension.isSandbox(player.level()),
                        "第 " + (cycle + 1) + " 次 enter 后应在沙盘维度，实际："
                                + player.level().dimension().location());
                Map<UUID, Long> afterEnter = sentSignatures(server);
                check(afterEnter != null && !afterEnter.containsKey(player.getUUID()),
                        "第 " + (cycle + 1) + " 次 enter 后旧签名应作废，首包必须重发");

                SimSnapshot resent = SimSyncService.tickWithPlayers(server, now + (cycle + 1) * 200L,
                        List.of(player));
                check(resent != null, "第 " + (cycle + 1) + " 次 enter 后的首 tick 应组装快照");
                Map<UUID, Long> afterTick = sentSignatures(server);
                check(afterTick != null && afterTick.containsKey(player.getUUID()),
                        "第 " + (cycle + 1) + " 次 enter 后首包没有重新走发送路径");
            }

            SimView after = SimHost.view(server);
            check(after != null, "反复进出后模拟视图应可读");
            check(GameService.phase(server) == GamePhase.RUNNING,
                    "反复进出后对局阶段应保持 RUNNING，实际：" + GameService.phase(server));
            check(GameService.round(server) == round, "反复进出不应改变对局回合");
            check(GameService.participants(server).size() == 1
                            && GameService.participants(server).get(0).getUUID().equals(player.getUUID()),
                    "反复进出后本局参与者应还是原玩家");
            check(after.day() == day, "反复进出后模拟天数不应变化：" + after.day() + " / " + day);
            check(after.speed() == speed, "反复进出后模拟速度不应变化：" + after.speed() + " / " + speed);
            check(after.cities().size() == cityCount,
                    "反复进出后城数不应变化：" + after.cities().size() + " / " + cityCount);
            check(after.polities().size() == polityCount,
                    "反复进出后王国数不应变化：" + after.polities().size() + " / " + polityCount);
            check(after.armies().size() == armyCount,
                    "反复进出后军队数不应变化：" + after.armies().size() + " / " + armyCount);
            City cityAfter = after.city(cityId);
            check(cityAfter != null, "反复进出后原来的城不应消失");
            check(cityAfter.name.equals(cityName)
                            && cityAfter.population == population
                            && after.territoryRadius(cityId) == territoryRadius,
                    "反复进出后城市名/人口/疆域不应变化");
            GameService.Outcome duplicate = GameService.placePlayer(player, spot[0], spot[1]);
            check(!duplicate.ok(), "已在 RUNNING 的玩家不应再次落城");
            check(SimHost.view(server).cities().size() == cityCount,
                    "重复落城请求不应新增城市");
            logLine("item432.repeated_enter_leave", "round=" + round + " day=" + day
                    + " cities=" + cityCount + " pop=" + population + " radius=" + territoryRadius);
        } finally {
            GameService.clearParticipantsForTesting(server);
            if (player != null) {
                player.discard();
            }
            cleanup(server);
        }
        helper.succeed();
    }

    // ------------------------------------------------------------ 工具

    private static SimControl freshGame(MinecraftServer server) {
        GameService.resetForTesting(server);
        SimHost.clearSaved(server);
        SimHost.reset(server);
        SimControl sim = SimHost.startEmpty(server);
        CityBuilder.setPersistenceEnabled(false);
        CityBuilder.clearAll(server);
        CityBuilder.resetTracking(server);
        CityBuilder.forceActive(server, true);
        return SimHost.control(server);
    }

    private static void cleanup(MinecraftServer server) {
        CityBuilder.clearAll(server);
        GameService.resetForTesting(server);
        GameService.resetClockForTesting();
        SimHost.clearSaved(server);
        SimHost.reset(server);
        SimHost.control(server);
        resetSyncState(server);
    }

    /** 清掉这台服务器的发包签名表与节流时间，别让本用例的未来时间戳污染后面的用例。 */
    @SuppressWarnings("unchecked")
    private static void resetSyncState(MinecraftServer server) {
        try {
            Field statesField = SimSyncService.class.getDeclaredField("STATES");
            statesField.setAccessible(true);
            ((Map<Object, Object>) statesField.get(null)).remove(server);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("清不掉 SimSyncService 的服务器状态", e);
        }
    }

    private static ServerLevel sandboxLevel(MinecraftServer server) {
        ServerLevel sandbox = SandboxLevelFixture.get(server);
        if (sandbox == null) {
            throw new AssertionError("沙盘维度 " + SandboxDimension.KEY.location() + " 没注册出来");
        }
        return sandbox;
    }

    private static long nextNow() {
        return CLOCK.addAndGet(1_000L);
    }

    /** 脱离玩家列表的真 ServerPlayer：只挂内存连接，不走 placeNewPlayer。 */
    private static ServerPlayer detachedPlayer(MinecraftServer server, ServerLevel level, GameProfile profile) {
        CommonListenerCookie cookie = CommonListenerCookie.createInitial(profile, false);
        ServerPlayer player = new ServerPlayer(server, level, profile, cookie.clientInformation());
        Connection connection = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(connection);
        new ServerGamePacketListenerImpl(server, connection, player, cookie);
        return player;
    }

    private static int[] settleableSpot(MinecraftServer server, SimControl sim, int cx, int cz, int[] avoid) {
        int size = sim.size();
        int minDistance = sim.settleMinDistance();
        SetupSites.Grid grid = SetupService.gridOf(server, sim);
        if (grid == null) {
            throw new AssertionError("真实沙盘高度图不可用，算不出可建栅格");
        }
        for (int radius = 0; radius < size / 2; radius += 4) {
            for (int dx = -radius; dx <= radius; dx += 4) {
                for (int dz = -radius; dz <= radius; dz += 4) {
                    int x = cx + dx;
                    int z = cz + dz;
                    if (x < 4 || z < 4 || x >= size - 4 || z >= size - 4) {
                        continue;
                    }
                    if (grid.reasonAt(x, z) != SetupSites.Reason.OK || !sim.isSettleable(x, z)) {
                        continue;
                    }
                    if (avoid != null && distanceSq(avoid[0], avoid[1], x, z) < (long) minDistance * minDistance) {
                        continue;
                    }
                    return new int[] { x, z };
                }
            }
        }
        throw new AssertionError("棋盘上找不到可建点，size=" + size);
    }

    private static long distanceSq(int ax, int az, int bx, int bz) {
        long dx = ax - bx;
        long dz = az - bz;
        return dx * dx + dz * dz;
    }

    /** 用玩家身份跑命令；/worldbox enter 在 GameTest 的假连接上会因高度图 payload 抛错，吞掉但保留已完成的传送。 */
    private static void runAsLenient(ServerPlayer player, String command) {
        MinecraftServer server = player.getServer();
        if (server == null) {
            throw new AssertionError("玩家没有服务端，跑不了命令：" + command);
        }
        try {
            server.getCommands().performPrefixedCommand(player.createCommandSourceStack().withPermission(4), command);
        } catch (Throwable ignored) {
            // 假连接没协商 payload 发送，enter 在传送之后发高度图时抛错；传送与签名作废已执行。
        }
    }

    /** 反射读 SimSyncService 的按 UUID 发包签名（旧代码同样有这两个字段，旧对照能直接编译跑红）。 */
    @SuppressWarnings("unchecked")
    private static Map<UUID, Long> sentSignatures(MinecraftServer server) {
        try {
            Field statesField = SimSyncService.class.getDeclaredField("STATES");
            statesField.setAccessible(true);
            Map<Object, Object> states = (Map<Object, Object>) statesField.get(null);
            Object state = states.get(server);
            if (state == null) {
                return null;
            }
            Field sigField = state.getClass().getDeclaredField("lastSentSignature");
            sigField.setAccessible(true);
            return (Map<UUID, Long>) sigField.get(state);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("读不到 SimSyncService 的发包签名", e);
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static void logLine(String what, String line) {
        LOGGER.info("[g211] {}: {}", what, line);
    }
}
