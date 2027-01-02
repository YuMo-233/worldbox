package com.yumo233.worldbox.advisor;

import com.yumo233.worldbox.sim.SiteResources;

/** 一次点地对应的棋盘格。只在本地记住这个选择，建城资格由服务端判定。 */
public record CouncilSite(int x, int z, boolean water, SiteResources resources) {
    public int foodGain() {
        return (int) Math.round((resources.foodMultiplier() - 1) * 100);
    }

    public String brief() {
        if (water) return "水域，不能落城。请点岸上的陆地。";
        String irrigation = resources.waterDistance() > 0 ? "近水，需核对耕地和收成" : "近处未探到灌溉水源";
        String woods = resources.hasAbundantWoodland() ? "，林木资源丰富" : "";
        String ore = resources.techIntervalDays(10) < 10 ? "，岩矿利研究" : "";
        return irrigation + woods + ore + "。";
    }

    public String context() {
        return "玩家点选的地块 x=" + x + "，z=" + z + "。" + brief()
                + "林地 " + resources.woodlandPercent() + "%，岩矿 " + resources.mineralPercent() + "%。";
    }
}
