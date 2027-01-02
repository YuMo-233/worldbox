package com.yumo233.worldbox.game;

import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.build.CityLayout;
import com.yumo233.worldbox.build.CityPlots;
import com.yumo233.worldbox.gametest.SandboxLevelFixture;
import com.yumo233.worldbox.sandbox.SandboxLevels;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.sim.SimStateRecord.ColonyExpeditionRecord;
import com.yumo233.worldbox.sim.SimStateRecord.VoyagePoint;
import com.yumo233.worldbox.sim.internal.CoastalGameTestSteps;
import com.yumo233.worldbox.sim.internal.SandboxSim;
import com.yumo233.worldbox.worldgen.SandboxBoardTerrain;
import com.yumo233.worldbox.worldgen.SandboxChunkGenerator;
import java.util.LinkedHashSet;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("living_coast")
@PrefixGameTestTemplate(false)
public final class LivingCoastGameTest {
    private static final long SEED = 20261206L;
    private static final int SIZE = 512;
    private static final int SEA = SandboxParams.SEA_LEVEL;
    private static final int CITY_SPACING = 76;
    private static final BlockPos HOME = new BlockPos(SIZE / 2 - 37, 0, SIZE / 2 + 6);
    // 固定种子下，母城正南 76 格仍是水，向东 3 格才是可步行的对岸。
    private static final BlockPos LANDING = new BlockPos(HOME.getX() + 3, 0, HOME.getZ() + CITY_SPACING);
    private static final int POPULATION = 80;
    private static final int WOOD = 100;
    private static final int FOOD = 1000;

    @GameTest(template = "empty", batch = "living_coast", timeoutTicks = 2400)
    public static void built_dock_launches_and_blocked_landing_sends_voyage_home(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var previous = SandboxParams.get();
        SandboxParams.set(new SandboxParams(SIZE));
        CityBuilder.setPersistenceEnabled(false);
        try {
            var rebuilt = SandboxLevels.rebuild(server, SEED);
            helper.assertTrue(rebuilt.ok(), "固定海岸棋盘应能生成：" + rebuilt.message());
            var level = SandboxLevelFixture.get(server);
            var terrain = ((SandboxChunkGenerator) level.getChunkSource().getGenerator()).boardTerrain();
            var sim = SimHost.detachedSandbox(level, SEED, SIZE, SEA);
            sim.setSettleMinDistance(CITY_SPACING);
            sim.setMarchSpeed(1);
            var frontier = new FrontierSession();
            frontier.open(server, sim);
            int polity = sim.foundPolity("西岸测试", 0xff228844);
            var city = sim.city(sim.foundCityForce(polity, HOME.getX(), HOME.getZ(), POPULATION, "启航城"));
            sim.bindPlayerPolity("living-coast", polity);
            sim.syncResidentDuties();
            city.wood = city.stone = 1000;
            CityBuilder.resetTracking(server);
            CityBuilder.forceActive(server, true);
            CityBuilder.tick(server, level, sim);
            var plan = CityBuilder.planOf(server, city.id);
            helper.assertTrue(plan != null, "建造器应为母城生成施工规划");
            loadConstructionChunks(level, plan);
            CityBuilder.flush(server, 256);
            helper.assertTrue(CityBuilder.constructionStage(server, city.id) == null,
                    "勘察前应铺完真实码头所在的母城工程");
            assertVoyage(helper, level, terrain, sim, city, plan, LANDING);
            frontier.close(sim);
            helper.succeed();
        } finally {
            CityBuilder.clearAll(server);
            CityBuilder.forceActive(server, false);
            CityBuilder.setPersistenceEnabled(true);
            SandboxParams.set(previous);
        }
    }

    private static void loadConstructionChunks(ServerLevel level, CityLayout.Plan plan) {
        var chunks = new LinkedHashSet<ChunkPos>();
        for (long block : plan.blocks().keySet()) {
            int x = BlockPos.getX(block) >> 4;
            int z = BlockPos.getZ(block) >> 4;
            chunks.add(new ChunkPos(x, z));
            for (Direction side : Direction.Plane.HORIZONTAL) {
                chunks.add(new ChunkPos(x + side.getStepX(), z + side.getStepZ()));
            }
        }
        // 建造器落块时要求施工区块及四邻都已加载。
        for (ChunkPos chunk : chunks) level.getChunk(chunk.x, chunk.z);
    }

