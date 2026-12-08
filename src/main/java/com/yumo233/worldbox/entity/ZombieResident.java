package com.yumo233.worldbox.entity;

import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;

/**
 * 僵尸居民（Item 110 B1）。
 *
 * <p>外形走原版 {@code ModelLayers.ZOMBIE} + 僵尸贴图，手臂前伸姿态由
 * {@code AnimationUtils.animateZombieArms} 在模型里套（见 {@code ResidentHumanoidModel}）。
 * 注意只是<b>外观</b>像僵尸：它不是 {@code Zombie}，没有 {@code ZombieAttackGoal}、
 * 不晒伤、不会把村民变成僵尸——那些正是「继承原版僵尸」会白送的、居民不需要的行为。</p>
 */
public class ZombieResident extends AbstractResident {

    public ZombieResident(EntityType<? extends ZombieResident> type, Level level) {
        super(type, level);
        this.setRaceKey(RaceProfile.ZOMBIE.key());
    }
}
