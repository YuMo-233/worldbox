package com.yumo233.worldbox.entity;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.Creature;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.ResidentJob;
import com.yumo233.worldbox.sim.internal.SandboxSim;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("realm_wildlife")
@PrefixGameTestTemplate(false)
public final class RealmWildlifeGameTest {
    private static final int SIZE = 512;
    private static final int MAX_LOAD_TICKS = 1000;
    private static final int MAX_STEPS = 400;
    private static final int TEST_TIMEOUT_TICKS = MAX_LOAD_TICKS + MAX_STEPS + 10;
    private static final int WALL_TICKS = 44;
    private static final int WALL_X = 8;
    private static final int LENGTH = 24;
    private static final int HALF_WIDTH = 4;
    private static final int WALL_HEIGHT = 3;
    // 实体在相邻服务器刻仍会移动，观察到伤害时给近身距离留少量余地。
    private static final double OBSERVED_MELEE_DISTANCE_SQ = 3.5 * 3.5;

    @GameTest(template = "empty", batch = "realm_wildlife", timeoutTicks = TEST_TIMEOUT_TICKS)
    public static void sheep_flees_hunter_pursues_and_brings_food_home(GameTestHelper helper) {
        new Hunt(helper, 76, false).start();
    }

    @GameTest(template = "empty", batch = "realm_wildlife", timeoutTicks = TEST_TIMEOUT_TICKS)
    public static void active_hunt_cannot_damage_real_prey_through_wall(GameTestHelper helper) {
        new Hunt(helper, 108, true).start();
    }

    @GameTest(template = "empty", batch = "realm_wildlife", timeoutTicks = TEST_TIMEOUT_TICKS)
    public static void wolf_and_guard_only_exchange_real_hits_after_contact(GameTestHelper helper) {
        new Combat(helper, 140).start();
    }

    private abstract static class Scene {
        final GameTestHelper helper;
        final ServerLevel level;
        final SandboxSim sim = new SandboxSim(56L, SIZE);
        final BlockPos origin;
        private final List<ChunkPos> arenaChunks = new ArrayList<>();
        private final List<ChunkPos> forced = new ArrayList<>();
        private final Map<BlockPos, BlockState> changed = new LinkedHashMap<>();
        private final List<Mob> bodies = new ArrayList<>();
        private long preparedAt = -1;
        private boolean finished;

        Scene(GameTestHelper helper, int laneOffset) {
            this.helper = helper;
            this.level = helper.getLevel();
            this.origin = new BlockPos(SIZE / 2 + 4, 155, SIZE / 2 + laneOffset);
        }

