package com.yumo233.worldbox.entity;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.sim.Creature;
import com.yumo233.worldbox.sim.CreatureSpecies;
import com.yumo233.worldbox.sim.CreatureState;
import com.yumo233.worldbox.sim.ResidentActivity;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.ResidentJob;
import com.yumo233.worldbox.sim.SimControl;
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
public final class BanditRaidFieldGameTest {
    private static final int SIZE = 512;
    private static final BlockPos GUARD_START = new BlockPos(SIZE / 2 + 1, 155, SIZE / 2 + 168);
    private static final BlockPos BANDIT_START = GUARD_START.east(13);
    private static final int FIGHT_TICKS = 160;

    @GameTest(template = "empty", batch = "living_fight", timeoutTicks = 200)
    public static void marching_bandit_meets_proactive_guard(GameTestHelper helper) {
        new Encounter(helper).start();
    }

    private static final class Encounter {
        private final GameTestHelper helper;
        private final ServerLevel level;
        private final ChunkPos chunk = new ChunkPos(GUARD_START);
        private final Map<BlockPos, BlockState> originalBlocks = new LinkedHashMap<>();
        private final SandboxSim sim = new SandboxSim(713L, SIZE, SimTerrain.allLand(), null);
        private HumanResident guard;
        private BanditCreature bandit;
        private Creature record;
        private float guardHealth;
        private float banditHealth;
        private double approachDistance;
        private boolean forcedChunk;
        private boolean closed;
        private boolean guardSwing;
        private boolean banditSwing;
        private boolean charged;
        private int elapsed;

        Encounter(GameTestHelper helper) {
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
            for (int x = -1; x <= 14; x++) {
                for (int z = -2; z <= 2; z++) {
                    for (int y = -1; y <= 2; y++) {
                        BlockPos pos = GUARD_START.offset(x, y, z);
                        originalBlocks.put(pos, level.getBlockState(pos));
                        boolean solid = y == -1 || x == -1 || x == 14 || Math.abs(z) == 2;
                        level.setBlockAndUpdate(pos, (solid ? Blocks.STONE : Blocks.AIR).defaultBlockState());
                    }
                }
            }
        }

        private void spawn() {
            sim.setSpeed(1);
            var roster = sim.creatures();
            roster.configure(8, 1, 0, false, 1, 1);
            int polity = sim.foundPolity("拦截试验国", 0xff4488ff);
            var city = sim.city(sim.foundCityForce(polity, GUARD_START.getX(), GUARD_START.getZ(), 20, "拦截试验城"));
            var person = sim.residentsOf(city.id).stream().filter(r -> !r.childAt(sim.day())).findFirst().orElseThrow();
            person.duty = ResidentDuty.SOLDIER;
            person.job = ResidentJob.WARRIOR;
            person.ateFood(sim.day());
            city.troops = 1;

            var raid = roster.startRaid(sim, city.id, 1);
            helper.assertTrue(raid != null && raid.remaining == 1, "正式袭击须生成一名进军强盗");
            record = roster.all().stream().filter(c -> c.species == CreatureSpecies.BANDIT).findFirst().orElseThrow();
            helper.assertTrue(record.targetCityId == city.id && record.state == CreatureState.MARCH,
                    "强盗须进入指向本城的正式进军状态");

            var nearby = sim.nearby();
            Vec3 guardFeet = Vec3.atBottomCenterOf(GUARD_START);
            helper.assertTrue(nearby.moveUnobservedResident(city, person, guardFeet.x, guardFeet.y, guardFeet.z,
                    ResidentActivity.RESTING), "守兵名册须移入试验场");
            guard = new HumanResident(ResidentEntityTypes.HUMAN_RESIDENT.get(), level);
            guard.setResidentId(person.id);
            guard.setCityId(city.id);
            guard.setOutfit(person.job, 1);
            guard.setDuty(person.duty);
            guard.setPos(guardFeet.x, guardFeet.y, guardFeet.z);
            guard.setOnGround(true);
            guard.setPersistenceRequired();
            int guardId = guard.getId();
            BooleanSupplier report = () -> nearby.trackResident(person, city, guardId, guard.getX(), guard.getY(),
                    guard.getZ(), guard.getYRot(), guard.getActivity());
            helper.assertTrue(report.getAsBoolean(), "守兵真身须认领当前名册");
            guard.bindPosition(person, report, () -> nearby.releaseResident(person.id, guardId));

            // 从棋盘边缘生成的同一记录在观察区入场，让剩余进军和接敌由实体实际走完。
            Vec3 banditFeet = Vec3.atBottomCenterOf(BANDIT_START);
            bandit = new BanditCreature(CreatureEntityTypes.BANDIT_CREATURE.get(), level);
            bandit.setCreatureId(record.id);
            bandit.setPos(banditFeet.x, banditFeet.y, banditFeet.z);
            bandit.setOnGround(true);
            helper.assertTrue(bandit.claim(sim, record), "强盗真身须认领正式袭击的记录");
            roster.setObservedPoints(List.of(new SimControl.Point(guardFeet.x, guardFeet.z)), 32);
            helper.assertTrue(level.addFreshEntity(guard) && level.addFreshEntity(bandit), "双方真身须进场");
            helper.assertTrue(guard.distanceTo(bandit) > ResidentBehaviourGoal.THREAT_RADIUS
                    && guard.hasLineOfSight(bandit), "进场间距须超出守兵警戒距离且视线畅通");
            guardHealth = guard.getHealth();
            banditHealth = bandit.getHealth();
        }

