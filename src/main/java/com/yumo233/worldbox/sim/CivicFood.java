package com.yumo233.worldbox.sim;

import java.util.Comparator;
import java.util.List;

/** 城市粮食保护基于真实日账，同一模拟日内重复检查不会推进恢复计数。 */
public final class CivicFood {
    private static final int ENTER_DAYS = 2;
    private static final int RECOVERY_RESERVE_DAYS = 2;

    private CivicFood() {}

    /** 猎获只跟随原猎人，直到交粮或确认在途失败。 */
    public record HuntCargo(int cityId, int owner, int worker, int amount, boolean recalled,
                            double lastX, double lastY, double lastZ,
                            long returnDeadline, boolean reachedDepot, int delivered) {
        public HuntCargo(int cityId, int owner, int worker, int amount, boolean recalled,
                         double lastX, double lastY, double lastZ) {
            this(cityId, owner, worker, amount, recalled, lastX, lastY, lastZ, 0, false, 0);
        }

        public HuntCargo(int cityId, int owner, int worker, int amount, boolean recalled) {
            this(cityId, owner, worker, amount, recalled, Double.NaN, Double.NaN, Double.NaN);
        }
    }

    public static int dailyNeed(City city) {
        return dailyNeed(city, true);
    }

    /** 实物日账里有居民就要付口粮，公式粮沿用原有的向下取整。 */
    public static int dailyNeed(City city, boolean physical) {
        int need = (int) Math.floor(city.population * SimRules.FOOD_CONSUMPTION_PER_CAPITA
                * SimRules.foodConsumptionMultiplier(city.policy));
        return physical && city.population > 0 ? Math.max(1, need) : need;
    }

    public record Arrival(int amount, int ticks) {}

    /** 含入仓日耗的可用粮估算，以首次可能断粮为下界。 */
    public static long reserveUntil(int stock, int dailyNeed, int trialTime, int horizonTicks,
                                    List<Arrival> deliveries) {
        long reserve = Math.max(0, stock);
        long minimum = reserve;
        long nextSettlement = SimControl.TRIAL_DAY_TICKS - Math.max(0, trialTime);
        var ordered = deliveries.stream().filter(a -> a.ticks() <= horizonTicks)
                .sorted(Comparator.comparingInt(Arrival::ticks)).toList();
        for (var arrival : ordered) {
            while (nextSettlement <= arrival.ticks()) {
                reserve -= dailyNeed;
                minimum = Math.min(minimum, reserve);
                nextSettlement += SimControl.TRIAL_DAY_TICKS;
            }
            reserve += arrival.amount();
        }
        while (nextSettlement <= horizonTicks) {
            reserve -= dailyNeed;
            minimum = Math.min(minimum, reserve);
            nextSettlement += SimControl.TRIAL_DAY_TICKS;
        }
        return minimum;
    }

    public static long reliefTarget(City city, int turnoverDays) {
        return (long) dailyNeed(city) * (turnoverDays + 1L);
    }

    public static int returnTicks(double x, double z, int depotX, int depotZ, int waitingTicks) {
        if (!Double.isFinite(x) || !Double.isFinite(z)) return Integer.MAX_VALUE;
        double distance = Math.abs(x - depotX - 0.5) + Math.abs(z - depotZ - 0.5);
        // 远景每两模拟刻走一格。地形绕路、交货和等待一并留出余量。
        return (int) Math.min(Integer.MAX_VALUE, Math.ceil(distance * 4) + waitingTicks + 20);
    }

    public static boolean conserve(SimControl sim, City city, boolean wasConserving, int harvestCycleDays) {
        int need = dailyNeed(city);
        if (city.food < (long) ENTER_DAYS * need) return true;
        if (!wasConserving || city.population <= 0) return false;
        if (city.food < (long) RECOVERY_RESERVE_DAYS * need) return true;

        for (CityTrend trend : sim.cityTrends(city.polityId)) {
            if (trend.cityId() != city.id) continue;
            var days = trend.days();
            if (days.size() < harvestCycleDays) return true;
            // 收成分批入库。每一天都要有余粮，产耗按完整生长周期核对。
            long balance = 0;
            for (int offset = 0; offset < harvestCycleDays; offset++) {
                var day = days.get(days.size() - 1 - offset);
                int consumed = Math.max(need, day.foodConsumed());
                if (day.day() != sim.day() - offset
                        || day.causes().contains(CityTrend.Cause.OWNERSHIP_CHANGED)
                        || day.population() <= 0
                        || day.food() < consumed) return true;
                balance += (long) day.foodProduced() - consumed;
            }
            return balance < 0;
        }
        return true;
    }
}
