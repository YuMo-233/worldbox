package com.yumo233.worldbox.entity;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.yumo233.worldbox.sim.CivicArea;
import com.yumo233.worldbox.sandbox.SandboxLevels;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CreatureSpecies;
import com.yumo233.worldbox.sim.HuntPursuit;
import com.yumo233.worldbox.sim.ResidentActivity;
import com.yumo233.worldbox.sim.SimStateRecord;
import com.yumo233.worldbox.sim.internal.SandboxSim;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Cod;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("realm_fishing")
@PrefixGameTestTemplate(false)
public final class RealmFishingGameTest {
    private static final int BOARD_SIZE = 512;
    private static final long SEED = 56L;
    private static final int FISH_FOOD = 8;
    private static final int BLOCK_FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
    private static final BlockPos ORIGIN = new BlockPos(BOARD_SIZE / 2 + 5, 155, BOARD_SIZE / 2 + 5);
    private static final BlockPos POOL = ORIGIN.offset(9, -1, 0);
    private static final ChunkPos HOME = new ChunkPos(POOL);
    private static final CivicArea FISHING_AREA = new CivicArea("AREA", ORIGIN.getX() + 6, ORIGIN.getZ() - 2,
            ORIGIN.getX() + 11, ORIGIN.getZ() + 2);

    @GameTest(template = "empty", batch = "realm_fishing", timeoutTicks = 2650)
    public static void realm_fishing_wades_and_deposits_one_real_fish_after_reload(GameTestHelper helper) {
        var scene = new FishingScene(helper);
        scene.loadChunks();
        com.yumo233.worldbox.gametest.EntityTickFixture.ready(helper, scene.level, POOL, scene::cleanup, () -> scene.afterTicks(1, scene::start));
    }

    private static final class FishingScene {
        private final GameTestHelper helper;
        private final ServerLevel level;
        private final Map<BlockPos, BlockState> originalBlocks = new LinkedHashMap<>();
        private final List<ChunkPos> forcedChunks = new ArrayList<>();
        private SandboxSim sim = new SandboxSim(SEED, BOARD_SIZE);
        private City city;
        private Cod fish;
        private int worker;
        private boolean waded;

        private FishingScene(GameTestHelper helper) {
            this.helper = helper;
            var server = helper.getLevel().getServer();
            helper.assertTrue(server instanceof net.minecraft.gametest.framework.GameTestServer, "独立测试服专用");
            var rebuilt = SandboxLevels.rebuild(server, SEED);
            helper.assertTrue(rebuilt.ok(), rebuilt.message());
            level = SandboxLevels.level(server);
            helper.assertTrue(level != null, "人工池也使用当前棋盘鱼册");
        }

        private void loadChunks() {
            try {
                int chunkZ = ORIGIN.getZ() >> 4;
                level.getChunkSource().addRegionTicket(RiverFishHabitatGameTest.FISH_TICKET, HOME, 3, HOME);
                for (int chunkX = (ORIGIN.getX() - 4) >> 4; chunkX <= (ORIGIN.getX() + 11) >> 4; chunkX++) {
                    if (level.setChunkForced(chunkX, chunkZ, true)) forcedChunks.add(new ChunkPos(chunkX, chunkZ));
                    level.getChunk(chunkX, chunkZ);
                }
            } catch (RuntimeException | Error error) {
                cleanup();
                throw error;
            }
        }

        private void start() {
            for (int x = -4; x <= 11; x++) {
                for (int z = -4; z <= 4; z++) {
                    BlockPos feet = ORIGIN.offset(x, 0, z);
                    boolean water = x >= 8 && x <= 10 && Math.abs(z) <= 1;
                    setBlock(feet.below(2), Blocks.STONE.defaultBlockState());
                    setBlock(feet.below(), water ? Blocks.WATER.defaultBlockState() : Blocks.STONE.defaultBlockState());
                    setBlock(feet, Blocks.AIR.defaultBlockState());
                    setBlock(feet.above(), Blocks.AIR.defaultBlockState());
                    setBlock(feet.above(2), Blocks.AIR.defaultBlockState());
                }
            }
            sim.setTrialFrontier(true);
            sim.setSpeed(1);
            int owner = sim.foundPolity("渔场王国", 0xff4488ff);
            city = sim.city(sim.foundCityForce(owner, ORIGIN.getX(), ORIGIN.getZ(), 20, "渔场"));
            city.food = 0;
            for (var resident : sim.residentsOf(city.id)) {
                sim.nearby().moveUnobservedResident(city, resident, ORIGIN.getX() + 1.5, ORIGIN.getY(),
                        ORIGIN.getZ() + 0.5, ResidentActivity.RESTING);
            }
            helper.assertTrue(isShallowWater(POOL), "测试池应有一格可涉入的真实水域");
            assertNoFish(FISHING_AREA);
            waitWithoutFish(20);
        }

