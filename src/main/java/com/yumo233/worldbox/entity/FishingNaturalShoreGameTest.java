package com.yumo233.worldbox.entity;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.BooleanSupplier;

import com.yumo233.worldbox.sandbox.SandboxLevels;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sim.CivicArea;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.SimHost;
import net.neoforged.neoforge.common.util.FakePlayer;
import com.mojang.authlib.GameProfile;
import com.yumo233.worldbox.sim.FishingOrder;
import com.yumo233.worldbox.sim.Resident;
import com.yumo233.worldbox.sim.ResidentActivity;
import com.yumo233.worldbox.sim.ResidentJob;
import com.yumo233.worldbox.sim.internal.SandboxSim;
import com.yumo233.worldbox.worldgen.SandboxBoardTerrain;
import com.yumo233.worldbox.worldgen.SandboxChunkGenerator;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Cod;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("realm_fishing")
@PrefixGameTestTemplate(false)
public final class FishingNaturalShoreGameTest {
    private static final long SEED = -3494143369340598645L;
    private static final int SEA = SandboxParams.SEA_LEVEL;

    @GameTest(template = "empty", batch = "realm_fishing_natural_shore", timeoutTicks = 2400)
    public static void original_bank_is_cut_on_arrival_and_fish_reaches_storage(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        helper.assertTrue(server instanceof net.minecraft.gametest.framework.GameTestServer, "独立游戏测试服专用");
        SandboxParams.set(new SandboxParams(1024));
        var rebuilt = SandboxLevels.rebuild(server, SEED);
        helper.assertTrue(rebuilt.ok(), rebuilt.message());
        var level = SandboxLevels.level(server);
        helper.assertTrue(level != null, "应有固定种子的新河湖棋盘");
        var board = ((SandboxChunkGenerator) level.getChunkSource().getGenerator()).boardTerrain();
        var shore = naturalShore(board);
        helper.assertTrue(shore != null, "固定种子应生成天然双格岸落差和后侧干路");
        var scene = new Scene(helper, level, board.size(), shore);
        try {
            scene.loadChunks();
            com.yumo233.worldbox.gametest.EntityTickFixture.ready(helper, level, shore.water(), scene::cleanup, () -> scene.afterTicks(1, scene::dispatch));
        } catch (RuntimeException | Error error) {
            scene.cleanup();
            throw error;
        }
    }

    private record Shore(BlockPos water, BlockPos bank, BlockPos town) {}

    private static Shore naturalShore(SandboxBoardTerrain board) {
        int from = Math.max(8, board.size() / 2 - 256);
        int to = Math.min(board.size() - 8, board.size() / 2 + 256);
        for (int x = from; x < to; x++) {
            for (int z = from; z < to; z++) {
                if (board.topSolidAt(x, z) != SEA - 2) continue;
                var water = new BlockPos(x, SEA - 1, z);
                for (Direction inland : Direction.Plane.HORIZONTAL) {
                    if (board.topSolidAt(x - inland.getStepX(), z - inland.getStepZ()) > SEA - 2) continue;
                    boolean flat = true;
                    for (int step = 1; step <= 7; step++) {
                        if (board.topSolidAt(x + step * inland.getStepX(), z + step * inland.getStepZ()) != SEA) {
                            flat = false;
                            break;
                        }
                    }
                    if (flat) return new Shore(water, water.relative(inland).above(), water.relative(inland, 7).above(2));
                }
            }
        }
        return null;
    }

    private static final class Scene {
        private final GameTestHelper helper;
        private final ServerLevel level;
        private final SandboxSim sim;
        private final FakePlayer observer;
        private final Shore shore;
        private final List<ChunkPos> forced = new ArrayList<>();
        private City town;
        private Cod fish;
        private HumanResident worker;
        private FishingShore.Site site;
        private BlockState originalBank;
        private int openingFood;
        private int lastFood;
        private long openingDay;
        private boolean walked;
        private boolean prepared;
        private boolean waded;
        private boolean pushed;
        private boolean carried;

