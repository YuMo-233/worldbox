package com.yumo233.worldbox.sim;

import java.util.Set;

/** 只选择下一步经营行动，现场可行性与工单写入由服务端负责。 */
public final class CivicStrategy {
    public enum Action { HARVEST, HUNT, SOW, EXPAND, WOOD, STONE, COAL, IRON }

    public static final int MAX_FARM_JOBS = 6;
    private static final int ORE_RESERVE = 6;

    private CivicStrategy() {}

    public record Goals(int food, int dailyNeed, long returningFood, boolean conserve, boolean relief,
                        boolean industry, boolean needsWood, boolean needsStone,
                        int coal, int iron, int researchOrePairs) {
        private long projectedFood() {
            return Math.max(0, food) + returningFood;
        }

        public boolean urgentFood() {
            return food < 0 || projectedFood() < dailyNeed;
        }

        public int farmLimit() {
            return urgentFood() || conserve || relief ? MAX_FARM_JOBS : 3;
        }

        public boolean needsExpansion(double dailyFarmYield) {
            return dailyFarmYield < 1.25 * dailyNeed;
        }

        /**
         * 先找可执行的第一步。补种和开田都指向以后收粮，现有煤铁配成一批才能供研究。
         * 较远的步骤留到下一轮用实际现场和库存重算。
         */
        public Action nextAction(Set<Action> available, boolean harvestInProgress) {
            return nextAction(available, harvestInProgress, false);
        }

        public Action nextAction(Set<Action> available, boolean harvestInProgress, boolean seasonAtRisk) {
            long reserve = projectedFood();
            if (available.contains(Action.HARVEST)) return Action.HARVEST;
            if (available.contains(Action.HUNT)
                    && (reserve < dailyNeed || !harvestInProgress && reserve < 2L * dailyNeed)) {
                return Action.HUNT;
            }
            if (available.contains(Action.SOW)) return Action.SOW;
            if (available.contains(Action.EXPAND)) return Action.EXPAND;
            // 首田和住宅都需要实物建材。能开工的备料无需等粮仓完全恢复。
            if (needsWood && available.contains(Action.WOOD)) return Action.WOOD;
            if (needsStone && available.contains(Action.STONE)) return Action.STONE;

            if ((relief || seasonAtRisk) && available.contains(Action.HUNT)) return Action.HUNT;
            if (industry && !relief && !seasonAtRisk && researchOrePairs > 0 && food >= 2L * dailyNeed) {
                int target = Math.min(ORE_RESERVE, researchOrePairs);
                // 优先补齐当前缺的一种。若两种都无库存，先采现场能确认的那种。
                boolean canCoal = coal < target && (iron > 0 || coal == 0) && available.contains(Action.COAL);
                boolean canIron = iron < target && (coal > 0 || iron == 0) && available.contains(Action.IRON);
                if (canCoal && (!canIron || coal <= iron)) return Action.COAL;
                if (canIron) return Action.IRON;
            }
            return null;
        }
    }

    /** 常规研究先加一点，剩余空间优先供已库存的钻石，其次每一煤一铁再加一点。 */
    public static int researchOrePairs(int tech, int cap, int diamond) {
        long remaining = Math.max(0L, (long) cap - tech);
        long diamondBatches = Math.min(Math.max(0, diamond), remaining / 4);
        return (int) ((remaining - 4 * diamondBatches) / 2);
    }
}
