package com.yumo233.worldbox.entity;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BooleanSupplier;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.Creature;
import com.yumo233.worldbox.sim.CreatureSpecies;
import com.yumo233.worldbox.sim.Resident;
import com.yumo233.worldbox.sim.ResidentActivity;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.ResidentJob;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.SimTerrain;
import com.yumo233.worldbox.sim.SimWorldProbe;
import com.yumo233.worldbox.sim.internal.SandboxSim;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("living_duel")
@PrefixGameTestTemplate(false)
public final class LivingDuelGameTest {
    private static final int SIZE = 512;
    private static final SimTerrain TERRAIN = SimTerrain.allLand();
    private static final int WALL_TICKS = 36;
    private static final int OPEN_TICKS = 160;
    private static final int FAR_STEPS = 8;
    private static final int ARENA_RADIUS = 5;
    private static final int ARENA_HEIGHT = 3;
    // 服务器在两次观测之间还会移动实体，给近身命中预留一小段观测误差。
    private static final double NEAR_HIT_DISTANCE_LIMIT = 3.5;
    private static final long[] SEEDS = {41L, 56L, 108L};
    private static final List<ResidentDuty> DUTIES = List.of(ResidentDuty.SOLDIER, ResidentDuty.CITIZEN);

    @GameTest(template = "empty", batch = "living_duel_near", timeoutTicks = 1250)
    public static void near_wolf_duels(GameTestHelper helper) {
        new NearTrials(helper).start();
    }

    @GameTest(template = "empty", batch = "living_duel_far")
    public static void far_wolf_duels(GameTestHelper helper) {
        try (var arena = new Arena(helper.getLevel(), 224)) {
            arena.load();
            arena.build(false);
            SimWorldProbe probe = SimHost.worldProbeFor(arena.level, TERRAIN);
            for (var duty : DUTIES) {
                for (var layout : FarLayout.values()) {
                    arena.divider(layout == FarLayout.WALL);
                    List<Result> results = new ArrayList<>();
                    for (int sample = 0; sample < SEEDS.length; sample++) {
                        int offset = layout == FarLayout.SEPARATED ? ARENA_RADIUS - 1 : 1;
                        var roster = new Roster(arena, duty, sample, offset, probe);
                        results.add(farTrial(helper, roster, layout));
                    }
                    report("far/" + layout, duty, results);
                    verifyFarResults(helper, layout, duty, results);
                }
            }
        }
        helper.succeed();
    }

    private static Result farTrial(GameTestHelper helper, Roster roster, FarLayout layout) {
        var sim = roster.sim;
        var ledger = sim.creatures();
        // 从两者到位开始只推进生产接触阶段。避开本个体的游荡决策相位，固定接触距离。
        ledger.configure(ledger.rosterCap(), FAR_STEPS + 3, 0, false, 1, 1);
        helper.assertTrue(roster.wolf.id == 1 && !sim.nearby().hasCreature(roster.wolf)
                && !sim.nearby().hasResident(roster.person.id), "远景样本只使用名册位置");
        boolean solid = roster.arena.level.getBlockState(roster.arena.origin).is(Blocks.STONE);
        helper.assertTrue(solid == (layout == FarLayout.WALL), "核对远景场地的实体墙");
        boolean inReach = roster.startingDistance() <= SimRules.CREATURE_BITE_RANGE;
        helper.assertTrue(inReach == (layout != FarLayout.SEPARATED), "核对名册接触距离和墙对照");
        var evidence = new Evidence(roster.person.hazardHealth, roster.wolf.health);
        for (int step = 1; step <= FAR_STEPS; step++) {
            double distance = roster.residentDistance();
            ledger.tick(sim, step + 1L);
            boolean residentAlive = sim.resident(roster.person.id) == roster.person;
            boolean wolfAlive = sim.creatureById(roster.wolf.id) == roster.wolf;
            evidence.observe(residentAlive ? roster.person.hazardHealth : 0, wolfAlive ? roster.wolf.health : 0,
                    step, distance);
            if (!residentAlive || !wolfAlive) break;
        }
        Result result = evidence.result();
        logTrial("far/" + layout, roster, result);
        return result;
    }

