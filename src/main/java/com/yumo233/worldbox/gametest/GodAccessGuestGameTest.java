package com.yumo233.worldbox.gametest;

import java.util.UUID;

import com.mojang.authlib.GameProfile;

import io.netty.channel.embedded.EmbeddedChannel;

import net.minecraft.commands.CommandSourceStack;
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
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.far.SandboxHeightmapSender;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.god.DisasterService;
import com.yumo233.worldbox.god.GodActionKind;
import com.yumo233.worldbox.god.GodActionService;
import com.yumo233.worldbox.god.GodPermissions;
import com.yumo233.worldbox.god.GodTools;
import com.yumo233.worldbox.god.SculptPlan;
import com.yumo233.worldbox.god.SculptService;
import com.yumo233.worldbox.sandbox.SandboxHeightmap;
import com.yumo233.worldbox.sandbox.SandboxLevels;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;

/**
 * 非房主的上帝动作：房主的「开放清单」打开了哪些动作，非房主就真能执行哪些；
 * 没打开的依然在门口被拒，并且回话要跟「只有房主能动」区分开。
 *
 * <p>这条用例测的是 <b>行为</b>（动作真的落地 / 真的被拒），不是只测权限函数：
 * 打开 {@code disaster.fire} 后非房主点「放火」必须真的起得来，没打开的 {@code disaster.quake}
 * 必须被挡在服务端、一句「房主没开放」回来，世界纹丝不动。</p>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class GodAccessGuestGameTest {

    /** 选点扫描步长，跟 GodDisasterGameTest 一个口味。 */
    private static final int SPOT_STEP = 8;

    @GameTest(template = "empty", timeoutTicks = 1800, batch = "g494-access")
    public static void guestOpenedActionRunsAndUnopenedStaysBlocked(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        // 前置：沙盘从刚生成的状态起算，与 GodDisasterGameTest 同口径。自动开局那几轮会把
        // 对局种子换成随机值，上一条用例还会留下按列雕塑覆盖与城市地坪；SculptService.reset
        // 只清服务器的覆盖表、不动真方块、也不把高度图补丁接回来，flatten 就会在「高度图
        // 与真方块各说各话」的板子上找平地，扫完整张图也报「造不出半径 6 的平地」。
        // resetTerrain 必须排在拿 ServerLevel 之前：重建会关掉旧层，旧引用再写就是写死层。
        SandboxLevelFixture.resetTerrain(server);
        ServerLevel sandbox = sandboxLevel(helper);
        prepare(server);
        GameService.resetForTesting(server);
        SimControl sim = SimHost.startEmpty(server);
        if (sim == null) {
            throw new AssertionError("沙盘模拟核心没起来");
        }
        sim.setSpeed(0);

        ServerPlayer host = detachedPlayer(server, sandbox, "g494-host");
        ServerPlayer guest = detachedPlayer(server, sandbox, "g494-guest");

        GameService.setRule(server, "godToolsEnabled", "true");
        GameService.state(server).setHostUuid(host.getUUID().toString());

        // ① 默认关闭：清单为空，非房主对任何动作都该被挡；清单本来就空时回「只有房主能动这个世界」，
        //    跟老口径一致（「房主没开放这个动作」只在清单非空、偏偏没开这一项时才出现，见 ④）。
        GameService.setRule(server, "godSharedActions", "");
        GameTestSupport.check(!GodPermissions.allowed(server, guest, GodActionKind.DISASTER_FIRE),
                "清单为空，非房主不该放行放火");
        GameTestSupport.check(!GodPermissions.panelAllowed(server, guest),
                "清单为空，非房主不该看到上帝面板");
        CommandSourceStack guestSource = guest.createCommandSourceStack();
        GameTestSupport.check(GodPermissions.denyMessage(guestSource, GodActionKind.DISASTER_FIRE)
                        .equals(GodTools.HOST_ONLY_MESSAGE),
                "清单为空时回话该是「只有房主能动这个世界」："
                        + GodPermissions.denyMessage(guestSource, GodActionKind.DISASTER_FIRE));

        GodActionService.Result refused = GodActionService.apply(guest, GodActionKind.DISASTER_FIRE);
        GameTestSupport.check(!refused.ok(), "清单为空，非房主点放火不该执行");
        GameTestSupport.check(DisasterService.fireCells(server) == 0,
                "清单为空，非房主点放火不该点着任何火");

        // ② 房主开放：disaster.fire 加地形这一组，非房主对放火 / 捏地形该放行，对没开放的地震该被挡。
        GameService.setRule(server, "godSharedActions", "disaster.fire,terrain");
        GameTestSupport.check(GodPermissions.allowed(server, guest, GodActionKind.DISASTER_FIRE),
                "房主开放了放火，非房主该放行");
        GameTestSupport.check(GodPermissions.allowed(server, guest, GodActionKind.SCULPT_RAISE),
                "分类写错名字也要展开：terrain 这一组该放行");
        GameTestSupport.check(!GodPermissions.allowed(server, guest, GodActionKind.DISASTER_QUAKE),
                "没开放的地震，非房主不该放行");
        GameTestSupport.check(GodPermissions.panelAllowed(server, guest),
                "开放过动作后，非房主该能看见上帝面板");

        // ③ 打开的动作真的执行：铺平地、放木料、把非房主挪到落点上，非房主点「放火」必须点着。
        int[] spot = flatPad(sandbox, SandboxHeightmapSender.map(sandbox), 6);
        SandboxHeightmap map = SandboxHeightmapSender.map(sandbox);
        int top = topBlock(sandbox, map, spot[0], spot[1]);
        int planks = layPlanks(sandbox, spot[0], spot[1], 3, top);
        GameTestSupport.check(planks >= 8, "圆里铺得下木料太少，测不出放火：" + planks);
        guest.teleportTo(sandbox, spot[0] + 0.5D, top + 3.5D, spot[1] + 0.5D, 0.0F, 90.0F);

        DisasterService.reset(server);
        GodActionService.Result opened = GodActionService.apply(guest, GodActionKind.DISASTER_FIRE);
        GameTestSupport.logLine("非房主点已开放的放火", opened.message());
        GameTestSupport.check(opened.ok(),
                "非房主点「已开放」的放火必须真的执行：" + opened.message());
        GameTestSupport.check(DisasterService.fireCells(server) > 0,
                "非房主点已开放的放火，服务端该真的点着火");

        // ④ 没打开的动作依然被挡：非房主点「地震」，回「房主没开放」，且不落任何灾。
        DisasterService.reset(server);
        GodActionService.Result blocked = GodActionService.apply(guest, GodActionKind.DISASTER_QUAKE);
        GameTestSupport.logLine("非房主点未开放的地震", blocked.message());
        GameTestSupport.check(!blocked.ok(), "非房主点未开放的地震不该执行");
        GameTestSupport.check(blocked.message().equals(GodTools.NOT_SHARED_MESSAGE),
                "未开放的被拒回话要能跟「只有房主」区分：" + blocked.message());

        // ⑤ 房主不受影响：任何动作恒可（房主点了不受清单限制）。
        for (GodActionKind kind : GodActionKind.values()) {
            GameTestSupport.check(GodPermissions.allowed(server, host, kind),
                    "房主对动作「" + kind.id() + "」该恒可");
        }

        // ⑥ 收尾：把清单清空，非房主应重新被全挡（热改真的改了准入，不是只改了个显示）。
        GameService.setRule(server, "godSharedActions", "");
        GameTestSupport.check(!GodPermissions.allowed(server, guest, GodActionKind.DISASTER_FIRE),
                "清单清空后，非房主该重新被挡");

        cleanup(server);
        helper.succeed();
    }

    // ---------------------------------------------------------------- 脚手架（与 GodDisasterGameTest 同源）

    private static void prepare(MinecraftServer server) {
        CityBuilder.setPersistenceEnabled(false);
        CityBuilder.resetTracking(server);
        CityBuilder.forceActive(server, true);
        SculptService.reset(server);
        DisasterService.reset(server);
    }

    private static void cleanup(MinecraftServer server) {
        DisasterService.reset(server);
        CityBuilder.clearAll(server);
        CityBuilder.forceActive(server, false);
        SculptService.reset(server);
        SandboxLevels.rebuild(server, SandboxLevels.builtSeed(server));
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

    private static int[] flatPad(ServerLevel sandbox, SandboxHeightmap map, int radius) {
        int size = SandboxParams.get().size();
        int minTop = GodTools.minSurfaceY();
        int maxTop = GodTools.maxSurfaceY();
        int margin = radius + 4;
        MinecraftServer server = sandbox.getServer();
        for (int z = margin; z < size - margin; z += SPOT_STEP) {
            for (int x = margin; x < size - margin; x += SPOT_STEP) {
                int base = map.topSolidAt(x, z);
                if (base < minTop + 12 || base > maxTop - 12) {
                    continue;
                }
                if (!solidDry(sandbox, x, z, base)) {
                    continue;
                }
                SculptService.Submission submission = SculptService.submit(server.createCommandSourceStack(),
                        x, z, radius + 2, SculptPlan.Mode.FLATTEN, 0);
                if (!submission.ok()) {
                    continue;
                }
                for (int i = 0; i < 64 && SculptService.pending(server) > 0; i++) {
                    SculptService.flush(server, 1);
                }
                if (flatEnough(sandbox, SandboxHeightmapSender.map(sandbox), x, z, radius, minTop, maxTop)) {
                    return new int[] {x, z};
                }
            }
        }
        throw new AssertionError("造不出半径 " + radius + " 的平地，size=" + size);
    }

    private static boolean flatEnough(ServerLevel sandbox, SandboxHeightmap map, int cx, int cz,
                                      int radius, int minTop, int maxTop) {
        int base = map.topSolidAt(cx, cz);
        if (base < minTop + 8 || base > maxTop - 12) {
            return false;
        }
        for (int dz = -radius; dz <= radius; dz++) {
            for (int dx = -radius; dx <= radius; dx++) {
                if (dx * dx + dz * dz > radius * radius) {
                    continue;
                }
                if (map.topSolidAt(cx + dx, cz + dz) != base) {
                    return false;
                }
                BlockPos pos = new BlockPos(cx + dx, base, cz + dz);
                BlockState state = sandbox.getBlockState(pos);
                if (!state.isSolid() || state.liquid()) {
                    return false;
                }
                if (!sandbox.getBlockState(pos.above()).isAir()) {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean solidDry(ServerLevel sandbox, int x, int z, int base) {
        BlockState state = sandbox.getBlockState(new BlockPos(x, base, z));
        return state.isSolid() && !state.liquid() && sandbox.getBlockState(new BlockPos(x, base + 1, z)).isAir();
    }

    private static int layPlanks(ServerLevel sandbox, int cx, int cz, int radius, int top) {
        int laid = 0;
        for (int dz = -radius; dz <= radius; dz++) {
            for (int dx = -radius; dx <= radius; dx++) {
                if (dx * dx + dz * dz > radius * radius) {
                    continue;
                }
                BlockPos pos = new BlockPos(cx + dx, top + 1, cz + dz);
                if (sandbox.getBlockState(pos).isAir()) {
                    sandbox.setBlock(pos, Blocks.OAK_PLANKS.defaultBlockState(), 2);
                    laid++;
                }
            }
        }
        return laid;
    }

    private static int topBlock(ServerLevel sandbox, SandboxHeightmap map, int x, int z) {
        int probe = map.topSolidAt(x, z);
        int from = Math.min(sandbox.getMaxBuildHeight() - 1, probe + 24);
        int to = Math.max(sandbox.getMinBuildHeight(), probe - 16);
        for (int y = from; y >= to; y--) {
            if (sandbox.getBlockState(new BlockPos(x, y, z)).isSolid()) {
                return y;
            }
        }
        return probe;
    }

    /** 脱离玩家列表的真 ServerPlayer：只挂内存连接，不走 placeNewPlayer。 */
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