        Scene(GameTestHelper helper, ServerLevel level, int size, Shore shore) {
            this.helper = helper;
            this.level = level;
            this.shore = shore;
            sim = SimHost.startEmpty(level.getServer());
            helper.assertTrue(sim != null && sim.size() == size, "猎人应使用实际注册的模拟名册");
            observer = new FakePlayer(level, new GameProfile(java.util.UUID.randomUUID(), "RiverWatch"));
            observer.moveTo(shore.town().getX() + 3.5, shore.town().getY() + 2, shore.town().getZ() + 0.5, 0, 0);
        }

        void loadChunks() {
            var center = new ChunkPos(shore.bank());
            for (int x = center.x - 1; x <= center.x + 1; x++) {
                for (int z = center.z - 1; z <= center.z + 1; z++) {
                    if (level.setChunkForced(x, z, true)) forced.add(new ChunkPos(x, z));
                    level.getChunk(x, z);
                }
            }
        }

        void dispatch() {
            originalBank = level.getBlockState(shore.bank());
            helper.assertTrue(originalBank.is(Blocks.SAND) && FishingShore.shallow(level, shore.water()),
                    "测试从真实生成的砂岸和一格浅水开始");
            helper.assertTrue(!FishingShore.valid(level, shore.bank(), shore.water()), "未施工原岸不能直接进退");
            sim.setTrialFrontier(true);
            sim.setSpeed(1);
            int owner = sim.foundPolity("试验渔国", 0xff4488ff);
            town = sim.city(sim.foundCityForce(owner, shore.town().getX(), shore.town().getZ(), 20, "天然河岸"));
            openingFood = town.food;
            lastFood = openingFood;
            openingDay = sim.day();
            var residents = sim.residentsOf(town.id);
            var fisher = residents.stream()
                    .filter(person -> FarHunt.available(sim, town, person) && HuntReturn.canCarry(sim, town, person))
                    .min(Comparator.comparing((Resident person) -> person.job != ResidentJob.HUNTER)
                            .thenComparingInt(person -> person.id)).orElseThrow();
            Vec3 start = Vec3.atBottomCenterOf(shore.town());
            helper.assertTrue(sim.nearby().moveUnobservedResident(town, fisher, start.x, start.y, start.z,
                    ResidentActivity.RESTING), "捕鱼居民应从城内固定干地出发");
            placeNeighbors(residents.stream().filter(person -> person != fisher).toList());
            fish = EntityType.COD.create(level);
            helper.assertTrue(fish != null, "应能生成活鳕鱼");
            fish.setNoAi(true);
            fish.setPersistenceRequired();
            var wet = Vec3.atBottomCenterOf(shore.water());
            fish.setPos(wet.x, wet.y + 0.2, wet.z);
            helper.assertTrue(level.addFreshEntity(fish), "活鱼应实际进水");
            helper.assertTrue(!RiverFish.edible(fish), "未登记的鱼不能作为城市粮源");
            RiverFish.registerTestFish(fish);
            int dx = shore.bank().getX() - shore.water().getX();
            int dz = shore.bank().getZ() - shore.water().getZ();
            BlockPos wetNeighbor = shore.water().offset(-dx, 0, -dz);
            BlockPos dryNeighbor = shore.bank().offset(dx, 0, dz);
            var surveyArea = new CivicArea("AREA", Math.min(wetNeighbor.getX(), dryNeighbor.getX()),
                    Math.min(wetNeighbor.getZ(), dryNeighbor.getZ()), Math.max(wetNeighbor.getX(), dryNeighbor.getX()),
                    Math.max(wetNeighbor.getZ(), dryNeighbor.getZ()));
            FoodOrder.fishAt(level, sim, town, surveyArea);
            FishingOrder order = sim.civic().fishingOrder(town.id);
            helper.assertTrue(order != null && order.worker() == fisher.id && fish.getUUID().equals(order.fish()),
                    "派工须登记预定居民和同一条活鱼");
            site = new FishingShore.Site(order.fish(), new BlockPos(order.bankX(), order.bankY(), order.bankZ()),
                    new BlockPos(order.waterX(), order.waterY(), order.waterZ()));
            helper.assertTrue(site.bank().equals(shore.bank()) && site.bank().above().equals(FishingShore.approach(level, sim, town, site)),
                    "工单应保存挖完的岸脚，并引导工人先走到岸顶");
            helper.assertTrue(level.getBlockState(site.bank()).equals(originalBank) && town.food == openingFood,
                    "勘察和派单不动方块也不入粮");
            spawnWorker(sim.resident(order.worker()), start);
            level.players().add(observer);
            helper.assertTrue(FishingTrip.nearCamera(level, start.x, start.z), "观察者应一直覆盖捕鱼真身的活动区");
            helper.assertTrue(!FishingShore.prepareBank(level, sim, town, site, worker)
                    && level.getBlockState(site.bank()).equals(originalBank), "猎人尚未走到岸边，不得挖岸");
            afterTicks(1, () -> advance(600));
        }

