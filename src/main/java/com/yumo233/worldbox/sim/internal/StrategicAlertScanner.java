package com.yumo233.worldbox.sim.internal;

import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CivicBook;
import com.yumo233.worldbox.sim.CivicFood;
import com.yumo233.worldbox.sim.CivicJob;
import com.yumo233.worldbox.sim.ResidentActivity;
import com.yumo233.worldbox.sim.SimEvent;
import com.yumo233.worldbox.sim.SimEventKind;
import com.yumo233.worldbox.sim.SimRules;

/**
 * Item 373：战略急报扫描器（包私有，纯模拟逻辑，不碰 net.minecraft）。
 *
 * <p>每天日结跑一次：把「驻军太薄」的城挑出来算一个战略价值，取最高且够分量的一条
 * 报给玩家，并给这城开一个限时窗口 —— 窗口内守城方城防打折，攻方更容易打穿，
 * 等于「先示警、再放行」。冷却期内最多一条，免得刷屏。</p>
 */
final class StrategicAlertScanner {

    private final SandboxSim sim;
    private final SimState state;

    StrategicAlertScanner(SandboxSim sim) {
        this.sim = sim;
        this.state = sim.state;
    }

    /** 日结粮警按城去重，军事急报另有冷却和防守窗口。 */
    void tick() {
        if (this.sim.usesPhysicalFood()) scanFood();
        if (this.state.lastAlertDay != Long.MIN_VALUE
                && this.state.day - this.state.lastAlertDay < SimRules.STRATEGIC_ALERT_COOLDOWN_DAYS) {
            return;
        }
        City best = null;
        int bestValue = 0;
        for (City city : this.state.cities.values()) {
            if (city.polityId <= 0) {
                continue;
            }
            if (city.troops > SimRules.STRATEGIC_ALERT_WEAK_TROOPS) {
                continue;
            }
            int value = valueOf(city);
            if (value < SimRules.STRATEGIC_ALERT_MIN_VALUE) {
                continue;
            }
            if (best == null || value > bestValue || (value == bestValue && city.id < best.id)) {
                best = city;
                bestValue = value;
            }
        }
        if (best == null) {
            return;
        }
        this.state.alertCityId = best.id;
        this.state.alertUntilDay = this.state.day + SimRules.STRATEGIC_ALERT_WINDOW_DAYS;
        this.state.lastAlertDay = this.state.day;
        this.sim.emit(SimEventKind.STRATEGIC_ALERT, best.polityId, 0, best.x, best.z,
                SimEvent.KEY_STRATEGIC_ALERT, best.name, bestValue, SimRules.STRATEGIC_ALERT_WINDOW_DAYS);
    }

    private enum FoodLevel { ENOUGH, LOW, EMPTY, FAMINE }

    private static FoodLevel foodLevel(int stock, int need) {
        if (stock < 0) return FoodLevel.FAMINE;
        if (need <= 0) return FoodLevel.ENOUGH;
        if (stock == 0) return FoodLevel.EMPTY;
        return stock < 2L * need ? FoodLevel.LOW : FoodLevel.ENOUGH;
    }

    private void scanFood() {
        var book = this.sim.civic();
        var history = this.state.cityTrends.history();
        for (City city : this.state.cities.values()) {
            var town = book.town(city.id);
            if (town == null || town.owner != city.polityId || !this.sim.isPlayerPolity(city.polityId)) continue;
            var level = foodLevel(city.food, CivicFood.dailyNeed(city));
            if (level == FoodLevel.ENOUGH) continue;

            var days = history.get(city.id);
            if (days != null && !days.isEmpty()) {
                var previous = days.getLast();
                var day = previous.value();
                if (previous.polityId() == city.polityId && day.day() == this.state.day - 1
                        && level.compareTo(foodLevel(day.food(), day.foodConsumed())) <= 0) continue;
            }

            String condition = switch (level) {
                case LOW -> "余粮不足两天，现有 " + city.food + " 份。";
                case EMPTY -> "粮仓见底，存粮 0 份。";
                case FAMINE -> "本次日结缺了 " + -(long) city.food + " 份口粮。";
                case ENOUGH -> "";
            };
            this.sim.frontierNotice(city.polityId, city.name + "粮情提醒：" + condition + foodStatus(book, city, town));
        }
    }

    private String foodStatus(CivicBook book, City city, CivicBook.Town town) {
        long returningGrain = 0;
        int farmInProgress = 0, queued = 0, blocked = 0;
        String reason = "";
        for (var job : book.jobs()) {
            if (job.cityId != city.id || job.owner != city.polityId || job.kind != CivicJob.Kind.FARM) continue;
            switch (job.stage) {
                case OUTBOUND, WORKING -> farmInProgress++;
                case RETURNING -> returningGrain += job.amount;
                case QUEUED -> queued++;
                case BLOCKED -> {
                    blocked++;
                    if (!job.reason.isBlank()) reason = job.reason;
                    returningGrain += job.amount;
                }
                case DONE, CANCELLED -> { }
            }
        }

        var status = new StringBuilder();
        if (town.grain > 0 || town.game > 0) {
            status.append("累计已交回田粮 ").append(town.grain).append(" 份、猎获 ").append(town.game).append(" 份。");
        }
        if (returningGrain > 0) status.append("仍有 ").append(returningGrain).append(" 份田粮待入库。");
        if (farmInProgress > 0) status.append("有 ").append(farmInProgress).append(" 单农务正在赶路或做工。");
        if (queued > 0) status.append("有 ").append(queued).append(" 单农务等人接手。");
        if (blocked > 0) {
            status.append("有 ").append(blocked).append(" 单农务受阻。").append(reason);
            if (!reason.isEmpty() && !reason.endsWith("。")) status.append("。");
        }
        var hunt = book.huntCargo(city.id);
        if (hunt != null && hunt.owner() == city.polityId && hunt.amount() > 0) {
            status.append("已猎获 ").append(hunt.amount()).append(" 份，仍待猎人回城入库。");
        } else if (this.sim.residentsOf(city.id).stream().anyMatch(resident ->
                this.sim.nearby().residentActivity(city, resident) == ResidentActivity.HUNTING)) {
            status.append("有居民正在打猎，等猎获入库再核算。");
        }
        return status.append("先保口粮，可问军师「").append(city.name)
                .append("农田工单进展」核对田况、受阻原因和入库情况。").toString();
    }

    /** 城的分量：人口、档位、城墙、驻军缺口加权 —— 越肥越薄的城越值得报。 */
    private static int valueOf(City city) {
        int deficit = Math.max(0, SimRules.garrisonForPopulation(city.population) - city.troops);
        return city.population / 4 + city.tier * 10 + city.walls * 5 + deficit;
    }
}