    private static void verifyFarResults(GameTestHelper helper, FarLayout layout, ResidentDuty duty, List<Result> results) {
        if (layout != FarLayout.OPEN || duty == ResidentDuty.CITIZEN) {
            helper.assertTrue(results.stream().allMatch(result -> result.outcome == Outcome.NO_HITS),
                    "远景隔墙、未接触或未交战的成年平民样本不应受伤");
        } else {
            helper.assertTrue(results.stream().allMatch(result -> result.residentHits > 0 && result.wolfHits > 0
                            && result.firstDistance <= SimRules.CREATURE_BITE_RANGE),
                    "远景开放场地接触守兵时，双方伤害必须结算到各自名册");
        }
    }

    private enum FarLayout { SEPARATED, OPEN, WALL }

    private enum Outcome { RESIDENT_WON, WOLF_WON, BOTH_DIED, NO_HITS, UNRESOLVED }

    private record Result(Outcome outcome, int residentHits, int wolfHits, int firstHitAt,
                          double firstDistance, float residentHealth, float wolfHealth) {}

    private static final class Evidence {
        private float residentHealth;
        private float wolfHealth;
        private int residentHits;
        private int wolfHits;
        private int firstHitAt = -1;
        private double firstDistance = -1;

        Evidence(float residentHealth, float wolfHealth) {
            this.residentHealth = residentHealth;
            this.wolfHealth = wolfHealth;
        }

        void observe(float nextResidentHealth, float nextWolfHealth, int step, double distance) {
            boolean residentHit = nextResidentHealth < residentHealth;
            boolean wolfHit = nextWolfHealth < wolfHealth;
            if (residentHit) residentHits++;
            if (wolfHit) wolfHits++;
            if (firstHitAt < 0 && (residentHit || wolfHit)) {
                firstHitAt = step;
                firstDistance = distance;
            }
            residentHealth = nextResidentHealth;
            wolfHealth = nextWolfHealth;
        }

        Result result() {
            Outcome outcome;
            if (residentHealth <= 0 && wolfHealth <= 0) outcome = Outcome.BOTH_DIED;
            else if (residentHealth <= 0) outcome = Outcome.WOLF_WON;
            else if (wolfHealth <= 0) outcome = Outcome.RESIDENT_WON;
            else if (firstHitAt < 0) outcome = Outcome.NO_HITS;
            else outcome = Outcome.UNRESOLVED;
            return new Result(outcome, residentHits, wolfHits, firstHitAt, firstDistance, residentHealth, wolfHealth);
        }
    }

    private static void logTrial(String phase, Roster roster, Result result) {
        WorldBoxMod.LOGGER.info("living_duel {} seed={} duty={} residentStart={} wolfStart={} outcome={} "
                        + "residentHitsReceived={} wolfHitsReceived={} firstHitStep={} firstHitDistance={} "
                        + "residentHP={} wolfHP={}", phase, roster.sim.seed(), roster.person.duty, roster.residentStart,
                roster.wolfStart, result.outcome, result.residentHits, result.wolfHits, result.firstHitAt,
                result.firstDistance, result.residentHealth, result.wolfHealth);
    }

    private static void report(String phase, ResidentDuty duty, List<Result> results) {
        long residentWins = count(results, Outcome.RESIDENT_WON);
        long wolfWins = count(results, Outcome.WOLF_WON);
        WorldBoxMod.LOGGER.info("living_duel {} duty={} trials={} residentWinRate={} wolfWinRate={} doubleKO={} "
                        + "noHits={} unresolved={}", phase, duty, results.size(), winRate(residentWins, results.size()),
                winRate(wolfWins, results.size()), count(results, Outcome.BOTH_DIED), count(results, Outcome.NO_HITS),
                count(results, Outcome.UNRESOLVED));
    }

    private static long count(List<Result> results, Outcome outcome) {
        return results.stream().filter(result -> result.outcome == outcome).count();
    }

