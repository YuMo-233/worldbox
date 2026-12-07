package com.yumo233.worldbox.client.photo;

import com.yumo233.worldbox.client.ui.TerritoryClaim;
import com.yumo233.worldbox.net.SimSnapshot;

/**
 * 标点坐标 → 归属（工单 item 121 §1.3 / G262）。
 *
 * <p>复用 {@link TerritoryClaim} 的逐格 Voronoi 声称：先看这一格有没有主（海面、山脊阻断、
 * 半径外都算无主），有主再在该国的城里找最近的一座报名字。纯 Java，测试喂平地/海面两套
 * {@link TerritoryClaim.Height} 就能覆盖「边界 / 海面 / 无主地」三种。</p>
 */
public final class PinLocator {

    /** 标点标记离地高度（格）。 */
    public static final int MARK_HEIGHT = 1;

    private PinLocator() {}

    /**
     * 解析一个世界坐标点的归属。
     *
     * @param snapshot 当前快照（城、国）；为 {@code null} 时只判地形
     * @param claim    已建好的疆域图；为 {@code null} 时按无主处理
     * @param seaLevel 海平面
     * @param height   地表高度来源（客户端传 {@code FarTerrainClient::surfaceYAt}）
     * @param x        世界 x
     * @param z        世界 z
     */
    public static PinTarget resolve(SimSnapshot snapshot, TerritoryClaim claim, int seaLevel,
                                    TerritoryClaim.Height height, int x, int z) {
        int surface = height == null ? -1 : height.surfaceY(x, z);
        boolean outside = surface < 0;
        boolean sea = !outside && surface <= seaLevel;

        int owner = 0;
        if (!outside && !sea && claim != null) {
            owner = claim.ownerAt(Math.floorDiv(x, TerritoryClaim.CELL),
                    Math.floorDiv(z, TerritoryClaim.CELL));
        }

        int cityId = 0;
        String cityName = "";
        String polityName = "";
        if (owner != 0 && snapshot != null) {
            SimSnapshot.PolityInfo polity = snapshot.polity(owner);
            polityName = polity == null ? "" : polity.name();
            SimSnapshot.CityInfo nearest = nearestCity(snapshot, owner, x, z);
            if (nearest != null) {
                cityId = nearest.id();
                cityName = nearest.name();
            }
        }

        int y = outside ? 0 : Math.max(surface, sea ? seaLevel : surface) + MARK_HEIGHT;
        return new PinTarget(x, y, z, surface, outside, sea, owner, polityName, cityId, cityName);
    }

    /** 该国离 {@code (x,z)} 最近的城；国家没有城时返回 {@code null}。 */
    private static SimSnapshot.CityInfo nearestCity(SimSnapshot snapshot, int polityId, int x, int z) {
        SimSnapshot.CityInfo best = null;
        double bestDistance = Double.MAX_VALUE;
        for (SimSnapshot.CityInfo city : snapshot.cities()) {
            if (city.polityId() != polityId) {
                continue;
            }
            double dx = city.x() - (double) x;
            double dz = city.z() - (double) z;
            double distance = dx * dx + dz * dz;
            if (distance < bestDistance) {
                bestDistance = distance;
                best = city;
            }
        }
        return best;
    }
}
