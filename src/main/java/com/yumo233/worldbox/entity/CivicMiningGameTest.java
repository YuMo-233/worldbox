package com.yumo233.worldbox.entity;

import java.util.UUID;
import java.util.function.BooleanSupplier;

import com.mojang.authlib.GameProfile;
import com.yumo233.worldbox.sandbox.SandboxLevels;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CivicArea;
import com.yumo233.worldbox.sim.CivicJob;
import com.yumo233.worldbox.sim.CivicJob.Kind;
import com.yumo233.worldbox.sim.CivicJob.Stage;
import com.yumo233.worldbox.sim.Resident;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.ResidentJob;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.sim.SimStateRecord;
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

@GameTestHolder("trial_mine")
@PrefixGameTestTemplate(false)
public final class CivicMiningGameTest {
    private static final int CENTER = 256;
    private static final int SIZE = CENTER + 256;
    private static final long SEED = 44620261210L;
    private static final int WALK_TICKS = 600;

    @GameTest(template = "empty", batch = "trial_mine_selection", timeoutTicks = 160)
    public static void civic_mining_does_not_fall_back_to_neighboring_ore(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var previous = SandboxParams.get();
        var previousLevel = SandboxLevels.level(server);
        long previousSeed = previousLevel == null ? 0L : previousLevel.getSeed();
        try {
            SandboxParams.set(new SandboxParams(SIZE));
            var rebuilt = SandboxLevels.rebuild(server, SEED);
            helper.assertTrue(rebuilt.ok(), rebuilt.message());
            var level = SandboxLevels.level(server);
            BlockPos ore = findOre(level);
            BlockPos neighbor = HarvestSite.oreFootprint(level, ore.getX() >> 4, ore.getZ() >> 4).stream()
                    .map(site -> new BlockPos(site.x(), site.y(), site.z()))
                    .filter(site -> !site.equals(ore) && level.getBlockState(site).is(Blocks.IRON_ORE))
                    .findFirst().orElseThrow();
            prepareMiningFace(level, ore, neighbor);
            prepareMiningFace(level, neighbor, ore);
            var sim = SimHost.startEmpty(server);
            sim.setTrialFrontier(true);
            BlockPos home = ore.west(14);
            int owner = sim.foundPolity("矿区测试国", 0xff336699);
            var city = sim.city(sim.foundCityForce(owner, home.getX(), home.getZ(), 20, "矿边城"));
            var point = new CivicArea("POINT", ore.getX(), ore.getZ(), ore.getX(), ore.getZ());
            var area = new CivicArea("AREA", ore.getX(), ore.getZ(), ore.getX(), ore.getZ());
            var expected = new CivicHarvest.Target(ore.getX(), ore.getY(), ore.getZ(), "IRON");
            helper.assertTrue(expected.equals(CivicHarvest.inspect(level, sim, city, Kind.ORE, point))
                            && expected.equals(CivicHarvest.inspect(level, sim, city, Kind.ORE, area)),
                    "点选和单格选区应指向范围内的实际矿格");

            level.setBlockAndUpdate(ore, Blocks.STONE.defaultBlockState());
            var neighborPoint = new CivicArea("POINT", neighbor.getX(), neighbor.getZ(), neighbor.getX(), neighbor.getZ());
            var expectedNeighbor = new CivicHarvest.Target(neighbor.getX(), neighbor.getY(), neighbor.getZ(), "IRON");
            helper.assertTrue(expectedNeighbor.equals(CivicHarvest.inspect(level, sim, city, Kind.ORE, neighborPoint)),
                    "同一矿脉的另一格应仍可单独采掘");
            helper.assertTrue(CivicHarvest.inspect(level, sim, city, Kind.ORE, point) == null
                            && CivicHarvest.inspect(level, sim, city, Kind.ORE, area) == null,
                    "所选格耗尽后，点选和框选都不能改挖范围外的矿格");

            var job = new CivicJob();
            job.id = -1;
            job.cityId = city.id;
            job.owner = owner;
            job.kind = Kind.ORE;
            job.area = neighborPoint;
            helper.assertTrue(CivicHarvest.locate(level, sim, city, job), "应能建立相邻矿格的动工对照");
            job.locked = true;
            job.area = point;
            helper.assertTrue(CivicHarvest.take(level, sim, city, job) == 0
                            && level.getBlockState(neighbor).is(Blocks.IRON_ORE) && job.sourceBlocks.length == 0,
                    "动工复核应拒绝已锁定但超出原范围的矿格");
        } finally {
            SimHost.reset(server);
            SandboxParams.set(previous);
            SandboxLevels.rebuild(server, previousSeed);
        }
        helper.succeed();
    }

