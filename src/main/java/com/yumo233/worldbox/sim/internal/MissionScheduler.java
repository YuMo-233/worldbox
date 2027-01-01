package com.yumo233.worldbox.sim.internal;

import com.yumo233.worldbox.sim.Army;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.ColonyOrderResult;
import com.yumo233.worldbox.sim.DevelopmentFocus;
import com.yumo233.worldbox.sim.Mission;
import com.yumo233.worldbox.sim.Mission.State;
import com.yumo233.worldbox.sim.Mission.Type;
import com.yumo233.worldbox.sim.SimStateRecord;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 在服务端主线程处理委托，按最新委托优先调度。 */
final class MissionScheduler {
    private final SandboxSim sim;
    private final Map<Integer, Mission> records = new LinkedHashMap<>();
    private int nextId = 1;
    private long revision;

    MissionScheduler(SandboxSim sim) {
        this.sim = sim;
    }

    Mission create(int polityId, Type type, int cityId, int x, int z, int threshold) {
        requirePolity(polityId);
        if (type == null) throw new IllegalArgumentException("请选择委托类型");
        if (type == Type.EXPANSION && cityId == 0) {
            if (!onBoard(x, z)) throw new IllegalArgumentException("开拓落点超出沙盘范围");
            ensureCapacity(polityId);
            return trackExpansion(polityId, sim.expansion.orderColony(polityId, x, z));
        }
        City city = requireCity(polityId, cityId);
        if (type != Type.GARRISON_FLOOR && !validTarget(x, z)) {
            throw new IllegalArgumentException("开拓落点超出沙盘范围");
        }
        if (type == Type.EXPANSION) {
            ensureCapacity(polityId);
            return trackExpansion(polityId, sim.expansion.orderMissionExpansion(city, x, z));
        }
        checkThreshold(type, threshold);
        ensureCapacity(polityId);
        Mission mission = insert(polityId, type, cityId, x, z, threshold, 0, State.ACTIVE, "委托已接受");
        if (type == Type.POPULATION_REVIEW) sim.setDevelopmentFocus(cityId, DevelopmentFocus.POPULATION);
        if (type == Type.GARRISON_FLOOR) refreshOtherFloors(mission, city);
        return refreshCity(mission, city);
    }

    Mission trackExpansion(int polityId, ColonyOrderResult expedition) {
        requirePolity(polityId);
        if (expedition == null) throw new IllegalArgumentException("缺少开拓派遣结果");
        if (!expedition.success()) throw new IllegalArgumentException(expedition.reason());
        Mission tracked = findExpedition(expedition.armyId());
        if (tracked != null && tracked.polityId() == polityId && tracked.cityId() == expedition.sourceCityId()) {
            return tracked;
        }
        Army army = sim.army(expedition.armyId());
        ColonyExpedition route = sim.state.colonyExpeditions.get(expedition.armyId());
        if (army == null || route == null || army.polityId != polityId || !army.settling
                || army.homeCityId != expedition.sourceCityId()) {
            throw new IllegalArgumentException("本国没有这支开拓队");
        }
        ensureCapacity(polityId);
        String report = destinationReport("开拓队已出发，目标", route.siteX, route.siteZ);
        Mission mission = insert(polityId, Type.EXPANSION, army.homeCityId, route.siteX, route.siteZ,
                0, army.id, State.EN_ROUTE, report);
        return refreshExpedition(mission);
    }

    Mission dispatch(int polityId, int id) {
        Mission mission = requireOpen(polityId, id);
        if (mission.type() != Type.POPULATION_REVIEW || mission.armyId() != 0
                || mission.state() != State.NEEDS_REVIEW) {
            throw new IllegalArgumentException("只有人口达标、等待复查的委托可以确认派出");
        }
        City city = requireCity(polityId, mission.cityId());
        if (city.population < mission.threshold()) {
            refreshCity(mission, city);
            throw new IllegalArgumentException("当前人口已低于派出门槛");
        }
        Mission launched = launch(mission, city);
        if (launched.armyId() == 0) throw new IllegalArgumentException(launched.report());
        return launched;
    }

    Mission pause(int polityId, int id) {
        Mission mission = requireOpen(polityId, id);
        if (mission.state() == State.PAUSED) return mission;
        ColonyExpedition expedition = sim.state.colonyExpeditions.get(mission.armyId());
        if (expedition != null && expedition.returning) throw new IllegalArgumentException("开拓队正在撤回");
        Mission paused = update(mission, State.PAUSED, "委托已暂停");
        Army army = sim.army(mission.armyId());
        if (army != null) army.marching = false;
        refreshOtherFloors(paused, sim.city(mission.cityId()));
        return paused;
    }

