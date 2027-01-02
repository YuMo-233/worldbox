package com.yumo233.worldbox.gametest;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.mojang.authlib.GameProfile;
import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.build.CityLayout;
import com.yumo233.worldbox.entity.AbstractResident;
import com.yumo233.worldbox.entity.ResidentEntityService;
import com.yumo233.worldbox.game.RealmMapPreset;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CivicJob;
import com.yumo233.worldbox.sim.Resident;
import com.yumo233.worldbox.sim.ResidentActivity;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.ResidentJob;
import com.yumo233.worldbox.sim.ResidentRoutine;
import com.yumo233.worldbox.sim.SimControl;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** 只读取正式实体和工单，以试玩时钟逐 tick 记录同一对居民。 */
final class HouseholdWatchEvidence {
    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-gametest");
    private static final int WARMUP_DAYS = 24;
    private static final int LAST_SELECTION_DAY = 40;
    private static final int NIGHT_COUNT = 3;
    private static final int AFTERNOON = 19 * SimControl.TRIAL_HOUR_TICKS;
    private static final int STAY_TICKS = SimControl.TRIAL_HOUR_TICKS;
    private static final TicketType<ChunkPos> TICKET =
            TicketType.create("living_family_observer", Comparator.comparingLong(ChunkPos::toLong));

    private final List<String> failures = new ArrayList<>();
    private final Set<Integer> harvests = new HashSet<>();
    private ServerLevel level;
    private ChunkPos observerChunk;
    private int observerDistance;
    private FakePlayer observer;
    private City capital;
    private Member first;
    private Member second;
    private long day = -1;
    private int time;
    private long lastTick = -1;
    private int nights;
    private int together;
    private int longestTogether;

    void open(ServerLevel level, City capital) {
        this.level = level;
        this.capital = capital;
        observerChunk = new ChunkPos(capital.x >> 4, capital.z >> 4);
        // 旁观者不生成普通玩家的模拟票。覆盖近景半径和 4 格回收缓冲，外加两级实体激活差。
        observerDistance = 2 + Math.ceilDiv(com.yumo233.worldbox.Config.RESIDENT_ENTITY_RADIUS.get() + 4, 16);
        level.getChunkSource().addRegionTicket(TICKET, observerChunk, observerDistance, observerChunk);
        observer = new FakePlayer(level, new GameProfile(new UUID(1, 80400), "FamilyWatchNear"));
        observer.setGameMode(GameType.SPECTATOR);
        observer.setNoGravity(true);
        observer.moveTo(capital.x + 0.5, SandboxParams.get().seaLevel() + 32.0, capital.z + 0.5, 0.0f, 60.0f);
        level.addNewPlayer(observer);
        HouseholdWatchGameTest.check(level.players().contains(observer) && observer.isSpectator()
                && SandboxParams.get().nearEntities(observer.getEyeY()), "首都近景旁观者未进入沙盘");
    }

    void close() {
        if (level == null) return;
        try {
            if (observer != null && level.players().contains(observer)) {
                level.removePlayerImmediately(observer, Entity.RemovalReason.DISCARDED);
            }
        } finally {
            level.getChunkSource().removeRegionTicket(TICKET, observerChunk, observerDistance, observerChunk);
        }
    }

