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
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.Polity;
import com.yumo233.worldbox.sim.Resident;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;

/** 按模拟名册在沙盘玩家附近维持有限数量的居民真身。 */
public final class ResidentEntityService {
    static final int SCAN_INTERVAL_TICKS = 20;

    private ResidentEntityService() {}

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
        int cap = Config.RESIDENT_ENTITY_CAP.get();
        List<SimControl.Point> centers = EntityActivation.centers(level);
        List<AbstractResident> active = residentsIn(level);
        if (cap <= 0 || centers.isEmpty()) {
            for (AbstractResident entity : active) {
                recycle(entity, cap <= 0 ? "cap0" : "despawn");
            }
            return;
        }

        SimControl sim = SimHost.peek(level.getServer());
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
            if (sim != null && sim.resident(id) == null) {
                recycle(entity, "gone");
                it.remove();
            } else if (distanceSquared(centers, entity, byId.get(id)) > keep * keep) {
                recycle(entity, "despawn");
                it.remove();
            } else if (!ids.add(id)) {
                recycle(entity, "duplicate");
                it.remove();
            }
        }
        enforceCap(active, centers, cap, byId);
        if (sim == null) {
            return;
        }

        EntityActivation activation = new EntityActivation(level, sim);
        active.sort(Comparator.comparingInt(AbstractResident::getResidentId));
        for (AbstractResident entity : active) {
            Resident source = sim.resident(entity.getResidentId());
            entity.setCityId(source.cityId);
            entity.setDuty(source.duty);
            syncFallback(activation, entity, byId.get(source.id));
        }

        int budget = cap - active.size();
        if (budget <= 0) {
            return;
        }
        List<SimControl.ResidentPin> targets = new ArrayList<>(spots);
        targets.sort(Comparator
                .comparingDouble((SimControl.ResidentPin spot) -> EntityActivation.distanceSquared(centers, spot.x(), spot.z()))
                .thenComparingInt(SimControl.ResidentPin::residentId));
        for (SimControl.ResidentPin spot : targets) {
            if (EntityActivation.distanceSquared(centers, spot.x(), spot.z()) > radius * radius) {
                break;
            }
            if (!ids.contains(spot.residentId()) && spawn(level, sim, activation, spot)) {
                budget--;
                if (budget == 0) {
                    break;
                }
            }
        }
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

    private static void syncFallback(EntityActivation activation, AbstractResident entity, SimControl.ResidentPin spot) {
        EntityActivation.Landing target = spot == null ? null
                : activation.residentLanding(entity, spot.x(), spot.z(), false);
        if (target == null) {
            entity.setFallbackTargetIfIdle(Double.NaN, Double.NaN);
        } else {
            entity.setFallbackTargetIfIdle(target.x(), target.z());
        }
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
        return enforceCap(residentsIn(level), EntityActivation.centers(level), cap, Map.of());
    }

    private static int enforceCap(List<AbstractResident> active, List<SimControl.Point> centers, int cap,
                                  Map<Integer, SimControl.ResidentPin> byId) {
        int excess = active.size() - cap;
        if (cap < 0 || excess <= 0) {
            return 0;
        }
        active.sort(Comparator
                .comparingDouble((AbstractResident entity) -> distanceSquared(centers, entity, byId.get(entity.getResidentId())))
                .reversed()
                .thenComparingInt(AbstractResident::getResidentId)
                .thenComparing(AbstractResident::getUUID));
        List<AbstractResident> removed = active.subList(0, excess);
        for (AbstractResident entity : removed) {
            recycle(entity, "cap");
        }
        removed.clear();
        return excess;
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

    private static boolean spawn(ServerLevel level, SimControl sim, EntityActivation activation, SimControl.ResidentPin spot) {
        if (!EntityActivation.hasLoadedColumn(level, spot.x(), spot.z())) {
            return false;
        }
        Resident resident = sim.resident(spot.residentId());
        if (resident == null) {
            return false;
        }
        City city = sim.city(resident.cityId);
        Polity polity = city == null ? null : sim.polity(city.polityId);
        String race = polity == null || polity.race.isEmpty() ? RaceProfile.HUMAN.key() : polity.race;
        EntityType<? extends AbstractResident> type = ResidentEntityTypes.typeFor(race);
        AbstractResident entity = type.create(level);
        if (entity == null) {
            return false;
        }
        EntityActivation.Landing landing = activation.residentLanding(entity, spot.x(), spot.z(), true);
        if (landing == null) {
            return false;
        }
        entity.moveTo(landing.x(), landing.y(), landing.z(), EntityActivation.facing(resident.id), 0.0f);
        entity.setSimTarget(landing.x(), landing.z());
        entity.setResidentId(resident.id);
        entity.setCityId(resident.cityId);
        entity.setDuty(resident.duty);
        entity.setRaceKey(race);
        entity.setOwnerUuid(polity == null ? "" : polity.playerUuid);
        entity.setCustomName(Component.literal(resident.name));
        if (!level.addFreshEntity(entity)) {
            return false;
        }
        WorldBoxMod.LOGGER.debug("[worldbox] 实体生成 residentId={} race={} city={} @{},{}",
                resident.id, race, resident.cityId, landing.x(), landing.z());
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
