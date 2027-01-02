package com.yumo233.worldbox.entity;

import java.util.List;
import java.util.UUID;
import java.util.function.BooleanSupplier;

import com.mojang.authlib.GameProfile;
import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.build.MineBlueprint;
import com.yumo233.worldbox.build.MineWorks;
import com.yumo233.worldbox.far.SandboxHeightmapFactory;
import com.yumo233.worldbox.sandbox.SandboxLevels;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sandbox.TerrainPalette;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CivicFood;
import com.yumo233.worldbox.sim.CivicJob;
import com.yumo233.worldbox.sim.CivicJob.Kind;
import com.yumo233.worldbox.sim.CivicJob.Stage;
import com.yumo233.worldbox.sim.CivicSites.Mine;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.ResidentJob;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.sim.internal.SandboxSim;
import com.yumo233.worldbox.worldgen.NaturalOreRegrowth;
import com.yumo233.worldbox.worldgen.SandboxChunkGenerator;
import com.yumo233.worldbox.worldgen.SandboxSurfaceOres;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.levelgen.Heightmap;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("trial_mine_works")
@PrefixGameTestTemplate(false)
public final class CivicMineWorksGameTest {
    private static final int CENTER = 256;
    private static final long SEED = 44620261210L;
    private static final int INITIAL_WOOD = 12;
    private static final int INITIAL_STONE = 12;
    private static final int WOOD_COST = 4;
    private static final int STONE_COST = 3;

    private record Fixture(List<BlockPos> vein, BlockPos hearth) {}

    private CivicMineWorksGameTest() {}

    @GameTest(template = "empty", batch = "trial_mine_works", timeoutTicks = 160)
    public static void native_vein_gets_a_worked_mine_and_one_verified_delivery(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var previous = SandboxParams.get();
        long previousSeed = SandboxLevels.builtSeed(server);
        Runnable cleanup = () -> {
            ConstructionCrew.reset(server);
            SimHost.reset(server);
            SandboxParams.set(previous);
            var restored = SandboxLevels.rebuild(server, previousSeed);
            helper.assertTrue(restored.ok(), restored.message());
        };
        boolean scheduled = false;
        try {
            CityBuilder.forceActive(server, false);
            SimHost.reset(server);
            SandboxParams.set(new SandboxParams(CENTER + 256));
            var rebuilt = SandboxLevels.rebuild(server, SEED);
            helper.assertTrue(rebuilt.ok(), rebuilt.message());
            var level = SandboxLevels.level(server);
            checkHeightmapSizes(helper, level);
            Fixture fixture = findFixture(level);
            prepareGround(level, fixture.hearth(), fixture.vein().getFirst(), fixture.vein());
            awaitTicking(helper, level, fixture.hearth(), fixture.vein(), cleanup, 120);
            scheduled = true;
        } finally {
            if (!scheduled) cleanup.run();
        }
    }

    private static void checkHeightmapSizes(GameTestHelper helper, ServerLevel level) {
        int size = CENTER + 256;
        int seaLevel = SandboxParams.SEA_LEVEL;
        var base = SandboxHeightmapFactory.baseMap(level, size, seaLevel);
        var expanded = SandboxHeightmapFactory.baseMap(level, size * 2, seaLevel);
        helper.assertTrue(expanded.size() == size * 2, "扩展请求应返回 1024 格高度图");
        helper.assertTrue(expanded.topSolidAt(size - 1, size - 1) == base.topSolidAt(size - 1, size - 1),
                "扩展必须保留原棋盘边缘的标高");
        helper.assertTrue(expanded.topSolidAt(size, size) < seaLevel
                && expanded.colorAt(size, size) == TerrainPalette.SEABED, "棋盘外须返回可读取的海床");
        helper.assertTrue(SandboxHeightmapFactory.baseMap(level, size * 2, seaLevel) == expanded,
                "相同尺寸应复用扩展图");
        helper.assertTrue(SandboxHeightmapFactory.baseMap(level, size, seaLevel).size() == size,
                "切回 512 格请求应回到原棋盘大小");
    }

