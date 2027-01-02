package com.yumo233.worldbox.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.yumo233.worldbox.build.CityLayout;
import com.yumo233.worldbox.sim.internal.SandboxSim;
import java.util.List;
import java.util.Map;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

final class HouseholdHousingTest {
    private final CityLayout.House first = home(1, 84);
    private final CityLayout.House second = home(2, 94);

    @Test void newLotsAndRepairsKeepExistingFamiliesInPlace() {
        var homes = new HouseholdHousing();
        var plan = List.of(first, second);
        var families = Map.of(1, 6, 2, 3, 3, 2);
        homes.survey(plan, List.of(first), families);
        assertEquals(first, homes.home(1, plan));
        assertEquals(first, homes.home(3, plan));
        assertNull(homes.home(2, plan));

        var reordered = plan.reversed();
        homes.survey(reordered, reordered, families);
        assertEquals(first, homes.home(1, reordered));
        assertEquals(first, homes.home(3, reordered));
        assertEquals(second, homes.home(2, reordered));

        homes.survey(reordered, List.of(second), families);
        assertNull(homes.home(1, reordered));
        assertEquals(second, homes.home(2, reordered));
        homes.survey(reordered, reordered, families);
        assertEquals(first, homes.home(1, reordered));
        assertEquals(first, homes.home(3, reordered));
    }

    @Test void onlySurveyedHomesBecomeSharedFamilyAddresses() {
        var sim = new SandboxSim(81, 512);
        var city = sim.city(sim.foundCityForce(sim.foundPolity("青川", 0xff66aa88), 100, 100, 32, "邻里"));
        sim.setTrialFrontier(true);
        var roster = sim.residentsOf(city.id);
        Resident parent = roster.getFirst();
        Resident child = roster.getLast();
        child.parentA = parent.id;
        child.job = ResidentJob.CHILD;
        var plan = plan(city.id, List.of(first, second));
        var temporary = ResidentRoutine.address(sim, city, parent.id, plan);
        assertNull(temporary.house());

        ResidentRoutine.surveyHomes(sim, city, plan, List.of(second));
        var family = ResidentRoutine.address(sim, city, parent.id, plan);
        assertEquals(second, family.house());
        assertEquals(family.door(), ResidentRoutine.address(sim, city, child.id, plan).door());
        assertNotEquals(family.yard(), temporary.yard());
        assertNull(ResidentRoutine.address(sim, city, roster.get(roster.size() - 2).id, plan).house());

        child.job = ResidentJob.FARMER;
        ResidentRoutine.surveyHomes(sim, city, plan, List.of(first, second));
        assertEquals(family.door(), ResidentRoutine.address(sim, city, child.id, plan).door());
        assertNull(ResidentRoutine.address(sim, city, parent.id, plan(city.id, List.of(first))).house());
    }

    private static CityLayout.House home(int id, int x) {
        return new CityLayout.House(id, x, 96, 7, 75, x + 3, 96, Direction.NORTH);
    }

    private static CityLayout.Plan plan(int cityId, List<CityLayout.House> houses) {
        return new CityLayout.Plan(cityId, 1, 32, houses.size(), houses.size(), 0, 0, 0, false, 0, 0,
                0L, null, List.of(), List.of(), Map.of(), houses, List.of(), null, Map.of());
    }
}