        final void start() {
            try {
                BlockPos corner = origin.offset(LENGTH, 0, HALF_WIDTH);
                for (int x = origin.getX() >> 4; x <= corner.getX() >> 4; x++) {
                    for (int z = (origin.getZ() - HALF_WIDTH) >> 4; z <= corner.getZ() >> 4; z++) {
                        ChunkPos chunk = new ChunkPos(x, z);
                        arenaChunks.add(chunk);
                        if (level.setChunkForced(x, z, true)) forced.add(chunk);
                        level.getChunk(x, z);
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
            try {
                if (preparedAt < 0) {
                    // 区块可读后还要等实体加载完成。混跑时这两步可能相隔很多刻。
                    var pending = arenaChunks.stream().filter(chunk -> !level.isPositionEntityTicking(
                            chunk.getMiddleBlockPosition(origin.getY()))).toList();
                    if (!pending.isEmpty()) {
                        helper.assertTrue(helper.getTick() < MAX_LOAD_TICKS, "原版实体区块未激活：" + pending);
                        return;
                    }
                    makeArena();
                    sim.setTrialFrontier(true);
                    sim.setSpeed(1);
                    prepare();
                    preparedAt = helper.getTick();
                } else {
                    int elapsed = Math.toIntExact(helper.getTick() - preparedAt);
                    sim.pollAdvance();
                    if (step(elapsed)) {
                        close();
                        helper.succeed();
                    } else {
                        helper.assertTrue(elapsed < MAX_STEPS, "实体验收超时：" + progress() + "，实体运行刻数="
                                + bodies.stream().map(body -> body.tickCount).toList());
                    }
                }
            } catch (RuntimeException | AssertionError error) {
                close();
                throw error;
            }
        }

        abstract void prepare();
        abstract boolean step(int elapsed);
        abstract String progress();

        private void makeArena() {
            for (int x = 0; x <= LENGTH; x++) {
                for (int z = -HALF_WIDTH; z <= HALF_WIDTH; z++) {
                    BlockPos feet = origin.offset(x, 0, z);
                    put(feet.below(), Blocks.STONE.defaultBlockState());
                    boolean edge = x == 0 || x == LENGTH || Math.abs(z) == HALF_WIDTH;
                    for (int y = 0; y < WALL_HEIGHT; y++) {
                        put(feet.above(y), edge ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState());
                    }
                }
            }
        }

        final void divider(boolean solid) {
            for (int z = 1 - HALF_WIDTH; z < HALF_WIDTH; z++) {
                for (int y = 0; y < WALL_HEIGHT; y++) {
                    put(origin.offset(WALL_X, y, z), solid ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState());
                }
            }
        }

        private void put(BlockPos pos, BlockState state) {
            BlockState before = level.getBlockState(pos);
            if (before.equals(state)) return;
            changed.putIfAbsent(pos, before);
            level.setBlockAndUpdate(pos, state);
        }

        final City cityAt(int x) {
            BlockPos feet = origin.east(x);
            int polity = sim.foundPolity("试验王国", 0xff4488ff);
            City city = sim.city(sim.foundCityForce(polity, feet.getX(), feet.getZ(), 20, "野兽试验城"));
            city.food = 0;
            sim.civic().manage(city);
            return city;
        }

        final HumanResident residentAt(City city, int x, ResidentJob job, ResidentDuty duty) {
            var body = new HumanResident(ResidentEntityTypes.HUMAN_RESIDENT.get(), level);
            var person = sim.residentsOf(city.id).stream().filter(r -> !r.childAt(sim.day())).findFirst().orElseThrow();
            person.job = job;
            person.duty = duty;
            body.setResidentId(person.id);
            body.setCityId(city.id);
            body.setOutfit(job, 1);
            body.setDuty(duty);
            place(body, x);
            var nearby = sim.nearby();
            BooleanSupplier report = () -> nearby.trackResident(person, city, body.getId(),
                    body.getX(), body.getY(), body.getZ(), body.getYRot(), body.getActivity());
            helper.assertTrue(report.getAsBoolean(), "居民真身应登记到试验城");
            body.bindPosition(person, report, () -> nearby.releaseResident(person.id, body.getId()));
            add(body);
            return body;
        }

        final Creature creatureAt(CreatureEntity body, int x) {
            place(body, x);
            Creature source = sim.addCreature(body.getSpecies(), body.getX(), body.getZ());
            body.setCreatureId(source.id);
            helper.assertTrue(body.claim(sim, source), "动物真身应登记到试验名册");
            add(body);
            return source;
        }

        private void place(Mob body, int x) {
            Vec3 feet = Vec3.atBottomCenterOf(origin.east(x));
            body.setPos(feet.x, feet.y, feet.z);
            body.setOnGround(true);
            body.setPersistenceRequired();
        }

        private void add(Mob body) {
            bodies.add(body);
            helper.assertTrue(level.addFreshEntity(body), "真身应进入游戏世界");
        }

        private void close() {
            if (finished) return;
            finished = true;
            bodies.forEach(Mob::discard);
            changed.forEach(level::setBlockAndUpdate);
            forced.forEach(chunk -> level.setChunkForced(chunk.x, chunk.z, false));
        }
    }

    private static final class Hunt extends Scene {
        private final boolean throughWall;
        private HumanResident hunter;
        private SheepCreature sheep;
        private Creature prey;
        private City city;
        private Vec3 hunterStart;
        private Vec3 preyStart;
        private float preyHealth;
        private float hunterHealth;
        private boolean fled;
        private boolean pursued;
        private int cargoAmount;
        private int deliveredAt;

        Hunt(GameTestHelper helper, int laneOffset, boolean throughWall) {
            super(helper, laneOffset);
            this.throughWall = throughWall;
        }

        @Override void prepare() {
            city = cityAt(2);
            int hunterX = throughWall ? WALL_X - 1 : 2;
            int preyX = throughWall ? WALL_X + 1 : 7;
            hunter = residentAt(city, hunterX, ResidentJob.HUNTER, ResidentDuty.CITIZEN);
            sheep = new SheepCreature(CreatureEntityTypes.SHEEP_CREATURE.get(), level);
            prey = creatureAt(sheep, preyX);
            hunterStart = hunter.position();
            preyStart = sheep.position();
            hunterHealth = hunter.getHealth();
            preyHealth = sheep.getHealth();
            helper.assertTrue(hunter.hasLineOfSight(sheep), "发出猎单时应有可见猎物");
            FoodOrder.run(level, sim, city, "hunt");
            var order = sim.civic().huntPursuit(city.id);
            helper.assertTrue(order != null && order.worker() == hunter.getResidentId() && order.prey() == prey.id,
                    "真实猎单应指派眼前猎人与羊");
            if (throughWall) divider(true);
        }

        @Override boolean step(int elapsed) {
            helper.assertTrue(hunter.getHealth() == hunterHealth, "追逐温顺猎物时猎人不应无故掉血");
            if (sheep.isAlive()) {
                Vec3 away = preyStart.subtract(hunterStart);
                Vec3 preyMotion = sheep.position().subtract(preyStart);
                Vec3 hunterMotion = hunter.position().subtract(hunterStart);
                fled |= preyMotion.horizontalDistanceSqr() > 0.75 * 0.75 && preyMotion.dot(away) > 0;
                pursued |= hunterMotion.horizontalDistanceSqr() > 1 && hunterMotion.dot(away) > 0;
            }

            FoodOrder.tickHunts(level, sim);
            FoodOrder.advanceCargo(level, sim, hunter, true);
            var cargo = sim.civic().huntCargo(city.id);
            if (throughWall) {
                helper.assertTrue(!hunter.hasLineOfSight(sheep), "隔墙阶段视线应始终被石墙挡住");
                helper.assertTrue(sheep.isAlive() && sheep.getHealth() == preyHealth && prey.health == preyHealth
                                && sim.creatureById(prey.id) == prey && cargo == null && city.food == 0,
                        "隔墙时羊的真身与名册均不得受伤，也不能生成猎获");
                return elapsed >= WALL_TICKS && hunter.tickCount > 0 && sheep.tickCount > 0;
            }

            if (sheep.getHealth() < preyHealth) {
                helper.assertTrue(fled && pursued, "猎物和猎人都应有实际位移后才击中");
                helper.assertTrue(sheep.getLastHurtByMob() == hunter && hunter.hasLineOfSight(sheep)
                                && hunter.distanceToSqr(sheep) <= OBSERVED_MELEE_DISTANCE_SQ,
                        "羊必须被同场、视线通且近身的猎人真实命中");
                preyHealth = sheep.getHealth();
            }
            if (sheep.isAlive()) {
                helper.assertTrue(cargo == null && city.food == 0 && prey.health == sheep.getHealth(),
                        "羊仍存活时应同步真实血量，库存和在途猎获均为零");
            } else if (cargoAmount == 0) {
                helper.assertTrue(sim.creatureById(prey.id) == null && cargo != null
                                && cargo.worker() == hunter.getResidentId() && cargo.amount() > 0 && city.food == 0,
                        "确认真身死亡时只应生成原猎人的在途猎获");
                cargoAmount = cargo.amount();
            } else if (city.food > 0) {
                helper.assertTrue(cargo == null && city.food == cargoAmount && sim.civic().town(city.id).game == cargoAmount,
                        "猎人回仓才应将整批猎获登记一次");
                if (deliveredAt == 0) {
                    helper.assertTrue(Math.abs(hunter.getX() - city.x - 0.5) <= 5
                                    && Math.abs(hunter.getZ() - city.z - 0.5) <= 5,
                            "库存增加时原猎人应已走回城内交粮点");
                    deliveredAt = elapsed;
                }
                return elapsed >= deliveredAt + 12;
            } else {
                helper.assertTrue(cargo != null && cargo.amount() == cargoAmount && city.food == 0,
                        "原猎人未回仓期间，整批猎获应继续在途且库存为零");
            }
            return false;
        }

        @Override String progress() {
            return "羊逃开=" + fled + "，猎人追上=" + pursued + "，羊血量=" + sheep.getHealth()
                    + "，距离=" + hunter.distanceTo(sheep) + "，猎获=" + cargoAmount + "，库存=" + city.food;
        }
    }

    private static final class Combat extends Scene {
        private HumanResident guard;
        private WolfCreature wolf;
        private Creature wolfRecord;
        private float guardHealth;
        private float wolfHealth;
        private boolean guardHit;
        private boolean wolfHit;

        Combat(GameTestHelper helper, int laneOffset) {
            super(helper, laneOffset);
        }

        @Override void prepare() {
            divider(true);
            guard = residentAt(cityAt(2), WALL_X - 1, ResidentJob.WARRIOR, ResidentDuty.SOLDIER);
            wolf = new WolfCreature(CreatureEntityTypes.WOLF_CREATURE.get(), level);
            wolfRecord = creatureAt(wolf, WALL_X + 3);
            guardHealth = guard.getHealth();
            wolfHealth = wolf.getHealth();
        }

        @Override boolean step(int elapsed) {
            // 守兵对野兽的接敌不依赖全局名册，两具真身都由服务器自然 tick。
            if (elapsed <= WALL_TICKS) {
                helper.assertTrue(!wolf.hasLineOfSight(guard) && guard.getHealth() == guardHealth
                                && wolf.getHealth() == wolfHealth && wolfRecord.health == wolfHealth,
                        "隔墙时狼和守兵真身均不得掉血");
                if (elapsed == WALL_TICKS) {
                    helper.assertTrue(guard.tickCount > 0 && wolf.tickCount > 0, "移墙前双方真身已在运行");
                    divider(false);
                }
                return false;
            }
            if (guard.getHealth() < guardHealth) {
                helper.assertTrue(wolfHit && guard.getLastHurtByMob() == wolf && inContact(),
                        "狼应在受到守兵攻击后近身还击");
                guardHit = true;
                guardHealth = guard.getHealth();
            }
            if (wolf.getHealth() < wolfHealth) {
                helper.assertTrue(wolf.getLastHurtByMob() == guard && inContact(), "守兵应主动近身攻击来兽");
                String wound = "，第 " + elapsed + " 刻，受击前=" + wolfHealth + "，真身=" + wolf.getHealth()
                        + "，名册=" + wolfRecord.health + "，仍登记=" + (sim.creatureById(wolfRecord.id) == wolfRecord)
                        + "，守兵=" + guard.getHealth() + "，狼已还击=" + guardHit;
                helper.assertTrue(wolf.isAlive(), "狼应在守兵命中后存活以完成还击" + wound);
                helper.assertTrue(sim.creatureById(wolfRecord.id) == wolfRecord
                        && wolfRecord.health == wolf.getHealth(), "狼的伤势应同步到模拟名册" + wound);
                wolfHit = true;
                wolfHealth = wolf.getHealth();
            }
            return guardHit && wolfHit;
        }

        private boolean inContact() {
            return wolf.hasLineOfSight(guard) && wolf.distanceToSqr(guard) <= OBSERVED_MELEE_DISTANCE_SQ;
        }

        @Override String progress() {
            return "守兵已命中=" + wolfHit + "，狼已还击=" + guardHit + "，距离=" + wolf.distanceTo(guard)
                    + "，守兵血量=" + guard.getHealth() + "，狼真身血量=" + wolf.getHealth() + "，名册血量=" + wolfRecord.health;
        }
    }
}
