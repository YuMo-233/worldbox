package com.yumo233.worldbox.client.ui;

import java.util.UUID;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.entity.AbstractResident;
import com.yumo233.worldbox.entity.CreatureEntity;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.ResidentJob;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.animal.WaterAnimal;
import net.minecraft.world.item.Items;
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

    // 远景动物快照没有个体编号。保留物种，不能把附近另一只的血量当成它的。
    static void selectSpecies(ClientLevel clientLevel, boolean wolf) {
        clear();
        level = clientLevel;
        Component species = Component.translatable(wolf ? "worldbox.species.wolf" : "worldbox.species.sheep");
        details = new Details(null, species, 0, null, null, null, null, false);
    }

    static void select(ClientLevel clientLevel, LivingEntity entity) {
        level = clientLevel;
        identity = Identity.of(entity);
        live = entity;
        details = read(entity);
        nextLookupTick = 0L;
    }

    static void select(ClientLevel clientLevel, SimSnapshot.ResidentInfo resident, SimSnapshot snapshot) {
        level = clientLevel;
        identity = new Identity(Kind.RESIDENT, resident.id(), null);
        live = null;
        SimSnapshot.CityInfo city = snapshot.city(resident.cityId());
        SimSnapshot.PolityInfo polity = city == null ? null : snapshot.polity(city.polityId());
        Component species = polity == null ? null : switch (polity.race()) {
            case "human" -> Component.translatable("entity.worldbox.human_resident");
            case "zombie" -> Component.translatable("entity.worldbox.zombie_resident");
            case "skeleton" -> Component.translatable("entity.worldbox.skeleton_resident");
            default -> null;
        };
        details = new Details(null, species, resident.cityId(),
                occupation(ResidentDuty.fromOrdinal(resident.duty()), resident.job()), null, null, null, false);
        nextLookupTick = 0L;
    }

    static void clear() {
        level = null;
        identity = null;
        live = null;
        details = null;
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
            if (!resident.getConstructionHeldState().isAir()) {
                behavior = Component.literal("建造");
            } else if (resident.getMainHandItem().is(Items.STONE_AXE)) {
                behavior = Component.literal("伐木");
            } else if (resident.getMainHandItem().is(Items.STONE_PICKAXE)) {
                behavior = Component.literal("采矿");
            }
        } else if (entity instanceof CreatureEntity creature) {
            behavior = switch (creature.getStateName()) {
                case "IDLE" -> Component.literal("休息");
                case "WANDER" -> Component.literal("游荡");
                case "HUNT" -> Component.literal("捕猎");
                case "FLEE" -> Component.literal("逃离");
                case "MARCH" -> Component.literal("行军");
                default -> null;
            };
        }
        return new Details(entity.getName(), entity.getType().getDescription(), cityId, occupation,
                behavior, entity.getHealth(), entity.getMaxHealth(), true);
    }

    private static Component occupation(ResidentDuty duty, ResidentJob job) {
        if (duty == ResidentDuty.KING) return Component.literal("国王");
        if (duty == ResidentDuty.LEADER) return Component.literal("首领");
        return switch (job) {
            case NONE -> null;
            case CHILD -> Component.literal("孩童");
            case HUNTER -> Component.literal("猎人");
            case FARMER -> Component.literal("农夫");
            case BUILDER -> Component.literal("建造工");
            case WOODCUTTER -> Component.literal("伐木工");
            case MINER -> Component.literal("矿工");
            case COOK -> Component.literal("厨工");
            case MAGE -> Component.literal("法师");
            case WARRIOR -> Component.literal("士兵");
        };
    }
}