    boolean sample(SimControl sim) {
        day = sim.day();
        time = sim.trialTime();
        long tick = day * SimControl.TRIAL_DAY_TICKS + time;
        if (tick == lastTick) return false;
        HouseholdWatchGameTest.check(lastTick == -1 || tick == lastTick + 1, "试玩时钟漏采 " + lastTick + " → " + tick);
        lastTick = tick;
        if (time == 0 || tick <= 1 || day < 9 && time == 240) {
            var server = level.getServer();
            var jobs = sim.civic().jobs().stream().filter(j -> j.cityId == capital.id && j.active())
                    .map(j -> j.id + "/" + j.kind + "/" + j.preferred + "/" + j.stage + " w=" + j.worker + " cargo=" + j.amount
                            + " wait=" + j.reason).toList();
            LOGGER.info("[living-family] day={} capital={},{} population={} food={} born={} housed={} fields={} stage={} jobs={}",
                    day, capital.x, capital.z, capital.population, capital.food,
                    sim.residentsOf(capital.id).stream().filter(r -> r.parentA > 0).count(),
                    CityBuilder.finishedHomes(server, capital.id), CityBuilder.farmSlotsOf(server, capital.id).size(),
                    CityBuilder.constructionStage(server, capital.id), jobs);
        }
        if (day < WARMUP_DAYS) return false;
        if (first == null) {
            if (time != AFTERNOON) return false;
            select(sim, liveResidents());
            return false;
        }
        if (time == AFTERNOON) {
            finishNight();
            if (nights == NIGHT_COUNT) {
                if (harvests.isEmpty()) failures.add("三晚后的白天均无同户居民亲临农田收割并交仓的凭据 "
                        + first.id + "/" + second.id);
                HouseholdWatchGameTest.check(failures.isEmpty(), String.join("，", failures));
                LOGGER.info("[living-family] {}", summary());
                return true;
            }
        }
        var live = liveResidents();
        first.sample(sim, live.get(first.id));
        second.sample(sim, live.get(second.id));
        boolean sameHouse = first.house != null && first.house.equals(second.house)
                && first.cityId == second.cityId && first.household == second.household;
        if (sameHouse && first.resting && second.resting && !first.feet.equals(second.feet)) {
            together++;
            longestTogether = Math.max(longestTogether, together);
        } else together = 0;
        return false;
    }

    private Map<Integer, AbstractResident> liveResidents() {
        Map<Integer, AbstractResident> live = new HashMap<>();
        for (var entity : ResidentEntityService.residentsIn(level)) {
            if (entity.isAlive()) live.put(entity.getResidentId(), entity);
        }
        return live;
    }

    private void select(SimControl sim, Map<Integer, AbstractResident> live) {
        List<Resident> adults = sim.residentsOf(capital.id).stream()
                .filter(person -> person.duty == ResidentDuty.CITIZEN && !person.childAt(day) && person.hazardHealth > 0)
                .sorted(Comparator.comparingInt(person -> person.id)).toList();
        // 只在观察开始前检查住址和职业。选定后不因换房、失业或下线换人。
        var plan = CityBuilder.planOf(level.getServer(), capital.id);
        int pairs = 0, housed = 0;
        int best = 0;
        for (Resident child : adults) {
            int root = ResidentRoutine.household(sim, capital, child.id);
            for (Resident relative : adults) {
                if (relative.id >= child.id) break;
                if (ResidentRoutine.household(sim, capital, relative.id) != root) continue;
                pairs++;
                var address = ResidentRoutine.address(sim, capital, child.id, plan);
                if (address.house() == null || !physicalDoor(address.door()).present()
                        || !address.house().equals(ResidentRoutine.address(sim, capital, relative.id, plan).house())) continue;
                housed++;
                if (!live.containsKey(child.id) || !live.containsKey(relative.id)) continue;
                int score = (child.job == ResidentJob.FARMER ? 1 : 0) + (relative.job == ResidentJob.FARMER ? 1 : 0);
                if (score <= best) continue;
                first = new Member(relative);
                second = new Member(child);
                best = score;
            }
        }
        if (first == null) {
            LOGGER.info("[living-family] {} 等待成年农户 同户对={} 有实门={} 近景人数={}", clock(), pairs, housed, live.size());
            HouseholdWatchGameTest.check(day < LAST_SELECTION_DAY, "未找到有实门、二人均在场且至少一人务农的同户成年对，同户对="
                    + pairs + " 有实门=" + housed + " 首都="
                    + capital.id + " 城址=" + capital.x + "," + capital.z + " 家人样本="
                    + sim.residentsOf(capital.id).stream().filter(person -> person.parentA != 0).limit(6)
                            .map(person -> person.describe() + " 年龄=" + person.ageAt(day)).toList());
            return;
        }
        LOGGER.info("[living-family] 选择固定居民 {} / {} 开始于 {} 首都={} 城址={},{}",
                first.label(), second.label(), clock(), capital.id, capital.x, capital.z);
        first.sample(sim, live.get(first.id));
        second.sample(sim, live.get(second.id));
    }

