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
import net.minecraft.world.level.Level;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.far.SandboxHeightmapSender;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.god.GodTools;
import com.yumo233.worldbox.god.SculptPlan;
import com.yumo233.worldbox.god.SculptService;
import com.yumo233.worldbox.sandbox.SandboxChunkManager;
import com.yumo233.worldbox.sandbox.SandboxHeightmap;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.worldgen.SandboxChunkGenerator;

/**
 * Item 434 破坏性操作容错：TNT 乱炸 / 岩浆铺满不炸穿棋盘镶边、不漏出棋盘、爆炸改方块走账本。
 *
 * <p>第一条 {@code tnt_barrage_should_not_crash_or_stall} 原样取自 Item 430 盘点分支的
 * {@code Item430RobustnessGameTest}（旧实现下也是绿的鲁棒性用例，判据不动）；其余几条是
 * Item 434 的判据：镶边不许被炸穿、外泄要周期性清掉、爆炸改的方块要进建造账本、超量也不许把服务端拖死。
 * 每条用例独占一个 batch（GameService / CityBuilder 的静态状态是全局的）。</p>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class Item434DestructiveGameTest {

    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-gametest");

    private static final int SPOT_STEP = 8;

    /**
     * 434（Item 430 原样判据）：在城里连放几组点燃的 TNT，跑一段服务器 tick。只要求服务端不崩、
     * 模拟还活着、寻路机制没失效。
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
                List<SimControl.Point> path = new SimControl.ResidentBrain(20, 40, 6, 20, 40, SandboxParams.get().size())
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
     * 434：贴着棋盘西边界放爆炸。爆炸可以炸掉旁边的石台，但不许炸穿镶边 ——
     * 镶边是封死棋盘的墙，炸穿后岩浆/水会顺着缺口漏到棋盘外。
     *
     * <p>直接用原版 Level.explode 触发（同样会走 ExplosionEvent.Detonate 那条拦截路径）：半径 6 既炸得动石砖台子，
     * 也炸得到 x=0 的石砖镶边，所以能真正验证「镶边被拦下」。（召唤 TNT 实体不行：TNT 火力只有 4，打不动石砖，
     * 台子根本不会被破坏，测不出拦截。）</p>
     */
    @GameTest(template = "empty", timeoutTicks = 2000, batch = "item434_rim")
    public static void tnt_near_rim_should_not_breach_board_border(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        prepare(server);
        SimHost.control(server);
        int size = SandboxParams.get().size();
        int z0 = size / 2 + 8;
        // 测试侧把 TNT 所在区块钉在 ENTITY_TICKING（原版 setChunkForced 给 31 级票据）：
        // 沙盘按需加载下没有票据的区块不 tick 实体，TNT 永不爆炸，测不出炸穿。用完解掉。
        int zc = z0 >> 4;
        forceRange(sandbox, 0, 0, zc, zc);
        SandboxChunkManager.flushPendingRim();
        int topY = topBrickY(sandbox, 0, z0);
        GameTestSupport.check(topY > sandbox.getMinBuildHeight(),
                "西边界 x=0,z=" + z0 + " 没有镶边砖，测不了炸穿");
        int[] rimTops = snapshotRimTops(sandbox, 0, z0 - 3, z0 + 3);

        int platformY = topY - 1;
        for (int dz = -3; dz <= 3; dz++) {
            for (int dx = 1; dx <= 6; dx++) {
                sandbox.setBlock(new BlockPos(dx, platformY, z0 + dz), Blocks.STONE.defaultBlockState(), 3);
            }
        }
        // 台面上方可能还压着原地形，TNT 埋进方块里就不会炸；先掏空再点。
        for (int dz = -3; dz <= 3; dz++) {
            for (int dx = 1; dx <= 6; dx++) {
                for (int dy = 1; dy <= 2; dy++) {
                    sandbox.setBlock(new BlockPos(dx, platformY + dy, z0 + dz), Blocks.AIR.defaultBlockState(), 3);
                }
            }
        }
        int beforeSolid = countNonAir(sandbox, 1, 6, platformY - 1, platformY + 1, z0 - 3, z0 + 3, false);
        // 直接用原版爆炸（同样走 ExplosionEvent.Detonate 这条拦截路径），
        // 半径 6 炸得动石砖台子，也炸得到 x=0 的石砖镶边，所以能真正验证「镶边被拦下」。
        sandbox.explode(null, 2.5, platformY + 0.5, z0 + 0.5, 6.0F, false, Level.ExplosionInteraction.BLOCK);

        // 等两 tick 让爆炸改的方块先入账（ServerTickEvent.Post 才刷账本），再断言并清理；
        // 立刻 cleanup 会把尚未入账的 pending 改动留到下一 tick，污染后面的用例。
        helper.runAfterDelay(5, () -> {
            int afterSolid = countNonAir(sandbox, 1, 6, platformY - 1, platformY + 1, z0 - 3, z0 + 3, false);
            try {
                GameTestSupport.check(afterSolid < beforeSolid,
                        "爆炸没炸到石台（" + beforeSolid + " -> " + afterSolid + "），这条测不出镶边有没有被炸穿");
                assertRimTopsUnchanged(sandbox, 0, z0 - 3, z0 + 3, rimTops);
                GameTestSupport.logLine("镶边-爆炸", "石台 " + beforeSolid + " -> " + afterSolid + "，x=0 镶边完好");
                unforceRange(sandbox, 0, 0, zc, zc);
                cleanup(server);
                helper.succeed();
            } catch (AssertionError error) {
                unforceRange(sandbox, 0, 0, zc, zc);
                cleanup(server);
                helper.fail("爆炸炸穿了棋盘镶边：" + error.getMessage());
            }
        });
    }

    /**
     * 434：爆炸炸掉的方块要走 CityBuilder 账本 —— 炸完再 clearAll，被炸的野外方块要逐格还原回爆炸前状态。
     */
    @GameTest(template = "empty", timeoutTicks = 2000, batch = "item434_ledger")
    public static void tnt_explosion_blocks_should_enter_build_ledger(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        prepare(server);
        SimControl sim = SimHost.control(server);
        int[] citySpot = drySpot(sandbox, SandboxHeightmapSender.map(sandbox));
        int polity = sim.foundPolity("账本试验国", 0xFF6688AA);
        sim.foundCityForce(polity, citySpot[0], citySpot[1], 20, "账本城");
        sim.setSpeed(0);

        int[] spot = drySpotAway(sandbox, SandboxHeightmapSender.map(sandbox),
                citySpot[0], citySpot[1], 80);
        int y = surfaceY(sandbox, spot[0], spot[1]);
        BlockPos target = new BlockPos(spot[0], y, spot[1]);
        BlockState before = sandbox.getBlockState(target);
        GameTestSupport.check(before.isSolid() && !before.liquid(), "爆炸点不是实心干地：" + before);
        int cx0 = spot[0] >> 4;
        int cz0 = spot[1] >> 4;
        forceRange(sandbox, cx0 - 1, cx0 + 1, cz0 - 1, cz0 + 1);
        // 目标上方可能压着树/草，爆炸波被挡就炸不到目标；先掏空。
        for (int dy = 1; dy <= 2; dy++) {
            sandbox.setBlock(target.above(dy), Blocks.AIR.defaultBlockState(), 3);
        }
        // 直接用原版爆炸（同样走 ExplosionEvent.Detonate 这条拦截路径），
        // 不再依赖 TNT 实体在按需加载的沙盘里 tick；测的还是同一条爆炸→入账路径。
        sandbox.explode(null, spot[0] + 0.5, y + 0.5, spot[1] + 0.5, 4.0F, false, Level.ExplosionInteraction.BLOCK);

        helper.runAfterDelay(120, () -> {
            try {
                GameTestSupport.check(CityBuilder.trackedCities(server) > 0, "城市建造账本没建起来");
                BlockState blown = sandbox.getBlockState(target);
                GameTestSupport.check(blown != before,
                        "爆炸没炸掉目标方块，测不了入账：" + target + " 仍是 " + blown);
                // clearAll 的 drain 要求目标区块和上下左右邻块都是已生成的 FULL 区块。
                for (int cx = (spot[0] >> 4) - 1; cx <= (spot[0] >> 4) + 1; cx++) {
                    for (int cz = (spot[1] >> 4) - 1; cz <= (spot[1] >> 4) + 1; cz++) {
                        sandbox.getChunk(cx, cz);
                    }
                }
                CityBuilder.clearAll(server);
                BlockState restored = sandbox.getBlockState(target);
                GameTestSupport.check(restored == before,
                        "爆炸炸掉的方块没走账本：" + target + " 清理后应还原成 " + before + "，实际 " + restored);
                GameTestSupport.logLine("爆炸账本", target + " " + before + " -> " + blown + " -> 清理还原 " + restored);
                cleanup(server);
                unforceRange(sandbox, cx0 - 1, cx0 + 1, cz0 - 1, cz0 + 1);
                helper.succeed();
            } catch (AssertionError error) {
                cleanup(server);
                unforceRange(sandbox, cx0 - 1, cx0 + 1, cz0 - 1, cz0 + 1);
                helper.fail("爆炸改方块没走账本：" + error.getMessage());
            }
        });
    }

    /**
     * 434：棋盘外贴边漏出来的岩浆/水要周期性清掉，不能一直攒着（旧实现只在 SetupService 里清）。
     */
    @GameTest(template = "empty", timeoutTicks = 1600, batch = "item434_leak")
    public static void leaked_lava_and_water_outside_board_should_be_cleaned_periodically(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        prepare(server);
        int size = SandboxParams.get().size();
        int z0 = size / 2 + 8;
        int y = SandboxParams.SEA_LEVEL + 10;
        // 周期清扫只清已加载的区块：把泄漏区块钉在 ENTITY_TICKING，清扫才能看见并清掉它。
        forceRange(sandbox, -1, -1, z0 >> 4, z0 >> 4);
        for (int x = -3; x <= -1; x++) {
            sandbox.setBlock(new BlockPos(x, y - 1, z0), Blocks.STONE.defaultBlockState(), 3);
        }
        sandbox.setBlock(new BlockPos(-2, y, z0), Blocks.LAVA.defaultBlockState(), 3);
        sandbox.setBlock(new BlockPos(-3, y, z0), Blocks.WATER.defaultBlockState(), 3);
        GameTestSupport.check(!sandbox.getBlockState(new BlockPos(-2, y, z0)).isAir(), "岩浆没放出去");

        helper.runAfterDelay(620, () -> {
            try {
                int left = countFluids(sandbox, -4, -1, y - 2, y + 2, z0 - 4, z0 + 4);
                GameTestSupport.check(left == 0,
                        "棋盘外漏出的岩浆/水过了 620 tick 还在（剩 " + left + " 格流体）—— 没有周期性外泄清理");
                GameTestSupport.logLine("外泄清理", "岩浆/水 620 tick 内清空");
                unforceRange(sandbox, -1, -1, z0 >> 4, z0 >> 4);
                cleanup(server);
                helper.succeed();
            } catch (AssertionError error) {
                unforceRange(sandbox, -1, -1, z0 >> 4, z0 >> 4);
                cleanup(server);
                helper.fail("外泄没有周期性清理：" + error.getMessage());
            }
        });
    }

    /**
     * 434：超量外泄（800 格 > 单 tick 清理上限）也要在若干 tick 内清完，而且不能把服务端拖垮。
     *
     * <p>口径变更（郁酱 2026-12-25 拍板「B 改底线规矩，外海变真水方块」）：棋盘外那一圈现在是
     * 合法的原版海水地形。泄漏计数跳过环带内的水/基岩，但清完 800 格泄漏之后还要反证环带
     * 海水自己没被清掉（清扫不得误伤外海地形），以及环带之外仍是虚空。</p>
     */
    @GameTest(template = "empty", timeoutTicks = 1600, batch = "item434_overload")
    public static void over_limit_outside_leak_should_be_cleaned_without_stall(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        prepare(server);
        int size = SandboxParams.get().size();
        int z0 = size / 2 + 8;
        int y = SandboxParams.SEA_LEVEL + 20;
        // 800 格外泄横跨多块区块，逐块钉住；否则未加载的区块清扫看不到，会一直剩着。
        forceRange(sandbox, -1, -1, z0 >> 4, (z0 + 99) >> 4);
        int placed = 0;
        for (int z = z0; z < z0 + 100; z++) {
            for (int x = -4; x <= -1; x++) {
                sandbox.setBlock(new BlockPos(x, y, z), Blocks.STONE.defaultBlockState(), 3);
                sandbox.setBlock(new BlockPos(x, y + 1, z), Blocks.STONE.defaultBlockState(), 3);
                placed += 2;
            }
        }
        final int placedFinal = placed;
        GameTestSupport.logLine("超量外泄", "棋盘外放了 " + placedFinal + " 格");
        helper.runAfterDelay(360, () -> {
            try {
                // 环带海水是合法地形，不计为泄漏（郁酱 2026-12-25 拍板：外海变真水方块）。
                int left = countNonAir(sandbox, -4, -1, y - 1, y + 2, z0, z0 + 99, true);
                GameTestSupport.check(left == 0,
                        "超量外泄（" + placedFinal + " 格）没被周期清扫清完，还剩 " + left + " 格");
                // 反证：清扫没有把外海地形误伤掉（郁酱 2026-12-25 拍板：外海变真水方块）。
                BlockState ringBlock = sandbox.getBlockState(new BlockPos(-32, SandboxParams.SEA_LEVEL - 2, z0));
                GameTestSupport.check(ringBlock.is(Blocks.WATER),
                        "超量外泄清理把外海也清掉了：-32," + (SandboxParams.SEA_LEVEL - 2) + "," + z0
                                + " 应为水，实际 " + ringBlock);
                GameTestSupport.check(SimHost.control(server) != null, "超量外泄清理后服务端挂了");
                GameTestSupport.logLine("超量外泄", "360 tick 内清完且服务端存活");
                unforceRange(sandbox, -1, -1, z0 >> 4, (z0 + 99) >> 4);
                cleanup(server);
                helper.succeed();
            } catch (AssertionError error) {
                unforceRange(sandbox, -1, -1, z0 >> 4, (z0 + 99) >> 4);
                cleanup(server);
                helper.fail("超量外泄清理把服务端拖垮或没清完：" + error.getMessage());
            }
        });
    }

    /**
     * 434：岩浆铺满 + TNT 贴边乱炸 —— 服务端不崩不卡，镶边完好，棋盘外贴边一格泄漏都不许攒。
     *
     * <p>口径变更（郁酱 2026-12-25 拍板「B 改底线规矩，外海变真水方块」）：泄漏计数跳过环带内
     * 的原版海水，但结论不变——除环带海水之外，棋盘外不许攒任何泄漏方块。</p>
     */
    @GameTest(template = "empty", timeoutTicks = 2400, batch = "item434_lava_tnt")
    public static void lava_fill_with_tnt_should_not_leak_outside_board(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        prepare(server);
        SimHost.control(server);
        int size = SandboxParams.get().size();
        int z0 = size / 2 + 8;
        int zc0 = (z0 - 12) >> 4;
        int zc1 = (z0 + 12) >> 4;
        // 把测试涉及的棋盘边与棋盘外同一段区块钉在 ENTITY_TICKING：既有 TNT 要 tick，
        // 也让周期外泄清扫看得见泄漏并清掉它。用完解掉，别给别的用例留存档级票据。
        forceRange(sandbox, 0, 0, zc0, zc1);
        forceRange(sandbox, -1, -1, zc0, zc1);
        SandboxChunkManager.flushPendingRim();
        // 用这段里 rim 顶的最小值当平台/岩浆高度：只看 z0 一列，岩浆会从 rim 更低的相邻列翻出去。
        int topY = Integer.MAX_VALUE;
        for (int z = z0 - 12; z <= z0 + 12; z++) {
            int top = topBrickY(sandbox, 0, z);
            if (top > sandbox.getMinBuildHeight() && top < topY) {
                topY = top;
            }
        }
        GameTestSupport.check(topY > sandbox.getMinBuildHeight(), "西边界没有镶边砖，测不了泄漏");
        final int topYFixed = topY;
        int[] rimTops = snapshotRimTops(sandbox, 0, z0 - 4, z0 + 4);
        int platformY = topY - 1;
        for (int dz = -4; dz <= 4; dz++) {
            for (int dx = 1; dx <= 8; dx++) {
                sandbox.setBlock(new BlockPos(dx, platformY, z0 + dz), Blocks.STONE.defaultBlockState(), 3);
            }
        }
        int lava = 0;
        for (int dz = -2; dz <= 2; dz++) {
            for (int dx = 2; dx <= 5; dx++) {
                sandbox.setBlock(new BlockPos(dx, topY, z0 + dz), Blocks.LAVA.defaultBlockState(), 3);
                lava++;
            }
        }
        sandbox.setBlock(new BlockPos(4, topY, z0 + 2), Blocks.WATER.defaultBlockState(), 3);
        GameTestSupport.logLine("岩浆+TNT", "铺了 " + lava + " 格岩浆 + 1 格水，TNT 贴西边界");
        String out = GameTestSupport.run(server, fakeSource(sandbox, server),
                "summon minecraft:tnt 1 " + topY + " " + z0 + " {fuse:20}");
        GameTestSupport.check(out.contains("Summoned new"), "TNT 没召出来：" + out);

        helper.runAfterDelay(320, () -> {
            try {
                GameTestSupport.check(SimHost.control(server) != null, "岩浆铺满 + TNT 乱炸后模拟核心没了");
                // 环带海水是合法地形，不计为泄漏（郁酱 2026-12-25 拍板：外海变真水方块）。
                int leaked = countNonAir(sandbox, -4, -1, topYFixed - 10, topYFixed + 10, z0 - 8, z0 + 8, true);
                GameTestSupport.check(leaked == 0,
                        "棋盘外贴边攒了 " + leaked + " 格泄漏方块（岩浆/水漏出棋盘，环带海水除外）");
                // 反证：TNT 乱炸之后外海地形不能被炸掉（郁酱 2026-12-25 拍板：外海变真水方块）。
                BlockState ringBlock = sandbox.getBlockState(new BlockPos(-32, SandboxParams.SEA_LEVEL - 2, z0));
                GameTestSupport.check(ringBlock.is(Blocks.WATER),
                        "岩浆/TNT 把外海炸没了：-32," + (SandboxParams.SEA_LEVEL - 2) + "," + z0
                                + " 应为水，实际 " + ringBlock);
                assertRimTopsUnchanged(sandbox, 0, z0 - 4, z0 + 4, rimTops);
                GameTestSupport.logLine("岩浆+TNT", "棋盘外泄漏 0 格，镶边完好");
                unforceRange(sandbox, 0, 0, zc0, zc1);
                unforceRange(sandbox, -1, -1, zc0, zc1);
                cleanup(server);
                helper.succeed();
            } catch (AssertionError error) {
                unforceRange(sandbox, 0, 0, zc0, zc1);
                unforceRange(sandbox, -1, -1, zc0, zc1);
                cleanup(server);
                helper.fail("岩浆铺满 + TNT 乱炸把棋盘炸漏了：" + error.getMessage());
            }
        });
    }

    /**
     * 434：棋盘里整片铺岩浆（441 格）跑一段 tick —— 服务端不崩不卡，寻路仍然可用。
     */
    @GameTest(template = "empty", timeoutTicks = 2000, batch = "item434_lava_fill")
    public static void lava_fill_should_not_stall_server(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        prepare(server);
        SimHost.control(server);
        int[] spot = drySpot(sandbox, SandboxHeightmapSender.map(sandbox));
        int base = surfaceY(sandbox, spot[0], spot[1]);
        int laid = 0;
        for (int dz = -10; dz <= 10; dz++) {
            for (int dx = -10; dx <= 10; dx++) {
                sandbox.setBlock(new BlockPos(spot[0] + dx, base, spot[1] + dz),
                        Blocks.LAVA.defaultBlockState(), 3);
                laid++;
            }
        }
        GameTestSupport.logLine("岩浆铺满", "铺了 " + laid + " 格岩浆");
        helper.runAfterDelay(120, () -> {
            try {
                GameTestSupport.check(SimHost.control(server) != null, "岩浆铺满后模拟核心没了，服务端可能已崩");
                List<SimControl.Point> path = new SimControl.ResidentBrain(20, 40, 6, 20, 40, SandboxParams.get().size())
                        .findPath(spot[0] - 6, spot[1], spot[0] + 6, spot[1]);
                GameTestSupport.check(!path.isEmpty(), "岩浆铺满后寻路机制失效（返回空路径）");
                GameTestSupport.logLine("岩浆铺满", "服务端存活，寻路仍可用（" + path.size() + " 点）");
                cleanup(server);
                helper.succeed();
            } catch (AssertionError error) {
                cleanup(server);
                helper.fail("岩浆铺满把服务端搞坏了：" + error.getMessage());
            }
        });
    }

    // ---------------------------------------------------------------- 公共辅助

    /** 检查 x 列 z0..z1 这段棋盘镶边完整：有石砖顶，且从底到顶没有空气/流体缺口。 */
    private static void assertRimIntact(ServerLevel sandbox, int x, int z0, int z1) {
        for (int zz = z0; zz <= z1; zz++) {
            int top = topBrickY(sandbox, x, zz);
            GameTestSupport.check(top > sandbox.getMinBuildHeight(),
                    "棋盘镶边砖没了：x=" + x + ",z=" + zz);
            for (int y = sandbox.getMinBuildHeight(); y <= top; y++) {
                BlockState state = sandbox.getBlockState(new BlockPos(x, y, zz));
                GameTestSupport.check(!state.isAir() && state.getFluidState().isEmpty(),
                        "棋盘镶边被炸出缺口 (" + x + "," + y + "," + zz + ")=" + state);
            }
        }
    }

    /** 炸之前先把镶边每列的砖顶记下来，炸完再逐列比对（只看砖顶会被地形里的旧石砖糊弄过去）。 */
    private static int[] snapshotRimTops(ServerLevel sandbox, int x, int z0, int z1) {
        int[] tops = new int[z1 - z0 + 1];
        for (int zz = z0; zz <= z1; zz++) {
            tops[zz - z0] = topBrickY(sandbox, x, zz);
        }
        return tops;
    }

    /** 炸完后确认镶边砖顶和整列都跟炸之前一样（旧实现炸穿镶边，这里必红）。 */
    private static void assertRimTopsUnchanged(ServerLevel sandbox, int x, int z0, int z1, int[] topsBefore) {
        for (int zz = z0; zz <= z1; zz++) {
            int before = topsBefore[zz - z0];
            int top = topBrickY(sandbox, x, zz);
            GameTestSupport.check(top == before,
                    "棋盘镶边砖顶被炸变了：x=" + x + ",z=" + zz + " " + before + " -> " + top);
            for (int y = sandbox.getMinBuildHeight(); y <= top; y++) {
                BlockState state = sandbox.getBlockState(new BlockPos(x, y, zz));
                GameTestSupport.check(!state.isAir() && state.getFluidState().isEmpty(),
                        "棋盘镶边被炸出缺口 (" + x + "," + y + "," + zz + ")=" + state);
            }
        }
    }

    /**
     * 测试专用：把一批区块钉到 ENTITY_TICKING（原版 setChunkForced 给 31 级票据）。
     * 沙盘按需加载下没票据的区块不 tick 实体，TNT 不会爆炸；产品代码不这么干，只有测试用。
     */
    private static void forceRange(ServerLevel sandbox, int cx0, int cx1, int cz0, int cz1) {
        for (int cx = cx0; cx <= cx1; cx++) {
            for (int cz = cz0; cz <= cz1; cz++) {
                sandbox.setChunkForced(cx, cz, true);
            }
        }
    }

    /** 与 {@link #forceRange} 配对：用完把票据解掉，别给别的用例留存档级区块。 */
    private static void unforceRange(ServerLevel sandbox, int cx0, int cx1, int cz0, int cz1) {
        for (int cx = cx0; cx <= cx1; cx++) {
            for (int cz = cz0; cz <= cz1; cz++) {
                sandbox.setChunkForced(cx, cz, false);
            }
        }
    }

    private static int topBrickY(ServerLevel sandbox, int x, int z) {
        int top = Math.min(sandbox.getMaxBuildHeight() - 1, SandboxParams.SEA_LEVEL + 64);
        for (int y = top; y >= sandbox.getMinBuildHeight(); y--) {
            if (sandbox.getBlockState(new BlockPos(x, y, z)).is(Blocks.STONE_BRICKS)) {
                return y;
            }
        }
        return sandbox.getMinBuildHeight() - 1;
    }

    /**
     * 数棋盘外扫描带里「泄漏的方块」。
     *
     * <p>郁酱 2026-12-25 拍板「B 改底线规矩，外海变真水方块」后，棋盘外海洋环带是合法的原版水方块，
     * 所以 {@code ignoreRingOcean} 为真时跳过环带内的原版水与最底一层基岩：判据断言的仍然是
     * 「除环带水体外，棋盘外没有任何泄漏」，岩浆、施工方块这些不该有的东西照样计入。
     */
    private static int countNonAir(ServerLevel sandbox, int x0, int x1, int y0, int y1, int z0, int z1,
                                   boolean ignoreRingOcean) {
        int count = 0;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int x = x0; x <= x1; x++) {
            for (int z = z0; z <= z1; z++) {
                for (int y = y0; y <= y1; y++) {
                    BlockState st = sandbox.getBlockState(pos.set(x, y, z));
                    if (ignoreRingOcean
                            && SandboxChunkGenerator.inOceanBand(x, z)
                            && (st.is(Blocks.WATER) || st.is(Blocks.BEDROCK))) {
                        continue;
                    }
                    if (!st.isAir()) {
                        count++;
                    }
                }
            }
        }
        return count;
    }

    private static int countFluids(ServerLevel sandbox, int x0, int x1, int y0, int y1, int z0, int z1) {
        int count = 0;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int x = x0; x <= x1; x++) {
            for (int z = z0; z <= z1; z++) {
                for (int y = y0; y <= y1; y++) {
                    if (!sandbox.getBlockState(pos.set(x, y, z)).getFluidState().isEmpty()) {
                        count++;
                    }
                }
            }
        }
        return count;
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

    private static int[] drySpot(ServerLevel sandbox, SandboxHeightmap map) {
        return drySpotAway(sandbox, map, 0, 0, 0);
    }

    /** 找一块干的实心陆地；给 avoid 坐标和最小距离时避开那一带（别落进城里）。 */
    private static int[] drySpotAway(ServerLevel sandbox, SandboxHeightmap map,
                                     int avoidX, int avoidZ, int minDistance) {
        int size = SandboxParams.get().size();
        int minTop = GodTools.minSurfaceY();
        int maxTop = GodTools.maxSurfaceY();
        int margin = 6;
        for (int z = margin; z < size - margin; z += SPOT_STEP) {
            for (int x = margin; x < size - margin; x += SPOT_STEP) {
                if (minDistance > 0) {
                    int dx = x - avoidX;
                    int dz = z - avoidZ;
                    if (dx * dx + dz * dz < minDistance * minDistance) {
                        continue;
                    }
                }
                int base = map.topSolidAt(x, z);
                if (base < minTop + 12 || base > maxTop - 12) continue;
                if (solidDry(sandbox, x, z, base)) return new int[] {x, z};
            }
        }
        throw new AssertionError("找不到一块干的实心陆地，size=" + size);
    }

    private static boolean solidDry(ServerLevel sandbox, int x, int z, int base) {
        BlockState state = sandbox.getBlockState(new BlockPos(x, base, z));
        return state.isSolid() && !state.liquid() && sandbox.getBlockState(new BlockPos(x, base + 1, z)).isAir();
    }
}
