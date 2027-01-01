package com.yumo233.worldbox.entity;

import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sim.CivicArea;
import com.yumo233.worldbox.sim.CivicJob;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.SimControl;
import net.minecraft.server.level.ServerLevel;

/** 玩家下达的本地伐木令，由已核验城市权限的服务端入口调用。 */
public final class TimberOrder {
    private static final int SEARCH_RADIUS = 48;
    private static final int MAX_TREES = 8;

    private TimberOrder() {}

    /**
     * 在服务端主线程下达伐木令。试玩提交外勤工单，普通局现场采伐并返回入库回执。
     */
    public static String run(ServerLevel level, SimControl sim, City city) {
        return run(level, sim, city, "");
    }

    public static boolean unclearDirection(String words) {
        return words.replace("东西", "").matches(".*[东南西北].*[东南西北].*");
    }

    static CivicArea direction(City city, String clause) {
        if (clause == null || clause.isBlank()) return null;
        String words = city.name == null || city.name.isBlank() ? clause : clause.replace(city.name, "");
        words = words.replace("东西", "");
        if (unclearDirection(words)) throw new IllegalArgumentException("请只指定一个方向，或在地图上标出采集位置。");
        CivicArea near = CivicArea.near(city);
        if (words.contains("东")) return new CivicArea("NEAR", city.x + 1, near.z0(), near.x1(), near.z1());
        if (words.contains("西")) return new CivicArea("NEAR", near.x0(), near.z0(), city.x - 1, near.z1());
        if (words.contains("南")) return new CivicArea("NEAR", near.x0(), city.z + 1, near.x1(), near.z1());
        if (words.contains("北")) return new CivicArea("NEAR", near.x0(), near.z0(), near.x1(), city.z - 1);
        return null;
    }

    public static String run(ServerLevel level, SimControl sim, City city, String words) {
        if (level == null || !SandboxDimension.isSandbox(level) || sim == null || city == null
                || sim.city(city.id) != city) {
            throw new IllegalArgumentException("当前沙盘里找不到这座城，请重新选择一座本国城市。");
        }
        if (sim.usesPhysicalFood()) {
            return CivicWork.request(level, sim, city, CivicJob.Kind.WOOD, direction(city, words), words);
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