        private void tick() {
            if (closed || helper.getTick() < 12) return;
            try {
                if (guard == null) {
                    spawn();
                } else {
                    observe();
                }
            } catch (RuntimeException | AssertionError error) {
                close();
                throw error;
            }
        }

        private void observe() {
            sim.creatures().tick(sim, ++elapsed);
            double distance = guard.distanceTo(bandit);
            charged |= CreatureState.HUNT.name().equals(bandit.getStateName());
            guardSwing |= guard.swinging;
            banditSwing |= bandit.swinging;
            if (approachDistance == 0 && guard.getTarget() == bandit && guard.getHealth() == guardHealth
                    && bandit.getHealth() == banditHealth && !guard.isWithinMeleeAttackRange(bandit)) {
                approachDistance = distance;
            }
            if (guard.getHealth() < guardHealth) {
                helper.assertTrue(guard.getLastHurtByMob() == bandit && banditSwing, "守兵伤势须来自强盗的真实挥击");
            }
            if (bandit.getHealth() < banditHealth) {
                helper.assertTrue(charged && approachDistance > 0 && guardSwing && bandit.getLastHurtByMob() == guard
                        && record.health == bandit.getHealth() && guard.getX() > GUARD_START.getX() + 0.75,
                        "强盗须冲近，守兵须在受伤前锁敌并上前挥击，实体伤势须同步名册");
                WorldBoxMod.LOGGER.info("living_fight banditRaid raidId={} banditId={} ticks={} guardInterceptDistance={} "
                                + "contactDistance={} banditHealth={} guardHealth={} guardSwing={} banditSwing={}",
                        sim.creatures().raids().getFirst().id, record.id, elapsed, approachDistance, distance,
                        bandit.getHealth(), guard.getHealth(), guardSwing, banditSwing);
                close();
                helper.succeed();
            } else {
                helper.assertTrue(elapsed < FIGHT_TICKS, "强盗与守兵须在限定时间内发生真实近战");
            }
        }

        private void close() {
            closed = true;
            if (guard != null) guard.discard();
            if (bandit != null) bandit.discard();
            originalBlocks.forEach(level::setBlockAndUpdate);
            if (forcedChunk) level.setChunkForced(chunk.x, chunk.z, false);
        }
    }
}
