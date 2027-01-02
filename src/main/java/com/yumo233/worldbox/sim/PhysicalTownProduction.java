package com.yumo233.worldbox.sim;

/** 工坊加工、工具养护和补员训练共用城市实际入库的煤铁。 */
public final class PhysicalTownProduction {
    private static final int TOOL_SERVICE_DAYS = 7;
    private static final int WORK_TIME_SAVED_PERCENT = 20;
    private static final int EXTRA_RECRUITS_PER_BATCH = 4;

    private PhysicalTownProduction() {}

    /** 有实际交付且吃得饱的城，可用一煤一铁打造工具，或在工具磨损后维护。 */
    public static boolean serviceWorkshop(City city, CivicBook.Town town, long day, int techCap,
                                          int settledDelivery) {
        if (town == null || town.owner != city.polityId || !town.industry || town.conserve
                || day < 0 || town.toolsUntilDay > day || settledDelivery <= 0 || city.population <= 0
                || city.food < CivicFood.dailyNeed(city) || !useOrePair(city, techCap)) return false;
        town.toolsUntilDay = day + TOOL_SERVICE_DAYS;
        return true;
    }

    /** 工具只缩短现场作业。资源数量仍按实际移除的方块和收获的作物结算。 */
    public static int workTicks(SimControl sim, City city, int baseTicks) {
        if (!sim.usesPhysicalFood()) return baseTicks;
        return workTicks(city, sim.civic().town(city.id), sim.day(), baseTicks);
    }

    static int workTicks(City city, CivicBook.Town town, long day, int baseTicks) {
        if (town == null || town.owner != city.polityId || day < 0 || day >= town.toolsUntilDay) return baseTicks;
        return baseTicks - (int) ((long) baseTicks * WORK_TIME_SAVED_PERCENT / 100);
    }

    /** 训练额外补上自然恢复以后仍短缺的人手，每批至多四人。 */
    public static int trainReplacements(City city, int techCap, int full, int debtAfterNaturalRecovery) {
        if (full <= 0 || debtAfterNaturalRecovery <= 0 || city.population <= 0
                || city.food < CivicFood.dailyNeed(city) || !useOrePair(city, techCap)) return 0;
        return Math.min(Math.min(full, debtAfterNaturalRecovery), EXTRA_RECRUITS_PER_BATCH);
    }

    /** 原有研究目标外，可备一批生产材料，科技封顶后仍有采矿需求。 */
    public static int targetOrePairs(City city, int techCap, int manpowerDebt) {
        int research = CivicStrategy.researchOrePairs(city.tech, techCap, city.diamond);
        int production = manpowerDebt > 0 ? 2 : 1;
        return Math.max(research, production + researchReserve(research));
    }

    private static boolean useOrePair(City city, int techCap) {
        int research = CivicStrategy.researchOrePairs(city.tech, techCap, city.diamond);
        int reserve = researchReserve(research);
        if (city.coal <= reserve || city.iron <= reserve) return false;
        city.coal--;
        city.iron--;
        return true;
    }

    private static int researchReserve(int research) {
        return Math.min(1, research);
    }
}
