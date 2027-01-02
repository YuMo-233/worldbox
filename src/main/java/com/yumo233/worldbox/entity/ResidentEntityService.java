package com.yumo233.worldbox.entity;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import com.yumo233.worldbox.Config;
import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.Polity;
import com.yumo233.worldbox.sim.Resident;
import com.yumo233.worldbox.sim.ResidentActivity;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHazardRules;
import com.yumo233.worldbox.sim.SimHost;

/** 按模拟名册在沙盘玩家附近维持有限数量的居民真身。 */
public final class ResidentEntityService {
    static final int SCAN_INTERVAL_TICKS = 20;
    private static final int MIN_FAMILY_SWAP_AGE = 5 * SCAN_INTERVAL_TICKS;

    private ResidentEntityService() {}

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        if (server.getTickCount() % SCAN_INTERVAL_TICKS != 0) {
            return;
        }
        ServerLevel level = server.getLevel(SandboxDimension.KEY);
        if (level != null) {
            var metrics = ResidentTickMetrics.current();
            long start = metrics == null ? 0 : System.nanoTime();
            tick(level);
            if (metrics != null) metrics.residents(System.nanoTime() - start);
        }
    }

    static void tick(ServerLevel level) {
        int cap = Config.RESIDENT_ENTITY_CAP.get();
        List<SimControl.Point> centers = EntityActivation.centers(level);
        List<AbstractResident> active = residentsIn(level);
        SimControl sim = SimHost.peek(level.getServer());
        if (sim != null) sim.nearby().updateResidentRoutines(sim, level.getDayTime(),
                id -> CityBuilder.planOf(level.getServer(), id));
        if (sim != null && sim.usesPhysicalFood()) FarHunt.restore(sim);
        Map<Integer, CivicPresence.Slot> civic = sim == null ? Map.of() : CivicPresence.slots(level);
        if (cap <= 0 || (centers.isEmpty() && civic.isEmpty())) {
            for (AbstractResident entity : active) {
                recycle(entity, cap <= 0 ? "cap0" : "despawn");
            }
            return;
        }

        double radius = Config.RESIDENT_ENTITY_RADIUS.get();
        double keep = radius + EntityActivation.RECYCLE_MARGIN;
        List<SimControl.ResidentPin> spots = sim == null ? List.of()
                : sim.activeResidentPins(centers, keep, sim.residentCount());
        Map<Integer, SimControl.ResidentPin> byId = indexSpots(spots);
        active.sort(Comparator.comparing(AbstractResident::isDeadOrDying).thenComparing(AbstractResident::getUUID));
        Set<Integer> ids = new HashSet<>();
        for (var it = active.iterator(); it.hasNext(); ) {
            AbstractResident entity = it.next();
            int id = entity.getResidentId();
            if (sim != null && !entity.represents(sim.resident(id))) {
                recycle(entity, "gone");
                it.remove();
            } else if (!civic.containsKey(id) && distanceSquared(centers, entity, byId.get(id)) > keep * keep) {
                recycle(entity, "despawn");
                it.remove();
            } else if (!ids.add(id)) {
                recycle(entity, "duplicate");
                it.remove();
            }
        }
        enforceCap(active, centers, cap, byId, civic);
        if (sim == null) {
            return;
        }

        EntityActivation activation = new EntityActivation(level, sim);
        active.sort(Comparator.comparingInt(AbstractResident::getResidentId));
        ids.clear();
        for (var it = active.iterator(); it.hasNext();) {
            AbstractResident entity = it.next();
            Resident source = sim.resident(entity.getResidentId());
            entity.setCityId(source.cityId);
            entity.setDuty(source.duty);
            entity.setAppearance(source.appearance);
            City home = sim.city(source.cityId);
            entity.setOutfit(source.job, home == null ? 1 : home.tier);
            if (claim(sim, entity, source)) {
                ids.add(source.id);
            } else {
                recycle(entity, "duplicate");
                it.remove();
            }
        }

        boolean familiesVisible = sim.usesPhysicalFood() && !centers.isEmpty();
        for (int id : civic.keySet()) {
            if (ids.contains(id) || sim.nearby().hasResident(id)) continue;
            var slot = CivicPresence.spawnSlot(level, sim, id);
            if (slot == null || !EntityActivation.entityTicking(level, slot.x(), slot.z())) continue;
            boolean exact = slot.worker() && Double.isFinite(slot.y());
            var entity = prepareSpawn(level, sim, activation, slot.resident(), slot.x(), slot.y(), slot.z(),
                    exact, mayResumeShallowWater(sim, slot.resident()));
            if (entity == null) continue;
            if (active.size() >= cap) {
                var paired = familiesVisible ? familyPresence(level, sim, centers, radius, active, List.of()).paired()
                        : Set.<Integer>of();
                var victim = active.stream().filter(candidate -> !civic.containsKey(candidate.getResidentId()))
                        .max(Comparator.comparing((AbstractResident candidate) -> !paired.contains(candidate.getResidentId()))
                                .thenComparingDouble(candidate ->
                                        distanceSquared(centers, candidate, byId.get(candidate.getResidentId()))))
                        .orElse(null);
                if (victim == null) continue;
                recycle(victim, "civic");
                active.remove(victim);
                ids.remove(victim.getResidentId());
            }
            if (addSpawn(level, sim, slot.resident(), entity)) {
                active.add(entity);
                ids.add(id);
            }
        }

        if (active.size() >= cap && !familiesVisible) return;
        List<SimControl.ResidentPin> targets = new ArrayList<>(spots);
        targets.removeIf(spot -> ids.contains(spot.residentId()) || CivicPresence.assigned(sim, spot.residentId())
                || EntityActivation.distanceSquared(centers, spot.x(), spot.z()) > radius * radius);
        if (targets.isEmpty()) return;
        var families = familiesVisible ? familyPresence(level, sim, centers, radius, active, targets) : null;
        targets.sort(Comparator
                .comparingInt((SimControl.ResidentPin spot) -> families == null ? 0 : -families.priority(spot.residentId()))
                .thenComparingDouble(spot -> EntityActivation.distanceSquared(centers, spot.x(), spot.z()))
                .thenComparingInt(SimControl.ResidentPin::residentId));
        if (active.size() >= cap) {
            admitMissingFamilyMember(level, sim, activation, centers, active, targets, byId, civic, families);
            return;
        }

        int budget = cap - active.size();
        // 同一批先保留可恢复的脚位，再让受阻的居民和新来者分配空地。
        for (int start = 0; budget > 0 && start < targets.size();) {
            int end = Math.min(start + budget, targets.size());
            for (int i = start; i < end; i++) {
                var spot = targets.get(i);
                if (Double.isFinite(sim.nearby().residentFeet(sim.resident(spot.residentId())))
                        && spawn(level, sim, activation, spot, true)) {
                    ids.add(spot.residentId());
                    budget--;
                }
            }
            for (int i = start; i < end; i++) {
                var spot = targets.get(i);
                if (budget > 0 && !ids.contains(spot.residentId()) && spawn(level, sim, activation, spot, false)) {
                    ids.add(spot.residentId());
                    budget--;
                }
            }
            start = end;
        }
    }

    private static ResidentFamilyPresence.Preference familyPresence(ServerLevel level, SimControl sim,
            List<SimControl.Point> centers, double radius, List<AbstractResident> active, List<SimControl.ResidentPin> targets) {
        List<ResidentFamilyPresence.Member> members = new ArrayList<>();
        for (AbstractResident entity : active) {
            Resident resident = sim.resident(entity.getResidentId());
            if (resident != null && entity.isAlive() && EntityActivation.entityTicking(level, entity.getX(), entity.getZ())) {
                members.add(new ResidentFamilyPresence.Member(resident, entity.getX(), entity.getZ(), true));
            }
        }
        for (SimControl.ResidentPin spot : targets) {
            Resident resident = sim.resident(spot.residentId());
            if (resident != null && !sim.nearby().hasResident(resident.id)
                    && EntityActivation.entityTicking(level, spot.x(), spot.z())) {
                members.add(new ResidentFamilyPresence.Member(resident, spot.x(), spot.z(), false));
            }
        }
        return ResidentFamilyPresence.assess(sim, centers, radius, members);
    }

    /** 满额时每轮只补一名家人，保留已经同屏的一对及尚未稳定下来的新真身。 */
    private static void admitMissingFamilyMember(ServerLevel level, SimControl sim, EntityActivation activation,
            List<SimControl.Point> centers, List<AbstractResident> active, List<SimControl.ResidentPin> targets,
            Map<Integer, SimControl.ResidentPin> byId, Map<Integer, CivicPresence.Slot> civic,
            ResidentFamilyPresence.Preference families) {
        if (targets.stream().noneMatch(spot -> families.joinsPresent(spot.residentId()))) return;
        var victims = active.stream().filter(entity -> {
            int id = entity.getResidentId();
            return !families.paired().contains(id) && !civic.containsKey(id) && canYieldFamilySlot(sim, entity);
        }).sorted(Comparator.comparingDouble((AbstractResident entity) ->
                distanceSquared(centers, entity, byId.get(entity.getResidentId()))).reversed()
                .thenComparingInt(AbstractResident::getResidentId)).toList();
        if (victims.isEmpty()) return;
        for (var spot : targets) {
            int id = spot.residentId();
            if (!families.joinsPresent(id)) break;
            int partner = families.partner(id);
            var victim = victims.stream().filter(entity -> entity.getResidentId() != partner).findFirst().orElse(null);
            if (victim == null) continue;
            Resident resident = sim.resident(id);
            double y = sim.nearby().residentFeet(resident);
            var entity = Double.isFinite(y)
                    ? prepareSpawn(level, sim, activation, resident, spot.x(), y, spot.z(), true, false) : null;
            if (entity == null) {
                entity = prepareSpawn(level, sim, activation, resident, spot.x(), y, spot.z(), false, false);
            }
            if (entity == null || !EntityActivation.entityTicking(level, entity.getX(), entity.getZ())) continue;
            recycle(victim, "family");
            addSpawn(level, sim, resident, entity);
            return;
        }
    }

    private static boolean canYieldFamilySlot(SimControl sim, AbstractResident entity) {
        if (!entity.isAlive() || entity.tickCount < MIN_FAMILY_SWAP_AGE || entity.getDuty() != ResidentDuty.CITIZEN
                || entity.getTarget() != null || entity.hurtTime > 0 || entity.fleeing()
                || entity.onSiteDuty() || entity.onCivicDuty() || entity.isPassenger()
                || CivicPresence.assigned(sim, entity.getResidentId()) || FoodOrder.busyHunter(entity)) return false;
        return switch (entity.getActivity()) {
            case RESTING, WANDERING, GOING_HOME, SEEKING_WORK, PLAYING -> true;
            default -> false;
        };
    }

    /** 供行为归属测试从显式圆心下发模拟放置点。 */
    public static void syncPresentFrom(ServerLevel level, SimControl sim, Collection<?> centers, double radius) {
        List<AbstractResident> active = residentsIn(level);
        if (active.isEmpty()) {
            return;
        }
        Map<Integer, SimControl.ResidentPin> byId = indexSpots(sim.activeResidentPinsAny(centers, radius, sim.residentCount()));
        for (AbstractResident entity : active) {
            SimControl.ResidentPin spot = byId.get(entity.getResidentId());
            if (spot != null) {
                entity.setFallbackTargetIfIdle(spot.x(), spot.z());
            }
        }
    }

    private static boolean claim(SimControl sim, AbstractResident entity, Resident resident) {
        City city = sim.city(resident.cityId);
        var nearby = sim.nearby();
        int owner = entity.getId();
        if (!nearby.trackResident(resident, city, owner, entity.getX(), entity.getY(), entity.getZ(), entity.getYRot(),
                entity.getActivity())) return false;
        if (!entity.hasOwner()) {
            entity.bindPosition(resident, () -> {
                        if (sim.resident(resident.id) != resident || sim.city(resident.cityId) != city
                                || !nearby.trackResident(resident, city, owner, entity.getX(), entity.getY(),
                                entity.getZ(), entity.getYRot(), entity.getActivity())) return false;
                        storeHealth(resident, entity);
                        return true;
                    },
                    () -> {
                        boolean activeOwner = nearby.residentEntityId(resident.id) == owner
                                && sim.resident(resident.id) == resident;
                        if (activeOwner) {
                            if (entity.isDeadOrDying()) {
                                ResidentDeathHandler.onRemovedDead(sim, entity);
                            } else {
                                storeHealth(resident, entity);
                            }
                        }
                        if (entity.lostFooting()) nearby.forgetResidentPosition(resident.id, owner);
                        else nearby.releaseResident(resident.id, owner);
                        if (activeOwner && !entity.isDeadOrDying() && sim.city(resident.cityId) == city) {
                            restoreFoodWorkerFoot(sim, city, resident);
                        }
                    });
        }
        return true;
    }

    private static void storeHealth(Resident resident, AbstractResident entity) {
        resident.hazardHealth = convertHealth(entity.getHealth(), entity.getMaxHealth(),
                SimHazardRules.RESIDENT_ENV_HEALTH);
    }

    private static float convertHealth(float health, float sourceMax, float targetMax) {
        return (float) (Math.clamp((double) health / sourceMax, 0.0, 1.0) * targetMax);
    }

    private static void restoreFoodWorkerFoot(SimControl sim, City city, Resident resident) {
        var cargo = sim.civic().huntCargo(city.id);
        if (cargo != null && cargo.worker() == resident.id) {
            sim.nearby().restoreHuntCarrier(city, resident, cargo);
            return;
        }
        var pursuit = sim.civic().huntPursuit(city.id);
        if (pursuit != null && pursuit.owner() == city.polityId && pursuit.worker() == resident.id) {
            sim.nearby().moveUnobservedResident(city, resident, pursuit.lastX(), pursuit.lastY(), pursuit.lastZ(),
                    pursuit.recalled() ? ResidentActivity.GOING_HOME : ResidentActivity.HUNTING);
            return;
        }
        var fishing = CivicPresence.fishingWorker(sim, resident);
        if (fishing != null) {
            var activity = sim.civic().fishingOrder(city.id) == null ? ResidentActivity.GOING_HOME : ResidentActivity.FISHING;
            sim.nearby().moveUnobservedResident(city, resident, fishing.lastX(), fishing.lastY(), fishing.lastZ(), activity);
        }
    }

    private static boolean mayResumeShallowWater(SimControl sim, Resident resident) {
        var city = sim.city(resident.cityId);
        if (city == null) return false;
        var cargo = sim.civic().huntCargo(city.id);
        return CivicPresence.fishingWorker(sim, resident) != null
                || cargo != null && cargo.owner() == city.polityId && cargo.worker() == resident.id;
    }

    private static Map<Integer, SimControl.ResidentPin> indexSpots(List<SimControl.ResidentPin> spots) {
        Map<Integer, SimControl.ResidentPin> byId = new HashMap<>(spots.size());
        for (SimControl.ResidentPin spot : spots) {
            byId.put(spot.residentId(), spot);
        }
        return byId;
    }

    /** 超出上限时优先回收离所有沙盘玩家最远的真身。 */
    public static int enforceCap(ServerLevel level, int cap) {
        return enforceCap(residentsIn(level), EntityActivation.centers(level), cap, Map.of(), CivicPresence.slots(level));
    }

    private static int enforceCap(List<AbstractResident> active, List<SimControl.Point> centers, int cap,
                                  Map<Integer, SimControl.ResidentPin> byId, Map<Integer, CivicPresence.Slot> civic) {
        int excess = active.size() - cap;
        if (cap < 0 || excess <= 0) {
            return 0;
        }
        active.sort(Comparator
                .comparingInt((AbstractResident entity) -> presencePriority(civic.get(entity.getResidentId())))
                .thenComparing(Comparator.comparingDouble((AbstractResident entity) ->
                        distanceSquared(centers, entity, byId.get(entity.getResidentId()))).reversed())
                .thenComparingInt(AbstractResident::getResidentId)
                .thenComparing(AbstractResident::getUUID));
        List<AbstractResident> removed = active.subList(0, excess);
        for (AbstractResident entity : removed) {
            recycle(entity, "cap");
        }
        removed.clear();
        return excess;
    }

    private static int presencePriority(CivicPresence.Slot slot) {
        if (slot == null) return 0;
        return slot.worker() ? 2 : 1;
    }

    public static List<AbstractResident> residentsIn(ServerLevel level) {
        List<AbstractResident> out = new ArrayList<>();
        for (var entity : level.getAllEntities()) {
            if (entity instanceof AbstractResident resident && !resident.isRemoved()) {
                out.add(resident);
            }
        }
        return out;
    }

    private static boolean spawn(ServerLevel level, SimControl sim, EntityActivation activation,
                                 SimControl.ResidentPin spot, boolean exact) {
        Resident resident = sim.resident(spot.residentId());
        if (resident == null || sim.nearby().hasResident(resident.id)) return false;
        double y = sim.nearby().residentFeet(resident);
        var entity = prepareSpawn(level, sim, activation, resident, spot.x(), y, spot.z(), exact, false);
        return entity != null && addSpawn(level, sim, resident, entity);
    }

    private static AbstractResident prepareSpawn(ServerLevel level, SimControl sim, EntityActivation activation,
                                                 Resident resident, double x, double y, double z, boolean exact,
                                                 boolean shallowWater) {
        if (!EntityActivation.hasLoadedColumn(level, exact ? x : EntityActivation.residentColumn(level, x),
                exact ? z : EntityActivation.residentColumn(level, z))) return null;
        City city = sim.city(resident.cityId);
        Polity polity = city == null ? null : sim.polity(city.polityId);
        String race = polity == null || polity.race.isEmpty() ? RaceProfile.HUMAN.key() : polity.race;
        EntityType<? extends AbstractResident> type = ResidentEntityTypes.typeFor(race);
        AbstractResident entity = type.create(level);
        if (entity == null) return null;
        entity.setOutfit(resident.job, city == null ? 1 : city.tier);
        EntityActivation.Landing landing;
        if (!exact) landing = activation.residentLanding(entity, x, y, z, true);
        else if (shallowWater) landing = activation.resumeFishing(entity, x, y, z);
        else landing = activation.resume(entity, x, y, z);
        if (landing == null) return null;
        float facing = sim.nearby().facing(resident, EntityActivation.facing(resident.id));
        entity.moveTo(landing.x(), landing.y(), landing.z(), facing, 0.0f);
        entity.setYBodyRot(facing);
        entity.setYHeadRot(facing);
        entity.setSimTarget(landing.x(), landing.z());
        entity.setResidentId(resident.id);
        entity.setCityId(resident.cityId);
        entity.setDuty(resident.duty);
        entity.setAppearance(resident.appearance);
        entity.setRaceKey(race);
        entity.setOwnerUuid(polity == null ? "" : polity.playerUuid);
        entity.setCustomName(Component.literal(resident.name));
        return entity;
    }

    static boolean addSpawn(ServerLevel level, SimControl sim, Resident resident, AbstractResident entity) {
        if (sim.resident(resident.id) != resident || !(resident.hazardHealth > 0.0f)) return false;
        entity.setHealth(convertHealth(resident.hazardHealth, SimHazardRules.RESIDENT_ENV_HEALTH,
                entity.getMaxHealth()));
        if (!entity.isAlive()) return false;
        if (!level.addFreshEntity(entity)) {
            return false;
        }
        if (!claim(sim, entity, resident)) {
            entity.discard();
            return false;
        }
        WorldBoxMod.LOGGER.debug("[worldbox] 实体生成 residentId={} race={} city={} @{},{}",
                resident.id, entity.getRaceKey(), resident.cityId, entity.getX(), entity.getZ());
        return true;
    }

    private static void recycle(AbstractResident resident, String reason) {
        resident.discard();
        WorldBoxMod.LOGGER.debug("[worldbox] 实体回收 residentId={} reason={}", resident.getResidentId(), reason);
    }

    private static double distanceSquared(List<SimControl.Point> centers, AbstractResident entity, SimControl.ResidentPin spot) {
        double actual = EntityActivation.distanceSquared(centers, entity.getX(), entity.getZ());
        // 允许行为层在城里活动，同时保留放置点仍在视野内的同一真身。
        return spot == null ? actual : Math.min(actual, EntityActivation.distanceSquared(centers, spot.x(), spot.z()));
    }

    /** 诊断用：当前实体数 / 名册数 / 上限 / 半径，一行给 {@code /worldbox residents count}。 */
    public static String describeCount(ServerLevel level, SimControl sim) {
        int cap = Config.RESIDENT_ENTITY_CAP.get();
        int radius = Config.RESIDENT_ENTITY_RADIUS.get();
        int entities = residentsIn(level).size();
        int roster = sim == null ? 0 : sim.residentCount();
        return "实体 " + entities + " · 上限 " + cap + " · 半径 " + radius + "格 · 名册 " + roster + " 人";
    }
}
