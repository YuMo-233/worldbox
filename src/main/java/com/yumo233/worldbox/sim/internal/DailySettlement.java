package com.yumo233.worldbox.sim.internal;

import java.util.LinkedHashMap;
import java.util.Map;
import com.yumo233.worldbox.sim.Army;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.SimRules;
import java.util.ArrayList;
import java.util.List;

/**
 * 日结（ADR 0028 S8b）：每个游戏日推进一次的入口，及按顺序调用的日结步骤。
 */
final class DailySettlement {

    private final SandboxSim sim;
    private final SimState state;

    DailySettlement(SandboxSim sim) {
        this.sim = sim;
        this.state = sim.state;
    }

    void tick() {
        this.state.day++;
        this.state.cityTrends.beginDay();
        this.state.lastAdvanceMillis = System.currentTimeMillis();
        RoyalSuccession.beginDay(this.sim);
        var naturalDeaths = this.sim.roster.settleNaturalDeaths();

        // ⓪ 停战到期回 PEACE（item 99）；放在城市结算之前，免得幸福还按 WAR 算一天
        this.sim.updateTruces();
        // ⓪b 战争超时（item 310）：拖太久还没打出结果就按僵持和谈收场，别让两国永远挂在 WAR
        this.sim.expireWars();

        // ① 先收粮、跨城赈济，再迁徙并结清人口。
        this.sim.dayLedger.settleCities(naturalDeaths);

        // ①b 环境危害（Item 435）：读方块危险格，按显式规则表扣模拟血 / 死亡。
        // 放在城市日常之后、驻军重算之前，人口同步走名册唯一入口。
        this.sim.applyEnvironmentalHazards();

        // ② 驻军重算（要扣掉在外行军的兵，避免一支兵算两次）
        Map<Integer, Integer> outStrength = new LinkedHashMap<>();
        for (Army army : this.state.armies.values()) {
            City home = this.state.cities.get(army.homeCityId);
            // 城池易主后，原籍城编号仍可能留在旧军上。
            if (home != null && home.polityId == army.polityId) {
                outStrength.merge(home.id, army.strength, Integer::sum);
            }
        }
        for (City city : this.state.cities.values()) {
            if (city.population == 0 || sim.relocating(city.id)) continue;
            int garrison = SimRules.garrisonForPopulation(city.population, city.policy);
            int full = SimRules.garrisonWithTribute(garrison, city.tributeDelta,
                    outStrength.getOrDefault(city.id, 0));
            // item 310：满编不再是「今天就有」——阵亡记的欠账一天只补一部分
            city.troops = this.sim.replenishTroops(city.id, full);
        }

        // ②-b 兵民分工：这次同步用的是当天最终的驻军数（① 里那次是拿昨天的数定的），
        // 只重排职业、不动人口，幂等。
        this.sim.syncResidentDuties();

        // ②-c 战略急报（Item 373）：用当天最新的驻军数扫弱城，排在 ③ 之前，
        // 同一天发出的急报当天就能在战斗里生效。
        this.sim.scanStrategicAlerts();

        // ③ 军队行军 / 战斗
        this.sim.updateArmies();

        // ③b 灭国结算（item 99）：战斗里只登记，出了遍历再删集合，避免 ConcurrentModificationException
        this.sim.flushEliminations();

        // ④ 自动分城
        this.sim.missions.tick();
        this.sim.updateExpansion();

        // ⑤ AI 外交
        if (this.state.day % SimRules.AI_DIPLOMACY_PERIOD == 0L) {
            this.sim.updateAiDiplomacy();
        }

        // ⑤b 信箱外交：备战倒计时转 WAR、联盟涨级、附庸上缴、信件过期、声望自然增长。
        // 独立于 ⑤，两边写的是不同的表（AI 只认自己写过的 tensionSince，见 DiplomacyOffice 的类注释）。
        this.state.diplomacy.dailyTick(this.sim);

        // ⑥ AI 出兵
        this.sim.updateAiArmies();

        // ⑦ 王国兵力汇总（给界面与外交判定用）
        this.sim.recomputePolityTroops();

        // ⑧ 粮库收口：战斗的平民伤亡（③）和自动分城的迁出（④）都会在当日城市结算之后改人口，
        // 统一按 tick 结束时的人口再压一次「最多存 30 天口粮」——否则 G-POP-2 的
        // city.food <= population * FOOD_STORE_MAX_DAYS 会在战后那一天瞬间破掉。
        for (City city : this.state.cities.values()) {
            long foodLimit = (long) city.population * SimRules.FOOD_STORE_MAX_DAYS;
            if (city.food > foodLimit) {
                city.food = (int) Math.min(foodLimit, Integer.MAX_VALUE);
            }
        }

        // ⑨ 野兽层（ADR 0024）：插在最后。① 的名字对账、② 的驻军重算、⑧ 的粮库收口都跑完了，
        // 野兽的伤亡才改名册，同一天里两处不会互相覆盖。顺序固定是为了确定性，不许往前挪。
        this.state.creatureTicks++;
        this.state.creatures.tick(this.sim, this.state.creatureTicks);

        // ⑨-b 天灾自动调度（Item 493）：插在野兽层之后、终局判定之前。
        // 模拟层只决定「哪天、哪种、落在哪座城」，排在队列里；落地（收人 / 记事件）由上帝侧
        // 在下一个 tick 里用玩家放灾的同一条入口做。排在 ⑩ 之前，是为了让当天的灾害数已经定下来。
        this.sim.autoDisasters.tick(this.sim, this.state.day);
        AbandonedSettlements.settle(this.sim);

        RoyalSuccession.settle(this.sim);
        KingdomContinuity.settle(this.sim);
        this.sim.missions.refresh();

        // ⑩ 终局（item 302）：放最后 —— 人口、联盟、灭国都结算完了，
        // 同一天里不会判到半截状态。
        this.sim.evaluateEnding();
        this.state.cityTrends.closeDay(this.state.day, this.state.cities.values());
    }

public List<CityGrowth> drainGrowth(SandboxSim sim) { if (sim.state.growthQueue.isEmpty()) { return List.of(); } List<CityGrowth> out = new ArrayList<>(sim.state.growthQueue); sim.state.growthQueue.clear(); return out; }
}