    private static String winRate(long wins, int trials) {
        return String.format(Locale.ROOT, "%d/%d (%.1f%%)", wins, trials, wins * 100.0 / trials);
    }

    private static final class Roster {
        final Arena arena;
        final SandboxSim sim;
        final City city;
        final Resident person;
        final Creature wolf;
        final Vec3 residentStart;
        final Vec3 wolfStart;

        Roster(Arena arena, ResidentDuty duty, int sample, int offset, SimWorldProbe probe) {
            this.arena = arena;
            this.sim = new SandboxSim(SEEDS[sample], SIZE, TERRAIN, probe);
            if (probe != null) {
                // 远景试验在同一模拟日比较多次接触。先让空名册完成日结，
                // 避免第一轮把无猎物导致的饥饿误计为守兵伤害。
                sim.creatures().tick(sim, 0);
            }
            int direction = sample % 2 == 0 ? 1 : -1;
            this.residentStart = Vec3.atBottomCenterOf(arena.origin.offset(-direction * offset, 0, 0));
            this.wolfStart = Vec3.atBottomCenterOf(arena.origin.offset(direction * offset, 0, 0));
            int polity = sim.foundPolity("对照试验国", 0xff4488ff);
            city = sim.city(sim.foundCityForce(polity, arena.origin.getX(), arena.origin.getZ(), 20, "对照试验城"));
            List<Resident> residents = sim.residentsOf(city.id);
            person = residents.stream().filter(r -> !r.childAt(sim.day())).findFirst().orElseThrow();
            // 城内留有其他名册居民以允许正常死亡记账，将他们统一放到对战范围之外。
            for (Resident resident : residents) {
                resident.duty = ResidentDuty.CITIZEN;
                if (resident != person) move(resident, residentStart.add(-16, 0, -16));
            }
            person.job = duty == ResidentDuty.SOLDIER ? ResidentJob.WARRIOR : ResidentJob.NONE;
            person.duty = duty;
            city.troops = duty == ResidentDuty.SOLDIER ? 1 : 0;
            move(person, residentStart);
            wolf = sim.addCreature(CreatureSpecies.WOLF, wolfStart.x, wolfStart.z);
            sim.setSpeed(1);
        }

        private void move(Resident resident, Vec3 feet) {
            if (!sim.nearby().moveUnobservedResident(city, resident, feet.x, feet.y, feet.z, ResidentActivity.RESTING)) {
                throw new IllegalStateException("不能设置对战名册位置 " + resident.id);
            }
        }

        double residentDistance() {
            return Math.hypot(sim.nearby().residentX(city, person) - wolf.x, sim.nearby().residentZ(city, person) - wolf.z);
        }

        double startingDistance() {
            return residentStart.distanceTo(wolfStart);
        }
    }

    private static final class NearTrials {
        private final GameTestHelper helper;
        private final Arena arena;
        private final List<Result> soldiers = new ArrayList<>();
        private final List<Result> citizens = new ArrayList<>();
        private Roster roster;
        private HumanResident resident;
        private WolfCreature wolf;
        private Evidence evidence;
        private int trial;
        private int elapsed;
        private boolean openSightObserved;
        private boolean closed;

        NearTrials(GameTestHelper helper) {
            this.helper = helper;
            this.arena = new Arena(helper.getLevel(), 192);
        }

        void start() {
            try {
                arena.load();
                helper.onEachTick(this::tick);
            } catch (RuntimeException | AssertionError error) {
                close();
                throw error;
            }
        }

        private void tick() {
            if (closed || helper.getTick() < 12) return;
            try {
                if (roster == null) {
                    if (trial == 0) arena.build(true);
                    spawnPair();
                } else if (++elapsed <= WALL_TICKS) {
                    checkWall();
                } else {
                    checkOpen();
                }
            } catch (RuntimeException | AssertionError error) {
                close();
                throw error;
            }
        }

