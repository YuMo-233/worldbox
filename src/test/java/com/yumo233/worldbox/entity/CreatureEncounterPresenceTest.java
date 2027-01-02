package com.yumo233.worldbox.entity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;

import com.yumo233.worldbox.sim.Creature;
import com.yumo233.worldbox.sim.CreatureSpecies;
import com.yumo233.worldbox.sim.CreatureState;
import com.yumo233.worldbox.sim.SimControl.CreatureSpotView;
import org.junit.jupiter.api.Test;

class CreatureEncounterPresenceTest {
    @Test
    void onlyEncounterParticipantsUseTheWiderObservationRadius() {
        assertTrue(CreatureEntityService.inRange(64 * 64, 64, 96, false));
        assertFalse(CreatureEntityService.inRange(80 * 80, 64, 96, false));
        assertTrue(CreatureEntityService.inRange(80 * 80, 64, 96, true));
        assertTrue(CreatureEntityService.inRange(96 * 96, 64, 96, true));
        assertFalse(CreatureEntityService.inRange(97 * 97, 64, 96, true));
    }

    @Test
    void prioritizesHuntedAnimalsPredatorsAndRaidersOnAnAssignment() {
        Creature wolf = new Creature(1, CreatureSpecies.WOLF, 20, 20, 0);
        wolf.state = CreatureState.HUNT;
        wolf.targetCreatureId = 2;
        Creature prey = new Creature(2, CreatureSpecies.SHEEP, 21, 21, 0);
        Creature raid = new Creature(3, CreatureSpecies.BANDIT, 23, 23, 0);
        raid.state = CreatureState.MARCH;
        raid.targetCityId = 10;
        Creature idleSheep = new Creature(4, CreatureSpecies.SHEEP, 25, 25, 0);
        Creature idleWolf = new Creature(5, CreatureSpecies.WOLF, 26, 26, 0);
        Creature huntersPrey = new Creature(6, CreatureSpecies.SHEEP, 27, 27, 0);
        Creature residentHunter = new Creature(7, CreatureSpecies.WOLF, 28, 28, 0);
        residentHunter.state = CreatureState.HUNT;
        residentHunter.targetCityId = 10;

        List<CreatureSpotView> nearby = List.of(wolf, prey, raid, idleSheep, idleWolf, huntersPrey, residentHunter)
                .stream().map(creature -> new CreatureSpotView(creature, creature.x, creature.z)).toList();

        assertEquals(Set.of(wolf.id, prey.id, raid.id, huntersPrey.id, residentHunter.id),
                CreatureEntityService.encounterParticipants(nearby, Set.of(huntersPrey.id)));
    }
}
