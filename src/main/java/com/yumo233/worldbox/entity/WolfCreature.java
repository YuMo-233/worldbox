package com.yumo233.worldbox.entity;

import com.yumo233.worldbox.sim.CreatureSpecies;

import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;

/** 狼的真身：默认物种键 {@code wolf}。追猎与咬人全在模拟层。 */
public class WolfCreature extends CreatureEntity {

    public WolfCreature(EntityType<? extends WolfCreature> type, Level level) {
        super(type, level);
        this.setSpeciesKey(CreatureSpecies.WOLF.key());
    }
}