    Mission resume(int polityId, int id) {
        Mission mission = requireOpen(polityId, id);
        if (mission.state() != State.PAUSED) throw new IllegalArgumentException("委托当前没有暂停");
        if (mission.armyId() != 0) {
            Mission resumed = update(mission, State.EN_ROUTE,
                    destinationReport("开拓队继续前往", mission.x(), mission.z()));
            Mission refreshed = refreshExpedition(resumed);
            Army army = sim.army(mission.armyId());
            if (army != null) army.marching = refreshed.state() != State.NEEDS_REVIEW && !refreshed.state().terminal();
            return refreshed;
        }
        City city = requireCity(polityId, mission.cityId());
        Mission resumed = update(mission, State.ACTIVE, "委托已恢复");
        refreshOtherFloors(resumed, city);
        return refreshCity(resumed, city);
    }

    Mission cancel(int polityId, int id) {
        Mission mission = requireOpen(polityId, id);
        Mission cancelled = update(mission, State.CANCELLED, mission.armyId() == 0
                ? "委托已取消" : "委托已取消，开拓队撤回母城");
        if (mission.armyId() != 0) sim.expansion.withdrawMissionExpedition(mission.armyId());
        refreshOtherFloors(cancelled, sim.city(mission.cityId()));
        return cancelled;
    }

    Mission adjust(int polityId, int id, int threshold) {
        Mission mission = requireOpen(polityId, id);
        if (mission.type() == Type.EXPANSION || mission.armyId() != 0) {
            throw new IllegalArgumentException("开拓队已出发，无法调整派出门槛");
        }
        checkThreshold(mission.type(), threshold);
        if (mission.threshold() == threshold) return mission;
        City city = requireCity(polityId, mission.cityId());
        State state = mission.state() == State.PAUSED ? State.PAUSED : State.ACTIVE;
        Mission adjusted = replace(mission, state, mission.x(), mission.z(), threshold, 0,
                state == State.PAUSED ? "委托暂停中，门槛已调整为 " + threshold : "门槛已调整为 " + threshold);
        return state == State.PAUSED ? adjusted : refreshCity(adjusted, city);
    }

    void tick() {
        refresh();
        if (sim.ending() != null) return;
        List<Mission> newest = records.values().stream().sorted(Comparator.comparingInt(Mission::id).reversed()).toList();
        for (Mission mission : newest) {
            if (mission.type() != Type.AUTO_EXPANSION || mission.state() != State.ACTIVE || mission.armyId() != 0) continue;
            City city = sim.city(mission.cityId());
            if (city != null && city.polityId == mission.polityId() && city.population >= mission.threshold()) {
                launch(mission, city);
            }
        }
    }

    void refresh() {
        records.values().removeIf(mission -> sim.polity(mission.polityId()) == null);
        for (Mission mission : List.copyOf(records.values())) {
            if (mission.state().terminal()) continue;
            if (mission.armyId() != 0) {
                refreshExpedition(mission);
                continue;
            }
            City city = sim.city(mission.cityId());
            if (city == null || city.polityId != mission.polityId()) {
                update(mission, State.FAILED, "委托城市已失去");
            } else if (mission.state() != State.PAUSED && sim.ending() == null) {
                refreshCity(mission, city);
            }
        }
    }

    private Mission refreshCity(Mission mission, City city) {
        if (mission.type() == Type.GARRISON_FLOOR) {
            Mission effective = floorFor(city);
            if (effective != null && effective.id() != mission.id()) {
                return update(mission, State.ACTIVE, "本城采用更新的守军下限委托");
            }
            String report = city.troops >= mission.threshold() ? "守军下限 " + mission.threshold() + "，当前已满足"
                    : "当前驻军低于下限 " + mission.threshold() + "，暂不外派";
            return update(mission, State.ACTIVE, report);
        }
        if (city.population < mission.threshold()) {
            String reason = city.food < 0 ? "，城内已断粮，需先恢复供粮"
                    : city.food == 0 ? "，粮仓见底，需要余粮才能恢复人口增长"
                    : city.food / com.yumo233.worldbox.sim.SimRules.EXPAND_MIN_FOOD_DAYS <= city.population
                    ? "，余粮不足，人口暂时无法增长" : "";
            return update(mission, State.ACTIVE, "等待人口达到 " + mission.threshold() + reason);
        }
        if (mission.type() == Type.POPULATION_REVIEW) {
            if (mission.state() == State.NEEDS_REVIEW) return mission;
            return update(mission, State.NEEDS_REVIEW, "人口已达 " + mission.threshold() + "，可以复查并确认派出");
        }
        return mission;
    }

