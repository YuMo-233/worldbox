package com.yumo233.worldbox.gametest;

import java.util.UUID;

import com.mojang.authlib.GameProfile;

import io.netty.channel.embedded.EmbeddedChannel;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.players.ServerOpListEntry;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.levelgen.Heightmap;

import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.god.GodModeService;
import com.yumo233.worldbox.god.GodTools;

/**
 * Item 235：上帝视角的开 / 关必须能<b>不经过命令树</b>直接调用，且语义不变。
 *
 * <p>钉的是「业务逻辑下沉」这件事本身：本类只 import {@code god} / {@code game}，
 * 一个 {@code com.yumo233.worldbox.command.*} 都没有。这段逻辑原来写在
 * {@code WorldBoxCommands#god} 里，上帝面板服务要复用它只能反向 import 命令树；
 * 搬进 {@link GodModeService} 之后面板与指令同一个落点，命令层只剩解析与转调。</p>
 *
 * <p>断言的都是<b>结果语义</b>而不是几何/不崩：开＝旁观者模式，关＝创造模式且落到脚下那一列的地面
 * （不是从高空自由落体的半空位置），没玩家实体的来源被拒得只剩一句人话，
 * 非 op 的路人玩家按规则卡口径被拒且模式不变。</p>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class GodModeServiceGameTest {

    /** 开 / 关的落点、拒绝文案、门槛，全部走服务层，命令包一次都不加载。 */
    @GameTest(template = "empty", timeoutTicks = 1200, batch = "item235")
    public static void god_view_toggle_runs_without_command_tree(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        // 卡关着 = 老口径（op≥2 就能动），本用例只测「下沉后语义有没有变」，不测规则卡。
        GameService.setRule(server, "godToolsEnabled", "false");

        ServerPlayer host = detachedPlayer(server, sandbox, "item235-host");
        grantOp(server, host);
        CommandSourceStack hostSource = host.createCommandSourceStack().withSuppressedOutput();

        // ① 开：直接调业务入口（等价于敲 /worldbox god on 的那一步），结果是旁观者模式。
        GodModeService.Result on = GodModeService.toggle(hostSource, true);
        GameTestSupport.logLine("上帝视角-开", on.message());
        GameTestSupport.check(on.ok(), "op 执行者开上帝视角应成功，实际回执：" + on.message());
        GameTestSupport.check("上帝视角：开（旁观者模式）".equals(on.message()),
                "开的回执应说清是旁观者模式，实际：" + on.message());
        GameTestSupport.check(host.gameMode.getGameModeForPlayer() == GameType.SPECTATOR,
                "开了上帝视角应是旁观者模式，实际：" + host.gameMode.getGameModeForPlayer());

        // ② 关：创造模式，并且直接落在脚下这一列的地面上（不从高空落下）。
        int columnX = host.blockPosition().getX();
        int columnZ = host.blockPosition().getZ();
        int surface = sandbox.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, columnX, columnZ);
        GodModeService.Result off = GodModeService.toggle(hostSource, false);
        GameTestSupport.logLine("上帝视角-关",
                off.message() + " y=" + String.format(java.util.Locale.ROOT, "%.2f", host.getY()) + " 地表=" + surface);
        GameTestSupport.check(off.ok(), "op 执行者关上帝视角应成功，实际回执：" + off.message());
        GameTestSupport.check("上帝视角：关（创造模式，已落到地面上）".equals(off.message()),
                "关的回执应说清已落地面，实际：" + off.message());
        GameTestSupport.check(host.gameMode.getGameModeForPlayer() == GameType.CREATIVE,
                "关了上帝视角应是创造模式，实际：" + host.gameMode.getGameModeForPlayer());
        GameTestSupport.check(Math.abs(host.getY() - surface) < 0.01D,
                "关了应停在脚下那一列的地面上，期望 y=" + surface + "，实际 y=" + host.getY());
        GameTestSupport.check(host.getAbilities().mayfly, "关了要保留飞行能力（创造模式该有）");

        // ③ 没有玩家实体的来源：回执必须是那句人话，不能抛。
        GodModeService.Result noPlayer = GodModeService.toggle(server.createCommandSourceStack(), true);
        GameTestSupport.logLine("上帝视角-控制台", noPlayer.message());
        GameTestSupport.check(!noPlayer.ok(), "控制台没有玩家实体，不该能切上帝视角");
        GameTestSupport.check("这条指令要玩家来执行".equals(noPlayer.message()),
                "控制台被拒的文案应是「这条指令要玩家来执行」，实际：" + noPlayer.message());

        // ④ 权限门槛没有因为搬家而丢：非 op 的路人按「卡关着 = op≥2」被拒，模式不动。
        ServerPlayer guest = detachedPlayer(server, sandbox, "item235-guest");
        GodModeService.Result denied = GodModeService.toggle(
                guest.createCommandSourceStack().withSuppressedOutput(), true);
        GameTestSupport.logLine("上帝视角-路人", denied.message());
        GameTestSupport.check(!denied.ok(), "非 op 的路人不该能切上帝视角");
        GameTestSupport.check(GodTools.DENY_MESSAGE.equals(denied.message()),
                "被拒文案应走 GodAccess 那条老口径「" + GodTools.DENY_MESSAGE + "」，实际：" + denied.message());
        GameTestSupport.check(guest.gameMode.getGameModeForPlayer() != GameType.SPECTATOR,
                "被拒后不该把人切成旁观者，实际：" + guest.gameMode.getGameModeForPlayer());

        GameService.resetForTesting(server);
        GameService.resetClockForTesting();
        revokeOp(server, host);
        helper.succeed();
    }

    // ---------------------------------------------------------------- 工具

    private static ServerLevel sandboxLevel(GameTestHelper helper) {
        ServerLevel sandbox = SandboxLevelFixture.get(helper.getLevel().getServer());
        if (sandbox == null) {
            throw new AssertionError("沙盘维度没注册出来");
        }
        return sandbox;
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

    /** 给 op：直接用 ops 表，不走 {@code deop()} / {@code op()}（那两条会先过 NeoForge 的权限事件）。 */
    private static void grantOp(MinecraftServer server, ServerPlayer player) {
        server.getPlayerList().getOps().add(new ServerOpListEntry(player.getGameProfile(), 4, false));
    }

    private static void revokeOp(MinecraftServer server, ServerPlayer player) {
        server.getPlayerList().getOps().remove(player.getGameProfile());
    }
}
