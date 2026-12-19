package com.yumo233.worldbox.entity;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.monster.Enemy;

/**
 * 原版威胁的统一定义（Item 431）。
 *
 * <p>居民行为层的威胁扫描与「原版实体回灌模拟」的服务共用这一条判定：敌对怪（{@link Enemy}，
 * 含凋零 {@link WitherBoss}）和末影龙 {@link EnderDragon}。原来只扫 {@code Monster.class}，
 * 末影龙（extends Mob）连威胁都算不上，凋零也没有把攻击反馈回模拟层的路径。</p>
 */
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

    /** 每击伤害（与居民名册的单次击杀阈值同口径）。 */
    public static float attackDamage(Entity entity) {
        return entity instanceof EnderDragon ? 10.0f : 5.0f;
    }
}
