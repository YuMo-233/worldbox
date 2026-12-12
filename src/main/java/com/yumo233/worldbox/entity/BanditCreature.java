package com.yumo233.worldbox.entity;

import com.yumo233.worldbox.sim.CreatureSpecies;

import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;

/**
 * 强盗的真身：默认物种键 {@code bandit}。
 *
 * <p>它不是常驻野兽，只由袭城事件生成；外观走居民那条人形链，不新增美术管线。</p>
 */
public class BanditCreature extends CreatureEntity {

    public BanditCreature(EntityType<? extends BanditCreature> type, Level level) {
        super(type, level);
        this.setSpeciesKey(CreatureSpecies.BANDIT.key());
    }
}
