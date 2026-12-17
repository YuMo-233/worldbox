package com.yumo233.worldbox.sim;

import com.yumo233.worldbox.sim.SandboxSim.ColonyChoice;
import com.yumo233.worldbox.sim.SandboxSim.ColonyTarget;
import com.yumo233.worldbox.sim.SandboxSim.SiteChoice;
import java.util.ArrayList;
import java.util.List;

/**
 * 自动分城调度（ADR 0028 S7）：AI 自动扩张、选址与建城决策。
 */
final class ExpansionScheduler {

    private final SandboxSim sim;
    private final SimState state;
    private final SimConfig config;

    ExpansionScheduler(SandboxSim sim) {
        this.sim = sim;
        this.state = sim.state;
        this.config = sim.config;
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
            if (last != null && this.state.day - last < SimRules.expandCooldownDays(city.policy)) {
                continue;
            }
            SiteChoice choice = chooseExpansionSite(city);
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
     * 给这座城挑这次分城的地点：有落点且落点合法就用落点，否则退回自动选点。
     *
     * <p>规则只有这一份：落点与自动选点共用 {@link SandboxSim#colonyRejectReason} / {@link #findExpansionSite}
     * 里的同一套判据。落点非法时<b>不返回 null</b>（那样会卡住分城），而是记下原因再走自动选点。</p>
     *
     * @return 选好的点与来源；连自动选点也找不到合法位置时返回 {@code null}
     */
    SiteChoice chooseExpansionSite(City city) {
        ColonyTarget target = this.state.colonyTarget;
        if (target != null && target.polityId() == city.polityId) {
            String reject = this.sim.colonyRejectReason(city, target.x(), target.z());
            if (reject == null) {
                return new SiteChoice(new int[]{target.x(), target.z()}, ColonyChoice.COLONY);
            }
            // 落点非法：记下原因供 /worldbox sim colony 读，然后照旧自动选点 —— 分城不许因此卡住。
            this.state.lastColonyReject = reject;
            this.state.lastColonyRejectDay = this.state.day;
            int[] fallback = findExpansionSite(city);
            return fallback == null ? null : new SiteChoice(fallback, ColonyChoice.AUTO);
        }
        int[] auto = findExpansionSite(city);
        return auto == null ? null : new SiteChoice(auto, ColonyChoice.AUTO);
    }

    /**
     * 在母城周围找一块地：距母城 &ge; {@code settleMinDistance}、距任何别的城也
     * &ge; {@code settleMinDistance}、在 {@code territoryRadius * 3} 半径内、地形可建。
     *
     * <p>扫描顺序完全确定（半径从小到大、方向 0..15），所以同 seed 结果一致。</p>
     *
     * @return {@code {x, z}}，找不到返回 {@code null}
     */
    int[] findExpansionSite(City city) {
        int maxRadius = city.territoryRadius() * SimRules.EXPAND_RADIUS_FACTOR;
        if (maxRadius <= 0) {
            return null;
        }
        int minRadius = this.state.settleMinDistance;
        for (int radius = minRadius; radius <= maxRadius; radius += SimRules.EXPAND_RING_STEP) {
            for (int d = 0; d < SimRules.EXPAND_DIRECTIONS; d++) {
                double angle = (Math.PI * 2.0d) * d / SimRules.EXPAND_DIRECTIONS;
                int x = city.x + (int) Math.round(Math.cos(angle) * radius);
                int z = city.z + (int) Math.round(Math.sin(angle) * radius);
                if (!isSiteLegal(x, z)) {
                    continue;
                }
                if (squaredDistance(x, z, city.x, city.z) < (long) this.state.settleMinDistance * this.state.settleMinDistance) {
                    continue;
                }
                if (tooCloseToOtherCity(x, z)) {
                    continue;
                }
                return new int[]{x, z};
            }
        }
        return null;
    }

    boolean isSiteLegal(int x, int z) {
        return x >= 0 && z >= 0 && x < config.size() && z < config.size() && config.terrain().isSettleable(x, z);
    }

    /** 城间距检查：与任何已有城（含被攻陷的）距离都 &ge; {@code settleMinDistance}。 */
    boolean tooCloseToOtherCity(int x, int z) {
        long minSq = (long) this.state.settleMinDistance * this.state.settleMinDistance;
        for (City other : this.state.cities.values()) {
            if (squaredDistance(x, z, other.x, other.z) < minSq) {
                return true;
            }
        }
        return false;
    }

    static long squaredDistance(int x1, int z1, int x2, int z2) {
        long dx = x1 - x2;
        long dz = z1 - z2;
        return dx * dx + dz * dz;
    }

    /**
     * 城数上限：{@code max(16, size² / 8192)}。1024 沙盘 = 128 座，256 测试盘 = 16 座。
     * 上限是为了让「自动分城」不会把整个棋盘铺满、也压住 tick 的耗时分母。
     */
    int maxCities() {
        return Math.max(16, (int) ((long) config.size() * config.size() / 8192L));
    }
}