    private static void assertVoyage(GameTestHelper helper, ServerLevel level, SandboxBoardTerrain terrain,
                                     SandboxSim sim, City city, CityLayout.Plan plan, BlockPos landing) {
        city.wood = WOOD;
        city.food = FOOD;
        int polity = city.polityId;
        var survey = sim.surveyColonySite(polity, landing.getX(), landing.getZ());
        if (survey.candidates().isEmpty()) {
            throw new AssertionError("母城（" + city.x + "，" + city.z + "）至对岸 " + landing.toShortString()
                    + " 应可勘察。码头规划 " + plan.annexes() + "。" + survey.reason()
                    + "。" + CoastalGameTestSteps.voyageDiagnosis(sim, city, landing.getX(), landing.getZ())
                    + "。" + dockDiagnosis(level, sim, city, plan));
        }
        var candidate = survey.candidates().getFirst();
        helper.assertTrue(candidate.bySea(), "抵达对岸需要走跨水航线");
        var surveyedRoute = candidate.route();
        var route = surveyedRoute.subList(1, surveyedRoute.size());
        int firstWater = 0;
        while (firstWater < route.size() && !wet(terrain, route.get(firstWater).x(), route.get(firstWater).z())) {
            firstWater++;
        }
        helper.assertTrue(firstWater > 0 && firstWater + 2 < route.size(), "航线应先步行至岸，再进入水道");
        var shore = route.get(firstWater - 1);
        var water = route.get(firstWater);
        var dock = plan.annexes().stream().filter(annex -> annex.kind() == CityPlots.AnnexKind.DOCK
                && annex.minX() + annex.size() / 2 == shore.x()
                && annex.minZ() + annex.size() / 2 == shore.z()).findFirst()
                .orElseThrow(() -> new AssertionError("航线登船点应对应建造器的码头"));
        int dx = water.x() - shore.x();
        int dz = water.z() - shore.z();
        var tip = new BlockPos(shore.x() + 4 * dx, dock.floorY(), shore.z() + 4 * dz);
        var slab = level.getBlockState(tip);
        helper.assertTrue(slab.is(Blocks.OAK_SLAB), "世界内应有真正落地的栈桥末端");
        try {
            level.setBlock(tip, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            assertRefused(helper, sim, city, landing, WOOD, "栈桥末端缺失");
        } finally {
            level.setBlock(tip, slab, Block.UPDATE_CLIENTS);
        }

        int hullTimber = Math.ceilDiv(candidate.migrants() + candidate.escort(), 12) * 8;
        city.wood = hullTimber - 1;
        assertRefused(helper, sim, city, landing, hullTimber - 1, "船材少一格");
        city.wood = WOOD;
        var order = sim.orderExactColony(polity, city.id, landing.getX(), landing.getZ());
        helper.assertTrue(order.success(), "完整码头且有船材时应出航：" + order.reason());
        int id = order.armyId();
        helper.assertTrue(city.wood == WOOD - hullTimber && city.food == FOOD - order.food()
                && candidate.food() == order.food() && city.population == POPULATION - order.population(),
                "出航应按船只容量扣木料，并从母城划出随行粮和人口");
        List<VoyagePoint> voyage = sim.currentState().colonyVoyages.get(id);
        helper.assertTrue(voyage != null
                && voyage.equals(route.stream().map(point -> new VoyagePoint(point.x(), point.z())).toList()),
                "派遣后的航迹应与勘察结果相同");
        var passengers = expedition(sim, id).residents();
        for (int step = 0; step < firstWater + 3; step++) CoastalGameTestSteps.march(sim);
        var thirdWater = voyage.get(firstWater + 2);
        var army = sim.army(id);
        helper.assertTrue(army != null && army.x == thirdWater.x() && army.z == thirdWater.z()
                && wet(terrain, army.x, army.z) && expedition(sim, id).food() == order.food() - 3,
                "队伍应实际从码头驶入水道，前三格水路各用一份航粮");

        int x = landing.getX();
        int z = landing.getZ();
        level.getChunk(x >> 4, z >> 4);
        var obstruction = new BlockPos(x, terrain.topSolidAt(x, z) + 6, z);
        var before = level.getBlockState(obstruction);
        try {
            level.setBlock(obstruction, Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
            sim.refreshTerrainColumn(x, z, level.getHeight(Heightmap.Types.OCEAN_FLOOR, x, z) - 1);
            helper.assertTrue(!sim.isSettleable(x, z), "抬高对岸落点应使坡度超出通行条件");
            CoastalGameTestSteps.march(sim);
            var secondWater = voyage.get(firstWater + 1);
            helper.assertTrue(expedition(sim, id).returning() && army.x == secondWater.x() && army.z == secondWater.z(),
                    "落点失去通行条件时，水上队伍应立刻沿原航迹转头");
            for (int step = 0; step < voyage.size() && sim.army(id) != null; step++) CoastalGameTestSteps.march(sim);
        } finally {
            level.setBlock(obstruction, before, Block.UPDATE_CLIENTS);
            sim.refreshTerrainColumn(x, z, terrain.topSolidAt(x, z));
        }
        helper.assertTrue(sim.army(id) == null && sim.cities().size() == 1 && city.population == POPULATION
                && passengers.stream().allMatch(passenger -> sim.resident(passenger.id()).cityId == city.id),
                "返程后原队员应回到母城，且对岸无新城");
        helper.assertTrue(city.wood == WOOD - hullTimber && city.food == FOOD - 5,
                "已造的船仍消耗木料，只归还折返后尚未吃掉的航粮");
    }

    private static String dockDiagnosis(ServerLevel level, SandboxSim sim, City city, CityLayout.Plan plan) {
        var trace = new StringBuilder();
        for (var dock : plan.annexes()) {
            if (dock.kind() != CityPlots.AnnexKind.DOCK) continue;
            var shore = new BlockPos(dock.minX() + dock.size() / 2, dock.floorY(), dock.minZ() + dock.size() / 2);
            trace.append(" 码头 ").append(shore.toShortString()).append(" 岸上可走=")
                    .append(sim.isSettleable(shore.getX(), shore.getZ()));
            for (Direction side : Direction.Plane.HORIZONTAL) {
                var water = shore.relative(side);
                trace.append(' ').append(side).append(" 实桥认可=").append(BuiltHarbors.usable(level, city.id,
                        shore.getX(), shore.getZ(), water.getX(), water.getZ())).append(" 规划/方块=");
                for (int step = 0; step <= 4; step++) {
                    var block = shore.relative(side, step);
                    var expected = plan.at(block.getX(), block.getY(), block.getZ());
                    var chunk = level.getChunkSource().getChunkNow(block.getX() >> 4, block.getZ() >> 4);
                    trace.append(' ').append(expected == null ? "无" : expected.getBlock().getDescriptionId())
                            .append('/').append(chunk == null ? "未加载" : chunk.getBlockState(block).getBlock().getDescriptionId());
                }
            }
        }
        return trace.toString();
    }

    private static void assertRefused(GameTestHelper helper, SandboxSim sim, City city, BlockPos landing,
                                      int expectedWood, String reason) {
        var result = sim.orderExactColony(city.polityId, city.id, landing.getX(), landing.getZ());
        helper.assertTrue(!result.success() && sim.armies().isEmpty() && city.wood == expectedWood
                && city.food == FOOD && city.population == POPULATION, reason + "时应拒绝出航且不动库存或人口");
    }

    private static ColonyExpeditionRecord expedition(SandboxSim sim, int armyId) {
        return sim.currentState().colonyExpeditions.stream().filter(entry -> entry.armyId() == armyId)
                .findFirst().orElseThrow(() -> new AssertionError("未找到在途开拓队 " + armyId));
    }

    private static boolean wet(SandboxBoardTerrain terrain, int x, int z) {
        return terrain.topSolidAt(x, z) < SEA;
    }
}
