package com.yumo233.worldbox.advisor;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.net.SimSnapshot.CityInfo;
import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.worldbox.sim.Mission;
import com.yumo233.worldbox.sim.SimRules;

/** 用快照核算指定母城的开拓影响。 */
final class ColonyPreview {
    private ColonyPreview() {}

    static String describe(SimSnapshot snapshot, int self, int cityId, List<Mission> missions) {
        if (snapshot == null) {
            return "暂无沙盘快照，无法预览开拓。";
        }
        CityInfo city = snapshot.city(cityId);
        if (self <= 0 || cityId <= 0 || city == null || city.polityId() != self) {
            return "请选择本国现有城市作为预览对象。";
        }

        // 与 ExpansionScheduler 的迁出、带粮和留粮规则一致。
        int share = (int) ((long) city.population() * SimRules.EXPAND_SHARE_PERCENT / 100);
        int migrants = Math.max(1, Math.min(share, city.population() - 1));
        int populationAfter = Math.max(0, city.population() - migrants);
        long foodCost = (long) migrants * SimRules.START_FOOD_DAYS;
        long foodReserve = (long) populationAfter * SimRules.EXPAND_MIN_FOOD_DAYS;
        long foodRequired = foodReserve + foodCost;
        int escort = SimRules.ATTACK_MIN_STRENGTH;
        int troopsAfter = Math.max(0, city.troops() - escort);
        int floor = garrisonFloor(city, missions);
        long troopsRequired = (long) floor + escort;
        CityPolicy policy = CityPolicy.fromIdOrDefault(city.policy());
        long armiesOutside = snapshot.armies().stream()
                .filter(army -> army.homeCityId() == cityId && army.polityId() == self).count();

        List<String> blockers = new ArrayList<>();
        if (snapshot.ending() != null) blockers.add("本局已经结束");
        if (!SimRules.allowsAutoExpand(policy)) blockers.add("守城城策禁止分城");
        int populationGap = SimRules.EXPAND_MIN_POPULATION - city.population();
        if (populationGap > 0) blockers.add("人口还差 " + populationGap + " 人");
        long foodGap = foodRequired - Math.max(0, city.food());
        if (foodGap > 0) blockers.add("粮食还差 " + foodGap);
        long troopsGap = troopsRequired - city.troops();
        if (troopsGap > 0) blockers.add("驻军还差 " + troopsGap + " 人");
        if (armiesOutside >= SimRules.MAX_ARMIES_PER_CITY) blockers.add("母城在外军队名额已满");

        String floorNote = missions == null ? "（规则最低值，委托留守下限待核）" : "（含生效委托）";
        String status = blockers.isEmpty() ? "快照所列门槛已满足" : String.join("、", blockers);
        return "第 " + snapshot.day() + " 天 · " + city.name() + "（#" + cityId + "）开拓预览，当前城策为" + policy.displayName()
                + "。 已知：若达到出发门槛，预计迁出 " + migrants + " 人，母城账面余 " + populationAfter
                + " 人，携粮 " + foodCost + "，派出护卫 " + escort + " 人。当前驻军 " + city.troops()
                + " 人，扣除护卫后账面最多留 " + troopsAfter + " 人。"
                + " 出发门槛：人口至少 " + SimRules.EXPAND_MIN_POPULATION + "，当前 " + city.population()
                + "；粮库至少 " + foodRequired + "（含母城留粮 " + foodReserve + "），当前 " + Math.max(0, city.food())
                + "；守军下限 " + floor + " 人" + floorNote + "，派遣前至少需 " + troopsRequired
                + " 名驻军。" + status + "。"
                + " 待勘察：实际出发城、落点、陆路和供给距离。服务端还需核对分城冷却、外方保护、"
                + "城数限额、本国是否已有开拓队在途，以及迁出居民后实际留守人数。";
    }

    private static int garrisonFloor(CityInfo city, List<Mission> missions) {
        int missionFloor = missions == null ? 0 : missions.stream()
                .filter(mission -> mission.type() == Mission.Type.GARRISON_FLOOR
                        && mission.state() == Mission.State.ACTIVE && mission.cityId() == city.id()
                        && mission.polityId() == city.polityId())
                .max(Comparator.comparingInt(Mission::id)).map(Mission::threshold).orElse(0);
        return Math.max(SimRules.MIN_HOME_GARRISON, missionFloor);
    }
}
