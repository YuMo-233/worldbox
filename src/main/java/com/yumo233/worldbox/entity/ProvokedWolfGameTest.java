package com.yumo233.worldbox.entity;

import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.sim.Creature;
import com.yumo233.worldbox.sim.CreatureSpecies;
import com.yumo233.worldbox.sim.ResidentActivity;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.ResidentJob;
import com.yumo233.worldbox.sim.SimTerrain;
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

@GameTestHolder("living_fight")
@PrefixGameTestTemplate(false)
public final class ProvokedWolfGameTest {
    private static final int SIZE = 512;
    private static final BlockPos ORIGIN = new BlockPos(SIZE / 2 + 8, 155, SIZE / 2 + 136);
    private static final long[] SEEDS = {41L, 56L, 108L};
    private static final int FIGHT_TICKS = 240;
    private static final float PROVOCATION_DAMAGE = 1.0f;

    @GameTest(template = "empty", batch = "living_fight", timeoutTicks = 1500)
    public static void paired_adults_face_provoked_wolves(GameTestHelper helper) {
        new Trials(helper).start();
    }

    private enum Outcome { RESIDENT_WON, WOLF_WON, BOTH_DIED, NO_COMBAT, UNRESOLVED }

    private static final class Trials {
        private final GameTestHelper helper;
        private final ServerLevel level;
        private final Map<BlockPos, BlockState> originalBlocks = new LinkedHashMap<>();
        private final Map<Outcome, Integer> soldierOutcomes = new EnumMap<>(Outcome.class);
        private final Map<Outcome, Integer> citizenOutcomes = new EnumMap<>(Outcome.class);
        private final ChunkPos chunk = new ChunkPos(ORIGIN);
        private boolean forcedChunk;
        private boolean closed;
        private int trial;
        private int elapsed;
        private int residentHits;
        private int wolfHits;
        private SandboxSim sim;
        private HumanResident resident;
        private WolfCreature wolf;
        private Creature wolfRecord;
        private float residentHealth;
        private float wolfHealth;

        Trials(GameTestHelper helper) {
            this.helper = helper;
            this.level = helper.getLevel();
        }

        void start() {
            try {
                forcedChunk = level.setChunkForced(chunk.x, chunk.z, true);
                level.getChunk(chunk.x, chunk.z);
                buildArena();
                helper.onEachTick(this::tick);
            } catch (RuntimeException | AssertionError error) {
                close();
                throw error;
            }
        }

        private void buildArena() {
            // 两格长的封闭场地让两个样本都无处撤离，同时保留碰撞、视线和自然攻击间隔。
            for (int x = -1; x <= 2; x++) {
                for (int z = -1; z <= 1; z++) {
                    boolean wall = x == -1 || x == 2 || z != 0;
                    for (int y = -1; y <= 3; y++) {
                        BlockPos pos = ORIGIN.offset(x, y, z);
                        originalBlocks.put(pos, level.getBlockState(pos));
                        level.setBlockAndUpdate(pos, (wall || y == -1 || y == 3 ? Blocks.STONE : Blocks.AIR)
                                .defaultBlockState());
                    }
                }
            }
        }

        private void tick() {
            if (closed || helper.getTick() < 12) return;
            try {
                if (resident == null) {
                    spawnPair();
                } else {
                    observeFight();
                }
            } catch (RuntimeException | AssertionError error) {
                close();
                throw error;
            }
        }

        private void spawnPair() {
            int sample = trial / 2;
            // 同一对复用种子和朝向，交替哪种身份先入场。
            ResidentDuty duty = trial % 2 == sample % 2 ? ResidentDuty.CITIZEN : ResidentDuty.SOLDIER;
            int residentX = sample % 2;
            Vec3 residentFeet = Vec3.atBottomCenterOf(ORIGIN.east(residentX));
            Vec3 wolfFeet = Vec3.atBottomCenterOf(ORIGIN.east(1 - residentX));
            sim = new SandboxSim(SEEDS[sample], SIZE, SimTerrain.allLand(), null);
            sim.setSpeed(1);
            int polity = sim.foundPolity("对照试验国", 0xff4488ff);
            var city = sim.city(sim.foundCityForce(polity, ORIGIN.getX(), ORIGIN.getZ(), 20, "对照试验城"));
            var person = sim.residentsOf(city.id).stream().filter(r -> !r.childAt(sim.day())).findFirst().orElseThrow();
            person.duty = duty;
            person.job = duty == ResidentDuty.SOLDIER ? ResidentJob.WARRIOR : ResidentJob.NONE;
            city.troops = duty == ResidentDuty.SOLDIER ? 1 : 0;
            person.ateFood(sim.day());
            helper.assertTrue(!person.hungry(sim.day()), "参试成人须已进食");
            var nearby = sim.nearby();
            helper.assertTrue(nearby.moveUnobservedResident(city, person, residentFeet.x, residentFeet.y,
                    residentFeet.z, ResidentActivity.RESTING), "居民名册须移入场地");
            var body = new HumanResident(ResidentEntityTypes.HUMAN_RESIDENT.get(), level);
            resident = body;
            body.setResidentId(person.id);
            body.setCityId(city.id);
            body.setOutfit(person.job, 1);
            body.setDuty(duty);
            body.setPos(residentFeet.x, residentFeet.y, residentFeet.z);
            body.setOnGround(true);
            body.setPersistenceRequired();
            helper.assertTrue(nearby.trackResident(person, city, body.getId(), body.getX(), body.getY(),
                    body.getZ(), body.getYRot(), body.getActivity()), "居民真身须绑定同一名册");
            body.bindPosition(person, () -> nearby.trackResident(person, city, body.getId(), body.getX(),
                    body.getY(), body.getZ(), body.getYRot(), body.getActivity()),
                    () -> nearby.releaseResident(person.id, body.getId()));

            wolfRecord = sim.addCreature(CreatureSpecies.WOLF, wolfFeet.x, wolfFeet.z);
            wolf = new WolfCreature(CreatureEntityTypes.WOLF_CREATURE.get(), level);
            wolf.setCreatureId(wolfRecord.id);
            wolf.setPos(wolfFeet.x, wolfFeet.y, wolfFeet.z);
            wolf.setOnGround(true);
            helper.assertTrue(wolf.claim(sim, wolfRecord), "狼真身须绑定同一名册");
            helper.assertTrue(level.addFreshEntity(resident) && level.addFreshEntity(wolf), "两具真身须进场");
            helper.assertTrue(resident.getHealth() == resident.getMaxHealth() && wolf.getHealth() == wolf.getMaxHealth()
                    && resident.hasLineOfSight(wolf) && wolf.hasLineOfSight(resident), "双方满血进场且视线畅通");
            helper.assertTrue(wolf.hurt(level.damageSources().mobAttack(resident), PROVOCATION_DAMAGE)
                            && wolf.getHealth() == wolf.getMaxHealth() - PROVOCATION_DAMAGE
                            && wolf.getLastHurtByMob() == resident, "两种身份以相同伤害触发狼的真实还击");
            residentHealth = resident.getHealth();
            wolfHealth = wolf.getHealth();
            elapsed = 0;
            residentHits = 0;
            wolfHits = 0;
        }

