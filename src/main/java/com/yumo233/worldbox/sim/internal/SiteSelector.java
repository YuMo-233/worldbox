package com.yumo233.worldbox.sim.internal;

import com.yumo233.worldbox.sim.internal.SandboxSim.ColonyChoice;
import com.yumo233.worldbox.sim.internal.SandboxSim.ColonyTarget;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.Polity;
import com.yumo233.worldbox.sim.SimEvent;
import com.yumo233.worldbox.sim.SimEventKind;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.Army;
import com.yumo233.worldbox.sim.CityPolicy;

/**
 * 殖民落点（item 210）：落点登记、合法性判据、自动选点与建城（ADR 0028 S6）。
 *
 * <p>整段从 {@link SandboxSim} 机械搬出：落点登记与拒绝原因、落点与自动选点共用的同一套判据、
 * 以及按判据建城。{@link SandboxSim} 保留同名签名做一行委托，行为不变。</p>
 */
final class SiteSelector {

    private final SandboxSim sim;
    private final SimState state;
    private final SimConfig config;

    SiteSelector(SandboxSim sim) {
        this.sim = sim;
        this.state = sim.state;
        this.config = sim.config;
    }

    /**
     * 一次分城选址的结果：坐标 + 这一点是怎么选出来的。
     *
     * <p>{@code site} 沿用 {@code {x, z}} 二元数组，和 {@link #findExpansionSite(City)} 同一个形状。</p>
     */
    record SiteChoice(int[] site, ColonyChoice source) {
    }

    /**
     * 指定下一座新城的落点（item 210 A 方案）。
     *
     * <p>只接受棋盘内的坐标；地形能不能建、离别的城够不够远、在不在分城半径内，都在<b>真的分城那一步</b>
     * 再判 —— 判不过就退回自动选点，绝不因此卡住分城（见 {@link SandboxSim#updateExpansion()}）。</p>
     *
     * @throws IllegalArgumentException 坐标出界 / 王国不存在
     */
    void setColonyTarget(int polityId, int x, int z) {
        if (this.state.polities.get(polityId) == null) {
            throw new IllegalArgumentException("王国 #" + polityId + " 不存在");
        }
        if (x < 0 || z < 0 || x >= this.config.size() || z >= this.config.size()) {
            throw new IllegalArgumentException("落点 " + x + "," + z + " 超出沙盘范围 0.." + (this.config.size() - 1));
        }
        this.state.colonyTarget = new ColonyTarget(polityId, x, z, this.state.day);
    }

    /** 取消落点。没有落点时调用是空操作。 */
    void clearColonyTarget() {
        this.state.colonyTarget = null;
    }

    /** 当前落点；没有返回 {@code null}。 */
    ColonyTarget colonyTarget() {
        return this.state.colonyTarget;
    }

    /** 上一次分城的选点来源（{@link ColonyChoice#NONE} = 还没分过城）。 */
    ColonyChoice lastExpansionChoice() {
        return this.state.lastExpansionChoice;
    }

    /** 上一次落点被拒的原因；没被拒过 / 已经成功用掉过 = 空串。 */
    String lastColonyReject() {
        return this.state.lastColonyReject;
    }

    /** 上一次落点被拒是第几天；0 = 没被拒过。 */
    long lastColonyRejectDay() {
        return this.state.lastColonyRejectDay;
    }

    /**
     * 这个落点现在合不合法。{@code null} = 合法。
     *
     * <p>判据和自动选点完全同一套（{@link #isSiteLegal} / {@link #tooCloseToOtherCity} /
     * 分城半径），所以「玩家点的地方」与「自动能找的地方」共用一条规则，不会出现两套口径。</p>
     */
    String colonyRejectReason(City city, int x, int z) {
        if (x < 0 || z < 0 || x >= this.config.size() || z >= this.config.size()) {
            return "(" + x + "," + z + ") 超出沙盘 " + this.config.size() + "×" + this.config.size();
        }
        if (!this.config.terrain().isSettleable(x, z)) {
            return "(" + x + "," + z + ") 地形不可建城（水 / 坡太陡）";
        }
        if (tooCloseToOtherCity(x, z)) {
            return "(" + x + "," + z + ") 离已有城太近（要求 ≥ " + this.state.settleMinDistance + " 格）";
        }
        int maxRadius = city.territoryRadius() * SimRules.EXPAND_RADIUS_FACTOR;
        if (maxRadius <= 0
                || squaredDistance(x, z, city.x, city.z) > (long) maxRadius * maxRadius) {
            return "(" + x + "," + z + ") 在城 #" + city.id + " 的分城半径外（上限 " + maxRadius + " 格）";
        }
        return null;
    }