    private static Fixture findFixture(ServerLevel level) {
        var generator = (SandboxChunkGenerator) level.getChunkSource().getGenerator();
        for (int cx = (CENTER - 64) >> 4; cx <= (CENTER + 64) >> 4; cx++) {
            for (int cz = (CENTER - 64) >> 4; cz <= (CENTER + 64) >> 4; cz++) {
                var candidate = SandboxSurfaceOres.candidateInChunk(generator.boardTerrain(), cx, cz);
                if (candidate.isEmpty() || candidate.get().ore() != SandboxSurfaceOres.Ore.IRON) continue;
                level.getChunk(cx, cz);
                var vein = NaturalOreRegrowth.veinInLoadedChunk(level, cx, cz);
                if (vein.isEmpty()) continue;
                var blocks = vein.get().blocks().stream().map(p -> new BlockPos(p.x(), p.y(), p.z())).toList();
                if (blocks.size() < 2 || blocks.stream().anyMatch(p -> !level.getBlockState(p).is(Blocks.IRON_ORE))) {
                    continue;
                }
                BlockPos ore = blocks.getFirst();
                for (int distance = 24; distance <= 32; distance++) {
                    BlockPos hearth = ore.west(distance).above();
                    int naturalFloor = generator.boardTerrain().topSolidAt(hearth.getX(), hearth.getZ());
                    if (Math.abs(naturalFloor - ore.getY()) <= 1) return new Fixture(blocks, hearth);
                }
            }
        }
        throw new AssertionError("固定种子中心附近应生成能就近设置城市出发点的完整天然铁矿簇");
    }

    private static void prepareGround(ServerLevel level, BlockPos hearth, BlockPos ore, List<BlockPos> vein) {
        int west = hearth.getX() - 5;
        int east = ore.getX() + 16;
        int north = ore.getZ() - 16;
        int south = ore.getZ() + 16;
        for (int cx = west >> 4; cx <= east >> 4; cx++) {
            for (int cz = north >> 4; cz <= south >> 4; cz++) {
                level.setChunkForced(cx, cz, true);
                level.getChunk(cx, cz);
            }
        }
        // 留下原生铁矿的每一列，整平周围地面以隔离树木和地形对居民寻路的影响。
        for (int x = west; x <= east; x++) {
            for (int z = north; z <= south; z++) {
                int y = ore.getY();
                for (BlockPos p : vein) {
                    if (p.getX() == x && p.getZ() == z) {
                        y = p.getY();
                        break;
                    }
                }
                var floor = new BlockPos(x, y, z);
                int top = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
                if (!vein.contains(floor)) level.setBlockAndUpdate(floor, Blocks.STONE.defaultBlockState());
                for (int yy = top - 1; yy > y; yy--) {
                    level.setBlockAndUpdate(new BlockPos(x, yy, z), Blocks.AIR.defaultBlockState());
                }
            }
        }
        level.setBlockAndUpdate(hearth, Blocks.CAMPFIRE.defaultBlockState().setValue(CampfireBlock.LIT, false));
    }

    private static void awaitTicking(GameTestHelper helper, ServerLevel level, BlockPos hearth, List<BlockPos> vein,
                                     Runnable cleanup, int remaining) {
        helper.runAfterDelay(1, () -> {
            boolean scheduled = false;
            try {
                boolean ready = level.getServer().getTickCount() % 5 == 0
                        && EntityActivation.entityTicking(level, hearth.getX() + 0.5, hearth.getZ() + 0.5)
                        && vein.stream().allMatch(p -> EntityActivation.entityTicking(level, p.getX() + 0.5, p.getZ() + 0.5));
                if (!ready && remaining > 0) {
                    awaitTicking(helper, level, hearth, vein, cleanup, remaining - 1);
                    scheduled = true;
                    return;
                }
                helper.assertTrue(ready, "城和露头所在区块应可推进居民实体和派工");
                runScenario(helper, level, hearth, vein);
            } finally {
                if (!scheduled) cleanup.run();
            }
            helper.succeed();
        });
    }

