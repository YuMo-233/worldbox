package com.yumo233.worldbox.sim;

import java.util.Optional;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.entity.MineOrder;
import com.yumo233.worldbox.far.HeightmapTerrainSource;
import com.yumo233.worldbox.sandbox.SandboxLevels;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sim.internal.SandboxSim;
import com.yumo233.worldbox.worldgen.NaturalOreRegrowth;
import com.yumo233.worldbox.worldgen.SandboxChunkGenerator;
import com.yumo233.worldbox.worldgen.SandboxSurfaceOres;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public final class MineOrderGameTest {
    @GameTest(template = "empty", batch = "mine_order", timeoutTicks = 900)
    public static void mine_order_deploys_then_garrisons_real_ore(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var previous = SandboxParams.get();
        int center = 256;
        int size = center + 256;
        long seed = 44620261210L;
        SandboxParams.set(new SandboxParams(size));
        try {
            var rebuilt = SandboxLevels.rebuild(server, seed);
            helper.assertTrue(rebuilt.ok(), rebuilt.message());
            ServerLevel level = SandboxLevels.level(server);
            var map = new HeightmapTerrainSource(level).buildHeightmap(size, SandboxParams.SEA_LEVEL);
            var terrain = new HeightmapTerrain(map);
            BlockPos capital = findCityByOre(level, terrain, center).orElseThrow();
            var sim = new SandboxSim(seed, size, terrain);
            sim.setMarchSpeed(8);
            int polity = sim.foundPolity("矿区测试国", 0xff336699);
            int cityId = sim.foundCityForce(polity, capital.getX(), capital.getZ(), 80, "矿边城");
            City city = sim.city(cityId);
            sim.setCityPolicy(cityId, CityPolicy.DEFEND);
            int guards = city.troops;
            int minerals = city.coal + city.iron + city.diamond;
            var reserve = sim.createMission(polity, Mission.Type.GARRISON_FLOOR, cityId, 0, 0, guards);
            try {
                MineOrder.run(level, sim, city);
                throw new AssertionError("守军需要全数留城时不能派队");
            } catch (IllegalArgumentException blocked) {
                helper.assertTrue(blocked.getMessage().contains("需保留守军")
                        && sim.armies().isEmpty() && city.troops == guards, blocked.getMessage());
            }
            sim.cancelMission(polity, reserve.id());

            String accepted = MineOrder.run(level, sim, city);
            helper.assertTrue(sim.armies().size() == 1, "守城城策也应派出真实驻守队");
            Army army = sim.armies().iterator().next();
            FieldOrder order = army.fieldOrder;
            helper.assertTrue(order.state() == FieldOrder.State.OUTBOUND && city.troops == guards - 1
                    && army.x == city.x && army.z == city.z && accepted.contains("派出"), accepted);
            helper.assertTrue(MineOrder.run(level, sim, city).contains("正在前往") && sim.armies().size() == 1,
                    "重复下令应查询同一支行军小队");
            BlockPos ore = new BlockPos(order.targetX(), map.topSolidAt(order.targetX(), order.targetZ()), order.targetZ());
            var block = level.getBlockState(ore);
            helper.assertTrue(block.is(Blocks.COAL_ORE) || block.is(Blocks.IRON_ORE) || block.is(Blocks.DIAMOND_ORE),
                    "驻守目标必须有实际的地表矿石");

            for (int day = 0; day < 40 && army.fieldOrder.state() == FieldOrder.State.OUTBOUND; day++) sim.tick();
            String report = MineOrder.run(level, sim, city);
            helper.assertTrue(army.fieldOrder.state() == FieldOrder.State.GARRISONED && !army.marching
                    && army.x == ore.getX() && army.z == ore.getZ() && army.strength == 1, report);
            helper.assertTrue(report.contains("已抵达并驻守") && report.contains("#" + army.id) && sim.armies().size() == 1,
                    "占矿回执应与同一支真实驻守队吻合：" + report);
            helper.assertTrue(level.getBlockState(ore) == block && city.coal + city.iron + city.diamond == minerals,
                    "单纯下令占矿不会改变矿石方块或凭空入库");
        } finally {
            SandboxParams.set(previous);
            SandboxLevels.rebuild(server, server.getWorldData().worldGenOptions().seed());
        }
        helper.succeed();
    }

    private static Optional<BlockPos> findCityByOre(ServerLevel level, SimTerrain terrain, int center) {
        var generator = (SandboxChunkGenerator) level.getChunkSource().getGenerator();
        for (int cx = (center - 64) >> 4; cx <= (center + 64) >> 4; cx++) {
            for (int cz = (center - 64) >> 4; cz <= (center + 64) >> 4; cz++) {
                if (SandboxSurfaceOres.candidateInChunk(generator.boardTerrain(), cx, cz).isEmpty()) continue;
                level.getChunk(cx, cz);
                var generated = NaturalOreRegrowth.veinInLoadedChunk(level, cx, cz);
                if (generated.isEmpty()) continue;
                var vein = generated.get();
                for (var site : vein.blocks()) {
                    BlockPos ore = new BlockPos(site.x(), site.y(), site.z());
                    BlockPos capital = ore.west(2);
                    if (vein.blocks().stream().anyMatch(pos -> pos.x() == capital.getX() && pos.z() == capital.getZ())) continue;
                    if (terrain.isSettleable(site.x(), site.z()) && terrain.isSettleable(site.x() - 1, site.z())
                            && terrain.isSettleable(capital.getX(), capital.getZ())
                            && level.getBlockState(ore.above()).isAir() && level.getBlockState(ore.above(2)).isAir()) {
                        return Optional.of(capital);
                    }
                }
            }
        }
        return Optional.empty();
    }
}