        private void spawnPair() {
            elapsed = 0;
            openSightObserved = false;
            arena.divider(true);
            var duty = DUTIES.get(trial % DUTIES.size());
            roster = new Roster(arena, duty, trial / DUTIES.size(), 1, null);
            resident = new HumanResident(ResidentEntityTypes.HUMAN_RESIDENT.get(), arena.level);
            resident.setResidentId(roster.person.id);
            resident.setCityId(roster.city.id);
            resident.setOutfit(roster.person.job, 1);
            resident.setDuty(duty);
            resident.setPos(roster.residentStart.x, roster.residentStart.y, roster.residentStart.z);
            resident.setOnGround(true);
            resident.setPersistenceRequired();
            var nearby = roster.sim.nearby();
            var person = roster.person;
            var city = roster.city;
            var body = resident;
            BooleanSupplier sync = () -> nearby.trackResident(person, city, body.getId(),
                    body.getX(), body.getY(), body.getZ(), body.getYRot(), body.getActivity());
            helper.assertTrue(sync.getAsBoolean(), "近景居民应认领独立名册");
            body.bindPosition(person, sync, () -> nearby.releaseResident(person.id, body.getId()));
            wolf = new WolfCreature(CreatureEntityTypes.WOLF_CREATURE.get(), arena.level);
            wolf.setCreatureId(roster.wolf.id);
            wolf.setPos(roster.wolfStart.x, roster.wolfStart.y, roster.wolfStart.z);
            wolf.setOnGround(true);
            helper.assertTrue(wolf.claim(roster.sim, roster.wolf), "近景狼应认领独立名册");
            helper.assertTrue(arena.level.addFreshEntity(resident) && arena.level.addFreshEntity(wolf), "近景真身应进场");
            evidence = new Evidence(resident.getHealth(), wolf.getHealth());
            WorldBoxMod.LOGGER.info("living_duel near setup seed={} duty={} residentMaxHP={} wolfMaxHP={} "
                            + "residentWeapon={} residentArmor={} wallTicks={} openTicks={} initialDistance={}",
                    roster.sim.seed(), duty, resident.getMaxHealth(), wolf.getMaxHealth(), resident.getMainHandItem(),
                    resident.getArmorValue(), WALL_TICKS, OPEN_TICKS, roster.startingDistance());
        }

        private void checkWall() {
            helper.assertTrue(!wolf.hasLineOfSight(resident) && !resident.hasLineOfSight(wolf)
                            && resident.getHealth() == evidence.residentHealth && wolf.getHealth() == evidence.wolfHealth,
                    "近景实体墙存在时，双方不可见且血量不变");
            if (elapsed != WALL_TICKS) return;
            helper.assertTrue(resident.tickCount > 0 && wolf.tickCount > 0, "墙两侧真身必须已实际运行");
            WorldBoxMod.LOGGER.info("living_duel near/WALL seed={} duty={} ticks={} lineOfSight=false residentHP={} wolfHP={}",
                    roster.sim.seed(), roster.person.duty, WALL_TICKS, resident.getHealth(), wolf.getHealth());
            arena.divider(false);
            WorldBoxMod.LOGGER.info("living_duel near/OPEN seed={} duty={} openingDistance={}",
                    roster.sim.seed(), roster.person.duty, wolf.distanceTo(resident));
        }