        private void waitWithoutFish(int remaining) {
            afterTicks(1, () -> {
                advance();
                helper.assertTrue(sim.civic().fishingOrder(city.id) == null && sim.civic().huntCargo(city.id) == null,
                        "鱼池里没有活鱼时，推进时间也不能产生捕鱼工单或渔获");
                assertEmptyStores();
                if (remaining > 1) waitWithoutFish(remaining - 1);
                else dispatch();
            });
        }

        private void dispatch() {
            fish = EntityType.COD.create(level);
            helper.assertTrue(fish != null, "应能创建世界里的真鳕鱼");
            fish.setNoAi(true);
            fish.setPersistenceRequired();
            fish.setPos(POOL.getX() + 0.5, POOL.getY() + 0.2, POOL.getZ() + 0.5);
            helper.assertTrue(level.addFreshEntity(fish), "真鳕鱼应进入浅水池");
            helper.assertTrue(!RiverFish.edible(fish), "未登记的鱼不能作为城市粮源");
            RiverFish.registerTestFish(fish);
            waitForSwimming(1200);
        }

        // 装入水方块不代表鱼已经开始运行。派工前等原版确认鱼实际入水，派工后的时限保持不变。
        private void waitForSwimming(int remaining) {
            if (fish.tickCount == 0 || !fish.isInWater()) {
                helper.assertTrue(remaining > 0 && fish.isAlive(), "浅水池中的活鱼没有进入游泳状态");
                afterTicks(1, () -> waitForSwimming(remaining - 1));
                return;
            }
            var hunter = sim.residentsOf(city.id).stream().filter(r -> FarHunt.available(sim, city, r))
                    .findFirst().orElseThrow();
            double x = ORIGIN.getX() + 1.5, z = ORIGIN.getZ() + 0.5;
            var prey = sim.addCreature(CreatureSpecies.SHEEP, ORIGIN.getX() + 3.5, z);
            var pursuit = new HuntPursuit(city.id, city.polityId, hunter.id, prey.id,
                    HuntReturn.returnClock(level, sim) + FarHunt.TIMEOUT, false, false, false, x, ORIGIN.getY(), z);
            sim.civic().putHuntPursuit(pursuit);
            var town = sim.civic().manage(city);
            town.stopHunt = true;
            var drySpot = new CivicArea("AREA", ORIGIN.getX() - 4, ORIGIN.getZ() - 4,
                    ORIGIN.getX(), ORIGIN.getZ());
            assertNoFish(drySpot);
            helper.assertTrue(town.stopHunt && pursuit.equals(sim.civic().huntPursuit(city.id)),
                    "找不到指定水域的鱼时，须保留停猎和原在途记录");
            String ordered = FoodOrder.fishAt(level, sim, city, FISHING_AREA);
            var order = sim.civic().fishingOrder(city.id);
            helper.assertTrue(order != null && order.ordered() && order.worker() == hunter.id
                    && order.fish().equals(fish.getUUID()) && fish.isAlive() && sim.creatureById(prey.id) == prey
                    && sim.civic().huntPursuit(city.id) == null && sim.civic().huntCargo(city.id) == null,
                    "改派须让原猎人前往指定水域，只登记活鱼，不产生猎获");
            helper.assertTrue(town.stopHunt && ordered.contains("停猎禁令仍生效"), "手动捕鱼必须保留城级停猎禁令");
            assertEmptyStores();
            worker = order.worker();
            reload();
            helper.assertTrue(order.equals(sim.civic().fishingOrder(city.id))
                    && level.getEntity(fish.getUUID()) == fish && fish.isAlive(), "读档后工单应继续指向原猎人和这条活鱼");
            helper.assertTrue(FoodOrder.huntingPaused(sim, city), "读档后停猎禁令仍应生效");
            waitForCatch(200);
        }

        private void waitForCatch(int remaining) {
            afterTicks(1, () -> {
                advance();
                assertEmptyStores();
                var resident = sim.resident(worker);
                helper.assertTrue(resident != null, "捕鱼途中应保留原猎人");
                double feetY = sim.nearby().residentFeet(resident);
                var feet = BlockPos.containing(sim.nearby().residentX(city, resident),
                        feetY + 0.125, sim.nearby().residentZ(city, resident));
                var cargo = sim.civic().huntCargo(city.id);
                if (fish.isAlive() && Double.isFinite(feetY) && isShallowWater(feet)) waded = true;
                if (cargo == null) {
                    helper.assertTrue(fish.isAlive() && remaining > 1, "原猎人应在时限内从浅水捕获活鱼，鱼龄=" + fish.tickCount + " 位置=" + fish.position() + " 状态=" + FoodOrder.report(sim, city));
                    waitForCatch(remaining - 1);
                    return;
                }
                helper.assertTrue(waded, "捕获前应观察到原猎人脚在真实的一格浅水里");
                helper.assertTrue(!fish.isAlive() && sim.civic().fishingOrder(city.id) == null
                        && cargo.worker() == worker && cargo.amount() == FISH_FOOD && !cargo.reachedDepot(),
                        "只摘除这条真鱼，并由原猎人带八份渔获返程");
                var town = sim.civic().manage(city);
                town.stopHunt = true;
                assertFishingRefusedWhileCarrying();
                helper.assertTrue(town.stopHunt && cargo.equals(sim.civic().huntCargo(city.id)),
                        "捕鱼未受理时须保留停猎和原样返仓的货物");
                reload();
                helper.assertTrue(cargo.equals(sim.civic().huntCargo(city.id))
                        && sim.civic().fishingOrder(city.id) == null && !fish.isAlive(),
                        "持货途中读档应保留原猎人的渔获，鱼和捕鱼工单仍已消耗");
                assertEmptyStores();
                var carrier = sim.resident(worker);
                helper.assertTrue(sim.nearby().residentX(city, carrier) == cargo.lastX()
                        && sim.nearby().residentFeet(carrier) == cargo.lastY()
                        && sim.nearby().residentZ(city, carrier) == cargo.lastZ(), "持货读档应恢复原猎人的返程脚位");
                waitForDelivery(200);
            });
        }