    /**
     * 给这座城挑这次分城的地点：有落点且落点合法就用落点，否则退回自动选点。
     *
     * <p>规则只有这一份：落点与自动选点共用 {@link #colonyRejectReason} / {@link #findExpansionSite}
     * 里的同一套判据。落点非法时<b>不返回 null</b>（那样会卡住分城），而是记下原因再走自动选点。</p>
     *
     * @return 选好的点与来源；连自动选点也找不到合法位置时返回 {@code null}
     */
    SiteChoice chooseExpansionSite(City city) {
        ColonyTarget target = this.state.colonyTarget;
        if (target != null && target.polityId() == city.polityId) {
            String reject = colonyRejectReason(city, target.x(), target.z());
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
        return x >= 0 && z >= 0 && x < this.config.size() && z < this.config.size() && this.config.terrain().isSettleable(x, z);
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
     * 建城的唯一入口。{@code enforceSpacing} 为 true 时检查新城间距与地形；
     * 开局布局（{@code SimHost}）先用 false 放第一座城，之后都走 true。
     */
    int foundCityInternal(int polityId, int x, int z, int population, String name,
                                  boolean enforceSpacing) {
        Polity polity = this.state.polities.get(polityId);
        if (polity == null) {
            throw new IllegalArgumentException("王国 #" + polityId + " 不存在");
        }
        if (x < 0 || z < 0 || x >= this.config.size() || z >= this.config.size()) {
            throw new IllegalArgumentException("坐标 " + x + "," + z + " 超出沙盘范围 0.." + (this.config.size() - 1));
        }
        for (City existing : this.state.cities.values()) {
            if (existing.x == x && existing.z == z) {
                throw new IllegalArgumentException("(" + x + "," + z + ") 已经有城 #" + existing.id);
            }
        }
        if (enforceSpacing) {
            if (!this.config.terrain().isSettleable(x, z)) {
                throw new IllegalArgumentException("(" + x + "," + z + ") 不是可建城的地形（水 / 坡太陡）");
            }
            if (tooCloseToOtherCity(x, z)) {
                throw new IllegalArgumentException("(" + x + "," + z + ") 离别的城太近，新城间距要求 "
                        + this.state.settleMinDistance + " 格");
            }
        }

        int pop = Math.max(1, population);
        int id = this.state.nextCityId++;
        String cityName = (name == null || name.isBlank()) ? SimRules.cityName(this.config.seed(), id) : name;
        City city = new City(id, polityId, x, z, cityName, pop,
                pop * SimRules.START_FOOD_DAYS, SandboxSim.HAPPINESS_START, 0, this.state.day);
        this.state.cities.put(id, city);
        polity.cityIds.add(id);
        if (polity.capitalCityId == 0) {
            polity.capitalCityId = id;
        }
        // 建城即有人：名册一次性落位，之后的出生 / 死亡都走 addResidents / removeResidents
        this.sim.addResidents(id, pop);
        // item 97：建城（含自动分城）都在这儿记账，事件顺序 = 建城顺序
        this.sim.emit(SimEventKind.CITY_FOUNDED, polityId, 0, x, z, SimEvent.KEY_CITY_FOUNDED,
                cityName, polity.name);
        return id;
    }

public void setCityPolicy(SandboxSim sim, int cityId, CityPolicy policy) { if (policy == null) { throw new IllegalArgumentException("城策不能为空"); } City city = sim.requireCity(cityId); city.policy = policy; int outStrength = 0; for (Army army : sim.state.armies.values()) { if (army.homeCityId == city.id) { outStrength += army.strength; } } city.troops = SimRules.garrisonWithTribute( SimRules.garrisonForPopulation(city.population, policy), city.tributeDelta, outStrength); }
public boolean isSettleable(SandboxSim sim, int x, int z) { if (!sim.isSiteLegal(x, z)) { return false; } for (City existing : sim.state.cities.values()) { if (existing.x == x && existing.z == z) { return false; } } return true; }
}
