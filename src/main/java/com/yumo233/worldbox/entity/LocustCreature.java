package com.yumo233.worldbox.entity;

import com.yumo233.worldbox.sim.CreatureSpecies;

import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;

/** 蝗虫的真身：默认物种键 {@code locust}。行为与数值全在模拟层，这里只负责外观。 */
public class LocustCreature extends CreatureEntity {

    public LocustCreature(EntityType<? extends LocustCreature> type, Level level) {
        super(type, level);
        this.setSpeciesKey(CreatureSpecies.LOCUST.key());
    }
}
