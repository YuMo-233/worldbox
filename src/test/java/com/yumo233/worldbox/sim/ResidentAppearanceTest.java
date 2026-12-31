package com.yumo233.worldbox.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.Set;

import com.yumo233.worldbox.sim.ResidentAppearance.HairColor;
import com.yumo233.worldbox.sim.ResidentAppearance.HairStyle;
import com.yumo233.worldbox.sim.internal.SandboxSim;
import org.junit.jupiter.api.Test;

class ResidentAppearanceTest {
    @Test
    void siblingsInheritEachTraitFromOneParent() {
        var first = ResidentAppearance.of(HairStyle.CROPPED, HairColor.DARK);
        var second = ResidentAppearance.of(HairStyle.LONG, HairColor.FLAX);
        Set<ResidentAppearance> children = new HashSet<>();
        for (int id = 100; id < 164; id++) {
            var child = ResidentAppearance.inherit(id, first, second);
            assertTrue(child.hairStyle() == first.hairStyle() || child.hairStyle() == second.hairStyle());
            assertTrue(child.hairColor() == first.hairColor() || child.hairColor() == second.hairColor());
            assertSame(child, ResidentAppearance.inherit(id, first, second));
            assertSame(child, ResidentAppearance.decode(child.packed(), id));
            children.add(child);
        }
        assertEquals(4, children.size());
    }

    @Test
    void configuredParentTraitsSurviveBirthMigrationSaveAndBoardSampling() {
        var sim = new SandboxSim(20261206L, 256);
        int country = sim.foundPolity("河谷", 0xff997744);
        int city = sim.foundCityForce(country, 128, 128, 2, "河谷镇");
        SimStateRecord state = sim.currentState();
        var familyAppearance = ResidentAppearance.of(HairStyle.LONG, HairColor.COPPER);
        if (familyAppearance == ResidentAppearance.founder(3)) {
            familyAppearance = ResidentAppearance.of(HairStyle.CURLY, HairColor.COPPER);
        }
        for (int i = 0; i < state.residents.size(); i++) {
            var parent = state.residents.get(i);
            state.residents.set(i, new SimStateRecord.ResidentRecord(parent.id(), parent.cityId(), parent.name(),
                    parent.dutyOrdinal(), parent.bornDay(), parent.parentA(), parent.parentB(), parent.lastBirthDay(),
                    familyAppearance.packed()));
        }
        sim.restoreState(SimStateRecord.decode(state.encode()));
        sim.city(city).food = 20000;
        sim.tick();

        Resident child = sim.resident(3);
        assertNotSame(ResidentAppearance.founder(child.id), child.appearance);
        assertSame(familyAppearance, child.appearance);
        assertSame(familyAppearance, child.moveTo(17).appearance);
        var boardChild = sim.boardResidentPins(16, 16).stream()
                .filter(pin -> pin.residentId() == child.id).findFirst().orElseThrow();
        assertSame(familyAppearance, boardChild.appearance());

        SimStateRecord next = SimStateRecord.decode(sim.currentState().encode());
        var loaded = new SandboxSim(20261206L, 256);
        loaded.restoreState(next);
        assertSame(familyAppearance, loaded.resident(child.id).appearance);
        assertEquals(child.parentA, loaded.resident(child.id).parentA);
        assertEquals(child.parentB, loaded.resident(child.id).parentB);

        next.dataVersion = 20;
        loaded.restoreState(SimStateRecord.decode(next.encode()));
        assertSame(ResidentAppearance.founder(child.id), loaded.resident(child.id).appearance);
        assertEquals(child.parentA, loaded.resident(child.id).parentA);
        assertEquals(child.parentB, loaded.resident(child.id).parentB);
    }
}
