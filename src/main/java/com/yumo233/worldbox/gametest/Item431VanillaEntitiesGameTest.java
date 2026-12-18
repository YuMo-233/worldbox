package com.yumo233.worldbox.gametest;

import java.util.List;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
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
import com.yumo233.worldbox.sandbox.SandboxHeightmap;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;

/**
 * Item 431 原版实体接入（凋零 / 末影龙）：从 Item 430 复现测试带过来的判据。
 *
 * <p>判据原文不改松：凋零在居民旁跑 200 tick，名册人数必须掉；召唤末影龙后服务端必须活着。</p>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class Item431VanillaEntitiesGameTest {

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
        ChunkPos[] forcedChunks = forcePinChunks(sandbox, pin);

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
            } finally {
                unforceChunks(sandbox, forcedChunks);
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

    /**
     * 沙盘 GameTest 没有玩家：召唤出来的凋零一旦离开召唤它的那一小段区块，
     * 原版区块流式加载会把它从 {@code getAllEntities} 里摘掉，服务根本看不到它。
     * 这里把凋零落点周围 3×3 区块强载住，等价于「玩家站在城边旁观」；
     * 判据一个字不动，只把测试环境摆到跟实战一致。
     */
    private static ChunkPos[] forcePinChunks(ServerLevel sandbox, SimControl.ResidentPin pin) {
        int centerX = Math.floorDiv((int) Math.floor(pin.x()), 16);
        int centerZ = Math.floorDiv((int) Math.floor(pin.z()), 16);
        ChunkPos[] chunks = new ChunkPos[9];
        int index = 0;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                ChunkPos chunk = new ChunkPos(centerX + dx, centerZ + dz);
                sandbox.setChunkForced(chunk.x, chunk.z, true);
                chunks[index++] = chunk;
            }
        }
        return chunks;
    }

    private static void unforceChunks(ServerLevel sandbox, ChunkPos[] chunks) {
        for (ChunkPos chunk : chunks) {
            sandbox.setChunkForced(chunk.x, chunk.z, false);
        }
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
}