        private void checkOpen() {
            openSightObserved |= wolf.hasLineOfSight(resident) && resident.hasLineOfSight(wolf);
            // 实体由服务器推进，显式决策使用本样本的名册，与生产居民行为共享入口。
            if (elapsed % ResidentBehaviourGoal.DECISION_INTERVAL_TICKS == 0 && resident.isAlive()) {
                resident.behaviourGoal().decide(arena.level, roster.sim, arena.level.getGameTime());
            }
            float residentHealth = resident.getHealth();
            float wolfHealth = wolf.getHealth();
            boolean residentHit = residentHealth < evidence.residentHealth;
            boolean wolfHit = wolfHealth < evidence.wolfHealth;
            double distance = wolf.distanceTo(resident);
            if (residentHit || wolfHit) {
                helper.assertTrue(distance <= NEAR_HIT_DISTANCE_LIMIT && wolf.hasLineOfSight(resident)
                                && (!residentHit || resident.getLastHurtByMob() == wolf)
                                && (!wolfHit || wolf.getLastHurtByMob() == resident),
                        "近景掉血要归因于有视线、实际近身的另一方，距离=" + distance);
            }
            if (wolf.isAlive()) {
                helper.assertTrue(roster.wolf.health == wolfHealth, "狼真身的血量必须同步到本局名册");
            }
            evidence.observe(residentHealth, wolfHealth, elapsed - WALL_TICKS, distance);
            if (resident.isAlive() && wolf.isAlive() && elapsed < WALL_TICKS + OPEN_TICKS) return;
            helper.assertTrue(openSightObserved, "去墙后必须观测到双方能够彼此看见");
            Result result = evidence.result();
            logTrial("near/OPEN", roster, result);
            (roster.person.duty == ResidentDuty.SOLDIER ? soldiers : citizens).add(result);
            discardPair();
            if (++trial != DUTIES.size() * SEEDS.length) return;
            report("near/OPEN", ResidentDuty.SOLDIER, soldiers);
            report("near/OPEN", ResidentDuty.CITIZEN, citizens);
            helper.assertTrue(soldiers.stream().allMatch(sample -> sample.wolfHits > 0)
                            && soldiers.stream().anyMatch(sample -> sample.residentHits > 0),
                    "开墙后守兵必须发动真实攻击，且至少一场观测到狼的真实还击");
            helper.assertTrue(citizens.stream().allMatch(sample -> sample.outcome == Outcome.NO_HITS),
                    "未挑衅的成年平民与狼同场时，双方均未主动攻击");
            close();
            helper.succeed();
        }

        private void discardPair() {
            if (resident != null) resident.discard();
            if (wolf != null) wolf.discard();
            resident = null;
            wolf = null;
            roster = null;
        }

        private void close() {
            closed = true;
            discardPair();
            arena.close();
        }
    }

    private static final class Arena implements AutoCloseable {
        final ServerLevel level;
        final BlockPos origin;
        private final Map<BlockPos, BlockState> changed = new LinkedHashMap<>();
        private final List<ChunkPos> forced = new ArrayList<>();

        Arena(ServerLevel level, int zOffset) {
            this.level = level;
            this.origin = new BlockPos(SIZE / 2 + 8, 155, SIZE / 2 + zOffset);
        }

        void load() {
            BlockPos min = origin.offset(-ARENA_RADIUS, 0, -2);
            BlockPos max = origin.offset(ARENA_RADIUS, 0, 2);
            for (int x = min.getX() >> 4; x <= max.getX() >> 4; x++) {
                for (int z = min.getZ() >> 4; z <= max.getZ() >> 4; z++) {
                    if (level.setChunkForced(x, z, true)) forced.add(new ChunkPos(x, z));
                    level.getChunk(x, z);
                }
            }
        }

        void build(boolean roofed) {
            for (int x = -ARENA_RADIUS; x <= ARENA_RADIUS; x++) {
                for (int z = -2; z <= 2; z++) {
                    BlockPos feet = origin.offset(x, 0, z);
                    put(feet.below(), Blocks.STONE.defaultBlockState());
                    if (roofed) put(feet.above(ARENA_HEIGHT), Blocks.STONE.defaultBlockState());
                    boolean edge = Math.abs(x) == ARENA_RADIUS || Math.abs(z) == 2;
                    for (int y = 0; y < ARENA_HEIGHT; y++) {
                        put(feet.above(y), edge ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState());
                    }
                }
            }
        }

        void divider(boolean solid) {
            BlockState state = solid ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState();
            for (int z = -1; z <= 1; z++) {
                for (int y = 0; y < ARENA_HEIGHT; y++) put(origin.offset(0, y, z), state);
            }
        }

        private void put(BlockPos pos, BlockState state) {
            BlockState before = level.getBlockState(pos);
            if (before.equals(state)) return;
            changed.putIfAbsent(pos, before);
            level.setBlockAndUpdate(pos, state);
        }

        @Override public void close() {
            changed.forEach(level::setBlockAndUpdate);
            forced.forEach(chunk -> level.setChunkForced(chunk.x, chunk.z, false));
        }
    }
}