        private void placeNeighbors(List<Resident> neighbors) {
            BlockPos center = shore.town();
            BlockPos inland = center.subtract(shore.bank());
            int placed = 0;
            // 沿城后方的真实干地分开落位，让居民自行走动，避免出生时在出城路口叠成一团。
            for (int dx = -10; dx <= 10 && placed < neighbors.size(); dx += 2) {
                for (int dz = -10; dz <= 10 && placed < neighbors.size(); dz += 2) {
                    if (dx * inland.getX() + dz * inland.getZ() <= 0) continue;
                    int x = center.getX() + dx;
                    int z = center.getZ() + dz;
                    if (!level.hasChunkAt(center.offset(dx, 0, dz))) continue;
                    int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
                    if (!ResidentWorksites.standable(level, new BlockPos(x, y, z))) continue;
                    if (sim.nearby().moveUnobservedResident(town, neighbors.get(placed), x + 0.5, y, z + 0.5,
                            ResidentActivity.RESTING)) placed++;
                }
            }
            helper.assertTrue(placed == neighbors.size(), "城后的天然干地应容纳全部其他居民");
        }

        void spawnWorker(Resident person, Vec3 start) {
            worker = new HumanResident(ResidentEntityTypes.HUMAN_RESIDENT.get(), level);
            worker.setResidentId(person.id);
            worker.setCityId(town.id);
            worker.setOutfit(person.job, town.tier);
            worker.setDuty(person.duty);
            worker.setPos(start.x, start.y, start.z);
            worker.setOnGround(true);
            worker.setPersistenceRequired();
            var nearby = sim.nearby();
            BooleanSupplier report = () -> nearby.trackResident(person, town, worker.getId(),
                    worker.getX(), worker.getY(), worker.getZ(), worker.getYRot(), worker.getActivity());
            helper.assertTrue(report.getAsBoolean(), "猎人真身应绑定派工居民");
            worker.bindPosition(person, report, () -> nearby.releaseResident(person.id, worker.getId()));
            helper.assertTrue(level.addFreshEntity(worker), "猎人应真正出现在岸边陆地上");
        }

