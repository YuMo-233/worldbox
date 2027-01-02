package com.yumo233.worldbox.entity;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.monster.Enemy;

/** 原版接敌、居民避险和死亡反馈共用的威胁定义。 */
public final class VanillaThreats {

    private VanillaThreats() {}

    /** 这个实体是不是会威胁居民的「原版威胁」。玩家 / 温和生物 / 其他实体一律不算。 */
    public static boolean isThreat(Entity entity) {
        return entity instanceof Enemy || entity instanceof EnderDragon || entity instanceof WitherBoss;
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
