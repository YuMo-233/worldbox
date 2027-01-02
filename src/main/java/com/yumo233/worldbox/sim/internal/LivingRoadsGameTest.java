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
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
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
                    check(usesCityStreet(level, route, source) && usesCityStreet(level, route, target),
                            "粮道须接通两城实际铺设的街道");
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

    private static boolean usesCityStreet(ServerLevel level, List<Point> route, City city) {
        var server = level.getServer();
        var plan = CityBuilder.planOf(server, city.id);
        var road = CityMaterial.of(city.tier).road();
        return route.stream().map(point -> surface(level, point.x(), point.z()))
                .anyMatch(pos -> road.equals(plan.blocks().get(pos.asLong()))
                        && road.equals(level.getBlockState(pos)) && CityBuilder.ownsBlock(server, pos));
    }

    private static BlockPos gradeCrossing(ServerLevel level, BlockPos source, BlockPos target, List<City> cities) {
        City sender = cities.getFirst();
        City receiver = cities.getLast();
        var west = approaches(level, sender, source, -1, cities);
        var east = approaches(level, receiver, target, 1, cities);
        // 两岸分别从实际连通的街道出发，优先选择总接驳距离最短的共同河段。
        var rows = IntStream.rangeClosed(Z - BANK_MARGIN + 2, Z + BANK_MARGIN - 2).boxed()
                .filter(row -> west.containsKey(row) && east.containsKey(row))
                .sorted(Comparator.comparingInt(row -> west.get(row).distance + east.get(row).distance))
                .toList();
        for (int row : rows) {
            var first = west.get(row);
            var last = east.get(row);
            int low = Math.max(first.minBankY(), last.minBankY());
            int high = Math.min(first.maxBankY(), last.maxBankY());
            if (low > high) continue;
            int riverY = Math.clamp((first.street.getY() + last.street.getY()) / 2, low, high);
            var river = new BlockPos(WATER_X, riverY, row);
            var grade = new ArrayList<>(first.gradeTo(riverY));
            grade.addAll(last.gradeTo(riverY));
            grade.add(river);
            if (grade.stream().anyMatch(pos -> !canGrade(level, pos, cities))) continue;
            for (BlockPos floor : grade) prepareColumn(level, floor, floor.equals(river));
            LOGGER.info("[living-roads] 实物接驳街口 {} / {}，路网出口 {} / {}，过河点 {}",
                    source, target, first.street, last.street, river);
            return river;
        }
        throw new AssertionError("两城街口之间无可用试验段 " + source + " -> " + target
                + "，可达河岸行数 " + west.size() + "/" + east.size() + "，两岸相对 " + rows.size());
    }

    private static Map<Integer, BankApproach> approaches(ServerLevel level, City city,
            BlockPos street, int side, List<City> cities) {
        var server = level.getServer();
        var plan = CityBuilder.planOf(server, city.id);
        var palette = CityMaterial.of(city.tier);
        var checked = new HashSet<BlockPos>();
        var streets = new ArrayDeque<BlockPos>();
        var exits = new ArrayList<BlockPos>();
        streets.add(street);
        checked.add(street);
        while (!streets.isEmpty()) {
            BlockPos pos = streets.removeFirst();
            boolean exit = false;
            for (var direction : Direction.Plane.HORIZONTAL) {
                BlockPos next = pos.relative(direction);
                int x = next.getX();
                int z = next.getZ();
                if (!inBank(x, z, side)) continue;
                BlockPos top = surface(level, x, z);
                var state = level.getBlockState(top);
                int radius = Math.max(Math.abs(x - city.x), Math.abs(z - city.z));
                int edge = plan.cityPlan().innerRadius();
                boolean road = radius <= edge && state.equals(palette.road());
                boolean platform = plan.platform() != null && radius > edge
                        && radius <= plan.platform().columnDelta().length / 2
                        && (state.equals(palette.groundTop()) || state.equals(palette.slope()));
                if ((road || platform) && state.equals(plan.blocks().get(top.asLong()))
                        && CityBuilder.ownsBlock(server, top) && level.getBlockState(top.above()).isAir()
                        && level.getBlockState(top.above(2)).isAir() && Math.abs(top.getY() - pos.getY()) <= 1) {
                    if (checked.add(top)) streets.addLast(top);
                } else if (canGrade(level, top, cities)) {
                    exit = true;
                }
            }
            if (exit) exits.add(pos);
        }

        var bank = new HashMap<Integer, BankApproach>();
        var frontier = new ArrayDeque<BankApproach>();
        var surveyed = new HashSet<BlockPos>();
        for (BlockPos exit : exits) frontier.addLast(new BankApproach(exit, exit, null, 0));
        while (!frontier.isEmpty()) {
            BankApproach entry = frontier.removeFirst();
            if (entry.pos.getX() == WATER_X + side && entry.distance > 0) bank.putIfAbsent(entry.pos.getZ(), entry);
            for (var direction : Direction.Plane.HORIZONTAL) {
                BlockPos next = entry.pos.relative(direction).atY(0);
                if (!inBank(next.getX(), next.getZ(), side) || !surveyed.add(next)) continue;
                BlockPos top = surface(level, next.getX(), next.getZ());
                if (canGrade(level, top, cities)) {
                    frontier.addLast(new BankApproach(top, entry.street, entry, entry.distance + 1));
                }
            }
        }
        LOGGER.info("[living-roads] 街口 {}：{} 格相连城街、{} 处可修接驳、{} 行可到河岸",
                street, checked.size(), exits.size(), bank.size());
        return bank;
    }

    private static boolean inBank(int x, int z, int side) {
        return x >= SOURCE_X - BANK_MARGIN && x <= TARGET_X + BANK_MARGIN
                && (x - WATER_X) * side > 0 && Math.abs(z - Z) <= BANK_MARGIN - 2;
    }

    private record BankApproach(BlockPos pos, BlockPos street, BankApproach previous, int distance) {
        int minBankY() { return street.getY() - distance; }
        int maxBankY() { return street.getY() + distance; }

        List<BlockPos> gradeTo(int bankY) {
            var grade = new ArrayList<BlockPos>(distance);
            for (BankApproach step = this; step.distance > 0; step = step.previous) {
                int y = street.getY() + Math.round((float) (bankY - street.getY()) * step.distance / distance);
                grade.add(step.pos.atY(y));
            }
            return grade;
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
                    IntercityTraffic.depotPoint(sim, source), IntercityTraffic.depotPoint(sim, target));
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
