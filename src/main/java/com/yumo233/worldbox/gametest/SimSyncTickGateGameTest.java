package com.yumo233.worldbox.gametest;

import java.util.List;
import java.util.UUID;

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
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.mojang.authlib.GameProfile;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.net.SimSyncService;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.sim.SimView;

/**
 * Item 330 判据：每 tick 同步先判有没有沙盘玩家在线，没人就不组装整份快照；
 * 有人时照常组装且读数与模拟一致。
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class SimSyncTickGateGameTest {

    /** 无人时连跑多少 tick（写死期望值）。 */
    private static final int EMPTY_TICKS = 12;

    @GameTest(template = "empty", timeoutTicks = 300, batch = "item330")
    public static void item330_no_sandbox_player_skips_assembly_without_sandbox_players(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = SandboxLevelFixture.get(server);
        if (sandbox == null) {
            helper.fail("沙盘维度 worldbox:sandbox 没建出来");
            return;
        }
        if (SimHost.control(server) == null) {
            helper.fail("SimHost.control(server) 是 null");
            return;
        }

        SimSyncService.resetSnapshotAssemblies();
        long now = System.currentTimeMillis() + 1_000_000L;
        for (int i = 0; i < EMPTY_TICKS; i++) {
            SimSnapshot built = SimSyncService.tick(server, now + i * 1_000L);
            if (built != null) {
                helper.fail("没有沙盘玩家在线时第 " + i + " 个 tick 却组装了快照");
                return;
            }
        }
        long assemblies = SimSyncService.snapshotAssemblies();
        helper.assertTrue(assemblies == 0L,
                "没有沙盘玩家在线时跑 " + EMPTY_TICKS + " 个 tick，快照组装次数应为 0，实际 " + assemblies);

        // 有一个沙盘玩家在线：照常组装一次，读数与模拟一致
        ServerPlayer player = null;
        try {
            player = detachedPlayer(server, sandbox, "item330-player");
            SandboxParams params = SandboxParams.get();
            player.teleportTo(sandbox, params.centerX(), 200.0d, params.centerZ(), 0.0F, 0.0F);
            if (!SimSyncService.isSandboxPlayer(player)) {
                helper.fail("测试玩家不在沙盘维度：" + player.level().dimension().location());
                return;
            }

            SimSyncService.resetSnapshotAssemblies();
            long onePlayerNow = now + EMPTY_TICKS * 1_000L + 10_000L;
            SimSnapshot built = SimSyncService.tickWithPlayers(server, onePlayerNow, List.of(player));
            if (built == null) {
                helper.fail("有一个沙盘玩家在线时没有组装快照");
                return;
            }
            long assembliesWithPlayer = SimSyncService.snapshotAssemblies();
            helper.assertTrue(assembliesWithPlayer == 1L,
                    "有一个沙盘玩家在线时跑 1 个 tick，快照组装次数应为 1，实际 " + assembliesWithPlayer);

            SimView view = SimHost.view(server);
            if (view == null) {
                helper.fail("SimHost.view(server) 是 null");
                return;
            }
            helper.assertTrue(built.day() == view.day(),
                    "天数不一致：快照 " + built.day() + " / 模拟 " + view.day());
            helper.assertTrue(built.speed() == view.speed(),
                    "速度不一致：快照 " + built.speed() + " / 模拟 " + view.speed());
            helper.assertTrue(built.size() == view.size(),
                    "边长不一致：快照 " + built.size() + " / 模拟 " + view.size());
            helper.assertTrue(built.cities().size() == view.cities().size(),
                    "城数不一致：快照 " + built.cities().size() + " / 模拟 " + view.cities().size());
            helper.assertTrue(built.armies().size() == view.armies().size(),
                    "军队数不一致：快照 " + built.armies().size() + " / 模拟 " + view.armies().size());
            helper.assertTrue(built.polities().size() == view.polities().size(),
                    "王国数不一致：快照 " + built.polities().size() + " / 模拟 " + view.polities().size());
            for (var city : view.cities()) {
                SimSnapshot.CityInfo copy = built.city(city.id);
                if (copy == null) {
                    helper.fail("快照里缺城 #" + city.id);
                    return;
                }
                helper.assertTrue(copy.population() == city.population,
                        "城 #" + city.id + " 人口不一致：" + copy.population() + " / " + city.population);
            }

        } finally {
            // teleport 进来的这玩家必须清干净：留着它以后每个 tick 都会
            // 让 SimSyncService 把沙盘玩家当成在线，快照装配判据就再也回不到 0。
            if (player != null) {
                player.discard();
            }
            SimSyncService.resetSnapshotAssemblies();
        }
        helper.succeed();
    }

    /** 脱离玩家列表的真 ServerPlayer：只挂内存连接，不走 placeNewPlayer（会触发 yumoai 推 payload）。 */
    private static ServerPlayer detachedPlayer(MinecraftServer server, ServerLevel level, String name) {
        GameProfile profile = new GameProfile(UUID.randomUUID(), name);
        CommonListenerCookie cookie = CommonListenerCookie.createInitial(profile, false);
        ServerPlayer player = new ServerPlayer(server, level, profile, cookie.clientInformation());
        Connection connection = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(connection);
        new ServerGamePacketListenerImpl(server, connection, player, cookie);
        return player;
    }
}