        void advance(int remaining) {
            var order = sim.civic().fishingOrder(town.id);
            if (remaining % 60 == 0 || town.food != openingFood) {
                com.yumo233.worldbox.WorldBoxMod.LOGGER.info("[river-test] remaining={} pos={} activity={} food={} order={} prepared={} waded={} carried={} status={}",
                        remaining, worker.position(), worker.getActivity(), town.food, order,
                        prepared, waded, carried, FoodOrder.report(sim, town));
            }
            helper.assertTrue(worker.isAlive() && worker.represents(sim.resident(worker.getResidentId())),
                    "本次现场测试不允许由远景代走");
            if (!prepared && worker.onGround() && worker.getActivity() == ResidentActivity.FISHING
                    && !worker.blockPosition().equals(shore.town())) walked = true;
            if (!prepared && level.getBlockState(site.bank()).isAir()) {
                prepared = true;
                helper.assertTrue(FishingShore.valid(level, site) && worker.blockPosition().getX() == site.bank().getX()
                        && worker.blockPosition().getZ() == site.bank().getZ(), "猎人到场只削一格并留下可往返台阶，岸=" + site.bank()
                        + " 水=" + site.shallows() + " 台阶=" + FishingShore.valid(level, site)
                        + " 水格=" + level.getBlockState(site.shallows()) + " 位置=" + worker.position()
                        + " 工单=" + sim.civic().fishingOrder(town.id));
            }
            boolean inShallows = worker.isInWater() && site.shallows().equals(
                    FishingTrip.shallowFeet(level, worker.getX(), worker.getY(), worker.getZ()));
            if (fish.isAlive() && prepared && inShallows) {
                waded = true;
                if (!pushed && order != null && order.windup() > 0) {
                    BlockPos across = site.shallows().subtract(site.bank());
                    // 瞄准开始后模拟一次侧向推挤，让实体继续由原版物理推进。
                    worker.setDeltaMovement(worker.getDeltaMovement().add(across.getZ() * 0.65, 0, -across.getX() * 0.65));
                    pushed = true;
                }
            }
            if (pushed && fish.isAlive()) {
                helper.assertTrue(inShallows, "捕获前受到侧推的猎人仍应稳在原浅水脚位，位置=" + worker.position());
            }
            var cargo = sim.civic().huntCargo(town.id);
            var deliveries = sim.currentState().deliveries;
            if (cargo != null) {
                if (!carried) helper.assertTrue(pushed && inShallows, "受到侧推后仍须从原浅水格实际捕获");
                carried = true;
                helper.assertTrue(waded && !fish.isAlive() && cargo.worker() == worker.getResidentId()
                        && town.food <= lastFood && deliveries.isEmpty(), "猎人必须真下水捕这条鱼，搬运途中库存不增加");
            }
            helper.assertTrue(sim.day() == openingDay, "应在首个试玩日实际交粮，当前状态：" + FoodOrder.report(sim, town)
                    + " 位置=" + worker.position() + " 库存=" + town.food);
            if (deliveries.isEmpty()) {
                helper.assertTrue(town.food <= lastFood, "渔获交仓前粮仓不能因这次捕鱼增加");
                lastFood = town.food;
                helper.assertTrue(remaining > 0 && (cargo != null || order != null),
                        "原猎人未按时完成自然岸捕鱼，状态：" + FoodOrder.report(sim, town)
                        + " 位置=" + worker.position() + " 水=" + site.shallows() + " 岸=" + site.bank() + " 货物=" + cargo
                                + " 鱼=" + fish.position() + " 鱼龄=" + fish.tickCount + " 地面=" + worker.onGround()
                                + " 挡路=" + level.getEntities(worker, new net.minecraft.world.phys.AABB(site.bank()).expandTowards(0, 1, 0)));
                afterTicks(1, () -> advance(remaining - 1));
                return;
            }
            helper.assertTrue(walked && prepared && waded && pushed && carried && worker.onGround() && !worker.isInWater()
                    && town.food == lastFood + 8 && deliveries.size() == 1 && deliveries.getFirst().game() == 8,
                    "同一猎人应步行到岸、下水、退岸并实际入仓 8 份");
            cleanup();
            helper.succeed();
        }

        void afterTicks(int ticks, Runnable action) {
            helper.runAfterDelay(ticks, () -> {
                try {
                    action.run();
                } catch (RuntimeException | Error error) {
                    cleanup();
                    throw error;
                }
            });
        }

        void cleanup() {
            level.players().remove(observer);
            sim.setSpeed(0);
            if (worker != null) worker.discard();
            if (fish != null) fish.discard();
            if (originalBank != null && !level.getBlockState(shore.bank()).equals(originalBank)) {
                level.setBlockAndUpdate(shore.bank(), originalBank);
            }
            forced.forEach(chunk -> level.setChunkForced(chunk.x, chunk.z, false));
            forced.clear();
        }
    }
}