    private static void runScenario(GameTestHelper helper, ServerLevel level, BlockPos hearth, List<BlockPos> vein) {
        var server = level.getServer();
        var profile = new GameProfile(UUID.randomUUID(), "MineWorksCamera");
        var cookie = CommonListenerCookie.createInitial(profile, false);
        var camera = new ServerPlayer(server, level, profile, cookie.clientInformation());
        camera.setPos(hearth.getX() + 0.5, hearth.getY() + 16, hearth.getZ() + 0.5);
        var clock = server.getWorldData().overworldData();
        long start = clock.getGameTime();
        level.players().add(camera);
        try {
            // 单回调推进施工节拍与真身寻路，隔离模拟日结、普通城市建设和天然矿复生。
            testMine(helper, level, hearth, vein, () -> clock.setGameTime(clock.getGameTime() + 1));
        } finally {
            clock.setGameTime(start);
            level.players().remove(camera);
            CivicPresence.stop(level);
        }
    }

    private static void testMine(GameTestHelper helper, ServerLevel level, BlockPos hearth, List<BlockPos> vein,
                                 Runnable nextTick) {
        SandboxSim sim = SimHost.startEmpty(level.getServer());
        sim.setTrialFrontier(true);
        sim.setSpeed(1);
        // 本用例手动推进实体和施工节拍，不跑 SimHost 的试玩钟。工人按试玩昼夜判断能否上工，
        // 钟冻结在开局午夜会让所有居民永远处于归家时段；先把试玩钟固定到白天正午再派工。
        int noon = SimControl.TRIAL_DAY_TICKS / 2;
        for (int tick = 0; tick < noon; tick++) sim.pollAdvance();
        helper.assertTrue(sim.trialTime() == noon, "夹具应把试玩钟固定在白天正午。实际=" + sim.trialTime());
        int owner = sim.foundPolity("矿区测试国", 0xff336699);
        int cityId = sim.foundCityForce(owner, hearth.getX(), hearth.getZ(), 20, "矿边城");
        City city = sim.city(cityId);
        city.wood = INITIAL_WOOD;
        city.stone = INITIAL_STONE;
        city.iron = 0;
        city.food = 4 * CivicFood.dailyNeed(city);
        var town = sim.civic().manage(city);
        town.stopHunt = true;
        town.stopWood = true;

        BlockPos ore = vein.getFirst();
        // 天然矿簇始终在区块内部，角上的人工铁矿和真实矿簇处于同一区块。
        BlockPos fake = new BlockPos(ore.getX() & ~15, ore.getY(), ore.getZ() & ~15);
        var original = level.getBlockState(fake);
        level.setBlockAndUpdate(fake, Blocks.IRON_ORE.defaultBlockState());
        helper.assertTrue(MineSurvey.surfaceReport(level, ore.getX(), ore.getZ()).contains("铁矿石"),
                "地表专查应报告原生铁矿，不受能否抵达影响");
        var illegal = MineWorks.request(level, sim, city, fake.getX(), fake.getZ());
        helper.assertTrue(!illegal.accepted() && !illegal.message().isBlank() && sim.civic().sites.mines().isEmpty()
                        && city.wood == INITIAL_WOOD && city.stone == INITIAL_STONE,
                "人工放置的铁矿不能冒充天然露头或扣料。" + illegal.message());
        level.setBlockAndUpdate(fake, original);

        var survey = MineSurvey.inspect(level, sim, city, ore.getX(), ore.getZ(), true);
        helper.assertTrue(survey.ok() && survey.x() == ore.getX() && survey.z() == ore.getZ(),
                "已加载的真实铁矿应能勘察出旁边的工棚基座。" + survey.message());
        var order = MineWorks.request(level, sim, city, ore.getX(), ore.getZ());
        helper.assertTrue(order.accepted() && sim.civic().sites.mines().size() == 1, order.message());
        var mine = sim.civic().sites.mines().iterator().next();
        helper.assertTrue(mine.cityId == cityId && mine.owner == owner && mine.x == ore.getX() && mine.z == ore.getZ()
                        && mine.baseX == survey.baseX() && mine.baseY == survey.baseY() && mine.baseZ == survey.baseZ()
                        && mine.turn == survey.turn(), "矿场须保留勘察的露头、工棚基座和朝向");
        var harvest = new HarvestSite.Survey(level, city, sim);
        var base = new BlockPos(mine.baseX, mine.baseY, mine.baseZ);
        for (BlockPos floor : BlockPos.betweenClosed(base.offset(-2, 0, -2), base.offset(2, 0, 2))) {
            helper.assertTrue(!harvest.unclaimed(floor) && !harvest.unclaimed(floor.below())
                    && !harvest.safeToChange(floor), "采料不得破坏已登记、尚未扣料的矿棚地基。" + floor);
        }
        var blueprint = MineBlueprint.blocks(mine.baseX, mine.baseY, mine.baseZ, mine.turn);
        helper.assertTrue(!blueprint.isEmpty(), "工棚模板应有可验收的方块");
        MineWorks.tick(level, sim);
        helper.assertTrue(!mine.paid && !mine.complete && mine.progress == 0
                        && city.wood == INITIAL_WOOD && city.stone == INITIAL_STONE
                        && blueprint.entrySet().stream().noneMatch(e -> level.getBlockState(e.getKey()).is(e.getValue().getBlock())),
                "近景没有施工居民时，矿场应等待派工，库存和方块保持原状。" + mine.issue);

        HumanResident worker = spawnWorker(helper, level, sim, city);
        BlockPos departure = worker.blockPosition();
        boolean assigned = false;
        int employedTicks = 0;
        int onSiteTicks = 0;
        double furthest = 0;
        for (int elapsed = 0; elapsed < 1800 && !mine.complete; elapsed++) {
            nextTick.run();
            level.tickNonPassenger(worker);
            MineWorks.tick(level, sim);
            assigned |= ConstructionCrew.employs(level, worker);
            if (ConstructionCrew.employs(level, worker)) employedTicks++;
            if (worker.onSiteDuty()) onSiteTicks++;
            furthest = Math.max(furthest, Math.sqrt(worker.distanceToSqr(departure.getX() + 0.5, departure.getY(), departure.getZ() + 0.5)));
            ConstructionCrew.finishTick(level, true);
            helper.assertTrue(city.wood == INITIAL_WOOD - (mine.paid ? WOOD_COST : 0)
                            && city.stone == INITIAL_STONE - (mine.paid ? STONE_COST : 0),
                    "料款应在首格施工时结清一次。" + mine.issue);
        }
        helper.assertTrue(assigned && !departure.equals(worker.blockPosition()) && mine.paid && mine.complete,
                "居民应亲自从城内走到工地并建成工棚。进度=" + mine.progress + " " + mine.issue
                        + " 受雇刻=" + employedTicks + "/1800 在岗刻=" + onSiteTicks + " 最远离出发点=" + Math.round(furthest * 10) / 10.0
                        + " 钟=" + sim.trialTime() + " 昼=" + level.getDayTime() + " 刻=" + level.getGameTime()
                        + " 现坐标=" + worker.blockPosition() + " 出发=" + departure + " 活动=" + worker.getActivity()
                        + " 可施工=" + worker.canWorkConstruction() + " 落地=" + worker.onGround()
                        + " 在岗=" + worker.onSiteDuty() + " 有任务=" + worker.hasSimTask() + " 导航完=" + worker.getNavigation().isDone());
        helper.assertTrue(blueprint.entrySet().stream().allMatch(e -> level.getBlockState(e.getKey()).equals(e.getValue())),
                "完工记录应与真实世界内的工棚方块一致");
        helper.assertTrue(vein.stream().allMatch(p -> level.getBlockState(p).is(Blocks.IRON_ORE)) && city.iron == 0,
                "建工棚时应保留所有露头和铁库库存");

        BlockPos sameVein = vein.get(1);
        var duplicate = MineWorks.request(level, sim, city, sameVein.getX(), sameVein.getZ());
        helper.assertTrue(!duplicate.accepted() && !duplicate.message().isBlank() && sim.civic().sites.mines().size() == 1 && city.wood == INITIAL_WOOD - WOOD_COST
                        && city.stone == INITIAL_STONE - STONE_COST,
                "同簇另一个矿格不能再开工或重复扣料");
        checkDelivery(helper, level, sim, city, worker, mine, vein, nextTick);
    }