    private void finishNight() {
        nights++;
        LOGGER.info("[living-family] 第{}晚截至 {} 同屋停留={} ticks，{}；{}",
                nights, clock(), longestTogether, first.nightSummary(), second.nightSummary());
        if (longestTogether < STAY_TICKS || !first.commuted() || !second.commuted()) {
            failures.add("第" + nights + "晚同屋=" + longestTogether + "/" + STAY_TICKS + " ticks，"
                    + first.label() + "晨间上工=" + first.commuted() + "，" + second.label() + "晨间上工=" + second.commuted());
        }
        together = 0;
        longestTogether = 0;
        first.resetNight();
        second.resetNight();
    }

    String summary() {
        return "河湖种子=" + RealmMapPreset.RIVER_LAKES.seed()
                + " 首都=" + (capital == null ? "未开局" : capital.id)
                + " 时间=" + clock() + " 已观察=" + nights + " 收割工单=" + harvests
                + (first == null ? " 尚无成年同户对" : "，" + first.nightSummary() + "；" + second.nightSummary());
    }

    private String clock() {
        return "第" + day + "日" + (time / SimControl.TRIAL_HOUR_TICKS) + "时+"
                + (time % SimControl.TRIAL_HOUR_TICKS) + "t";
    }

    private static boolean inside(CityLayout.House house, Vec3 position) {
        var feet = BlockPos.containing(position);
        return feet.getX() > house.minX() && feet.getX() < house.maxX()
                && feet.getZ() > house.minZ() && feet.getZ() < house.maxZ()
                && Math.abs(position.y - house.floorY() - 1) <= 0.75;
    }

    private static boolean outsideDoor(CityLayout.House house, BlockPos door, Vec3 position) {
        var out = house.doorFacing();
        var cell = BlockPos.containing(position);
        return (cell.getX() - door.getX()) * out.getStepX() + (cell.getZ() - door.getZ()) * out.getStepZ() > 0;
    }

    private record Door(String description, boolean present) {}

    private Door physicalDoor(BlockPos door) {
        if (door == null) return new Door("无规划门址", false);
        var chunk = level.getChunkSource().getChunkNow(door.getX() >> 4, door.getZ() >> 4);
        if (chunk == null) return new Door("未加载", false);
        var lower = chunk.getBlockState(door);
        var upper = chunk.getBlockState(door.above());
        if (!lower.is(BlockTags.WOODEN_DOORS) || !upper.is(lower.getBlock())
                || lower.getValue(DoorBlock.HALF) != DoubleBlockHalf.LOWER
                || upper.getValue(DoorBlock.HALF) != DoubleBlockHalf.UPPER) {
            return new Door("门未建成 " + lower + "/" + upper, false);
        }
        return new Door(lower.getBlock() + "/" + lower.getValue(DoorBlock.FACING).getName(), true);
    }

    private static boolean atDoor(BlockPos door, Vec3 position) {
        var cell = BlockPos.containing(position);
        return cell.getX() == door.getX() && cell.getZ() == door.getZ()
                && Math.abs(position.y - door.getY()) <= 0.75;
    }

    private boolean indoorsWithRoof(CityLayout.House house, Vec3 position) {
        if (!inside(house, position)) return false;
        var feet = BlockPos.containing(position.x, house.floorY() + 1, position.z);
        var chunk = level.getChunkSource().getChunkNow(feet.getX() >> 4, feet.getZ() >> 4);
        if (chunk == null || chunk.getBlockState(feet.below()).getCollisionShape(level, feet.below()).isEmpty()) return false;
        for (int y = 2; y <= 10; y++) {
            var above = feet.above(y);
            if (!chunk.getBlockState(above).getCollisionShape(level, above).isEmpty()) return true;
        }
        return false;
    }

    private final class Member {
        private final int id;
        private final String name;
        private int cityId;
        private int household;
        private CityLayout.House house;
        private BlockPos door;
        private String address = "待观察";
        private String last = "未见实体";
        private String entry;
        private String rest;
        private String exit;
        private String work;
        private String cropReceipt;
        private String rejectedSleep;
        private String nightPosition;
        private String daytimePosition;
        private CityLayout.House enteredHouse;
        private CityLayout.House sleptIn;
        private BlockPos sleptDoor;
        private BlockPos approachingDoor;
        private boolean exiting;
        private int entryEntity;
        private int sleepEntity;
        private int leaveEntity;
        private int previousEntity;
        private int previousTick;
        private Vec3 previousPosition;
        private BlockPos feet;
        private boolean resting;
        private CivicJob farmWork;
        private int farmEntity, previouslyDelivered;

