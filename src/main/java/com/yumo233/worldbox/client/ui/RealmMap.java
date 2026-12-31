package com.yumo233.worldbox.client.ui;

import com.yumo233.worldbox.advisor.CouncilSite;
import com.yumo233.worldbox.sandbox.SandboxHeightmap;
import com.yumo233.worldbox.sim.SiteResources;

/** 从现有沙盘地形读取候选地的地利。 */
final class RealmMap {
    private RealmMap() {}

    static CouncilSite site(SandboxHeightmap map, int x, int z) {
        var resources = SiteResources.sample(map.size(), map.seaLevel(), x, z, map::topSolidAt, map::colorAt);
        return new CouncilSite(x, z, map.topSolidAt(x, z) < map.seaLevel(), resources);
    }
}