        private void waitForDelivery(int remaining) {
            afterTicks(1, () -> {
                advance();
                if (city.food == 0) {
                    helper.assertTrue(remaining > 1, "原猎人应在时限内带渔获走到交粮点");
                    waitForDelivery(remaining - 1);
                    return;
                }
                assertSingleDelivery();
                reload();
                assertNoFish(FISHING_AREA);
                waitAfterDelivery(20);
            });
        }

        private void waitAfterDelivery(int remaining) {
            afterTicks(1, () -> {
                advance();
                assertSingleDelivery();
                if (remaining > 1) waitAfterDelivery(remaining - 1);
                else {
                    cleanup();
                    helper.succeed();
                }
            });
        }

        private void assertNoFish(CivicArea area) {
            boolean rejected = false;
            try {
                FoodOrder.fishAt(level, sim, city, area);
            } catch (IllegalArgumentException expected) {
                rejected = true;
            }
            helper.assertTrue(rejected && sim.civic().fishingOrder(city.id) == null, "没有可捕活鱼时应拒绝派工");
        }

        private void assertFishingRefusedWhileCarrying() {
            try {
                FoodOrder.fishAt(level, sim, city, FISHING_AREA);
            } catch (IllegalArgumentException rejected) {
                String message = rejected.getMessage();
                helper.assertTrue(message.contains("本次捕鱼未受理") && message.contains("回城"),
                        "拒绝要告诉玩家原猎人仍会携货回城");
                return;
            }
            helper.assertTrue(false, "已有猎获返仓时，捕鱼请求必须明确拒绝");
        }

        private void assertEmptyStores() {
            var town = sim.civic().town(city.id);
            helper.assertTrue(city.food == 0 && (town == null || town.game == 0) && sim.currentState().deliveries.isEmpty(),
                    "原猎人到交粮点前，粮仓和收粮记录都应为空");
        }

        private void assertSingleDelivery() {
            var deliveries = sim.currentState().deliveries;
            var town = sim.civic().town(city.id);
            helper.assertTrue(city.food == FISH_FOOD && town != null && town.game == FISH_FOOD && deliveries.size() == 1
                    && deliveries.getFirst().cityId() == city.id && deliveries.getFirst().game() == FISH_FOOD
                    && sim.civic().huntCargo(city.id) == null && sim.civic().fishingOrder(city.id) == null,
                    "真鱼只能交粮一次，仓库和收粮记录都应恰好增加八份");
        }

        private void reload() {
            var restored = new SandboxSim(SEED, BOARD_SIZE);
            restored.restoreState(SimStateRecord.decode(sim.currentState().encode()));
            restored.setSpeed(1);
            city = restored.city(city.id);
            sim = restored;
        }

        private void advance() {
            sim.pollAdvance();
            FoodOrder.tickHunts(level, sim);
        }

        private boolean isShallowWater(BlockPos feet) {
            return level.getFluidState(feet).is(FluidTags.WATER) && level.getBlockState(feet.below()).is(Blocks.STONE)
                    && level.getFluidState(feet.above()).isEmpty();
        }

        private void setBlock(BlockPos pos, BlockState state) {
            originalBlocks.put(pos, level.getBlockState(pos));
            level.setBlock(pos, state, BLOCK_FLAGS);
        }

        private void afterTicks(int delay, Runnable action) {
            helper.runAfterDelay(delay, () -> {
                try {
                    action.run();
                } catch (RuntimeException | Error error) {
                    cleanup();
                    throw error;
                }
            });
        }

        private void cleanup() {
            if (fish != null && !fish.isRemoved()) fish.discard();
            originalBlocks.forEach((pos, state) -> level.setBlock(pos, state, BLOCK_FLAGS));
            originalBlocks.clear();
            forcedChunks.forEach(chunk -> level.setChunkForced(chunk.x, chunk.z, false));
            forcedChunks.clear();
            level.getChunkSource().removeRegionTicket(RiverFishHabitatGameTest.FISH_TICKET, HOME, 3, HOME);
        }
    }
}
