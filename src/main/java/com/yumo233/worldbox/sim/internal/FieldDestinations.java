package com.yumo233.worldbox.sim.internal;

import com.yumo233.worldbox.sim.City;

/** Read-only ground and supply checks shared with field dispatch. */
public final class FieldDestinations {
    @FunctionalInterface
    public interface Reachable {
        boolean contains(int x, int z);
    }

    private FieldDestinations() {}

    public static int range(SandboxSim sim, City home) {
        return sim.site.supplyRange(home);
    }

    public static Reachable reachable(SandboxSim sim, City home) {
        var access = sim.site.landAccess(home.polityId, home.x, home.z, range(sim, home),
                home.x, home.z, Integer.MAX_VALUE);
        return (x, z) -> access.reaches(new SiteSelector.Point(x, z)) && open(sim, home.polityId, x, z);
    }

    public static boolean open(SandboxSim sim, int polityId, int x, int z) {
        return sim.site.isSiteLegal(x, z) && !sim.site.foreignProtected(polityId, x, z)
                && sim.cities().stream().noneMatch(city -> city.x == x && city.z == z);
    }
}