        Member(Resident person) {
            id = person.id;
            name = person.name;
        }

        void sample(SimControl sim, AbstractResident entity) {
            Resident person = sim.resident(id);
            City city = person == null ? null : sim.city(person.cityId);
            var plan = city == null ? null : CityBuilder.planOf(level.getServer(), city.id);
            updateAddress(sim, city, plan);
            resting = false;
            if (entity == null || entity.getCityId() != cityId || person == null || city == null) {
                previousPosition = null;
                farmWork = null;
                last = clock() + " 无对应真身 名册城市=" + cityId;
                rememberClockSample();
                return;
            }
            Vec3 position = entity.position();
            feet = entity.blockPosition();
            int entityId = entity.getId();
            boolean walked = previousPosition != null && previousEntity == entityId
                    && previousTick + 1 == entity.tickCount && level.isPositionEntityTicking(feet)
                    && previousPosition.distanceToSqr(position) <= 2.25;
            boolean homeTime = ResidentRoutine.homeTime(sim, level.getDayTime(), id);
            ResidentActivity activity = entity.getActivity();
            var workplace = ResidentRoutine.workplace(sim, city, person.job, id, plan);
            var order = sim.civic().worker(id);
            last = clock() + " 脚位=" + position + " 实体=" + entityId + " 作息=" + (homeTime ? "夜" : "日")
                    + " 实体刻=" + entity.tickCount + " 已激活=" + level.isPositionEntityTicking(entity.blockPosition())
                    + " 行为=" + activity + " 餐食=" + person.mealState() + " 职业=" + person.job + " 工位锚=" + workplace
                    + (order == null ? "" : " 工单=" + order.id + "/" + order.stage + " 工单脚位=" + workFoot(order));

            rememberClockSample();

            // 连续观察同一真身由外进门、穿过门格、抵达室内。室内绕门一圈不计。
            if (!walked || door == null || !physicalDoor(door).present()) {
                approachingDoor = null;
                enteredHouse = null;
            } else if (atDoor(door, position) && !atDoor(door, previousPosition)) {
                approachingDoor = outsideDoor(house, door, previousPosition) ? door : null;
            }
            if (homeTime && house != null && indoorsWithRoof(house, position)) {
                if (walked && door.equals(approachingDoor) && atDoor(door, previousPosition)) {
                    enteredHouse = house;
                    entryEntity = entityId;
                    entry = last + " 实门=" + door.toShortString();
                }
                resting = activity == ResidentActivity.SLEEPING && house.equals(enteredHouse) && entryEntity == entityId;
                if (resting && rest == null) {
                    sleptIn = house;
                    sleptDoor = door;
                    sleepEntity = entityId;
                    rest = last + " 实门=" + door.toShortString();
                }
            } else if (homeTime) enteredHouse = null;
            if (door == null || !atDoor(door, position)) approachingDoor = null;
            if (homeTime && activity == ResidentActivity.SLEEPING && !resting && rejectedSleep == null) {
                rejectedSleep = last + " 未观察到由实门步行入屋并在屋内停留";
            }
            if (!walked || sleptIn == null || sleepEntity != entityId || !physicalDoor(sleptDoor).present()) {
                exiting = false;
            } else if (!homeTime && exit == null) {
                if (atDoor(sleptDoor, position)) {
                    if (inside(sleptIn, previousPosition)) exiting = true;
                } else {
                    if (exiting && atDoor(sleptDoor, previousPosition) && outsideDoor(sleptIn, sleptDoor, position)) {
                        leaveEntity = entityId;
                        exit = last + " 离开门址=" + sleptDoor.toShortString();
                    }
                    exiting = false;
                }
            }
            if (!homeTime && exit != null && leaveEntity == entityId && !inside(sleptIn, position)) {
                recordWork(entity, order, activity);
            }
            recordDelivery(entity, walked);
            previousPosition = position;
            previousEntity = entityId;
            previousTick = entity.tickCount;
        }

        private void rememberClockSample() {
            if (time == 2 * SimControl.TRIAL_HOUR_TICKS) nightPosition = last;
            if (time == 11 * SimControl.TRIAL_HOUR_TICKS) daytimePosition = last;
        }