        private void observeFight() {
            elapsed++;
            // 由服务器推进两具真身，固定模拟名册的日期，避免生态饥饿和其它远景结算。
            if (elapsed % ResidentBehaviourGoal.DECISION_INTERVAL_TICKS == 0 && resident.isAlive()) {
                resident.behaviourGoal().decide(level, sim, level.getGameTime());
            }
            if (resident.getHealth() < residentHealth) {
                helper.assertTrue(resident.getLastHurtByMob() == wolf, "居民掉血须来自本场狼");
                wolfHits++;
            }
            if (wolf.getHealth() < wolfHealth) {
                helper.assertTrue(wolf.getLastHurtByMob() == resident, "狼掉血须来自本场居民");
                residentHits++;
            }
            residentHealth = resident.getHealth();
            wolfHealth = wolf.getHealth();
            if (wolf.isAlive()) {
                helper.assertTrue(wolfRecord.health == wolfHealth, "狼的真实血量须同步到名册");
            }
            if (resident.isAlive() && wolf.isAlive() && elapsed < FIGHT_TICKS) return;
            finishTrial();
        }

        private void finishTrial() {
            Outcome outcome;
            if (residentHits == 0 && wolfHits == 0) outcome = Outcome.NO_COMBAT;
            else if (residentHealth <= 0 && wolfHealth <= 0) outcome = Outcome.BOTH_DIED;
            else if (residentHealth <= 0) outcome = Outcome.WOLF_WON;
            else if (wolfHealth <= 0) outcome = Outcome.RESIDENT_WON;
            else outcome = Outcome.UNRESOLVED;

            var duty = resident.getDuty();
            var outcomes = duty == ResidentDuty.SOLDIER ? soldierOutcomes : citizenOutcomes;
            outcomes.merge(outcome, 1, Integer::sum);
            WorldBoxMod.LOGGER.info("living_fight seed={} duty={} outcome={} ticks={} residentHits={} wolfHits={} residentHP={} wolfHP={}",
                    sim.seed(), duty, outcome, elapsed, residentHits, wolfHits, residentHealth, wolfHealth);
            discardPair();
            if (++trial < 2 * SEEDS.length) return;

            int soldierWins = soldierOutcomes.getOrDefault(Outcome.RESIDENT_WON, 0);
            int citizenWins = citizenOutcomes.getOrDefault(Outcome.RESIDENT_WON, 0);
            WorldBoxMod.LOGGER.info("living_fight soldierWins={}/{} citizenWins={}/{} soldierOutcomes={} citizenOutcomes={}",
                    soldierWins, SEEDS.length, citizenWins, SEEDS.length, soldierOutcomes, citizenOutcomes);
            helper.assertTrue(!soldierOutcomes.containsKey(Outcome.NO_COMBAT) && !citizenOutcomes.containsKey(Outcome.NO_COMBAT),
                    "每场都须在起手挑衅后发生真实交战");
            helper.assertTrue(!soldierOutcomes.containsKey(Outcome.UNRESOLVED) && !citizenOutcomes.containsKey(Outcome.UNRESOLVED),
                    "每场都须在限定时间内分出结果");
            helper.assertTrue(soldierWins > citizenWins, "同种子、同起手条件下，守兵胜率须高于平民");
            close();
            helper.succeed();
        }

        private void discardPair() {
            if (resident != null) resident.discard();
            if (wolf != null) wolf.discard();
            resident = null;
            wolf = null;
        }

        private void close() {
            closed = true;
            discardPair();
            originalBlocks.forEach(level::setBlockAndUpdate);
            if (forcedChunk) level.setChunkForced(chunk.x, chunk.z, false);
        }
    }
}
