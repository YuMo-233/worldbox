package com.yumo233.worldbox.entity;

import com.yumo233.worldbox.sim.CreatureSpecies;

import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;

/** 鼠的真身：默认物种键 {@code rat}。行为与数值全在模拟层，这里只负责外观。 */
public class RatCreature extends CreatureEntity {

    public RatCreature(EntityType<? extends RatCreature> type, Level level) {
        super(type, level);
        this.setSpeciesKey(CreatureSpecies.RAT.key());
    }
}
