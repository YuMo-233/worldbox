package com.yumo233.worldbox.entity;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import com.mojang.authlib.GameProfile;
import com.mojang.logging.LogUtils;
import com.yumo233.worldbox.sim.Army;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.Stance;
import com.yumo233.worldbox.sim.internal.FrontBattle;
import com.yumo233.worldbox.sim.internal.SandboxSim;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.slf4j.Logger;

@GameTestHolder("realm_army")
@PrefixGameTestTemplate(false)
public final class RealmArmyGameTest {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int SIZE = 512;
    private static final int TROOPS_PER_ARMY = 100;
    private static final int BODIES_PER_ARMY = 32;
    private static final BlockPos SITE = new BlockPos(SIZE / 2 + 8, 200, SIZE / 2 + 8);
    private static final int ARENA_RADIUS = 18;
    private static final int LAST_TICK = 550;

    @GameTest(template = "empty", batch = "realm_army", timeoutTicks = 560)
    public static void real_armies_deploy_fight_and_return_to_simulation(GameTestHelper helper) {
        new Trial(helper).start();
    }

    private enum Stage { LOAD, FIELD_DEPLOY, FIELD_COMBAT, FIELD_EXIT, FIELD_SETTLED, SIEGE_DEPLOY, SIEGE_COMBAT }

    private static final class Trial {
        private final GameTestHelper helper;
        private final ServerLevel level;
        private final FakePlayer observer;
        private final List<ChunkPos> chunks = new ArrayList<>();
        private final List<ChunkPos> forcedHere = new ArrayList<>();
        private final Map<BlockPos, BlockState> original = new LinkedHashMap<>();
        private final AABB bounds = new AABB(SITE).inflate(40);
        private final Metrics fieldMetrics = new Metrics();
        private final Metrics siegeMetrics = new Metrics();
        private Stage stage = Stage.LOAD;
        private SandboxSim sim;
        private Army attacker;
        private Army defender;
        private City target;
        private FrontBattle.View initial;
        private double openingGap;
        private double closestGap;
        private int fieldMeleeLosses;
        private int nearAttackerLosses;
        private int nearDefenderLosses;
        private int initialSiegeGuard;
        private boolean finished;

