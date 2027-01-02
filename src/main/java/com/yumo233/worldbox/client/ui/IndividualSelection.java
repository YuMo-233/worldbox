package com.yumo233.worldbox.client.ui;

import java.util.UUID;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.client.setup.ScreenRay;
import com.yumo233.worldbox.entity.AbstractResident;
import com.yumo233.worldbox.entity.CreatureEntity;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sim.CreatureState;
import com.yumo233.worldbox.sim.ResidentActivity;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.ResidentJob;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.animal.WaterAnimal;
import net.minecraft.world.phys.EntityHitResult;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;

/** 客户端个体选择。实体真身可以回收重建，模拟身份仍然有效。 */
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class IndividualSelection {
    public record Details(Component name, Component species, int cityId, Component occupation,
                          Component behavior, Float health, Float maxHealth, boolean available) {
        Details unavailable() {
            return new Details(name, species, cityId, occupation, null, null, null, false);
        }
    }

    enum Kind { RESIDENT, CREATURE, VANILLA }

    record Identity(Kind kind, int number, UUID uuid) {
        static Identity of(LivingEntity entity) {
            if (entity instanceof AbstractResident resident && resident.getResidentId() > 0) {
                return new Identity(Kind.RESIDENT, resident.getResidentId(), null);
            }
            if (entity instanceof CreatureEntity creature && creature.getCreatureId() > 0) {
                return new Identity(Kind.CREATURE, creature.getCreatureId(), null);
            }
            return new Identity(Kind.VANILLA, 0, entity.getUUID());
        }
    }

    private static ClientLevel level;
    private static Identity identity;
    private static LivingEntity live;
    private static Details details;
    private static ScreenRay.Hit distantPoint;
    private static boolean distantWolf;
    private static long nextLookupTick;

    private IndividualSelection() {}

    public static Details details(Minecraft minecraft) {
        return minecraft.level == level ? details : null;
    }

    static boolean active() {
        return details != null;
    }

    static boolean selectable(Entity entity) {
        return entity instanceof AbstractResident || entity instanceof CreatureEntity
                || entity instanceof Animal || entity instanceof WaterAnimal;
    }

    static LivingEntity underCrosshair(Minecraft minecraft) {
        if (minecraft.hitResult instanceof EntityHitResult hit && selectable(hit.getEntity())) {
            return (LivingEntity) hit.getEntity();
        }
        return null;
    }

    static LivingEntity liveEntity() { return live; }
    static ScreenRay.Hit distantPoint() { return distantPoint; }
    static int residentId() {
        return identity != null && identity.kind() == Kind.RESIDENT ? identity.number() : 0;
    }

    static int creatureId() {
        return identity != null && identity.kind() == Kind.CREATURE ? identity.number() : 0;
    }

    static boolean matches(InspectionPicking.Individual target) {
        var creature = target.creature();
        if (creature != null) {
            if (creature.id() > 0) return creature.id() == creatureId();
            return distantPoint != null && distantWolf == creature.wolf()
                    && distantPoint.blockX() == (int) Math.floor(creature.x())
                    && distantPoint.blockZ() == (int) Math.floor(creature.z());
        }
        if (target.entity() != null) return identity != null && identity.equals(Identity.of(target.entity()));
        return target.rosterId() > 0 && target.rosterId() == residentId();
    }

    static void select(ClientLevel clientLevel, SimSnapshot.CreatureInfo creature, ScreenRay.Hit point) {
        clear();
        level = clientLevel;
        if (creature.id() > 0) identity = new Identity(Kind.CREATURE, creature.id(), null);
        else {
            distantPoint = point;
            distantWolf = creature.wolf();
        }
        details = creatureDetails(creature);
    }

    static Details creatureDetails(SimSnapshot.CreatureInfo creature) {
        Component species = Component.translatable("entity.worldbox." + creature.species().entityId());
        // 旧快照只有物种和位置，不能借用附近另一只的血量或行为。
        if (creature.id() <= 0) return new Details(null, species, 0, null, null, null, null, true);
        return new Details(species, species, 0, null, activity(creature.state()),
                creature.health(), creature.species().maxHealth(), true);
    }

    private static Component activity(CreatureState state) {
        return Component.translatable("worldbox.creature.activity." + state.name().toLowerCase(java.util.Locale.ROOT));
    }

    static void select(ClientLevel clientLevel, LivingEntity entity) {
        distantPoint = null;
        level = clientLevel;
        identity = Identity.of(entity);
        live = entity;
        details = read(entity);
        nextLookupTick = 0L;
    }

    static void select(ClientLevel clientLevel, SimSnapshot.ResidentInfo resident, SimSnapshot snapshot) {
        distantPoint = null;
        level = clientLevel;
        identity = new Identity(Kind.RESIDENT, resident.id(), null);
        live = null;
        details = residentDetails(resident, snapshot);
        nextLookupTick = 0L;
    }

    static Details residentDetails(SimSnapshot.ResidentInfo resident, SimSnapshot snapshot) {
        SimSnapshot.CityInfo city = snapshot.city(resident.cityId());
        SimSnapshot.PolityInfo polity = city == null ? null : snapshot.polity(city.polityId());
        Component species = polity == null ? null : switch (polity.race()) {
            case "human" -> Component.translatable("entity.worldbox.human_resident");
            case "zombie" -> Component.translatable("entity.worldbox.zombie_resident");
            case "skeleton" -> Component.translatable("entity.worldbox.skeleton_resident");
            default -> null;
        };
        return new Details(null, species, resident.cityId(),
                occupation(ResidentDuty.fromOrdinal(resident.duty()), resident.job()),
                activity(resident.activity()), null, null, true);
    }

    static void clear() {
        level = null;
        identity = null;
        live = null;
        details = null;
        distantPoint = null;
    }

    @SubscribeEvent
    public static void onTick(ClientTickEvent.Post event) {
        if (details == null) return;
        if (Minecraft.getInstance().level != level) {
            clear();
            return;
        }
        if (identity == null) return;
        if (live != null && dead(live)) {
            clear();
            return;
        }
        if (live != null && live.isRemoved()) loseContact();
        if (live == null && level.getGameTime() >= nextLookupTick) {
            var snapshot = SimClientState.snapshot();
            if (identity.kind() == Kind.RESIDENT) {
                details = details.unavailable();
                if (snapshot != null) {
                    for (var member : snapshot.residents()) {
                        if (member.id() != identity.number()) continue;
                        details = residentDetails(member, snapshot);
                        break;
                    }
                }
            }
            if (identity.kind() == Kind.CREATURE) {
                details = details.unavailable();
                if (snapshot != null) for (var creature : snapshot.creatures()) {
                    if (creature.id() != identity.number()) continue;
                    details = creatureDetails(creature);
                    break;
                }
            }
            nextLookupTick = level.getGameTime() + 10;
            for (Entity entity : level.entitiesForRendering()) {
                if (selectable(entity) && identity.equals(Identity.of((LivingEntity) entity))) {
                    live = (LivingEntity) entity;
                    break;
                }
            }
        }
        if (live != null) {
            if (dead(live)) clear();
            else details = read(live);
        }
    }

    @SubscribeEvent
    public static void onLeave(EntityLeaveLevelEvent event) {
        if (live == null || event.getLevel() != level || event.getEntity() != live) return;
        if (dead(live)) clear();
        else loseContact();
    }

    static boolean confirmedDead(boolean deadOrDying, Entity.RemovalReason reason) {
        return deadOrDying || reason == Entity.RemovalReason.KILLED;
    }

    private static boolean dead(LivingEntity entity) {
        return confirmedDead(entity.isDeadOrDying(), entity.getRemovalReason());
    }

    private static void loseContact() {
        details = details.unavailable();
        live = null;
        nextLookupTick = 0L;
    }

    private static Details read(LivingEntity entity) {
        int cityId = 0;
        Component occupation = null;
        Component behavior = null;
        if (entity instanceof AbstractResident resident) {
            cityId = resident.getCityId();
            occupation = occupation(resident.getDuty(), resident.getJob());
            behavior = activity(ResidentActivityPresentation.current(resident.getActivity(), resident.isSeekingMeal()));
        } else if (entity instanceof CreatureEntity creature) {
            for (var state : CreatureState.values()) {
                if (state.name().equals(creature.getStateName())) {
                    behavior = activity(state);
                    break;
                }
            }
        }
        return new Details(entity.getName(), entity.getType().getDescription(), cityId, occupation,
                behavior, entity.getHealth(), entity.getMaxHealth(), true);
    }

    private static Component activity(ResidentActivity activity) {
        return Component.translatable(activity.translationKey());
    }

    static Component occupation(ResidentDuty duty, ResidentJob job) {
        String key = duty == ResidentDuty.KING ? "king" : duty == ResidentDuty.LEADER ? "leader"
                : job.name().toLowerCase(java.util.Locale.ROOT);
        return Component.translatable("worldbox.resident.job." + key);
    }
}
