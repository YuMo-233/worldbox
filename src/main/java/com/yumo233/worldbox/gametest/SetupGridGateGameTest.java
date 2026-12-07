package com.yumo233.worldbox.gametest;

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

import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.sandbox.SetupGridGate;
import com.yumo233.worldbox.sandbox.SetupSession;
import com.yumo233.worldbox.sandbox.SetupSyncService;

/**
 * 「选点预览按玩家收口」的多玩家 GameTest（代替真窗口开第二个客户端的判据）。
 *
 * <p>用假连接造 A/B 两个玩家，钉死三件事：A 投过后只有 A 收口、B 不受影响；
 * 新一轮（placed 清空）两人都恢复收栅格；A 中途重进沙盘（pushGridTo）不会被重新打开预览。
 * 假连接没协商 {@code worldbox:setup_grid} 通道，发送走 {@code SetupSyncService.send} 的守卫
 * 静默跳过——这里验的是会话态与收口判定不被重进 / 广播改写，不断言线上的字节。</p>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class SetupGridGateGameTest {

    @GameTest(template = "empty", timeoutTicks = 600, batch = "setup_grid_gate")
    public static void setup_grid_per_player_gate(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = SandboxLevelFixture.get(server);
        check(sandbox != null, "沙盘维度没注册出来");
        ServerPlayer a = detachedPlayer(server, sandbox, "GateA");
        ServerPlayer b = detachedPlayer(server, sandbox, "GateB");
        SetupSession session = SetupSession.get(server);
        session.reset(SetupSession.Mode.MANUAL, 20261207L);
        try {
            check(gate(session, a), "新一轮开始，A 应收到选点栅格");
            check(gate(session, b), "新一轮开始，B 应收到选点栅格");

            session.markPlaced(a.getUUID());
            check(!gate(session, a), "A 投过部落，A 的 gate 应为 false（收 off）");
            check(gate(session, b), "B 没投过，B 的 gate 应仍为 true（收正常栅格）");

            // A 中途重进沙盘：重推栅格不得把预览重新打开。
            SetupSyncService.pushGridTo(a);
            check(!gate(session, a), "A 重进沙盘后 gate 应仍为 false，不得重开预览");
            check(gate(session, b), "A 重进沙盘不影响 B");

            // 广播换包同样按玩家各算各的。
            SetupSyncService.pushGrid(server);
            check(!gate(session, a), "广播后 A 的 gate 应仍为 false");
            check(gate(session, b), "广播后 B 的 gate 应仍为 true");

            // 新一轮：placed 清空，两人都恢复收栅格。
            session.reset(SetupSession.Mode.MANUAL, 20261208L);
            check(gate(session, a), "reset 后 A 应恢复收栅格");
            check(gate(session, b), "reset 后 B 应恢复收栅格");
        } finally {
            SetupSession.clear(server);
        }
        helper.succeed();
    }

    private static boolean gate(SetupSession session, ServerPlayer player) {
        return SetupGridGate.shouldSelect(session.selecting(), session.hasPlaced(player.getUUID()));
    }

    /**
     * 只建对象、挂内存 listener，不进玩家列表：placeNewPlayer 会触发 PlayerLoggedInEvent，
     * dev 环境的 yumoai 会借机推未协商的 payload 直接抛异常（同 GameFramework2GameTest 的套路）。
     */
    private static ServerPlayer detachedPlayer(MinecraftServer server, ServerLevel level, String name) {
        GameProfile profile = new GameProfile(UUID.randomUUID(), name);
        CommonListenerCookie cookie = CommonListenerCookie.createInitial(profile, false);
        ServerPlayer player = new ServerPlayer(server, level, profile, cookie.clientInformation());
        Connection connection = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(connection);
        new ServerGamePacketListenerImpl(server, connection, player, cookie);
        return player;
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
