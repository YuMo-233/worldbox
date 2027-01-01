package com.yumo233.worldbox.entity;

import java.util.List;

import com.yumo233.worldbox.build.MineBlueprint;
import com.yumo233.worldbox.build.MineWorks;
import com.yumo233.worldbox.sandbox.SandboxLevels;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sim.CivicFood;
import com.yumo233.worldbox.sim.CivicJob.Kind;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.sim.internal.SandboxSim;
import com.yumo233.worldbox.worldgen.NaturalOreRegrowth;
import com.yumo233.worldbox.worldgen.SandboxChunkGenerator;
import com.yumo233.worldbox.worldgen.SandboxSurfaceOres;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("trial_mine_works")
@PrefixGameTestTemplate(false)
public final class RemoteMineWorksGameTest {
    private static final int CENTER = 256;
    private static final long SEED = 44620261210L;
    private static final List<Direction> ENTRANCES = List.of(
            Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST);

    private record Site(BlockPos city, List<BlockPos> vein) {
        BlockPos ore() { return vein.getFirst(); }
    }

    // 独立批次，避免与需要保留镜头和居民真身的矿场用例同时重建沙盘。
    @GameTest(template = "empty", batch = "trial_remote_mine_works", timeoutTicks = 160)
    public static void remote_mine_waits_for_stock_and_resumes_after_pause(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var previousParams = SandboxParams.get();
        var previousLevel = SandboxLevels.level(server);
        long previousSeed = previousLevel == null ? 0L : previousLevel.getSeed();
        var clock = server.getWorldData().overworldData();
        long start = clock.getGameTime();
        try {
            SandboxParams.set(new SandboxParams(CENTER + 256));
            var rebuilt = SandboxLevels.rebuild(server, SEED);
            helper.assertTrue(rebuilt.ok(), rebuilt.message());
            ServerLevel level = SandboxLevels.level(server);
            Site site = findSite(level);
            prepareGround(level, site);

            SandboxSim sim = SimHost.startEmpty(server);
            sim.setTrialFrontier(true);
            sim.setSpeed(1);
            // 推进真实施工入口和两个时钟，隔离日结和其他会改库存的民生工单。
            Runnable tick = () -> {
                clock.setGameTime(clock.getGameTime() + 1);
                sim.pollAdvance();
                MineWorks.tick(level, sim);
            };
            testConstruction(helper, level, sim, site, tick);
        } finally {
            clock.setGameTime(start);
            SimHost.reset(server);
            SandboxParams.set(previousParams);
            SandboxLevels.rebuild(server, previousSeed);
        }
        helper.succeed();
    }