    private void refreshOtherFloors(Mission current, City city) {
        if (current.type() != Type.GARRISON_FLOOR || city == null || city.polityId != current.polityId()) return;
        for (Mission mission : List.copyOf(records.values())) {
            if (mission.id() != current.id() && mission.cityId() == city.id && mission.polityId() == city.polityId
                    && mission.type() == Type.GARRISON_FLOOR && mission.state() == State.ACTIVE) {
                refreshCity(mission, city);
            }
        }
    }

    private Mission launch(Mission mission, City city) {
        ColonyOrderResult outcome = sim.expansion.orderMissionExpansion(city, mission.x(), mission.z());
        if (!outcome.success()) return update(mission, mission.state(), "暂未派出：" + outcome.reason());
        Mission travelling = replace(mission, State.EN_ROUTE, outcome.x(), outcome.z(), mission.threshold(),
                outcome.armyId(), destinationReport("开拓队已出发，目标", outcome.x(), outcome.z()));
        return refreshExpedition(travelling);
    }

    void expeditionChanged(int armyId) {
        Mission mission = findExpedition(armyId);
        if (mission != null && !mission.state().terminal()) refreshExpedition(mission);
    }

    void expeditionLanded(int armyId, City city) {
        Mission mission = findExpedition(armyId);
        if (mission != null && !mission.state().terminal()) {
            update(mission, State.COMPLETED, destinationReport("已建立「" + city.name + "」", city.x, city.z));
        }
    }

    void expeditionFailed(int armyId, String reason) {
        Mission mission = findExpedition(armyId);
        if (mission != null && !mission.state().terminal()) update(mission, State.FAILED, reason);
    }

    private Mission refreshExpedition(Mission mission) {
        Army army = sim.army(mission.armyId());
        ColonyExpedition expedition = sim.state.colonyExpeditions.get(mission.armyId());
        City city = sim.city(mission.cityId());
        if (city == null || city.polityId != mission.polityId()) {
            return update(mission, State.FAILED, "开拓队失去母城，委托失败");
        }
        if (army == null || army.strength <= 0 || !army.settling || expedition == null) {
            return update(mission, State.FAILED, "开拓队已失去联络，未建立城市");
        }
        if (expedition.returning) return update(mission, State.EN_ROUTE, "开拓队正在撤回母城");
        if (mission.state() == State.PAUSED) return mission;
        if (expedition.waitMillis > 0) return update(mission, State.NEEDS_REVIEW, "开拓队停候，请改道或撤回");
        if (mission.x() != expedition.siteX || mission.z() != expedition.siteZ) {
            return replace(mission, State.REDIRECTED, expedition.siteX, expedition.siteZ, mission.threshold(),
                    mission.armyId(), destinationReport("开拓队已改道，新目标", expedition.siteX, expedition.siteZ));
        }
        if (mission.state() == State.NEEDS_REVIEW) return update(mission, State.EN_ROUTE,
                destinationReport("开拓队继续前往", mission.x(), mission.z()));
        return mission;
    }

    boolean expeditionPaused(int armyId) {
        Mission mission = findExpedition(armyId);
        return mission != null && mission.state() == State.PAUSED;
    }

    boolean managesExpansion(City city) {
        return records.values().stream().anyMatch(m -> m.cityId() == city.id && m.polityId() == city.polityId
                && !m.state().terminal() && m.armyId() == 0
                && (m.type() == Type.POPULATION_REVIEW || m.type() == Type.AUTO_EXPANSION));
    }

    int floor(City city) {
        Mission mission = floorFor(city);
        return mission == null ? 0 : mission.threshold();
    }

    int dispatchable(City city) {
        return Math.max(0, city.troops - floor(city));
    }

    private Mission floorFor(City city) {
        Mission latest = null;
        for (Mission mission : records.values()) {
            if (mission.type() == Type.GARRISON_FLOOR && mission.state() == State.ACTIVE
                    && mission.cityId() == city.id && mission.polityId() == city.polityId
                    && (latest == null || latest.id() < mission.id())) latest = mission;
        }
        return latest;
    }

    List<Mission> latest() {
        return records.values().stream().sorted(Comparator.comparingLong(Mission::revision).reversed()).toList();
    }

    List<Mission> forPolity(int polityId) {
        return latest().stream().filter(mission -> mission.polityId() == polityId).toList();
    }

