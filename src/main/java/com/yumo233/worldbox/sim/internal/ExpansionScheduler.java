package com.yumo233.worldbox.sim.internal;

import com.yumo233.worldbox.sim.internal.SandboxSim.ColonyChoice;
import com.yumo233.worldbox.sim.internal.SiteSelector.SiteChoice;
import java.util.ArrayList;
import java.util.List;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.Polity;
import com.yumo233.worldbox.sim.SimRules;

/**
 * 自动分城调度（ADR 0028 S7）：AI 自动扩张、选址与建城决策。
 */
final class ExpansionScheduler {

    private final SandboxSim sim;
    private final SimState state;
    private final SimConfig config;
    private final SiteSelector site;

    ExpansionScheduler(SandboxSim sim, SiteSelector site) {
        this.sim = sim;
        this.state = sim.state;
        this.config = sim.config;
        this.site = site;
    }

    void updateExpansion() {
        int cap = maxCities();
        if (this.state.cities.size() >= cap) {
            return;
        }
        // 快照一份 id 列表：分城会往 cities 里加东西，不能边遍历边加
        List<City> candidates = new ArrayList<>(this.state.cities.values());
        for (City city : candidates) {
            // 守城档永不自动分城；顺手把之前排进来的分城令也撤掉，免得以后改成扩张时突然补一次旧账。
            if (!SimRules.allowsAutoExpand(city.policy)) {
                this.state.expandRequested.remove(city.id);
                continue;
            }
            if (this.state.cities.size() >= cap) {
                return;
            }
            boolean requested = this.state.expandRequested.contains(city.id);
            if (!requested) {
                if (city.population < SimRules.EXPAND_MIN_POPULATION) {
                    continue;
                }
                if ((this.state.day + city.id) % SimRules.EXPAND_CHECK_PERIOD != 0L) {
                    continue;
                }
            }
            if (city.population < SimRules.EXPAND_MIN_POPULATION) {
                continue;
            }
            if (city.food < city.population * SimRules.EXPAND_MIN_FOOD_DAYS) {
                continue;
            }
            Long last = this.state.lastExpandDay.get(city.id);
            int cooldown = SimRules.expandCooldownDays(city.policy);
            Polity owner = this.state.polities.get(city.polityId);
            if (owner != null) {
                cooldown = SimRules.doctrineExpandCooldownDays(cooldown, owner.doctrine);
            }
            cooldown = SimRules.difficultyExpandCooldownDays(cooldown, this.state.diplomacy.difficulty);
            if (last != null && this.state.day - last < cooldown) {
                continue;
            }
            SiteChoice choice = this.site.chooseExpansionSite(city);
            if (choice == null) {
                this.state.expandRequested.remove(city.id);
                continue; // 找不到合法点就跳过这天，别死循环
            }
            int[] site = choice.site();
            ColonyChoice source = choice.source();
            int migrants = Math.max(1, city.population * SimRules.EXPAND_SHARE_PERCENT / 100);
            migrants = Math.min(migrants, Math.max(1, city.population - 1));
            this.sim.removeResidents(city.id, migrants, "分城迁出");
            int newId = this.sim.foundCityInternal(city.polityId, site[0], site[1], migrants,
                    SimRules.cityName(config.seed(), this.state.nextCityId), false);
            City newCity = this.state.cities.get(newId);
            this.state.growthQueue.add(new CityGrowth(newId, 0, newCity.population, 0, newCity.tier));
            this.state.lastExpandDay.put(city.id, this.state.day);
            this.state.expandRequested.remove(city.id);
            this.state.lastExpansionChoice = source;
            // 落点是一次性的：真的在落点上把城立起来了就清空，下一次恢复自动选点。
            if (source == ColonyChoice.COLONY) {
                this.state.colonyTarget = null;
            }
        }
    }

    /**
     * 城数上限：{@code max(16, size² / 8192)}。1024 沙盘 = 128 座，256 测试盘 = 16 座。
     * 上限是为了让「自动分城」不会把整个棋盘铺满、也压住 tick 的耗时分母。
     */
    int maxCities() {
        return Math.max(16, (int) ((long) config.size() * config.size() / 8192L));
    }

public void orderExpand(SandboxSim sim, int cityId) { sim.requireCity(cityId); sim.state.expandRequested.add(cityId); }
}
