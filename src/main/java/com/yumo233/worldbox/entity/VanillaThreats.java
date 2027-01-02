package com.yumo233.worldbox.entity;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.monster.Enemy;

/** 沙盘原版生物与敌对生物分类。 */
public final class VanillaThreats {

    private VanillaThreats() {}

    static boolean isVanilla(EntityType<?> type) {
        return ResourceLocation.DEFAULT_NAMESPACE.equals(EntityType.getKey(type).getNamespace());
    }

    /** 这个实体是不是会威胁居民的「原版威胁」。玩家 / 温和生物 / 其他实体一律不算。 */
    public static boolean isThreat(Entity entity) {
        return (entity instanceof Enemy || entity instanceof EnderDragon || entity instanceof WitherBoss)
                && isVanilla(entity.getType());
    }

    /** 事件文案用的威胁语言键（客户端按 worldbox. 前缀自己翻）。 */
    public static String langKey(Entity entity) {
        if (entity instanceof EnderDragon) {
            return "worldbox.threat.ender_dragon";
        }
        if (entity instanceof WitherBoss) {
            return "worldbox.threat.wither";
        }
        return "worldbox.threat.hostile";
    }
}
