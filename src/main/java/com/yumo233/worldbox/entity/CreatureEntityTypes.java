package com.yumo233.worldbox.entity;

import java.util.Collection;
import java.util.Map;
import java.util.function.Supplier;

import com.yumo233.worldbox.WorldBoxMod;

import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.neoforged.neoforge.registries.DeferredHolder;

/**
 * 野兽实体类型注册（ADR 0024）。三条：{@code worldbox:sheep_creature}、
 * {@code wolf_creature}、{@code bandit_creature}。
 *
 * <p>尺寸 / 追踪距离都从 {@link CreatureProfiles} 表里读，加物种时不在这里写数字。
 * 分类用 {@code MobCategory.CREATURE}：野兽不是怪物，不该进 {@code MONSTER} 的刷怪上限与难度缩放；
 * 真正的存活数量由模拟层说了算（{@link com.yumo233.worldbox.sim.internal.CreatureLedger}），
 * 原版刷怪器不会自然生成它们（没有 spawn placement 注册）。</p>
 */
public final class CreatureEntityTypes {

    /** 羊：{@code worldbox:sheep_creature}。 */
    public static final DeferredHolder<EntityType<?>, EntityType<SheepCreature>> SHEEP_CREATURE =
            WorldBoxMod.ENTITY_TYPES.register(CreatureProfiles.SHEEP.entityId(),
                    () -> EntityType.Builder.of(SheepCreature::new, MobCategory.CREATURE)
                            .sized(CreatureProfiles.SHEEP.width(), CreatureProfiles.SHEEP.height())
                            .clientTrackingRange(CreatureProfiles.SHEEP.trackingRange())
                            .build(CreatureProfiles.SHEEP.entityId()));

    /** 狼：{@code worldbox:wolf_creature}。 */
    public static final DeferredHolder<EntityType<?>, EntityType<WolfCreature>> WOLF_CREATURE =
            WorldBoxMod.ENTITY_TYPES.register(CreatureProfiles.WOLF.entityId(),
                    () -> EntityType.Builder.of(WolfCreature::new, MobCategory.CREATURE)
                            .sized(CreatureProfiles.WOLF.width(), CreatureProfiles.WOLF.height())
                            .clientTrackingRange(CreatureProfiles.WOLF.trackingRange())
                            .build(CreatureProfiles.WOLF.entityId()));

    /** 强盗：{@code worldbox:bandit_creature}。 */
    public static final DeferredHolder<EntityType<?>, EntityType<BanditCreature>> BANDIT_CREATURE =
            WorldBoxMod.ENTITY_TYPES.register(CreatureProfiles.BANDIT.entityId(),
                    () -> EntityType.Builder.of(BanditCreature::new, MobCategory.CREATURE)
                            .sized(CreatureProfiles.BANDIT.width(), CreatureProfiles.BANDIT.height())
                            .clientTrackingRange(CreatureProfiles.BANDIT.trackingRange())
                            .build(CreatureProfiles.BANDIT.entityId()));

    /** 物种键 → 实体类型。属性注册、渲染器注册、实体层生成都从这里走，不写 if/else。 */
    private static final Map<String, Supplier<? extends EntityType<? extends CreatureEntity>>> BY_SPECIES =
            Map.of(
                    CreatureProfiles.SHEEP.key(), SHEEP_CREATURE,
                    CreatureProfiles.WOLF.key(), WOLF_CREATURE,
                    CreatureProfiles.BANDIT.key(), BANDIT_CREATURE);

    private CreatureEntityTypes() {}

    /**
     * 提前触发本类的静态初始化，把三条实体类型塞进 {@link WorldBoxMod#ENTITY_TYPES}。
     *
     * <p>必须由 {@code WorldBoxMod} 构造器调用一次：<b>类初始化是懒的</b>，如果第一次访问发生在这之后的
     * {@code EntityAttributeCreationEvent}，那时 {@code RegisterEvent} 已经烧完，
     * {@code DeferredRegister.register} 会抛
     * {@code IllegalStateException: Cannot register new entries to DeferredRegister after RegisterEvent has been fired}，
     * 表现为模组加载失败。这条坑与 {@code ResidentEntityTypes} 完全同源。</p>
     */
    public static void bootstrap() {}

    /** 按物种键取实体类型；未知键落回羊（手改档 / 老版本存档不炸）。 */
    public static EntityType<? extends CreatureEntity> typeFor(String speciesKey) {
        Supplier<? extends EntityType<? extends CreatureEntity>> supplier = BY_SPECIES.get(speciesKey);
        return (supplier != null ? supplier : SHEEP_CREATURE).get();
    }

    /** 所有已注册的野兽类型，遍历用（属性 / 渲染器注册）。 */
    public static Collection<Supplier<? extends EntityType<? extends CreatureEntity>>> all() {
        return BY_SPECIES.values();
    }
}
