package com.yumo233.worldbox.entity;

import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.SimControl;
import net.minecraft.server.level.ServerLevel;

/** 玩家下达的本地伐木令，由已核验城市权限的服务端入口调用。 */
public final class TimberOrder {
    private static final int SEARCH_RADIUS = 48;
    private static final int MAX_TREES = 8;

    private TimberOrder() {}

    /**
     * 在服务端主线程寻找已加载的天然树，现场采伐后返回入库回执。
     * 没有木材入库时抛出 {@link IllegalArgumentException}。
     */
    public static String run(ServerLevel level, SimControl sim, City city) {
        return run(level, sim, city, "");
    }

    public static boolean unclearDirection(String words) {
        return words.replace("东西", "").matches(".*[东南西北].*[东南西北].*");
    }

    public static String run(ServerLevel level, SimControl sim, City city, String words) {
        if (level == null || !SandboxDimension.isSandbox(level) || sim == null || city == null
                || sim.city(city.id) != city) {
            throw new IllegalArgumentException("当前沙盘里找不到这座城，请重新选择一座本国城市。");
        }
        int space = GatherTrip.MATERIAL_CAPACITY - city.wood;
        if (space < HarvestSite.MIN_TREE_LOGS) {
            throw new IllegalArgumentException(city.name + "的仓库装不下一棵树的原木，请先用掉一些木材。");
        }

        String area = words.replace("东西", "");
        HarvestSite.TimberYield yield = HarvestSite.harvestNearbyTrees(level, sim, city, SEARCH_RADIUS, MAX_TREES, space,
                pos -> (!area.contains("东") || pos.getX() > city.x) && (!area.contains("西") || pos.getX() < city.x)
                        && (!area.contains("南") || pos.getZ() > city.z) && (!area.contains("北") || pos.getZ() < city.z));
        if (yield.wood() == 0) {
            throw new IllegalArgumentException(city.name + "周边没找到可安全采伐且能入库的天然树，请靠近本国林地或换一座靠近林地的城市再试。");
        }
        city.wood += yield.wood();
        city.lastConstructionCollectionDay = sim.day();
        return city.name + "已就近清理 " + yield.trees() + " 棵树，入库 " + yield.wood()
                + " 根原木，现有木材 " + city.wood + "。";
    }
}
