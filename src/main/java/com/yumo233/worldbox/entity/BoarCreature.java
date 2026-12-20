package com.yumo233.worldbox.entity;

import com.yumo233.worldbox.sim.CreatureSpecies;

import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;

/** 野猪的真身：默认物种键 {@code boar}。行为与数值全在模拟层，这里只负责外观。 */
public class BoarCreature extends CreatureEntity {

    public BoarCreature(EntityType<? extends BoarCreature> type, Level level) {
        super(type, level);
        this.setSpeciesKey(CreatureSpecies.BOAR.key());
    }
}
