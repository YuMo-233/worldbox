package com.yumo233.worldbox.sim.internal;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import com.yumo233.worldbox.sim.Army;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.Polity;
import com.yumo233.worldbox.sim.SimAchievement;
import com.yumo233.worldbox.sim.SimEnding;
import com.yumo233.worldbox.sim.SimEvent;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.SimView;
import com.yumo233.worldbox.sim.Stance;

/**
 * {@link SandboxSim#snapshot()} 的产物：把所有集合深拷贝一份，之后主线程怎么改都不影响它。
 * 它本身不参与 tick，只实现 {@link SimView}。
 */
final class SimSnapshot implements SimView {

    private final long day;
    private final int size;
    private final int speed;
    private final Map<Integer, City> cities = new LinkedHashMap<>();
    private final Map<Integer, Army> armies = new LinkedHashMap<>();
    private final Map<Integer, Polity> polities = new LinkedHashMap<>();
    private final Map<Long, Stance> stances = new LinkedHashMap<>();
    private final long nextTickInMillis;
    private final int settleMinDistance;
    /** 最近事件（正序，最多 {@link EventLog#MAX_EVENTS} 条）。 */
    private final List<SimEvent> events;
    /** 历史事件总条数，网络层拿它算每条事件的序号。 */
    private final long eventsAdded;
    /** 王国 id → 同盟等级（0 = 没入盟）。 */
    private final Map<Integer, Integer> allianceLevels = new LinkedHashMap<>();
    /** 王国 id → 联盟 id（0 = 没入盟）。v10 带上，客户端拿它查联盟真色。 */
    private final Map<Integer, Integer> allianceIds = new LinkedHashMap<>();
    /** 联盟取色表（v10）：盟 id → 服务端结盟时定下的颜色。 */
    private final List<SimView.AllianceColor> alliances;
    /** 军队每天走几格。 */
    private final int marchSpeed;
    /** 这一局的终局（item 302）：{@code null} = 还没打完。 */
    private final SimEnding ending;
    /** 5 条成就的解锁状态，顺序固定见 {@link SimAchievement#IDS}。 */
    private final List<SimAchievement> achievements;

    SimSnapshot(SandboxSim sim) {
        this.day = sim.state.day;
        this.size = sim.config.size();
        this.speed = sim.state.speed;
        this.marchSpeed = sim.state.marchSpeed;
        this.nextTickInMillis = sim.nextTickInMillis();
        this.settleMinDistance = sim.state.settleMinDistance;
        for (Map.Entry<Integer, City> e : sim.state.cities.entrySet()) {
            this.cities.put(e.getKey(), new City(e.getValue()));
        }
        for (Map.Entry<Integer, Army> e : sim.state.armies.entrySet()) {
            this.armies.put(e.getKey(), new Army(e.getValue()));
        }
        for (Map.Entry<Integer, Polity> e : sim.state.polities.entrySet()) {
            this.polities.put(e.getKey(), new Polity(e.getValue()));
            this.allianceLevels.put(e.getKey(), sim.state.diplomacy.allianceLevel(e.getKey()));
            this.allianceIds.put(e.getKey(), sim.allianceId(e.getKey()));
        }
        this.stances.putAll(sim.state.stances);
        this.events = sim.state.events.recent(EventLog.MAX_EVENTS);
        this.eventsAdded = sim.state.events.addedCount();
        this.alliances = List.copyOf(sim.alliances());
        // item 302：终局与成就也冻结一份（SimEnding 内部列表已不可变，直接引用不会串）
        this.ending = sim.state.ending;
        this.achievements = List.copyOf(sim.achievements());
    }

    @Override
    public long day() {
        return day;
    }

    @Override
    public int size() {
        return size;
    }

    @Override
    public int speed() {
        return speed;
    }

    @Override
    public Collection<City> cities() {
        return Collections.unmodifiableCollection(cities.values());
    }

    @Override
    public Collection<Army> armies() {
        return Collections.unmodifiableCollection(armies.values());
    }

    @Override
    public Collection<Polity> polities() {
        return Collections.unmodifiableCollection(polities.values());
    }

    @Override
    public City city(int cityId) {
        return cities.get(cityId);
    }

    @Override
    public Army army(int armyId) {
        return armies.get(armyId);
    }

    @Override
    public Polity polity(int polityId) {
        return polities.get(polityId);
    }

    @Override
    public Stance stance(int polityA, int polityB) {
        if (polityA == polityB) {
            return Stance.ALLIANCE;
        }
        Stance s = stances.get(SimRules.stanceKey(polityA, polityB));
        return s == null ? Stance.PEACE : s;
    }

    @Override
    public List<War> wars() {
        return SandboxSim.warsOf(stances);
    }

    @Override
    public int territoryRadius(int cityId) {
        City city = cities.get(cityId);
        return city == null ? 0 : city.territoryRadius();
    }

    @Override
    public long nextTickInMillis() {
        return nextTickInMillis;
    }

    @Override
    public SimView snapshot() {
        return this; // 已经是一份独立拷贝了
    }

    @Override
    public List<SimEvent> recentEvents(int n) {
        if (n <= 0 || events.isEmpty()) {
            return List.of();
        }
        int from = Math.max(0, events.size() - n);
        return List.copyOf(events.subList(from, events.size()));
    }

    @Override
    public long eventCount() {
        return eventsAdded;
    }

    @Override
    public int allianceLevel(int polityId) {
        Integer level = allianceLevels.get(polityId);
        return level == null ? 0 : level;
    }

    @Override
    public int allianceId(int polityId) {
        Integer id = allianceIds.get(polityId);
        return id == null ? 0 : id;
    }

    @Override
    public List<AllianceColor> alliances() {
        return alliances;
    }

    @Override
    public int marchSpeed() {
        return marchSpeed;
    }

    @Override
    public SimEnding ending() {
        return ending;
    }

    @Override
    public List<SimAchievement> achievements() {
        return achievements;
    }

    /** 快照自己的新城间距，测试与调试面板用。 */
    public int settleMinDistance() {
        return settleMinDistance;
    }
}
