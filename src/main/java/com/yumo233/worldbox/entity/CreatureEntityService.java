package com.yumo233.worldbox.entity;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import com.yumo233.worldbox.Config;
import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sim.Creature;
import com.yumo233.worldbox.sim.CreatureSpecies;
import com.yumo233.worldbox.sim.CreatureState;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;

/** 按模拟名册在沙盘玩家附近维持有限数量的野兽真身。 */
public final class CreatureEntityService {
    static final int SCAN_INTERVAL_TICKS = 20;

    private CreatureEntityService() {}

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        if (server.getTickCount() % SCAN_INTERVAL_TICKS != 0) {
            return;
        }
        ServerLevel level = server.getLevel(SandboxDimension.KEY);
        if (level != null) {
            tick(level);
        }
    }

    static void tick(ServerLevel level) {
        SimControl sim = SimHost.peek(level.getServer());
        int cap = sim != null && sim.creatureRosterCap() == 0 ? 0 : Config.SIM_CREATURE_ENTITY_CAP.getAsInt();
        List<SimControl.Point> centers = observationCenters(level);
        List<CreatureEntity> active = creaturesIn(level);
        if (cap <= 0 || centers.isEmpty()) {
            for (CreatureEntity entity : active) {
                recycle(entity, cap <= 0 ? "cap0" : "despawn");
            }
            return;
        }

        double radius = Config.SIM_CREATURE_ENTITY_RADIUS.getAsInt();
        double encounterRadius = observationRadius();
        double encounterKeep = encounterRadius + EntityActivation.RECYCLE_MARGIN;
        Map<Integer, SimControl.CreatureSpotView> nearby = new HashMap<>();
        Set<Integer> hunted = new HashSet<>();
        Set<Integer> withinHunterReach = new HashSet<>();
        if (sim != null) {
            for (var spot : sim.activeCreatureSpots(centers, encounterKeep, sim.creatureCount())) {
                nearby.put(spot.creature().id, spot);
            }
            for (var city : sim.cities()) {
                var pursuit = sim.civic().huntPursuit(city.id);
                if (pursuit != null && pursuit.owner() == city.polityId && !pursuit.recalled()) {
                    markHunt(level, sim, pursuit.worker(), pursuit.prey(), hunted, withinHunterReach, nearby);
                } else {
                    var hunt = FoodOrder.activeHunt(city);
                    if (hunt != null) markHunt(level, sim, hunt.worker(), hunt.prey(), hunted, withinHunterReach, nearby);
                }
            }
        }
        Set<Integer> priority = encounterParticipants(nearby.values(), hunted);
        // 旧存档的真身可能在区块重载时回来，按名册编号和稳定顺序去重。
        active.sort(Comparator.comparing(CreatureEntity::isDeadOrDying).thenComparing(CreatureEntity::getUUID));
        Set<Integer> ids = new HashSet<>();
        for (var it = active.iterator(); it.hasNext(); ) {
            CreatureEntity entity = it.next();
            Creature source = sim == null ? null : sim.creatureById(entity.getCreatureId());
            if (sim != null && !entity.represents(source)) {
                recycle(entity, "gone");
                it.remove();
            } else if (!withinHunterReach.contains(entity.getCreatureId()) && !inRange(distanceSquared(centers, entity, source),
                    radius + EntityActivation.RECYCLE_MARGIN, encounterKeep,
                    priority.contains(entity.getCreatureId()))) {
                recycle(entity, "despawn");
                it.remove();
            } else if (!ids.add(entity.getCreatureId())) {
                recycle(entity, "duplicate");
                it.remove();
            }
        }
        enforceCap(active, centers, cap, sim, priority);
        if (sim == null) {
            return;
        }

        EntityActivation activation = new EntityActivation(level, sim);
        ids.clear();
        for (var it = active.iterator(); it.hasNext();) {
            CreatureEntity entity = it.next();
            Creature source = sim.creatureById(entity.getCreatureId());
            if (source != null && entity.claim(sim, source)) {
                ids.add(source.id);
            } else {
                recycle(entity, "duplicate");
                it.remove();
            }
        }

        // 追猎和袭城可以替换最远的闲兽。没有安全落点的候选保留原来的在场名额。
        Deque<CreatureEntity> replaceable = new ArrayDeque<>();
        active.stream().filter(entity -> !priority.contains(entity.getCreatureId()))
                .sorted(recycleOrder(centers, sim, priority)).forEach(replaceable::addLast);
        List<SimControl.CreatureSpotView> encounters = new ArrayList<>();
        List<SimControl.CreatureSpotView> ordinary = new ArrayList<>();
        List<SimControl.CreatureSpotView> targets = new ArrayList<>(nearby.values());
        targets.sort(Comparator
                .comparingDouble((SimControl.CreatureSpotView spot) -> EntityActivation.distanceSquared(centers, spot.x(), spot.z()))
                .thenComparingInt(spot -> spot.creature().id));
        for (var spot : targets) {
            int id = spot.creature().id;
            boolean engaged = priority.contains(id);
            if (!ids.contains(id) && (withinHunterReach.contains(id) || inRange(
                    EntityActivation.distanceSquared(centers, spot.x(), spot.z()), radius, encounterRadius, engaged))) {
                (engaged ? encounters : ordinary).add(spot);
            }
        }
        int budget = spawnAvailable(level, sim, activation, encounters, ids, cap - active.size(), replaceable);
        if (budget > 0) spawnAvailable(level, sim, activation, ordinary, ids, budget, new ArrayDeque<>());
    }

    private static void markHunt(ServerLevel level, SimControl sim, int workerId, int preyId, Set<Integer> hunted,
            Set<Integer> withinHunterReach, Map<Integer, SimControl.CreatureSpotView> nearby) {
        Creature prey = sim.creatureById(preyId);
        if (prey == null || prey.isDead()) return;
        hunted.add(preyId);
        var hunter = CivicPresence.live(level, sim, sim.resident(workerId));
        // 真身猎人不能改用远景伤害，猎物越过玩家观察边沿后仍可进入实体追击。
        if (hunter != null && hunter.distanceToSqr(prey.x, hunter.getY(), prey.z)
                <= ResidentWork.HUNT_SEARCH * ResidentWork.HUNT_SEARCH) {
            withinHunterReach.add(preyId);
            nearby.putIfAbsent(preyId, new SimControl.CreatureSpotView(prey, prey.x, prey.z));
        }
    }

    static Set<Integer> encounterParticipants(Collection<SimControl.CreatureSpotView> nearby, Set<Integer> hunted) {
        Set<Integer> priority = new HashSet<>(hunted);
        for (var spot : nearby) {
            Creature creature = spot.creature();
            if (!creature.species.hostile()) continue;
            if ((creature.state == CreatureState.MARCH && creature.targetCityId > 0)
                    || WildlifeContact.withdrawingRaider(creature)) {
                priority.add(creature.id);
            } else if (creature.state == CreatureState.HUNT
                    && (creature.targetCityId > 0 || creature.targetCreatureId > 0)) {
                priority.add(creature.id);
                if (creature.targetCreatureId > 0) priority.add(creature.targetCreatureId);
            }
        }
        return priority;
    }

    static boolean inRange(double distanceSquared, double radius, double encounterRadius, boolean engaged) {
        double effectiveRadius = engaged ? encounterRadius : radius;
        return distanceSquared <= effectiveRadius * effectiveRadius;
    }

    private static int spawnAvailable(ServerLevel level, SimControl sim, EntityActivation activation,
            List<SimControl.CreatureSpotView> targets, Set<Integer> ids, int budget, Deque<CreatureEntity> replaceable) {
        // 先让这批动物各自回到原处。找不到落脚点的再侧移，避免挤走还没入场的邻居。
        for (int start = 0; start < targets.size() && budget + replaceable.size() > 0;) {
            int end = Math.min(start + budget + replaceable.size(), targets.size());
            for (int i = start; i < end; i++) {
                var spot = targets.get(i);
                if (Double.isFinite(sim.nearby().creatureFeet(spot.creature()))
                        && spawn(level, sim, activation, spot, true)) {
                    ids.add(spot.creature().id);
                    budget = occupySlot(budget, replaceable);
                }
            }
            for (int i = start; i < end; i++) {
                var spot = targets.get(i);
                if (!ids.contains(spot.creature().id) && spawn(level, sim, activation, spot, false)) {
                    ids.add(spot.creature().id);
                    budget = occupySlot(budget, replaceable);
                }
            }
            start = end;
        }
        return budget;
    }

    private static int occupySlot(int budget, Deque<CreatureEntity> replaceable) {
        if (budget > 0) return budget - 1;
        recycle(replaceable.removeFirst(), "encounter");
        return 0;
    }

    /** 供模拟层在生成名额不足时仍能判断玩家可见范围。 */
    public static List<SimControl.Point> observationCenters(ServerLevel level) {
        return EntityActivation.centers(level);
    }

    public static double observationRadius() {
        return Math.max(Config.RESIDENT_ENTITY_RADIUS.getAsInt(), Config.SIM_CREATURE_ENTITY_RADIUS.getAsInt());
    }

    public static void refreshObservation(ServerLevel level, SimControl sim) {
        sim.creatures().setObservedPoints(observationCenters(level), observationRadius());
    }

    /** 超出上限时优先回收离所有沙盘玩家最远的真身。 */
    public static int enforceCap(ServerLevel level, int cap) {
        return enforceCap(creaturesIn(level), EntityActivation.centers(level), cap, null, Set.of());
    }

    private static int enforceCap(List<CreatureEntity> active, List<SimControl.Point> centers, int cap, SimControl sim,
            Set<Integer> priority) {
        int excess = active.size() - cap;
        if (cap < 0 || excess <= 0) {
            return 0;
        }
        active.sort(recycleOrder(centers, sim, priority));
        List<CreatureEntity> removed = active.subList(0, excess);
        for (CreatureEntity entity : removed) {
            recycle(entity, "cap");
        }
        removed.clear();
        return excess;
    }

    private static Comparator<CreatureEntity> recycleOrder(List<SimControl.Point> centers, SimControl sim,
            Set<Integer> priority) {
        Comparator<CreatureEntity> farthestFirst = Comparator.comparingDouble((CreatureEntity entity) ->
                distanceSquared(centers, entity, sim == null ? null : sim.creatureById(entity.getCreatureId()))).reversed();
        return Comparator.comparing((CreatureEntity entity) -> priority.contains(entity.getCreatureId()))
                .thenComparing(farthestFirst).thenComparingInt(CreatureEntity::getCreatureId)
                .thenComparing(CreatureEntity::getUUID);
    }

    public static List<CreatureEntity> creaturesIn(ServerLevel level) {
        List<CreatureEntity> out = new ArrayList<>();
        for (var entity : level.getAllEntities()) {
            if (entity instanceof CreatureEntity creature && !creature.isRemoved()) {
                out.add(creature);
            }
        }
        return out;
    }

    private static boolean spawn(ServerLevel level, SimControl sim, EntityActivation activation,
            SimControl.CreatureSpotView spot, boolean exact) {
        if (!EntityActivation.hasLoadedColumn(level, spot.x(), spot.z())) {
            return false;
        }
        Creature source = spot.creature();
        EntityType<? extends CreatureEntity> type = CreatureEntityTypes.typeFor(source.species.key());
        CreatureEntity entity = type.create(level);
        if (entity == null) {
            return false;
        }
        double y = sim.nearby().creatureFeet(source);
        EntityActivation.Landing landing = exact ? activation.resume(entity, spot.x(), y, spot.z())
                : activation.beside(entity, spot.x(), y, spot.z());
        if (!exact && landing == null) landing = activation.landing(entity, spot.x(), spot.z(), true);
        if (landing == null) {
            return false;
        }
        float facing = (float) Math.toDegrees(source.heading) - 90.0F;
        entity.moveTo(landing.x(), landing.y(), landing.z(), facing, 0.0f);
        entity.setYBodyRot(facing);
        entity.setYHeadRot(facing);
        entity.setSimTarget(landing.x(), landing.z());
        entity.setCreatureId(source.id);
        entity.setSpeciesKey(source.species.key());
        entity.setStateName(source.state.name());
        if (!level.addFreshEntity(entity)) {
            return false;
        }
        if (!entity.claim(sim, source)) {
            entity.discard();
            return false;
        }
        WorldBoxMod.LOGGER.debug("[worldbox] 野兽真身生成 creatureId={} species={} @{},{}",
                source.id, source.species.key(), landing.x(), landing.z());
        return true;
    }

    private static void recycle(CreatureEntity creature, String reason) {
        creature.discard();
        WorldBoxMod.LOGGER.debug("[worldbox] 野兽真身回收 creatureId={} reason={}", creature.getCreatureId(), reason);
    }

    private static double distanceSquared(List<SimControl.Point> centers, CreatureEntity entity, Creature source) {
        double x = source == null ? entity.getX() : source.x;
        double z = source == null ? entity.getZ() : source.z;
        return EntityActivation.distanceSquared(centers, x, z);
    }

    /** 诊断用：当前实体数 / 野兽表总数 / 上限 / 半径，一行给 {@code /worldbox sim creatures}。 */
    public static String describeCount(ServerLevel level, SimControl sim) {
        int cap = Config.SIM_CREATURE_ENTITY_CAP.getAsInt();
        int radius = Config.SIM_CREATURE_ENTITY_RADIUS.getAsInt();
        int entities = creaturesIn(level).size();
        int roster = sim == null ? 0 : sim.creatureCount();
        return "真身 " + entities + " · 同屏上限 " + cap + " · 半径 " + radius + "格 · 野兽表 " + roster + " 头";
    }

    /** 物种计数一行（读数用）：{@code 羊 22 / 狼 14 / 强盗 1}。 */
    public static String describeSpecies(SimControl.SpeciesCount ledger) {
        StringBuilder sb = new StringBuilder();
        for (CreatureSpecies species : CreatureSpecies.ALL) {
            if (sb.length() > 0) {
                sb.append(" / ");
            }
            sb.append(displayName(species)).append(' ').append(ledger.countOf(species.key()));
        }
        return sb.toString();
    }

    /** 物种的中文名（读数用，不走语言文件：命令回执就是给开发看的）。 */
    public static String displayName(CreatureSpecies species) {
        return switch (species.key()) {
            case "sheep" -> "羊";
            case "wolf" -> "狼";
            case "bandit" -> "强盗";
            case "boar" -> "野猪";
            case "rat" -> "鼠";
            case "locust" -> "蝗虫";
            default -> species.key();
        };
    }
}
