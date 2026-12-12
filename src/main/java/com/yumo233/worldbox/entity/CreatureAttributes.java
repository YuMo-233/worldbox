package com.yumo233.worldbox.entity;

import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.neoforged.neoforge.event.entity.EntityAttributeCreationEvent;

/**
 * 野兽属性注册（ADR 0024）。
 *
 * <p>不注册就会在实体构造时炸：{@code LivingEntity} 的构造器拿
 * {@code DefaultAttributes.getSupplier(entityType)} 建 {@code AttributeMap}，查不到时
 * {@code SUPPLIERS.get(...)} 返回 null，后面读属性直接 NPE。所以每条
 * {@link CreatureEntityTypes} 都必须在这里有一条。</p>
 *
 * <p>数值全部来自 {@link CreatureProfiles} 表，这里不写任何物种分支。</p>
 */
public final class CreatureAttributes {

    private CreatureAttributes() {}

    /** 由 {@code WorldBoxMod} 构造器挂到 mod 总线（{@code EntityAttributeCreationEvent}）。 */
    public static void onEntityAttributeCreation(EntityAttributeCreationEvent event) {
        for (CreatureProfiles profile : CreatureProfiles.ALL) {
            event.put(CreatureEntityTypes.typeFor(profile.key()), create(profile));
        }
    }

    /** 按表项建一份属性：血量 / 移动速度 / 攻击力三项，其余沿用 {@code Mob} 的默认集。 */
    public static AttributeSupplier create(CreatureProfiles profile) {
        return Mob.createMobAttributes()
                .add(Attributes.MAX_HEALTH, profile.maxHealth())
                .add(Attributes.MOVEMENT_SPEED, profile.movementSpeed())
                .add(Attributes.ATTACK_DAMAGE, profile.attackDamage())
                .build();
    }
}
