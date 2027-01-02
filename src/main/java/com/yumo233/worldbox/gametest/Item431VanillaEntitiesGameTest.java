package com.yumo233.worldbox.gametest;

import java.util.List;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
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

/** 原版敌对生物只经在场实体接敌。 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class Item431VanillaEntitiesGameTest {

    private static final int SPOT_STEP = 8;

    /** 强载凋零与名册居民所在区块，确认离开近景的居民不会凭空死亡。 */
    @GameTest(template = "empty", timeoutTicks = 2000, batch = "item430_wither")
    public static void wither_cannot_kill_residents_without_bodies(GameTestHelper helper) {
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
        GameTestSupport.check(!pins.isEmpty(), "缺少用于验证的名册居民");
        SimControl.ResidentPin pin = pins.getFirst();
        var person = sim.resident(pin.residentId());
        ChunkPos[] forcedChunks = forcePinChunks(sandbox, pin);
        var wither = EntityType.WITHER.create(sandbox);
        GameTestSupport.check(wither != null, "凋零创建失败");
        wither.setNoAi(true);
        wither.setNoGravity(true);
        wither.setPos(pin.x(), surfaceY(sandbox, pin.x(), pin.z()) + 2, pin.z());
        GameTestSupport.check(sandbox.addFreshEntity(wither), "凋零进场失败");
        // 高空玩家使原版实体区块运行，但不进入居民真身观察范围。
        var watcher = new net.neoforged.neoforge.common.util.FakePlayer(sandbox,
                new com.mojang.authlib.GameProfile(java.util.UUID.randomUUID(), "WitherWatch"));
        watcher.setGameMode(net.minecraft.world.level.GameType.CREATIVE);
        watcher.setNoGravity(true);
        watcher.moveTo(pin.x(), SandboxParams.get().seaLevel() + 280.0, pin.z(), 0, 0);
        sandbox.addNewPlayer(watcher);

        helper.runAfterDelay(600, () -> {
            try {
                helper.assertTrue(!SandboxParams.get().nearEntities(watcher.getEyeY()), "高空观察者不能激活居民");
                helper.assertTrue(wither.isAlive() && wither.tickCount > 0, "凋零没有在原地真实推进，存活=" + wither.isAlive()
                        + " 年龄=" + wither.tickCount + " 激活=" + sandbox.isPositionEntityTicking(wither.blockPosition())
                        + " 区段=" + sandbox.isNaturalSpawningAllowed(wither.blockPosition()));
                GameTestSupport.check(sim.nearby().residentEntityId(pin.residentId()) == 0, "场景错误生成了居民真身");
                GameTestSupport.check(sim.resident(pin.residentId()) == person && sim.residentCount() == before,
                        "在附近加载凋零不能移除没有真身的名册居民");
            } finally {
                wither.discard();
                sandbox.removePlayerImmediately(watcher, net.minecraft.world.entity.Entity.RemovalReason.DISCARDED);
                unforceChunks(sandbox, forcedChunks);
                cleanup(server);
            }
            helper.succeed();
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
     * 先加载附近地形，再由高空观察者保持原版凋零运行，居民名册保持远景。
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
                sandbox.getChunk(chunk.x, chunk.z);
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
