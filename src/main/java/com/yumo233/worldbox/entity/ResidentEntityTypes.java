package com.yumo233.worldbox.entity;

import java.util.Collection;
import java.util.Map;
import java.util.function.Supplier;

import com.yumo233.worldbox.WorldBoxMod;

import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.neoforged.neoforge.registries.DeferredHolder;

/**
 * 居民实体类型注册（Item 110 B1，方案文档 §3.3 第一步）。
 *
 * <p>id 全部 {@code worldbox:<种族>_resident}、全小写下划线；尺寸 / 追踪距离都从
 * {@link RaceProfile} 表里读，加种族时不在这里写数字。</p>
 *
 * <p>分类用 {@code MobCategory.CREATURE}：居民不是怪物，不能进 {@code MONSTER} 的刷怪上限
 * 和难度缩放；真正的存活数量由模拟层说了算（B4 活跃集），原版刷怪器不会自然生成它们
 * （没有 spawn placement 注册）。</p>
 */
public final class ResidentEntityTypes {

    /** 实体类型注册器在 {@link WorldBoxMod#ENTITY_TYPES}；这里只是三条具体登记。 */

    /** 人类居民：{@code worldbox:human_resident}。 */
    public static final DeferredHolder<EntityType<?>, EntityType<HumanResident>> HUMAN_RESIDENT =
            WorldBoxMod.ENTITY_TYPES.register(RaceProfile.HUMAN.entityId(),
                    () -> EntityType.Builder.of(HumanResident::new, MobCategory.CREATURE)
                            .sized(RaceProfile.HUMAN.width(), RaceProfile.HUMAN.height())
                            .clientTrackingRange(RaceProfile.HUMAN.trackingRange())
                            .build(RaceProfile.HUMAN.entityId()));

    /** 僵尸居民：{@code worldbox:zombie_resident}。 */
    public static final DeferredHolder<EntityType<?>, EntityType<ZombieResident>> ZOMBIE_RESIDENT =
            WorldBoxMod.ENTITY_TYPES.register(RaceProfile.ZOMBIE.entityId(),
                    () -> EntityType.Builder.of(ZombieResident::new, MobCategory.CREATURE)
                            .sized(RaceProfile.ZOMBIE.width(), RaceProfile.ZOMBIE.height())
                            .clientTrackingRange(RaceProfile.ZOMBIE.trackingRange())
                            .build(RaceProfile.ZOMBIE.entityId()));

    /** 骷髅居民：{@code worldbox:skeleton_resident}。 */
    public static final DeferredHolder<EntityType<?>, EntityType<SkeletonResident>> SKELETON_RESIDENT =
            WorldBoxMod.ENTITY_TYPES.register(RaceProfile.SKELETON.entityId(),
                    () -> EntityType.Builder.of(SkeletonResident::new, MobCategory.CREATURE)
                            .sized(RaceProfile.SKELETON.width(), RaceProfile.SKELETON.height())
                            .clientTrackingRange(RaceProfile.SKELETON.trackingRange())
                            .build(RaceProfile.SKELETON.entityId()));

    /** 种族键 → 实体类型。属性注册、渲染器注册、模拟层生成都从这里走，不写 if/else。 */
    private static final Map<String, Supplier<? extends EntityType<? extends AbstractResident>>> BY_RACE = Map.of(
            RaceProfile.HUMAN.key(), HUMAN_RESIDENT,
            RaceProfile.ZOMBIE.key(), ZOMBIE_RESIDENT,
            RaceProfile.SKELETON.key(), SKELETON_RESIDENT);

    private ResidentEntityTypes() {}

    /**
     * 提前触发本类的静态初始化，把三条实体类型塞进 {@link WorldBoxMod#ENTITY_TYPES}。
     *
     * <p>必须由 {@code WorldBoxMod} 构造器调用一次：<b>类初始化是懒的</b>，如果第一次访问
     * 本类发生在 {@code EntityAttributeCreationEvent}（{@link ResidentAttributes} 里
     * {@code typeFor(...)}），那时 {@code RegisterEvent} 已经烧完，{@code DeferredRegister.register}
     * 直接抛 {@code IllegalStateException: Cannot register new entries to DeferredRegister after RegisterEvent has been fired}，
     * 表现为模组加载失败（2026-12-08 实测过一次）。</p>
     *
     * <p>空方法体不是占位：调用一个静态方法就会触发类初始化，比「在构造器里随便引用一个字段」更能说明意图。</p>
     */
    public static void bootstrap() {}

    /** 按种族键取实体类型；未知键落回人类居民（手改档 / 老版本存档不炸）。 */
    public static EntityType<? extends AbstractResident> typeFor(String raceKey) {
        Supplier<? extends EntityType<? extends AbstractResident>> supplier = BY_RACE.get(raceKey);
        return (supplier != null ? supplier : HUMAN_RESIDENT).get();
    }

    /** 所有已注册的居民类型，遍历用（属性 / 渲染器注册）。 */
    public static Collection<Supplier<? extends EntityType<? extends AbstractResident>>> all() {
        return BY_RACE.values();
    }
}