        Trial(GameTestHelper helper) {
            this.helper = helper;
            level = helper.getLevel();
            observer = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "RealmArmyTest"));
            moveObserver(0);
        }

        void start() {
            try {
                for (int x = (SITE.getX() - ARENA_RADIUS) >> 4; x <= (SITE.getX() + ARENA_RADIUS) >> 4; x++) {
                    for (int z = (SITE.getZ() - ARENA_RADIUS) >> 4; z <= (SITE.getZ() + ARENA_RADIUS) >> 4; z++) {
                        ChunkPos chunk = new ChunkPos(x, z);
                        chunks.add(chunk);
                        if (level.setChunkForced(x, z, true)) forcedHere.add(chunk);
                    }
                }
                helper.onEachTick(this::tick);
            } catch (RuntimeException | AssertionError error) {
                close();
                throw error;
            }
        }

        private void tick() {
            if (finished) return;
            // 只在调用战场入口时提供观察位置。真实区块票和实体 tick 由服务器处理。
            level.players().add(observer);
            try {
                helper.assertTrue(helper.getTick() < LAST_TICK, "未完成阶段 " + stage + "，实体峰值 "
                        + fieldMetrics.peak + "/" + siegeMetrics.peak + "，最近交战距离 " + closestGap);
                if (advance()) {
                    finished = true;
                    close();
                    helper.succeed();
                }
            } catch (RuntimeException | AssertionError error) {
                close();
                throw error;
            } finally {
                level.players().remove(observer);
            }
        }

        private boolean advance() {
            return switch (stage) {
                case LOAD -> load();
                case FIELD_DEPLOY -> deployField();
                case FIELD_COMBAT -> fightField();
                case FIELD_EXIT -> leaveField();
                case FIELD_SETTLED -> startSiege();
                case SIEGE_DEPLOY -> deploySiege();
                case SIEGE_COMBAT -> fightSiege();
            };
        }

        private boolean load() {
            if (chunks.stream().anyMatch(chunk -> !EntityActivation.entityTicking(level,
                    chunk.getMiddleBlockX(), chunk.getMiddleBlockZ()))) return false;
            for (int x = -ARENA_RADIUS; x <= ARENA_RADIUS; x++) {
                for (int z = -ARENA_RADIUS; z <= ARENA_RADIUS; z++) {
                    place(SITE.offset(x, 0, z), Blocks.STONE.defaultBlockState());
                }
            }
            wall(-1);
            startBattle(false);
            openingGap = Double.POSITIVE_INFINITY;
            closestGap = Double.POSITIVE_INFINITY;
            stage = Stage.FIELD_DEPLOY;
            return false;
        }

        private void startBattle(boolean siege) {
            sim = new SandboxSim(20261206L, SIZE);
            int west = sim.foundPolity("试验西军", 0xffaa3333);
            int east = sim.foundPolity("试验东军", 0xff3355aa);
            int x = SITE.getX();
            int z = SITE.getZ();
            City home = sim.city(sim.foundCityForce(west, x - 48, z, 1000, "西城"));
            target = sim.city(sim.foundCityForce(east, siege ? x : x + 48, z, siege ? 40 : 1000, "东城"));
            sim.setStance(west, east, Stance.WAR);
            attacker = sim.army(sim.spawnArmy(home.id, siege ? 12 : TROOPS_PER_ARMY));
            defender = siege ? null : sim.army(sim.spawnArmy(target.id, TROOPS_PER_ARMY));
            sim.orderArmy(attacker.id, target.id);
            musterAtSite(attacker);
            if (defender != null) musterAtSite(defender);
            FrontBattle.attach(sim, (bx, bz) -> NearBattlefield.inReach(level, bx, bz));
            helper.assertTrue(NearBattlefield.inReach(level, x, z), "近景观察位置和战场区块必须生效");
            sim.tick();
            List<FrontBattle.View> contacts = FrontBattle.active(sim);
            helper.assertValueEqual(contacts.size(), 1, "真实模拟接敌数");
            initial = contacts.getFirst();
            helper.assertValueEqual(initial.siege(), siege, "模拟接敌类型");
            helper.assertValueEqual(initial.x(), x, "接敌横坐标");
            helper.assertValueEqual(initial.z(), z, "接敌纵坐标");
            helper.assertTrue(sim.drainBattles().isEmpty(), "近景接敌时不能先由远景判伤");
        }

        private void musterAtSite(Army army) {
            army.x = SITE.getX();
            army.z = SITE.getZ();
        }

        private boolean deployField() {
            List<RealmSoldier> bodies = battleTick(fieldMetrics);
            List<RealmSoldier> west = livingSide(bodies, initial.attackerPolity());
            List<RealmSoldier> east = livingSide(bodies, initial.defenderPolity());
            if (!west.isEmpty() && !east.isEmpty() && !Double.isFinite(openingGap)) openingGap = gap(west, east);
            if (west.size() < BODIES_PER_ARMY || east.size() < BODIES_PER_ARMY) return false;
            assertFormation(west, -1);
            assertFormation(east, 1);
            helper.assertValueEqual(initial.attackers(), TROOPS_PER_ARMY, "攻方账面初始人数");
            helper.assertValueEqual(initial.defenders(), TROOPS_PER_ARMY, "守方账面初始人数");
            helper.assertTrue(openingGap >= 7.0, "两军必须从远于近战范围的位置布开");
            helper.assertTrue(attacker.strength == TROOPS_PER_ARMY && defender.strength == TROOPS_PER_ARMY,
                    "开战前隔着实墙，任何一方都不应扣兵");
            wall(ARENA_RADIUS);
            stage = Stage.FIELD_COMBAT;
            return false;
        }

        private void assertFormation(List<RealmSoldier> side, int direction) {
            helper.assertValueEqual(side.size(), BODIES_PER_ARMY, "每方真身数量");
            helper.assertValueEqual(side.stream().mapToInt(RealmSoldier::unitCount).sum(), TROOPS_PER_ARMY, "每方代表人数");
            List<RealmSoldier> reserves = side.stream().filter(soldier -> soldier.unitCount() > 1).toList();
            helper.assertValueEqual(reserves.size(), 8, "只允许最后一排八个位置合并超额兵员");
            Set<Integer> lanes = reserves.stream().map(RealmSoldier::getBlockZ).collect(Collectors.toSet());
            helper.assertValueEqual(lanes.size(), 8, "后排应占八列");
            helper.assertTrue(reserves.stream().allMatch(soldier -> direction * (soldier.getBlockX() - SITE.getX()) == 13),
                    "聚合真身必须全部留在本方最后一排");
        }

        private boolean fightField() {
            List<RealmSoldier> bodies = battleTick(fieldMetrics);
            closestGap = Math.min(closestGap,
                    gap(livingSide(bodies, initial.attackerPolity()), livingSide(bodies, initial.defenderPolity())));
            fieldMeleeLosses = 2 * TROOPS_PER_ARMY - attacker.strength - defender.strength;
            if (fieldMeleeLosses == 0) return false;
            helper.assertTrue(closestGap <= 3.0 && closestGap + 2.0 < openingGap, "两军走近接触后才产生伤亡");
            nearAttackerLosses = TROOPS_PER_ARMY - attacker.strength;
            nearDefenderLosses = TROOPS_PER_ARMY - defender.strength;
            helper.assertTrue(sim.drainBattles().isEmpty(), "仍存活的双方应继续接战");
            moveObserver(100);
            stage = Stage.FIELD_EXIT;
            return false;
        }

        private boolean leaveField() {
            helper.assertFalse(NearBattlefield.inReach(level, SITE.getX(), SITE.getZ()), "远离后应退出近景");
            helper.assertTrue(battleTick(fieldMetrics).isEmpty(), "退出近景后真身须全部回收");
            helper.assertTrue(FrontBattle.active(sim).isEmpty(), "战斗必须交回远景模拟");
            var reports = sim.drainBattles();
            helper.assertValueEqual(reports.size(), 1, "远景只能结算一次");
            var report = reports.getFirst();
            helper.assertValueEqual(report.attackerLosses(), TROOPS_PER_ARMY - attacker.strength, "攻方总伤亡对账");
            helper.assertValueEqual(report.defenderLosses(), TROOPS_PER_ARMY - defender.strength, "守方总伤亡对账");
            helper.assertTrue(report.attackerLosses() >= nearAttackerLosses && report.defenderLosses() >= nearDefenderLosses,
                    "远景结算必须保留已扣的近景伤亡");
            stage = Stage.FIELD_SETTLED;
            return false;
        }

        private boolean startSiege() {
            helper.assertTrue(battleTick(fieldMetrics).isEmpty() && sim.drainBattles().isEmpty(), "交回远景后不能再次结算");
            helper.assertValueEqual(fieldMetrics.peak, 64, "百人对百人场景的实体峰值");
            moveObserver(0);
            wall(-1);
            startBattle(true);
            initialSiegeGuard = initial.defenders();
            helper.assertTrue(initialSiegeGuard > 0 && initialSiegeGuard < BODIES_PER_ARMY, "攻城用例需要少量真实守军");
            stage = Stage.SIEGE_DEPLOY;
            return false;
        }

        private boolean deploySiege() {
            List<RealmSoldier> bodies = battleTick(siegeMetrics);
            List<RealmSoldier> west = livingSide(bodies, initial.attackerPolity());
            List<RealmSoldier> east = livingSide(bodies, initial.defenderPolity());
            if (west.size() < initial.attackers() || east.size() < initialSiegeGuard) return false;
            helper.assertValueEqual(west.size(), initial.attackers(), "攻城小队逐人生成");
            helper.assertValueEqual(east.size(), initialSiegeGuard, "驻军逐人生成");
            helper.assertTrue(bodies.stream().allMatch(soldier -> soldier.unitCount() == 1), "小战任何实体只能代表一人");
            helper.assertTrue(west.stream().allMatch(soldier -> soldier.getBlockX() < SITE.getX())
                    && east.stream().allMatch(soldier -> soldier.getBlockX() > SITE.getX()), "城墙内外各自列阵");
            helper.assertValueEqual(target.troops, initialSiegeGuard, "闭门集结期间守军不减员");
            wall(3);
            stage = Stage.SIEGE_COMBAT;
            return false;
        }

        private boolean fightSiege() {
            battleTick(siegeMetrics);
            List<FrontBattle.View> contacts = FrontBattle.active(sim);
            int guardLosses;
            if (!contacts.isEmpty()) {
                var siege = contacts.getFirst();
                helper.assertValueEqual(siege.defenders(), target.troops, "守军接敌人数与城防账本一致");
                guardLosses = initialSiegeGuard - target.troops;
                if (guardLosses <= 0) return false;
            } else {
                var reports = sim.drainBattles();
                helper.assertValueEqual(reports.size(), 1, "攻城结束需要唯一结算");
                guardLosses = reports.getFirst().defenderLosses();
                helper.assertTrue(guardLosses > 0, "开门交战后，真实伤亡要进入城防账本");
            }
            LOGGER.info("realm_army field openingGap={} closestGap={}", openingGap, closestGap);
            fieldMetrics.log("field", fieldMeleeLosses);
            siegeMetrics.log("siege", guardLosses);
            return true;
        }

        private List<RealmSoldier> battleTick(Metrics metrics) {
            long start = System.nanoTime();
            NearBattlefield.tick(level, sim);
            FrontBattle.reconcile(sim, NearBattlefield::stalled);
            long elapsed = System.nanoTime() - start;
            List<RealmSoldier> bodies = level.getEntitiesOfClass(RealmSoldier.class, bounds,
                    soldier -> soldier.battleId() == initial.id());
            var server = level.getServer();
            long[] times = server.getTickTimesNanos();
            long previousServerTick = times[Math.floorMod(server.getTickCount() - 1, times.length)];
            metrics.add(elapsed, bodies.size(), previousServerTick);
            return bodies;
        }

        private void moveObserver(int away) {
            observer.moveTo(SITE.getX() + 0.5, SITE.getY() + 10.0, SITE.getZ() + 0.5 + away, 0.0f, 0.0f);
        }

        private void wall(int openWidth) {
            for (int z = -ARENA_RADIUS; z <= ARENA_RADIUS; z++) {
                BlockState state = (Math.abs(z) <= openWidth ? Blocks.AIR : Blocks.STONE).defaultBlockState();
                for (int y = 1; y <= 3; y++) place(SITE.offset(0, y, z), state);
            }
        }

        private void place(BlockPos pos, BlockState block) {
            original.putIfAbsent(pos, level.getBlockState(pos));
            level.setBlockAndUpdate(pos, block);
        }

        private void close() {
            if (sim != null) NearBattlefield.tick(level, null);
            original.forEach(level::setBlockAndUpdate);
            original.clear();
            forcedHere.forEach(chunk -> level.setChunkForced(chunk.x, chunk.z, false));
            forcedHere.clear();
        }
    }

    private static List<RealmSoldier> livingSide(List<RealmSoldier> bodies, int polity) {
        return bodies.stream().filter(soldier -> soldier.isAlive() && soldier.polityId() == polity).toList();
    }

    private static double gap(List<RealmSoldier> west, List<RealmSoldier> east) {
        double nearest = Double.POSITIVE_INFINITY;
        for (RealmSoldier left : west) {
            for (RealmSoldier right : east) nearest = Math.min(nearest, left.distanceToSqr(right));
        }
        return Math.sqrt(nearest);
    }

    private static final class Metrics {
        private int ticks;
        private int peak;
        private long elapsedNanos;
        private long slowestNanos;
        private long serverNanos;
        private long slowestServerNanos;

        void add(long elapsed, int entities, long previousServerTick) {
            ticks++;
            peak = Math.max(peak, entities);
            elapsedNanos += elapsed;
            slowestNanos = Math.max(slowestNanos, elapsed);
            serverNanos += previousServerTick;
            slowestServerNanos = Math.max(slowestServerNanos, previousServerTick);
        }

        void log(String phase, int nearLosses) {
            LOGGER.info("realm_army phase={} ticks={} peakEntities={} meanBattleTickUs={} maxBattleTickUs={}"
                            + " meanPreviousServerTickMs={} maxPreviousServerTickMs={} nearLosses={}",
                    phase, ticks, peak, elapsedNanos / (1000.0 * ticks), slowestNanos / 1000.0,
                    serverNanos / (1_000_000.0 * ticks), slowestServerNanos / 1_000_000.0, nearLosses);
        }
    }
}
