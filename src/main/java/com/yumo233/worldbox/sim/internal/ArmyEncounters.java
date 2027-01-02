package com.yumo233.worldbox.sim.internal;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import com.yumo233.worldbox.sim.Army;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.Stance;

/** 同步行军时按起点、连线中点和落点接敌。目标城守军优先拦截来攻的部队。 */
final class ArmyEncounters {
    private final ArmyService service;
    private final Map<Integer, List<Integer>> opponents = new HashMap<>();
    private final Set<Army> fought = new HashSet<>();
    private Map<Position, Map<Integer, Bucket>> positions = Map.of();

    ArmyEncounters(ArmyService service, SimState state) {
        this.service = service;
        for (var entry : state.stances.entrySet()) {
            if (entry.getValue() == Stance.WAR) {
                int first = DiplomacyOffice.lowIdOf(entry.getKey());
                int second = DiplomacyOffice.highIdOf(entry.getKey());
                this.opponents.computeIfAbsent(first, ignored -> new ArrayList<>()).add(second);
                this.opponents.computeIfAbsent(second, ignored -> new ArrayList<>()).add(first);
            }
        }
    }

    boolean fought(Army army) {
        return this.fought.contains(army) || service.fronts.engaged(army.id);
    }

    void resolve(List<Step> steps, Phase phase) {
        if (phase == Phase.MIDPOINT && this.opponents.isEmpty()) {
            return;
        }
        this.positions = new HashMap<>();
        for (Step step : steps) {
            Army army = step.army();
            if (army.strength > 0 && (phase != Phase.MIDPOINT || this.opponents.containsKey(army.polityId))) {
                this.positions.computeIfAbsent(phase.position(step), ignored -> new HashMap<>())
                        .computeIfAbsent(army.polityId, ignored -> new Bucket()).steps.add(step);
            }
        }
        if (phase != Phase.MIDPOINT) {
            interceptAssaults(steps, phase);
        }
        if (this.opponents.isEmpty()) {
            return;
        }
        for (Step step : steps) {
            Army army = step.army();
            if ((step.target() == null && !army.settling && army.fieldOrder == null) || !available(army)) {
                continue;
            }
            Position position = phase.position(step);
            Step enemy = findEnemy(army, this.positions.get(position));
            if (enemy == null) {
                continue;
            }
            // 未推进的一方守阵，两边同时推进则按遍历的军号决定攻守。
            if (!step.moves() && enemy.moves()) {
                engage(enemy, step, position);
            } else {
                engage(step, enemy, position);
            }
        }
    }

    private void interceptAssaults(List<Step> steps, Phase phase) {
        for (Step step : steps) {
            City city = step.target();
            Army army = step.army();
            if (city == null || army.reinforcing || army.polityId == city.polityId || !available(army)) {
                continue;
            }
            Position position = phase.position(step);
            if (!position.equals(Position.tile(city.x, city.z))) {
                continue;
            }
            // 合法攻城军令可能来自和平期，到达城址时先与城主在场的部队交手。
            Bucket guards = guardsAt(city);
            Step guard = guards == null ? null : guards.firstAvailable();
            if (guard != null) {
                engage(step, guard, position);
            }
        }
    }

    private void engage(Step attacker, Step defender, Position position) {
        this.fought.add(attacker.army());
        this.fought.add(defender.army());
        this.service.resolveFieldBattle(attacker.army(), defender.army(), position.x(), position.z());
    }

    /** 驻城部队即使今日已打过，也能挡住第二支来军，直至被打退。 */
    boolean screens(Army attacker, City city) {
        if (attacker.polityId == city.polityId) {
            return false;
        }
        Bucket defenders = guardsAt(city);
        return defenders != null && defenders.hasSurvivor();
    }

    private Bucket guardsAt(City city) {
        var atCity = this.positions.get(Position.tile(city.x, city.z));
        return atCity == null ? null : atCity.get(city.polityId);
    }

    private boolean available(Army army) {
        return army.strength > 0 && !fought(army);
    }

    private Step findEnemy(Army army, Map<Integer, Bucket> atPosition) {
        if (atPosition == null || atPosition.size() < 2) {
            return null;
        }
        Step best = null;
        for (int enemyId : this.opponents.getOrDefault(army.polityId, List.of())) {
            var enemies = atPosition.get(enemyId);
            if (enemies == null || !this.service.canFightInField(army.polityId, enemyId)) {
                continue;
            }
            Step candidate = enemies.firstAvailable();
            if (candidate != null && (best == null || candidate.army().id < best.army().id)) {
                best = candidate;
            }
        }
        return best;
    }

    private final class Bucket {
        final List<Step> steps = new ArrayList<>();
        private int next;
        private int survivor;

        boolean hasSurvivor() {
            while (this.survivor < this.steps.size() && this.steps.get(this.survivor).army().strength <= 0) {
                this.survivor++;
            }
            return this.survivor < this.steps.size();
        }

        Step firstAvailable() {
            // 跳过已经交战的军队，列表仍留给本步攻城前核对护城队。
            while (this.next < this.steps.size()) {
                Step step = this.steps.get(this.next);
                if (available(step.army())) {
                    return step;
                }
                this.next++;
            }
            return null;
        }
    }

    record Step(Army army, City target, int fromX, int fromZ, int toX, int toZ) {
        Step(Army army, City target) {
            this(army, target, army.x, army.z,
                    target == null ? army.x : army.x + Integer.compare(target.x, army.x),
                    target == null ? army.z : army.z + Integer.compare(target.z, army.z));
        }

        boolean moves() {
            return this.fromX != this.toX || this.fromZ != this.toZ;
        }
    }

    enum Phase {
        START, MIDPOINT, END;

        Position position(Step step) {
            return switch (this) {
                case START -> Position.tile(step.fromX(), step.fromZ());
                case MIDPOINT -> new Position((long) step.fromX() + step.toX(), (long) step.fromZ() + step.toZ());
                case END -> Position.tile(step.army().x, step.army().z);
            };
        }
    }

    // 两倍坐标保留半格，互换格子和交叉斜走都会落到同一个中点。
    private record Position(long twiceX, long twiceZ) {
        static Position tile(int x, int z) {
            return new Position(2L * x, 2L * z);
        }

        int x() {
            return (int) Math.floorDiv(this.twiceX, 2L);
        }

        int z() {
            return (int) Math.floorDiv(this.twiceZ, 2L);
        }
    }
}