        private void updateAddress(SimControl sim, City city, CityLayout.Plan plan) {
            cityId = city == null ? 0 : city.id;
            household = city == null ? 0 : ResidentRoutine.household(sim, city, id);
            var next = city == null ? null : ResidentRoutine.address(sim, city, id, plan);
            house = next == null ? null : next.house();
            door = house == null ? null : next.door();
            String actual = physicalDoor(door).description();
            String current = "城=" + cityId + " 户=" + household + " 门=" + (door == null ? "无" : door.toShortString())
                    + " 实门=" + actual + (house == null && next != null ? " 院=" + next.yard() : "");
            if (!current.equals(address)) {
                LOGGER.info("[living-family] {} {} 住址 {} → {}", clock(), label(), address, current);
                address = current;
            }
        }

        private void recordWork(AbstractResident entity, CivicJob order, ResidentActivity activity) {
            BlockPos slot = order == null ? null : workFoot(order);
            double reach = order != null && order.kind == CivicJob.Kind.FARM ? 0.49 : 1.5;
            boolean atOrder = order != null && order.stage == CivicJob.Stage.WORKING && slot != null && entity.onGround()
                    && Math.abs(entity.getY() - slot.getY()) <= 0.75
                    && entity.distanceToSqr(slot.getX() + 0.5, entity.getY(), slot.getZ() + 0.5) <= reach * reach;
            if (atOrder && order.kind == CivicJob.Kind.FARM) {
                farmWork = order;
                farmEntity = entity.getId();
                previouslyDelivered = order.delivered;
            }
            boolean visiblyWorking = switch (activity) {
                case BUILDING, COOKING, CASTING, WOODCUTTING, MINING, WORKING -> entity.onGround();
                default -> false;
            };
            if (work == null && (atOrder || visiblyWorking && order == null)) work = last;
        }

        // 工单可跨过傍晚。要亲眼看到同一真身到仓，且此刻交付量刚刚增加。
        private void recordDelivery(AbstractResident entity, boolean walked) {
            var job = farmWork;
            if (job == null) return;
            if (!walked || farmEntity != entity.getId() || job.lastWorker != id) {
                farmWork = null;
                return;
            }
            if (!job.active()) farmWork = null;
            int increment = job.delivered - previouslyDelivered;
            previouslyDelivered = job.delivered;
            var depot = workFoot(job);
            if (increment <= 0 || job.sourceBlocks.length == 0 || depot == null
                    || !(atDepot(previousPosition, depot) || atDepot(entity.position(), depot))
                    || !harvests.add(job.id)) return;
            cropReceipt = clock() + " 居民=#" + id + " 实体=" + farmEntity + " 工单=" + job.id
                    + " 收割地块=" + job.sourceBlocks.length + " 首格=" + BlockPos.of(job.sourceBlocks[0]).toShortString()
                    + " 交仓点=" + depot.toShortString() + " 脚位=" + entity.position() + " 本次入库=" + increment;
            LOGGER.info("[living-family] {}", cropReceipt);
        }

        private static boolean atDepot(Vec3 position, BlockPos depot) {
            double dx = position.x - depot.getX() - 0.5, dz = position.z - depot.getZ() - 0.5;
            return Math.abs(position.y - depot.getY()) <= 0.75 && dx * dx + dz * dz <= 0.49 * 0.49;
        }

        private BlockPos workFoot(CivicJob order) {
            return order.footY == Integer.MIN_VALUE ? null : new BlockPos(order.footX, order.footY, order.footZ);
        }

        void resetNight() {
            entry = rest = exit = work = cropReceipt = rejectedSleep = null;
            nightPosition = daytimePosition = null;
            enteredHouse = sleptIn = null;
            sleptDoor = approachingDoor = null;
            exiting = false;
            resting = false;
        }

        boolean commuted() {
            return exit != null && work != null;
        }

        String label() {
            return "#" + id + " " + name;
        }

        String nightSummary() {
            return label() + " 现住址=" + address + " 入屋=" + entry + " 屋内停留起点=" + rest
                    + " 离屋=" + exit + " 上工=" + work + " 收割=" + cropReceipt + " 未证实的睡眠=" + rejectedSleep
                    + " 夜间脚位=" + nightPosition + " 日间脚位=" + daytimePosition + " 最后样本=" + last;
        }
    }
}