    private static HumanResident spawnWorker(GameTestHelper helper, ServerLevel level, SandboxSim sim, City city) {
        var person = sim.residentsOf(city.id).stream()
                .filter(r -> r.duty == ResidentDuty.CITIZEN && r.job == ResidentJob.MINER && !r.childAt(sim.day()))
                .findFirst().orElseThrow();
        var site = ResidentWorksites.hearth(level, city, person.id, false);
        helper.assertTrue(site != null, "城市炉火应有可步行的出发与交货脚位");
        BlockPos feet = site.feet();
        var worker = new HumanResident(ResidentEntityTypes.HUMAN_RESIDENT.get(), level);
        worker.setCityId(city.id);
        worker.setResidentId(person.id);
        worker.setDuty(person.duty);
        worker.setOutfit(person.job, city.tier);
        worker.setPos(feet.getX() + 0.5, feet.getY(), feet.getZ() + 0.5);
        worker.setOnGround(true);
        var nearby = sim.nearby();
        int entityId = worker.getId();
        BooleanSupplier update = () -> sim.resident(person.id) == person
                && nearby.trackResident(person, city, entityId, worker.getX(), worker.getY(), worker.getZ(),
                        worker.getYRot(), worker.getActivity());
        helper.assertTrue(update.getAsBoolean(), "居民真身应进入模拟名册");
        worker.bindPosition(person, update, () -> nearby.releaseResident(person.id, entityId));
        helper.assertTrue(level.addFreshEntity(worker) && CivicPresence.find(level, person.id) == worker,
                "工单应能找到已登记的居民真身");
        return worker;
    }