    private static void prepareMiningFace(ServerLevel level, BlockPos ore, BlockPos neighbor) {
        int awayX = Integer.compare(ore.getX(), neighbor.getX());
        int awayZ = awayX == 0 ? Integer.compare(ore.getZ(), neighbor.getZ()) : 0;
        BlockPos floor = ore.offset(awayX, 0, awayZ);
        level.setBlockAndUpdate(floor, Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(floor.above(), Blocks.AIR.defaultBlockState());
        level.setBlockAndUpdate(floor.above(2), Blocks.AIR.defaultBlockState());
        level.setBlockAndUpdate(ore.above(), Blocks.AIR.defaultBlockState());
    }

    @GameTest(template = "empty", batch = "trial_mine", timeoutTicks = 160)
    public static void civic_mining_exact_site_returns_once(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var previous = SandboxParams.get();
        ServerLevel previousLevel = SandboxLevels.level(server);
        long previousSeed = previousLevel == null ? 0L : previousLevel.getSeed();
        Runnable cleanup = () -> {
            SimHost.reset(server);
            SandboxParams.set(previous);
            SandboxLevels.rebuild(server, previousSeed);
        };
        boolean scheduled = false;
        try {
            SandboxParams.set(new SandboxParams(SIZE));
            var rebuilt = SandboxLevels.rebuild(server, SEED);
            helper.assertTrue(rebuilt.ok(), rebuilt.message());
            var level = SandboxLevels.level(server);
            BlockPos ore = findOre(level);
            BlockPos home = ore.west(14).above();
            prepareWalkway(level, home, ore);
            awaitTicking(helper, level, home, ore, cleanup, 120);
            scheduled = true;
        } finally {
            if (!scheduled) cleanup.run();
        }
    }

    private static BlockPos findOre(ServerLevel level) {
        var generator = (SandboxChunkGenerator) level.getChunkSource().getGenerator();
        for (int cx = (CENTER - 64) >> 4; cx <= (CENTER + 64) >> 4; cx++) {
            for (int cz = (CENTER - 64) >> 4; cz <= (CENTER + 64) >> 4; cz++) {
                var candidate = SandboxSurfaceOres.candidateInChunk(generator.boardTerrain(), cx, cz);
                if (candidate.isEmpty() || candidate.get().ore() != SandboxSurfaceOres.Ore.IRON) continue;
                level.getChunk(cx, cz);
                var vein = NaturalOreRegrowth.veinInLoadedChunk(level, cx, cz);
                if (vein.isEmpty()) continue;
                for (var site : vein.get().blocks()) {
                    var pos = new BlockPos(site.x(), site.y(), site.z());
                    if (level.getBlockState(pos).is(Blocks.IRON_ORE)) return pos;
                }
            }
        }
        throw new AssertionError("测试种子中心附近应有真实生成的铁矿");
    }

    private static void prepareWalkway(ServerLevel level, BlockPos home, BlockPos ore) {
        int west = home.getX() - 5;
        int east = ore.getX() + 3;
        int north = ore.getZ() - 5;
        int south = ore.getZ() + 5;
        for (int cx = west >> 4; cx <= east >> 4; cx++) {
            for (int cz = north >> 4; cz <= south >> 4; cz++) {
                level.setChunkForced(cx, cz, true);
                level.getChunk(cx, cz);
            }
        }
        // 整平步行通道，同时保留地板高度上的原生矿石。独立沙盘在用例结束后拆除。
        for (int x = west; x <= east; x++) {
            for (int z = north; z <= south; z++) {
                int top = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
                BlockPos floor = new BlockPos(x, ore.getY(), z);
                if (!level.getBlockState(floor).is(Blocks.IRON_ORE)) {
                    level.setBlockAndUpdate(floor, Blocks.STONE.defaultBlockState());
                }
                for (int y = top - 1; y > ore.getY(); y--) {
                    level.setBlockAndUpdate(new BlockPos(x, y, z), Blocks.AIR.defaultBlockState());
                }
            }
        }
        // 真实城市用中心炉火的站位收货。熄灭炉火，免得步行断言受火焰避让影响。
        level.setBlockAndUpdate(home, Blocks.CAMPFIRE.defaultBlockState().setValue(CampfireBlock.LIT, false));
    }

    private static void awaitTicking(GameTestHelper helper, ServerLevel level, BlockPos home, BlockPos ore,
                                     Runnable cleanup, int remaining) {
        helper.runAfterDelay(1, () -> {
            boolean rescheduled = false;
            try {
                boolean ready = level.getServer().getTickCount() % 5 == 0
                        && EntityActivation.entityTicking(level, home.getX() + 0.5, home.getZ() + 0.5)
                        && EntityActivation.entityTicking(level, ore.getX() + 0.5, ore.getZ() + 0.5);
                if (!ready && remaining > 0) {
                    awaitTicking(helper, level, home, ore, cleanup, remaining - 1);
                    rescheduled = true;
                    return;
                }
                helper.assertTrue(ready, "居民出发城和矿点区块应能推进实体及派工");
                var profile = new GameProfile(UUID.randomUUID(), "CivicMineCamera");
                var cookie = CommonListenerCookie.createInitial(profile, false);
                var camera = new ServerPlayer(level.getServer(), level, profile, cookie.clientInformation());
                camera.setPos(home.getX() + 0.5, home.getY() + 16, home.getZ() + 0.5);
                // 只在此回调中提供近景观察位置，不把测试相机接入网络或实体导航。
                level.players().add(camera);
                try {
                    runTrip(helper, level, home, ore);
                } finally {
                    level.players().remove(camera);
                    CivicPresence.stop(level);
                }
            } finally {
                if (!rescheduled) cleanup.run();
            }
            helper.succeed();
        });
    }

    private static void runTrip(GameTestHelper helper, ServerLevel level, BlockPos home, BlockPos ore) {
        SandboxSim sim = SimHost.startEmpty(level.getServer());
        sim.setTrialFrontier(true);
        sim.setSpeed(1);
        int owner = sim.foundPolity("矿区测试国", 0xff336699);
        int cityId = sim.foundCityForce(owner, home.getX(), home.getZ(), 20, "矿边城");
        var city = sim.city(cityId);
        var person = sim.residentsOf(cityId).stream()
                .filter(r -> r.duty == ResidentDuty.CITIZEN && r.job == ResidentJob.MINER && !r.childAt(sim.day()))
                .findFirst().orElseThrow();
        var hearth = ResidentWorksites.hearth(level, city, person.id, false);
        helper.assertTrue(hearth != null && hearth.focus().equals(home), "炉火旁应有真正可用的收货脚位");
        BlockPos departure = hearth.feet();
        var worker = spawnWorker(helper, level, sim, city, person, departure.getX() + 0.5,
                departure.getY(), departure.getZ() + 0.5);
        var point = new CivicArea("POINT", ore.getX(), ore.getZ(), ore.getX(), ore.getZ());
        int stock = city.iron;
        var town = sim.civic().manage(city);
        town.stopOre = true;
        String receipt = CivicWork.request(level, sim, city, Kind.ORE, point, "到标点开采铁矿");
        var job = sim.civic().jobs().iterator().next();
        helper.assertTrue(job.stage == Stage.QUEUED && point.equals(job.area) && receipt.contains("已登记"), receipt);
        helper.assertTrue(town.stopOre && !job.automatic && receipt.contains("停采禁令仍生效"), "手动采矿必须保留城级停采禁令");
        CivicWork.tick(level, sim);
        helper.assertTrue(job.stage == Stage.OUTBOUND && job.worker == person.id && atTarget(job, ore)
                        && !atFoot(worker, job),
                "应派同城居民步行前往已标出的矿格。" + CivicWork.describe(job));
        for (int tick = 0; tick < WALK_TICKS && job.stage == Stage.OUTBOUND; tick++) {
            assertUnmined(helper, level, sim, city, job, ore, stock);
            advance(level, sim, worker);
        }
        helper.assertTrue(job.stage == Stage.WORKING && atFoot(worker, job), "应先实际走到矿点。" + CivicWork.describe(job));
        city.iron = 16;
        helper.assertTrue(CivicHarvest.take(level, sim, city, job) == 0
                        && job.reason.contains("仓位不足") && level.getBlockState(ore).is(Blocks.IRON_ORE)
                        && job.sourceBlocks.length == 0 && job.amount == 0,
                "到场后仓库已满，应保留原矿和空手状态。" + CivicWork.describe(job));
        city.iron = stock;
        for (int tick = 0; tick < 60 && job.stage == Stage.WORKING; tick++) {
            assertUnmined(helper, level, sim, city, job, ore, stock);
            advance(level, sim, worker);
        }
        helper.assertTrue(job.stage == Stage.RETURNING && job.amount == 1 && job.sourceBlocks.length == 1
                        && job.sourceBlocks[0] == ore.asLong() && level.getBlockState(ore).is(Blocks.STONE),
                "到场劳动后应采下标点处的一份真矿石。" + CivicWork.describe(job));
        CivicWork.tick(level, sim);
        var depot = new BlockPos(job.footX, job.footY, job.footZ);
        helper.assertTrue(depot.equals(departure), "工单应选出城内炉火旁的交货脚位。炉边=" + departure
                + " 实际=" + depot + " 居民=" + worker.blockPosition() + " " + CivicWork.describe(job));
        double returnDistance = horizontalDistance(worker, depot);
        for (int tick = 0; tick < WALK_TICKS && returnDistance - horizontalDistance(worker, depot) < 2; tick++) {
            assertInTransit(helper, sim, city, job, stock);
            advance(level, sim, worker);
        }
        assertInTransit(helper, sim, city, job, stock);
        double remaining = horizontalDistance(worker, depot);
        helper.assertTrue(returnDistance - remaining >= 2 && !atFoot(worker, job),
                "应在实际返程中途保存。起步距仓=" + returnDistance + " 目前距仓=" + remaining
                        + " 居民=" + worker.blockPosition() + " 交货点=" + depot + " " + CivicWork.describe(job));

        int jobId = job.id;
        int workerId = person.id;
        var saved = sim.currentState().encode();
        worker.discard();
        sim.restoreState(SimStateRecord.decode(saved));
        city = sim.city(cityId);
        person = sim.resident(workerId);
        job = sim.civic().worker(workerId);
        helper.assertTrue(job != null && job.id == jobId && job.verifySource && atTarget(job, ore)
                        && job.sourceBlocks.length == 1 && job.sourceBlocks[0] == ore.asLong(),
                "读档应恢复同一居民、同一工单和待核验的矿格凭证");
        assertInTransit(helper, sim, city, job, stock);
        worker = spawnWorker(helper, level, sim, city, person, job.lastX, job.lastY, job.lastZ);
        helper.assertTrue(!atFoot(worker, job) && level.getBlockState(ore).is(Blocks.STONE),
                "复现的居民应仍在仓外，采过的矿格应仍是母岩");
        level.setBlockAndUpdate(ore, Blocks.IRON_ORE.defaultBlockState());
        for (int tick = 0; tick < WALK_TICKS && !job.reason.startsWith("读档核验："); tick++) {
            assertInTransit(helper, sim, city, job, stock);
            advance(level, sim, worker);
        }
        helper.assertTrue(atFoot(worker, job) && job.verifySource && job.reason.startsWith("读档核验："),
                "来源格暂时不符时应等待核验。" + CivicWork.describe(job));
        waitPastReturnTimeout(level, sim);
        assertInTransit(helper, sim, city, job, stock);
        helper.assertTrue(job.verifySource, "来源未核实前不得直接卸货或删除货物。");
        level.setBlockAndUpdate(ore, Blocks.STONE.defaultBlockState());

        city.iron = 16;
        for (int tick = 0; tick < WALK_TICKS && !job.reason.contains("仓位不足"); tick++) {
            assertInTransit(helper, sim, city, job, 16);
            advance(level, sim, worker);
        }
        helper.assertTrue(atFoot(worker, job) && job.reason.contains("仓位不足") && !job.verifySource,
                "已核验的矿货应抵达交货点并等待腾仓。" + CivicWork.describe(job));
        // 旧档可能把到仓后的等待也累积进了回程受阻时间。
        job.progress = 3 * SimControl.TRIAL_DAY_TICKS - 1;
        waitPastReturnTimeout(level, sim);
        assertInTransit(helper, sim, city, job, 16);
        city.iron = stock;
        for (int tick = 0; tick < WALK_TICKS && job.stage == Stage.RETURNING; tick++) advance(level, sim, worker);
        helper.assertTrue(job.stage == Stage.DONE && atFoot(worker, job) && !job.verifySource
                        && job.amount == 0 && job.delivered == 1 && sim.civic().worker(workerId) == null,
                "原居民到仓后应核验、卸货并结单。" + CivicWork.describe(job));
        for (int tick = 0; tick < 25; tick++) advance(level, sim, worker);
        helper.assertTrue(job.delivered == 1 && city.iron == stock + 1 && sim.civic().town(city.id).iron == 1
                        && level.getBlockState(ore).is(Blocks.STONE),
                "继续推进后，库存和累计实收应仍只增加一份铁矿");
    }

    private static HumanResident spawnWorker(GameTestHelper helper, ServerLevel level, SandboxSim sim, City city,
                                             Resident person, double x, double y, double z) {
        var worker = new HumanResident(ResidentEntityTypes.HUMAN_RESIDENT.get(), level);
        worker.setCityId(city.id);
        worker.setResidentId(person.id);
        worker.setDuty(person.duty);
        worker.setOutfit(person.job, city.tier);
        helper.assertTrue(Double.isFinite(x) && Double.isFinite(y) && Double.isFinite(z), "居民现场位置必须有效");
        worker.setPos(x, y, z);
        worker.setOnGround(true);
        var nearby = sim.nearby();
        int entityId = worker.getId();
        BooleanSupplier update = () -> sim.resident(person.id) == person
                && nearby.trackResident(person, city, entityId, worker.getX(), worker.getY(), worker.getZ(),
                        worker.getYRot(), worker.getActivity());
        helper.assertTrue(update.getAsBoolean(), "居民真身应登记到模拟名册");
        worker.bindPosition(person, update, () -> nearby.releaseResident(person.id, entityId));
        helper.assertTrue(level.addFreshEntity(worker), "居民真身应进沙盘");
        helper.assertTrue(CivicPresence.find(level, person.id) == worker, "工单应能找到同一个居民真身");
        return worker;
    }

    private static void advance(ServerLevel level, SandboxSim sim, AbstractResident worker) {
        // 在同一个测试回调内推进居民真身及工单，保留真实寻路并隔离模拟日结。
        level.tickNonPassenger(worker);
        CivicWork.tick(level, sim);
    }

    private static void waitPastReturnTimeout(ServerLevel level, SandboxSim sim) {
        sim.setSpeed(8);
        for (int elapsed = 0; elapsed <= 3 * SimControl.TRIAL_DAY_TICKS; elapsed += sim.speed()) {
            CivicWork.tick(level, sim);
        }
        sim.setSpeed(1);
    }

    private static void assertUnmined(GameTestHelper helper, ServerLevel level, SandboxSim sim, City city,
                                     CivicJob job, BlockPos ore, int stock) {
        helper.assertTrue(level.getBlockState(ore).is(Blocks.IRON_ORE) && job.amount == 0 && job.delivered == 0
                        && city.iron == stock && sim.civic().town(city.id).iron == 0,
                "采矿劳动结束前，矿格、搬运量和库存都应没有变化");
    }

    private static void assertInTransit(GameTestHelper helper, SandboxSim sim, City city, CivicJob job, int stock) {
        helper.assertTrue(job.stage == Stage.RETURNING && job.amount == 1 && job.delivered == 0
                        && city.iron == stock && sim.civic().town(city.id).iron == 0,
                "返仓前，一份铁矿应只存在于在途工单。" + CivicWork.describe(job));
    }

    private static boolean atTarget(CivicJob job, BlockPos ore) {
        return job.x == ore.getX() && job.y == ore.getY() && job.z == ore.getZ();
    }

    private static double horizontalDistance(AbstractResident worker, BlockPos position) {
        return Math.hypot(worker.getX() - position.getX() - 0.5, worker.getZ() - position.getZ() - 0.5);
    }

    private static boolean atFoot(AbstractResident worker, CivicJob job) {
        return worker.onGround() && ConstructionCrewRules.arrived(worker.getX() - job.footX - 0.5,
                worker.getY() - job.footY, worker.getZ() - job.footZ - 0.5);
    }
}
