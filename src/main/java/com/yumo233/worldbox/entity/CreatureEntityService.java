package com.yumo233.worldbox.entity;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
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
        List<SimControl.Point> centers = EntityActivation.centers(level);
        List<CreatureEntity> active = creaturesIn(level);
        if (cap <= 0 || centers.isEmpty()) {
            for (CreatureEntity entity : active) {
                recycle(entity, cap <= 0 ? "cap0" : "despawn");
            }
            return;
        }

        double radius = Config.SIM_CREATURE_ENTITY_RADIUS.getAsInt();
        double keep = radius + EntityActivation.RECYCLE_MARGIN;
        // 旧存档的真身可能在区块重载时回来，按名册编号和稳定顺序去重。
        active.sort(Comparator.comparing(CreatureEntity::isDeadOrDying).thenComparing(CreatureEntity::getUUID));
        Set<Integer> ids = new HashSet<>();
        for (var it = active.iterator(); it.hasNext(); ) {
            CreatureEntity entity = it.next();
            Creature source = sim == null ? null : sim.creatureById(entity.getCreatureId());
            if (sim != null && !entity.represents(source)) {
                recycle(entity, "gone");
                it.remove();
            } else if (distanceSquared(centers, entity, source) > keep * keep) {
                recycle(entity, "despawn");
                it.remove();
            } else if (!ids.add(entity.getCreatureId())) {
                recycle(entity, "duplicate");
                it.remove();
            }
        }
        enforceCap(active, centers, cap, sim);
        if (sim == null) {
            return;
        }

        EntityActivation activation = new EntityActivation(level, sim);
        for (CreatureEntity entity : active) {
            Creature source = sim.creatureById(entity.getCreatureId());
            entity.setStateName(source.state.name());
            if (!claim(sim, entity, source)) recycle(entity, "duplicate");
        }

        int budget = cap - active.size();
        if (budget <= 0) {
            return;
        }
        // 已在场、区块未载入、无安全落点的候选都不占生成名额。
        List<SimControl.CreatureSpotView> targets = new ArrayList<>(
                sim.activeCreatureSpots(centers, radius, sim.creatureCount()));
        targets.sort(Comparator
                .comparingDouble((SimControl.CreatureSpotView spot) -> EntityActivation.distanceSquared(centers, spot.x(), spot.z()))
                .thenComparingInt(spot -> spot.creature().id));
        targets.removeIf(spot -> ids.contains(spot.creature().id));
        // 先让这批动物各自回到原处。找不到落脚点的再侧移，避免挤走还没入场的邻居。
        for (int start = 0; budget > 0 && start < targets.size();) {
            int end = Math.min(start + budget, targets.size());
            for (int i = start; i < end; i++) {
                var spot = targets.get(i);
                if (Double.isFinite(sim.nearby().creatureFeet(spot.creature()))
                        && spawn(level, sim, activation, spot, true)) {
                    ids.add(spot.creature().id);
                    budget--;
                }
            }
            for (int i = start; i < end; i++) {
                var spot = targets.get(i);
                if (!ids.contains(spot.creature().id) && spawn(level, sim, activation, spot, false)) budget--;
            }
            start = end;
        }
    }

    /** 超出上限时优先回收离所有沙盘玩家最远的真身。 */
    public static int enforceCap(ServerLevel level, int cap) {
        return enforceCap(creaturesIn(level), EntityActivation.centers(level), cap, null);
    }

    private static int enforceCap(List<CreatureEntity> active, List<SimControl.Point> centers, int cap, SimControl sim) {
        int excess = active.size() - cap;
        if (cap < 0 || excess <= 0) {
            return 0;
        }
        active.sort(Comparator
                .comparingDouble((CreatureEntity entity) -> distanceSquared(centers, entity,
                        sim == null ? null : sim.creatureById(entity.getCreatureId())))
                .reversed()
                .thenComparingInt(CreatureEntity::getCreatureId)
                .thenComparing(CreatureEntity::getUUID));
        List<CreatureEntity> removed = active.subList(0, excess);
        for (CreatureEntity entity : removed) {
            recycle(entity, "cap");
        }
        removed.clear();
        return excess;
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

    private static boolean claim(SimControl sim, CreatureEntity entity, Creature source) {
        var nearby = sim.nearby();
        int owner = entity.getId();
        if (!nearby.trackCreature(source, owner, entity.getX(), entity.getY(), entity.getZ(), entity.getYRot())) return false;
        if (!entity.hasOwner()) {
            entity.bindPosition(source, () -> {
                if (sim.creatureById(source.id) != source || !nearby.trackCreature(source, owner,
                        entity.getX(), entity.getY(), entity.getZ(), entity.getYRot())) return false;
                entity.followIntent(source, nearby.destination(source));
                return true;
            }, () -> nearby.releaseCreature(source.id, owner));
        }
        return true;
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
        if (!claim(sim, entity, source)) {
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
            default -> species.key();
        };
    }
}
