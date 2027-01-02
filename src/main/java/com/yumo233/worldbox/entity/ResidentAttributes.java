package com.yumo233.worldbox.entity;

import com.yumo233.worldbox.WorldBoxMod;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.neoforged.neoforge.event.entity.EntityAttributeCreationEvent;

/**
 * 居民属性注册（Item 110 B1，方案文档 §3.3 第二步 / §6）。
 *
 * <p>不注册就会在实体构造时炸：{@code LivingEntity} 的构造器拿
 * {@code DefaultAttributes.getSupplier(entityType)} 建 {@code AttributeMap}，查不到时
 * {@code SUPPLIERS.get(...)} 返回 null，后面读属性直接 NPE。所以每个
 * {@code EntityType} 都必须在这里有一条。</p>
 *
 * <p>数值全部来自 {@link RaceProfile} 表：原版僵尸 / 骷髅 / 村民 / 玩家血量都是 20，
 * 掠夺者是 24（{@code Pillager#createAttributes}），所以「血量基准 20、掠夺者另算」这条
 * 在表里天然成立，这里不写任何种族分支。基础值只影响「这个实体生下来多强」，
 * 模拟层的血量分级是 B4 的事，不在这层做。</p>
 */
public final class ResidentAttributes {
    private static final AttributeModifier GUARD_TRAINING = new AttributeModifier(
            ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID, "guard_training"),
            1.0, AttributeModifier.Operation.ADD_VALUE);

    private ResidentAttributes() {}

    static void updateGuardTraining(AbstractResident resident, boolean serving) {
        var damage = resident.getAttribute(Attributes.ATTACK_DAMAGE);
        if (serving) {
            if (!damage.hasModifier(GUARD_TRAINING.id())) damage.addTransientModifier(GUARD_TRAINING);
        } else {
            damage.removeModifier(GUARD_TRAINING.id());
        }
    }

    /** 由 {@code WorldBoxMod} 构造器挂到 mod 总线（{@code EntityAttributeCreationEvent}）。 */
    public static void onEntityAttributeCreation(EntityAttributeCreationEvent event) {
        for (RaceProfile profile : RaceProfile.ALL) {
            event.put(ResidentEntityTypes.typeFor(profile.key()), create(profile));
        }
    }

    /** 居民能迈上地面路线允许的一格台阶，避免坡路每一步都停下起跳。 */
    public static AttributeSupplier create(RaceProfile profile) {
        return Mob.createMobAttributes()
                .add(Attributes.MAX_HEALTH, profile.maxHealth())
                .add(Attributes.MOVEMENT_SPEED, profile.movementSpeed())
                .add(Attributes.STEP_HEIGHT, 1.0)
                .add(Attributes.ATTACK_DAMAGE, profile.attackDamage())
                .build();
    }
}