    void removePolity(int polityId) {
        records.values().removeIf(mission -> mission.polityId() == polityId);
    }

    void reset() {
        records.clear();
        nextId = 1;
        revision = 0;
    }

    void restore(SimStateRecord saved) {
        for (Mission mission : saved.missions) {
            if (mission.id() > 0 && mission.id() < Integer.MAX_VALUE && mission.revision() > 0
                    && sim.polity(mission.polityId()) != null) records.putIfAbsent(mission.id(), mission);
        }
        int maxId = records.keySet().stream().mapToInt(Integer::intValue).max().orElse(0);
        long maxRevision = records.values().stream().mapToLong(Mission::revision).max().orElse(0);
        nextId = Math.max(saved.nextMissionId, maxId + 1);
        revision = Math.max(saved.missionRevision, maxRevision);
    }

    void save(SimStateRecord saved) {
        saved.missions = new ArrayList<>(records.values());
        saved.nextMissionId = nextId;
        saved.missionRevision = revision;
    }

    private Mission findExpedition(int armyId) {
        if (armyId == 0) return null;
        return records.values().stream().filter(mission -> mission.armyId() == armyId).findFirst().orElse(null);
    }

    private Mission requireOpen(int polityId, int id) {
        requirePolity(polityId);
        Mission mission = records.get(id);
        if (mission == null || mission.polityId() != polityId) throw new IllegalArgumentException("本国没有这条委托");
        if (mission.state().terminal()) throw new IllegalArgumentException("委托已经结束");
        return mission;
    }

    private void requirePolity(int polityId) {
        if (sim.ending() != null) throw new IllegalArgumentException("本局已经结束");
        if (sim.polity(polityId) == null || sim.state.pendingEliminations.containsKey(polityId)) {
            throw new IllegalArgumentException("本国不存在或已失去领地");
        }
    }

    private City requireCity(int polityId, int cityId) {
        City city = sim.city(cityId);
        if (city == null || city.polityId != polityId) throw new IllegalArgumentException("请选择本国城市");
        return city;
    }

    private boolean validTarget(int x, int z) {
        return x == -1 && z == -1 || x == sim.size() && z == 0 || onBoard(x, z);
    }

    private boolean onBoard(int x, int z) {
        return x >= 0 && z >= 0 && x < sim.size() && z < sim.size();
    }

    private static void checkThreshold(Type type, int threshold) {
        if (type == Type.GARRISON_FLOOR ? threshold < 0 : threshold <= 0) {
            throw new IllegalArgumentException(type == Type.GARRISON_FLOOR ? "守军下限不能为负数" : "人口门槛必须大于零");
        }
    }

    private void ensureCapacity(int polityId) {
        String blocked = capacityBlocked(polityId);
        if (blocked != null) throw new IllegalArgumentException(blocked);
    }

    String capacityBlocked(int polityId) {
        List<Mission> current = forPolity(polityId);
        return nextId == Integer.MAX_VALUE || current.size() >= Mission.MAX_PER_POLITY
                && current.stream().noneMatch(m -> m.state().terminal())
                ? "委托已达上限，请先结束一条委托" : null;
    }

    private Mission insert(int polityId, Type type, int cityId, int x, int z, int threshold, int armyId,
                           State state, String report) {
        List<Mission> current = forPolity(polityId);
        if (current.size() >= Mission.MAX_PER_POLITY) {
            current.reversed().stream().filter(m -> m.state().terminal()).findFirst()
                    .ifPresent(m -> records.remove(m.id()));
        }
        Mission mission = new Mission(nextId++, polityId, type, state, cityId, x, z, threshold, armyId, ++revision, report);
        records.put(mission.id(), mission);
        return mission;
    }

    private Mission update(Mission mission, State state, String report) {
        return replace(mission, state, mission.x(), mission.z(), mission.threshold(), mission.armyId(), report);
    }

    private Mission replace(Mission mission, State state, int x, int z, int threshold, int armyId, String report) {
        if (mission.state() == state && mission.x() == x && mission.z() == z && mission.threshold() == threshold
                && mission.armyId() == armyId && mission.report().equals(report)) return mission;
        Mission changed = new Mission(mission.id(), mission.polityId(), mission.type(), state, mission.cityId(),
                x, z, threshold, armyId, ++revision, report);
        records.put(changed.id(), changed);
        return changed;
    }

    private static String destinationReport(String message, int x, int z) {
        return message + "（" + x + "，" + z + "）";
    }
}