    private static void checkDelivery(GameTestHelper helper, ServerLevel level, SandboxSim sim, City city,
                                      HumanResident worker, Mine mine,
                                      List<BlockPos> vein, Runnable nextTick) {
        CivicJob job = null;
        BlockPos source = null;
        var town = sim.civic().town(city.id);
        for (int elapsed = 0; elapsed < 1200 && (job == null || job.stage != Stage.DONE); elapsed++) {
            helper.assertTrue(city.iron == 0 && town.iron == 0,
                    "到仓结单前不得入库或登记交货。库存=" + city.iron + " 城累计=" + town.iron);
            nextTick.run();
            level.tickNonPassenger(worker);
            MineWorks.tick(level, sim);
            ConstructionCrew.finishTick(level, true);
            if (job == null && mine.jobId > 0) {
                job = sim.civic().jobs().stream().filter(j -> j.id == mine.jobId).findFirst().orElse(null);
                helper.assertTrue(job != null, "矿场引用的工单应已登记。矿场工单=" + mine.jobId);
                helper.assertTrue(job.kind == Kind.ORE && job.cityId == city.id && job.owner == city.polityId,
                        "完工矿场须登记所属城市的采矿工单。工单=" + job.id + " 类别=" + job.kind
                                + " 城=" + job.cityId + "/" + city.id + " 国=" + job.owner + "/" + city.polityId);
            }
            // 在选择返程路线的同一拍核对交货点。没有炉边站位时，备用交货点取决于居民当时的位置。
            boolean chooseDepot = job != null && job.stage == Stage.RETURNING && job.footY == Integer.MIN_VALUE;
            BlockPos expectedDepot = chooseDepot ? HuntReturn.dropPoint(level, city, worker) : null;
            CivicWork.tick(level, sim);
            if (chooseDepot && job.footY != Integer.MIN_VALUE) {
                BlockPos actualDepot = new BlockPos(job.footX, job.footY, job.footZ);
                helper.assertTrue(actualDepot.equals(expectedDepot),
                        "工单须走向近景交货点。工单=" + job.id + " 记录脚位=" + actualDepot
                                + " 近景规则脚位=" + expectedDepot + " 居民坐标=" + worker.position());
            }
            if (source == null && (job == null || job.stage != Stage.RETURNING)) {
                helper.assertTrue(vein.stream().allMatch(p -> level.getBlockState(p).is(Blocks.IRON_ORE)),
                        "工单进入携货返程前应保留整簇原生矿格");
            }
            if (job != null && job.stage == Stage.RETURNING) {
                helper.assertTrue(job.amount == 1 && job.delivered == 0 && job.worker == worker.getResidentId()
                                && "IRON".equals(job.item) && job.sourceBlocks.length == 1,
                        "真身采下一份铁矿后应携货返程。工单=" + job.id + " 居民=" + job.worker
                                + "/" + worker.getResidentId() + " 物资=" + job.item + " 在途=" + job.amount
                                + " 工单累计=" + job.delivered + " 来源格数=" + job.sourceBlocks.length);
                source = BlockPos.of(job.sourceBlocks[0]);
                helper.assertTrue(vein.contains(source) && level.getBlockState(source).is(Blocks.STONE),
                        "返程货物须绑定被实际采下的原生矿格。来源=" + source
                                + " 采后方块=" + level.getBlockState(source) + " 矿簇=" + vein);
            }
        }
        helper.assertTrue(job != null, "完工矿场须生成采矿工单。矿场工单=" + mine.jobId + " 原因=" + mine.issue);
        helper.assertTrue(job.stage == Stage.DONE && job.delivered == 1 && job.amount == 0,
                "采矿工单须签收一份铁矿后完结。工单=" + job.id + " 阶段=" + job.stage
                        + " 工单累计=" + job.delivered + " 在途=" + job.amount + " 原因=" + job.reason);
        helper.assertTrue(source != null, "完结前须见到一次有来源的携货返程。来源=" + source + " 工单=" + job.id);
        helper.assertTrue(city.iron == 1, "铁库存应增加一份。库存=" + city.iron + " 工单=" + job.id);
        helper.assertTrue(town.iron == 1, "城市铁矿累计交货应增加一份。城累计=" + town.iron + " 工单=" + job.id);
        var depot = new BlockPos(job.footX, job.footY, job.footZ);
        double dx = worker.getX() - depot.getX() - 0.5;
        double dy = worker.getY() - depot.getY();
        double dz = worker.getZ() - depot.getZ() - 0.5;
        double horizontalDistanceSquared = dx * dx + dz * dz;
        boolean live = CivicPresence.live(level, sim, sim.resident(worker.getResidentId())) == worker;
        boolean near = CivicPresence.nearPlayer(level, worker.getX(), worker.getZ());
        helper.assertTrue(live && near && job.lastWorker == worker.getResidentId(),
                "须由原近景居民真身签收。原搬运人=" + job.lastWorker + " 居民=" + worker.getResidentId()
                        + " 真身=" + live + " 近景=" + near);
        boolean standable = job.footY != Integer.MIN_VALUE && ResidentWorksites.standable(level, depot);
        helper.assertTrue(standable && worker.onGround() && ConstructionCrewRules.arrived(dx, dy, dz),
                "签收时原居民须落地抵达工单交货点。脚位=" + depot + " 居民坐标=" + worker.position()
                        + " 可站=" + standable + " 落地=" + worker.onGround()
                        + " 水平距离平方=" + horizontalDistanceSquared + " 高度差=" + dy);
        WorldBoxMod.LOGGER.info("[worldbox] 矿场近景签收核验 工单={} 阶段={} 居民={} 交货脚位={} 居民坐标={} 水平距离平方={} 高度差={} 库存={} 城累计={} 工单累计={} 在途={}",
                job.id, job.stage, job.lastWorker, depot, worker.position(), horizontalDistanceSquared, dy,
                city.iron, town.iron, job.delivered, job.amount);
        // 只跟进已登记的工单，矿场后续可安排同簇其余未开采的矿格。
        for (int i = 0; i < 25; i++) {
            nextTick.run();
            level.tickNonPassenger(worker);
            CivicWork.tick(level, sim);
        }
        helper.assertTrue(job.stage == Stage.DONE && job.delivered == 1 && job.amount == 0
                        && city.iron == 1 && town.iron == 1,
                "已完结的工单不能重复计收。工单=" + job.id + " 阶段=" + job.stage + " 工单累计=" + job.delivered
                        + " 在途=" + job.amount + " 库存=" + city.iron + " 城累计=" + town.iron);
        long remainingOre = vein.stream().filter(p -> level.getBlockState(p).is(Blocks.IRON_ORE)).count();
        helper.assertTrue(level.getBlockState(source).is(Blocks.STONE) && remainingOre == vein.size() - 1,
                "只应采下一格天然铁矿。来源=" + source + " 采后方块=" + level.getBlockState(source)
                        + " 剩余矿格=" + remainingOre + "/" + (vein.size() - 1));
    }
}