    private static void testConstruction(GameTestHelper helper, ServerLevel level, SandboxSim sim, Site site,
                                         Runnable tick) {
        int owner = sim.foundPolity("远景矿区测试国", 0xff336699);
        int cityId = sim.foundCityForce(owner, site.city().getX(), site.city().getZ(), 20, "远景矿边城");
        var city = sim.city(cityId);
        city.wood = 0;
        city.stone = 0;
        city.food = 4 * CivicFood.dailyNeed(city);
        var residents = sim.residentsOf(cityId);

        var ore = site.ore();
        helper.assertTrue(level.players().isEmpty() && ResidentEntityService.residentsIn(level).isEmpty(),
                "本例必须在没有镜头和居民真身的沙盘中施工。");
        var order = MineWorks.request(level, sim, city, ore.getX(), ore.getZ());
        helper.assertTrue(order.accepted() && sim.civic().sites.mines().size() == 1, order.message());
        var mine = sim.civic().sites.mines().iterator().next();
        helper.assertTrue(mine.x == ore.getX() && mine.z == ore.getZ() && mine.cityId == cityId && mine.owner == owner,
                "缺料时也应保留原露头和出发城的矿场登记。");
        var blueprint = MineBlueprint.blocks(mine.baseX, mine.baseY, mine.baseZ, mine.turn);
        var positions = List.copyOf(blueprint.keySet());
        var untouched = positions.stream().map(level::getBlockState).toList();
        helper.assertTrue(positions.stream().noneMatch(pos -> site.vein().stream().anyMatch(block ->
                        pos.getX() == block.getX() && pos.getZ() == block.getZ())),
                "勘察选出的工棚不得占用天然矿脉的地面列。");

        for (int i = 0; i < 45; i++) tick.run();
        helper.assertTrue(!mine.paid && !mine.complete && mine.progress == 0 && city.wood == 0 && city.stone == 0
                        && sim.civic().jobs().stream().filter(job -> job.cityId == cityId && job.automatic
                                && job.active() && job.kind == Kind.WOOD).count() == 1
                        && sim.civic().jobs().stream().filter(job -> job.cityId == cityId && job.automatic
                                && job.active() && job.kind == Kind.STONE).count() == 1,
                "缺料应各登记一项自动补料单，矿场未扣料、未开工。" + mine.issue);
        helper.assertTrue(residents.stream().noneMatch(person -> MineLabour.reserved(sim, person.id))
                        && untouched.equals(positions.stream().map(level::getBlockState).toList()),
                "等料期间不占居民，也不改现场方块。");

        // 设置到仓后的库存，只让施工系统消费它，保留两份余料来识别重复扣款。
        city.wood = MineWorks.WOOD_COST + 2;
        for (int i = 0; i < 25; i++) tick.run();
        helper.assertTrue(mine.progress == 0 && !mine.paid && city.wood == MineWorks.WOOD_COST + 2
                        && untouched.equals(positions.stream().map(level::getBlockState).toList()),
                "只补木材、石料仍不足时不得开工或提前扣木。" + mine.issue);
        city.stone = MineWorks.STONE_COST + 2;
        for (int i = 0; i < 320 && mine.progress == 0; i++) tick.run();
        var entrance = new BlockPos(mine.baseX, mine.baseY, mine.baseZ).relative(ENTRANCES.get(mine.turn), 3).above();
        helper.assertTrue(mine.progress == 1 && mine.paid && !mine.complete && city.wood == 2 && city.stone == 2
                        && level.getBlockState(positions.getFirst()).equals(blueprint.get(positions.getFirst())),
                "补齐后首格施工应写入方块并一次结清料款。进度=" + mine.progress + " " + mine.issue);
        helper.assertTrue(residents.stream().anyMatch(person -> MineLabour.reserved(sim, person.id)
                        && sim.nearby().residentX(city, person) == entrance.getX() + 0.5
                        && sim.nearby().residentFeet(person) == entrance.getY()
                        && sim.nearby().residentZ(city, person) == entrance.getZ() + 0.5
                        && sim.nearby().residentEntityId(person.id) == 0),
                "首格落地前应有名册里的远景居民走到工棚入口。");

        var partial = positions.stream().map(level::getBlockState).toList();
        sim.setSpeed(0);
        for (int i = 0; i < 40; i++) tick.run();
        helper.assertTrue(mine.progress == 1 && mine.paid && city.wood == 2 && city.stone == 2
                        && residents.stream().noneMatch(person -> MineLabour.reserved(sim, person.id))
                        && partial.equals(positions.stream().map(level::getBlockState).toList()),
                "暂停须释放远景施工居民，并保留已付料款和已建方块。");

        sim.setSpeed(1);
        for (int i = 0; i < 900 && !mine.complete; i++) tick.run();
        helper.assertTrue(mine.complete && mine.progress == positions.size() && city.wood == 2 && city.stone == 2
                        && blueprint.entrySet().stream().allMatch(e -> level.getBlockState(e.getKey()).equals(e.getValue()))
                        && residents.stream().noneMatch(person -> MineLabour.reserved(sim, person.id))
                        && ResidentEntityService.residentsIn(level).isEmpty(),
                "复速应由远景居民接着建完，结清一次料款并释放施工人手。进度=" + mine.progress + " " + mine.issue);
        helper.assertTrue(HarvestSite.standable(level, entrance)
                        && HarvestSite.standable(level, entrance.relative(ENTRANCES.get(mine.turn).getOpposite()))
                        && site.vein().stream().allMatch(block -> level.getBlockState(block).is(Blocks.IRON_ORE)),
                "完工后入口仍可步行，工棚施工也不采走天然矿。");
    }

    private static Site findSite(ServerLevel level) {
        var terrain = ((SandboxChunkGenerator) level.getChunkSource().getGenerator()).boardTerrain();
        for (int cx = (CENTER - 64) >> 4; cx <= (CENTER + 64) >> 4; cx++) {
            for (int cz = (CENTER - 64) >> 4; cz <= (CENTER + 64) >> 4; cz++) {
                var candidate = SandboxSurfaceOres.candidateInChunk(terrain, cx, cz);
                if (candidate.isEmpty() || candidate.get().ore() != SandboxSurfaceOres.Ore.IRON) continue;
                level.getChunk(cx, cz);
                var natural = NaturalOreRegrowth.veinInLoadedChunk(level, cx, cz);
                if (natural.isEmpty()) continue;
                var vein = natural.get().blocks().stream().map(p -> new BlockPos(p.x(), p.y(), p.z())).toList();
                if (vein.isEmpty() || vein.stream().anyMatch(p -> !level.getBlockState(p).is(Blocks.IRON_ORE))) continue;
                var ore = vein.getFirst();
                for (int distance = 24; distance <= 32; distance++) {
                    var city = ore.west(distance).above();
                    if (Math.abs(terrain.topSolidAt(city.getX(), city.getZ()) - ore.getY()) <= 1) {
                        return new Site(city, vein);
                    }
                }
            }
        }
        throw new AssertionError("固定种子在棋盘中心附近应可找到能连接出发城的天然铁矿。");
    }

    private static void prepareGround(ServerLevel level, Site site) {
        var ore = site.ore();
        int minX = site.city().getX() - 8;
        int maxX = ore.getX() + 16;
        int minZ = ore.getZ() - 16;
        int maxZ = ore.getZ() + 16;
        for (int cx = (minX >> 4) - 1; cx <= (maxX >> 4) + 1; cx++) {
            for (int cz = (minZ >> 4) - 1; cz <= (maxZ >> 4) + 1; cz++) level.getChunk(cx, cz);
        }
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                var floor = new BlockPos(x, ore.getY(), z);
                for (var block : site.vein()) {
                    if (block.getX() == x && block.getZ() == z) {
                        floor = block;
                        break;
                    }
                }
                int top = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
                if (!site.vein().contains(floor)) level.setBlockAndUpdate(floor, Blocks.STONE.defaultBlockState());
                for (int y = top - 1; y > floor.getY(); y--) {
                    level.setBlockAndUpdate(new BlockPos(x, y, z), Blocks.AIR.defaultBlockState());
                }
            }
        }
    }
}
