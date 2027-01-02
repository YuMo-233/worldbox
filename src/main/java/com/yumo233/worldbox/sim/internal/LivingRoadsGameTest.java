package com.yumo233.worldbox.sim.internal;

import com.mojang.authlib.GameProfile;
import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.build.CityMaterial;
import com.yumo233.worldbox.far.SandboxHeightmapFactory;
import com.yumo233.worldbox.game.GamePhase;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.game.TrialLobby;
import com.yumo233.worldbox.game.TrialOpening;
import com.yumo233.worldbox.gametest.SandboxLevelFixture;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.internal.SiteSelector.Point;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.levelgen.Heightmap;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** 用实物试玩、真实城街口与水道核对粮运从出库到归仓的全过程。 */
@GameTestHolder("living_roads")
@PrefixGameTestTemplate(false)
public final class LivingRoadsGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-gametest");
    private static final long SEED = -3494143369340598645L;
    private static final int SIZE = 1024;
    private static final int SOURCE_X = SIZE / 2 - 35;
    private static final int TARGET_X = SOURCE_X + 96;
    private static final int WATER_X = (SOURCE_X + TARGET_X) / 2;
    private static final int Z = SIZE / 2 - 12;
    private static final int SEA_LEVEL = SandboxParams.SEA_LEVEL;
    private static final int POPULATION = 80;
    private static final int BANK_MARGIN = 36;
    private static final int CHANNEL_HALF_LENGTH = 140;
    private static final int MARCH_SPEED = 4;
    private static final int WAIT_TICKS = 360;

    @GameTest(template = "empty", batch = "living_roads", timeoutTicks = WAIT_TICKS + 4)
    public static void physical_opening_builds_bridge_for_grain_and_returns_stranded_cargo(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        SandboxParams previous = SandboxParams.get();
        TrialOpening opening = new TrialOpening();
        List<ChunkPos> forced = new ArrayList<>();
        SandboxParams.set(new SandboxParams(SIZE));
        try {
            GameService.resetForTesting(server);
            ServerLevel original = SandboxLevelFixture.get(server);
            check(original != null, "沙盘维度未就绪");
            SimHost.clearSaved(server);
            SimHost.reset(server);
            checkOutcome(GameService.setRule(server, "worldSeed", Long.toString(SEED)));
            checkOutcome(GameService.setRule(server, "startPopulation", Integer.toString(POPULATION)));
            checkOutcome(GameService.setRule(server, "marchSpeedBlocksPerDay", Integer.toString(MARCH_SPEED)));
            checkOutcome(GameService.setRule(server, "settleMinDistance",
                    Integer.toString(SandboxSim.MIN_SETTLE_DISTANCE)));
            UUID id = new UUID(0, SEED);
            var profile = new GameProfile(id, "TrialRoads");
            var cookie = CommonListenerCookie.createInitial(profile, false);
            var host = new ServerPlayer(server, original, profile, cookie.clientInformation());
            var lobby = new TrialLobby(id);
            check(lobby.upsertPlayer(id, profile.getName()), "房主未能报名");
            checkOutcome(opening.open(host, lobby));
            check(lobby.chooseRole(id, TrialLobby.Role.PARTICIPANT), "房主未能参战");
            opening.refreshStarts(server, lobby);
            var start = new TrialLobby.Start("roads-capital", SOURCE_X, Z);
            check(lobby.setStarts(List.of(start)), "无法选择固定首都测试坐标");
            check(lobby.updateProfile(id, "铺路王国", "发粮城", lobby.snapshot().flagColors().getFirst()),
                    "无法设置开局资料");
            check(lobby.chooseStart(id, start.id()) && lobby.setReady(id, true), "无法确认首都与准备状态");
            check(lobby.tick(1L).isEmpty(), "报名应先进入倒数");
            ServerLevel level = SandboxLevelFixture.get(server);
            keepConstructionChunksLoaded(level, forced);
            prepareBanksAndChannel(level);
            checkOutcome(opening.start(server, lobby.tick(1L + TrialLobby.COUNTDOWN_MILLIS).orElseThrow()));
            check(lobby.completeStart(), "试玩大厅未确认开跑");
            SandboxSim sim = SimHost.peek(server);
            check(GameService.isTrial(server) && GameService.state(server).phase() == GamePhase.RUNNING
                    && sim != null && sim.size() == SIZE && sim.usesPhysicalFood() && sim.speed() == 1
                    && sim.marchSpeed() == MARCH_SPEED && sim.cities().size() == 1, "实物试玩开局状态不符");
            City source = sim.cities().iterator().next();
            check(source.x == SOURCE_X && source.z == Z && source.population == POPULATION, "首都坐标或人口不符");
            City target = sim.city(sim.foundCity(source.polityId, TARGET_X, Z, POPULATION, "收粮城"));
            for (City city : List.of(source, target)) city.wood = city.stone = 1500;
            CityBuilder.placeCapital(server, level, sim, target);
            for (int i = 0; i < 80; i++) {
                CityBuilder.tick(server, level, sim);
                if (CityBuilder.planOf(server, source.id) != null && CityBuilder.planOf(server, target.id) != null
                        && CityBuilder.constructionStage(server, source.id) == null
                        && CityBuilder.constructionStage(server, target.id) == null) break;
            }
            check(CityBuilder.planOf(server, source.id) != null && CityBuilder.planOf(server, target.id) != null,
                    "两城必须先生成实际施工规划");
            var delivery = new Delivery(sim, source, target);
            BlockPos sourceStreet = facingStreet(level, source, 1);
            BlockPos targetStreet = facingStreet(level, target, -1);
            BlockPos river = gradeCrossing(level, sourceStreet, targetStreet, List.of(source, target));
            check(level.getBlockState(river).is(Blocks.WATER) && level.getBlockState(river.below()).is(Blocks.WATER),
                    "开工前两层真实河水应隔开两城");
            delivery.checkBeforeRoad();
            helper.startSequence().thenExecuteFor(WAIT_TICKS, () -> {
                try {
                    check(sim.day() == 0, "道路验收前应仍在实物开局的第一天");
                    var route = delivery.route();
                    if (route == null) return;
                    var waterCrossing = route.stream().filter(point -> point.x() == WATER_X).findFirst().orElseThrow();
                    BlockPos bridge = surface(level, waterCrossing.x(), waterCrossing.z());
                    check(route.contains(new Point(sourceStreet.getX(), Z))
                            && route.contains(new Point(targetStreet.getX(), Z)), "粮道须接通两城已铺街口");
                    var slab = level.getBlockState(bridge);
                    check(slab.is(Blocks.OAK_SLAB) && slab.getValue(SlabBlock.TYPE) == SlabType.TOP
                            && slab.getValue(SlabBlock.WATERLOGGED) && level.getBlockState(bridge.below()).is(Blocks.WATER),
                            "粮道须实际跨过水下仍有水的桥板");
                    check(route.stream().map(point -> surface(level, point.x(), point.z()))
                            .anyMatch(pos -> level.getBlockState(pos).is(Blocks.POLISHED_ANDESITE)
                                    && !CityBuilder.ownsBlock(server, pos)), "桥外也应铺设城际石路");
                    delivery.checkDeliveryAndBreak(level, bridge);
                } catch (RuntimeException | AssertionError failure) {
                    finish(helper, server, opening, previous, forced, failure);
                    return;
                }
                finish(helper, server, opening, previous, forced, null);
            }).thenExecute(() -> finish(helper, server, opening, previous, forced,
                    new AssertionError("等待正式服务器施工未打通粮道")));
        } catch (RuntimeException | AssertionError failure) {
            finish(helper, server, opening, previous, forced, failure);
        }
    }

    private static void keepConstructionChunksLoaded(ServerLevel level, List<ChunkPos> forced) {
        for (int x = (SOURCE_X - BANK_MARGIN - 1) >> 4; x <= (TARGET_X + BANK_MARGIN + 1) >> 4; x++) {
            for (int z = (Z - BANK_MARGIN - 1) >> 4; z <= (Z + BANK_MARGIN + 1) >> 4; z++) {
                if (level.setChunkForced(x, z, true)) forced.add(new ChunkPos(x, z));
                level.getChunk(x, z);
            }
        }
    }

    private static void prepareBanksAndChannel(ServerLevel level) {
        // 城建规划使用生成器底图。保留两城自然标高，水道延伸到粮运寻路半径以外。
        var terrain = SandboxHeightmapFactory.baseMap(level, SIZE, SEA_LEVEL);
        for (int z = Z - CHANNEL_HALF_LENGTH; z <= Z + CHANNEL_HALF_LENGTH; z++) {
            level.getChunk(WATER_X >> 4, z >> 4);
            int left = Math.abs(z - Z) <= BANK_MARGIN ? SOURCE_X - BANK_MARGIN : WATER_X;
            int right = Math.abs(z - Z) <= BANK_MARGIN ? TARGET_X + BANK_MARGIN : WATER_X;
            for (int x = left; x <= right; x++) {
                boolean channel = x == WATER_X;
                int y = channel ? SEA_LEVEL : terrain.topSolidAt(x, z);
                prepareColumn(level, new BlockPos(x, y, z), channel);
            }
        }
    }

    private static BlockPos facingStreet(ServerLevel level, City city, int direction) {
        var plan = CityBuilder.planOf(level.getServer(), city.id);
        var street = surface(level, city.x + direction * plan.cityPlan().innerRadius(), Z);
        check(level.getBlockState(street).equals(CityMaterial.of(city.tier).road())
                && CityBuilder.ownsBlock(level.getServer(), street), "须先铺成面向河道的正式街口 " + street);
        return street;
    }

    private static BlockPos gradeCrossing(ServerLevel level, BlockPos source, BlockPos target, List<City> cities) {
        // 从两条已铺主街出发，优先找短小的折线，绕开城建和农田。选定整条线路后才动方块。
        for (int offset = 0; offset <= BANK_MARGIN - 2; offset++) {
            for (int sign : offset == 0 ? new int[]{1} : new int[]{1, -1}) {
                int row = Z + sign * offset;
                for (int firstTurn = source.getX() + 1; firstTurn < WATER_X - 1; firstTurn++) {
                    for (int lastTurn = target.getX() - 1; lastTurn > WATER_X + 1; lastTurn--) {
                        List<BlockPos> grade = crossingProfile(source, target, firstTurn, lastTurn, row);
                        if (grade.isEmpty() || grade.stream().anyMatch(pos -> !canGrade(level, pos, cities))) continue;
                        BlockPos river = null;
                        for (BlockPos floor : grade) {
                            boolean channel = floor.getX() == WATER_X;
                            prepareColumn(level, floor, channel);
                            if (channel) river = floor;
                        }
                        LOGGER.info("[living-roads] 实物接驳街口 {} -> {}，绕行 {} 格，水面 {}",
                                source, target, offset, river);
                        return river;
                    }
                }
            }
        }
        throw new AssertionError("两城街口之间没有避开城建与农田的试验段 " + source + " -> " + target);
    }

    private static List<BlockPos> crossingProfile(BlockPos source, BlockPos target, int firstTurn, int lastTurn, int row) {
        List<BlockPos> path = new ArrayList<>();
        path.add(source);
        appendStraight(path, firstTurn, Z);
        appendStraight(path, firstTurn, row);
        appendStraight(path, lastTurn, row);
        appendStraight(path, lastTurn, Z);
        appendStraight(path, target.getX(), Z);
        int span = path.size() - 1;
        int rise = target.getY() - source.getY();
        if (Math.abs(rise) > span - 2) return List.of();
        int bank = firstTurn - source.getX() + Math.abs(row - Z) + WATER_X - 1 - firstTurn;
        List<BlockPos> grade = new ArrayList<>(span - 1);
        for (int step = 1; step < span; step++) {
            // 河道和紧邻两岸等高，其余相邻格最多差一级。
            int ramp = Math.min(step, bank) + Math.max(0, step - bank - 2);
            int y = source.getY() + Math.round((float) rise * ramp / (span - 2));
            grade.add(path.get(step).atY(y));
        }
        return grade;
    }

    private static void appendStraight(List<BlockPos> path, int x, int z) {
        BlockPos last = path.getLast();
        int dx = Integer.compare(x, last.getX());
        int dz = Integer.compare(z, last.getZ());
        while (last.getX() != x || last.getZ() != z) {
            last = last.offset(dx, 0, dz);
            path.add(last);
        }
    }

    private static boolean canGrade(ServerLevel level, BlockPos floor, List<City> cities) {
        var server = level.getServer();
        int x = floor.getX();
        int z = floor.getZ();
        for (City city : cities) {
            var plan = CityBuilder.planOf(server, city.id);
            if (Math.max(Math.abs(x - city.x), Math.abs(z - city.z)) <= plan.cityPlan().innerRadius()) return false;
            if (plan.annexes().stream().anyMatch(area -> x >= area.minX() && x <= area.maxX()
                    && z >= area.minZ() && z <= area.maxZ())) return false;
            for (var farm : CityBuilder.farmSlotsOf(server, city.id)) {
                if (x >= farm.minX() && x <= farm.maxX() && z >= farm.minZ() && z <= farm.maxZ()) return false;
                BlockPos water = farm.waterSource();
                if (water != null && water.getX() == x && water.getZ() == z) return false;
            }
        }
        int top = surface(level, x, z).getY();
        for (int y = Math.min(top, floor.getY() - 3); y <= Math.max(top, floor.getY() + 2); y++) {
            if (CityBuilder.ownsBlock(server, floor.atY(y))) return false;
        }
        return true;
    }

    private static void prepareColumn(ServerLevel level, BlockPos floor, boolean channel) {
        int x = floor.getX();
        int y = floor.getY();
        int z = floor.getZ();
        int top = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
        for (int clearY = y + 1; clearY < top; clearY++) {
            var above = new BlockPos(x, clearY, z);
            if (!level.getBlockState(above).isAir()) {
                level.setBlock(above, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            }
        }
        for (int fillY = top; fillY < y - 2; fillY++) {
            level.setBlock(new BlockPos(x, fillY, z), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
        level.setBlock(floor.below(2), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
        level.setBlock(floor.below(), (channel ? Blocks.WATER : Blocks.DIRT).defaultBlockState(), Block.UPDATE_CLIENTS);
        level.setBlock(floor, (channel ? Blocks.WATER : Blocks.GRASS_BLOCK).defaultBlockState(), Block.UPDATE_CLIENTS);
        SimHost.refreshTerrainColumn(level, x, z, channel ? y - 2 : y);
    }

    private static BlockPos surface(ServerLevel level, int x, int z) {
        return new BlockPos(x, level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) - 1, z);
    }

    private record Delivery(SandboxSim sim, City source, City target) {
        private List<Point> route() {
            return IntercityTraffic.route(sim, source.polityId, target.polityId,
                    new Point(source.x, source.z), new Point(target.x, target.z));
        }

        private void checkBeforeRoad() {
            source.food = source.population * SimRules.FOOD_STORE_MAX_DAYS;
            target.food = 0;
            check(route() == null, "有水道隔开的两城开局应无法互运");
            long total = totalGrain();
            settleRelief();
            check(loads().isEmpty() && target.food == 0 && totalGrain() == total, "断水路时粮食不得出库");
        }

        private void checkDeliveryAndBreak(ServerLevel level, BlockPos bridge) {
            int senderBefore = source.food;
            int receiverBefore = target.food;
            long total = totalGrain();
            settleRelief();
            GrainShipment outbound = onlyLoad();
            int amount = outbound.amount();
            check(amount > 0 && source.food == senderBefore - amount && target.food == receiverBefore
                    && totalGrain() == total, "粮食须先从发粮城库存转入在途账");
            // 继续使用正式日结的调粮阶段，逐次检查在途量和库存，口粮消耗留在其它日结阶段。
            int travelDays = 0;
            while (target.food == receiverBefore && travelDays < TARGET_X - SOURCE_X) {
                travelDays++;
                settleRelief();
                check(totalGrain() == total, "运粮前进期间应守恒");
            }
            check(target.food == receiverBefore + amount && travelDays > 1, "收粮城应在粮队行进后收到整批实粮");
            int receiverAfterArrival = target.food;
            // 健康路面上再发一单，行进到发粮侧后拆桥。若到货同回合已再发一单，沿用该单。
            if (loads().isEmpty()) settleRelief();
            GrainShipment second = onlyLoad();
            settleRelief();
            GrainShipment moving = onlyLoad();
            check(moving.currentX() < WATER_X && (moving.currentX() != second.currentX()
                    || moving.currentZ() != second.currentZ()) && totalGrain() == total, "第二批粮必须已在桥前途中");
            level.setBlock(bridge, Blocks.WATER.defaultBlockState(), Block.UPDATE_ALL);
            SimHost.refreshTerrainSurface(level, bridge.getX(), bridge.getZ());
            check(level.getBlockState(bridge).is(Blocks.WATER) && route() == null, "拆掉实物桥板后粮道应立即失效");
            int senderAfterDispatch = source.food;
            for (int i = 0; i < TARGET_X - SOURCE_X && !loads().isEmpty(); i++) {
                settleRelief();
                check(totalGrain() == total && target.food == receiverAfterArrival, "断桥返程守恒且不能再送达");
                check(loads().isEmpty() || onlyLoad().returning(), "断桥后在途粮须改为返程");
            }
            check(loads().isEmpty() && source.food == senderAfterDispatch + moving.amount(), "余粮须全数返还原粮仓");
            var notices = sim.drainFrontierNotices();
            check(notices.stream().anyMatch(notice -> notice.polityId() == target.polityId
                            && notice.message().contains(target.name + "收到救济粮 " + amount))
                    && notices.stream().anyMatch(notice -> notice.polityId() == source.polityId
                            && notice.message().contains("无法送达，粮队开始返程")), "同国玩家应收到到货和断桥返程消息");
            LOGGER.info("[living-roads] 桥板={} 到货={} 运粮日={} 收粮城库存={}->{} 断桥返仓={} 总粮={}",
                    bridge, amount, travelDays, receiverBefore, receiverAfterArrival, moving.amount(), total);
        }

        private void settleRelief() {
            GrainRelief.distribute(sim, List.of(harvest(source), harvest(target)));
        }

        private static DayLedger.Harvest harvest(City city) {
            return new DayLedger.Harvest(city, 0, false, null, city.food, 0, city.population, null);
        }

        private long totalGrain() {
            return (long) source.food + target.food + loads().stream().mapToLong(GrainShipment::amount).sum();
        }

        private List<GrainShipment> loads() {
            return sim.diplomacy().grainShipments.snapshot();
        }

        private GrainShipment onlyLoad() {
            var shipments = loads();
            check(shipments.size() == 1, "应恰有一支在途粮队，实际 " + shipments.size());
            return shipments.getFirst();
        }
    }

    private static void finish(GameTestHelper helper, MinecraftServer server, TrialOpening opening,
                               SandboxParams previous, List<ChunkPos> forced, Throwable failure) {
        try {
            if (!forced.isEmpty()) {
                ServerLevel level = SandboxLevelFixture.get(server);
                forced.forEach(chunk -> level.setChunkForced(chunk.x, chunk.z, false));
            }
            opening.close(server);
            if (GameService.isTrial(server)) GameService.end(server);
        } catch (RuntimeException cleanupFailure) {
            if (failure == null) failure = cleanupFailure;
            else failure.addSuppressed(cleanupFailure);
        } finally {
            CityBuilder.forceActive(server, false);
            GameService.resetForTesting(server);
            SimHost.clearSaved(server);
            SimHost.reset(server);
            SandboxParams.set(previous);
        }
        if (failure == null) helper.succeed();
        else {
            LOGGER.error("[living-roads] 实物粮道验证失败", failure);
            helper.fail(failure.getMessage());
        }
    }

    private static void checkOutcome(GameService.Outcome outcome) {
        check(outcome.ok(), outcome.message());
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
