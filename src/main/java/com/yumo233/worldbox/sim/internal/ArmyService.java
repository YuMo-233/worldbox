package com.yumo233.worldbox.sim.internal;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Random;
import java.util.Set;
import com.yumo233.worldbox.sim.Alliance;
import com.yumo233.worldbox.sim.AllianceBonuses;
import com.yumo233.worldbox.sim.Army;
import com.yumo233.worldbox.sim.SimStateRecord.Engagement;
import com.yumo233.worldbox.sim.AttackOrderResult;
import com.yumo233.worldbox.sim.Battle;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.DevelopmentFocus;
import com.yumo233.worldbox.sim.PhysicalTownProduction;
import com.yumo233.worldbox.sim.Polity;
import com.yumo233.worldbox.sim.SimEvent;
import com.yumo233.worldbox.sim.SimEventKind;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.Stance;

/**
 * 军队结算（ADR 0028 S6）：行军、遭遇、战斗结算、攻城与伤亡结算。
 */
final class ArmyService {

    private final SandboxSim sim;
    private final SimState state;
    private final SimConfig config;
    final FieldExpeditions field;
    final FrontBattle fronts;

    ArmyService(SandboxSim sim) {
        this.sim = sim;
        this.state = sim.state;
        this.config = sim.config;
        this.field = new FieldExpeditions(sim);
        this.fronts = new FrontBattle(sim);
    }

    void updateArmies() {
        if (this.state.armies.isEmpty()) {
            return;
        }
        this.state.armies.values().removeIf(this::removeDefeatedArmy);
        pruneArmyOrders();
        if (this.state.armies.values().stream().noneMatch(army -> army.targetCityId != 0 || army.settling
                || army.fieldOrder != null)) {
            return;
        }
        List<Army> armies = new ArrayList<>(this.state.armies.values());
        armies.sort(Comparator.comparingInt(army -> army.id));
        ArmyEncounters encounters = new ArmyEncounters(this, this.state);
        for (int step = 0; step < this.state.marchSpeed; step++) {
            List<ArmyEncounters.Step> moves = new ArrayList<>(armies.size());
            boolean hasOrder = false;
            for (Army army : armies) {
                if (army.strength > 0) {
                    if (army.fieldOrder != null) {
                        SiteSelector.Point next = encounters.fought(army) ? null : field.nextStep(army);
                        hasOrder |= next != null || step == 0;
                        moves.add(next == null ? new ArmyEncounters.Step(army, null)
                                : new ArmyEncounters.Step(army, null, army.x, army.z, next.x(), next.z()));
                        continue;
                    }
                    if (army.settling && !encounters.fought(army)) {
                        SiteSelector.Point next = this.sim.expansion.nextColonyStep(army);
                        if (army.settling) {
                            hasOrder = true;
                            moves.add(next == null ? new ArmyEncounters.Step(army, null)
                                    : new ArmyEncounters.Step(army, null, army.x, army.z, next.x(), next.z()));
                            continue;
                        }
                    }
                    City target = targetFor(army);
                    if (encounters.fought(army)) {
                        target = null;
                    }
                    hasOrder |= target != null;
                    moves.add(new ArmyEncounters.Step(army, target));
                }
            }
            if (!hasOrder) {
                break;
            }
            if (step == 0) {
                encounters.resolve(moves, ArmyEncounters.Phase.START);
            }
            encounters.resolve(moves, ArmyEncounters.Phase.MIDPOINT);
            for (var move : moves) {
                Army army = move.army();
                if (move.moves() && !encounters.fought(army)) {
                    army.x = move.toX();
                    army.z = move.toZ();
                    army.marching = true;
                    if (army.settling) {
                        this.sim.expansion.movedColony(army);
                    }
                }
            }
            encounters.resolve(moves, ArmyEncounters.Phase.END);
            for (var move : moves) {
                Army army = move.army();
                if (army.strength <= 0) {
                    continue;
                }
                if (army.fieldOrder != null) {
                    if (!encounters.fought(army)) {
                        field.arrive(army);
                    }
                    continue;
                }
                if (army.settling && !encounters.fought(army)) {
                    this.sim.expansion.settleColonyArrival(army);
                    continue;
                }
                if (move.target() == null) {
                    continue;
                }
                City target = targetFor(army);
                if (target != null && army.x == target.x && army.z == target.z) {
                    if (army.reinforcing) {
                        // 援军到城即驻防，即使在抵达时交过战。
                        hold(army);
                    } else if (!encounters.fought(army) && !encounters.screens(army, target)) {
                        army.marching = false;
                        resolveBattle(army, target);
                    }
                }
            }
        }
        this.state.armies.values().removeIf(this::removeDefeatedArmy);
        pruneArmyOrders();
        // 当日战后停战或易主也要立即反映在存档和指挥读回里。
        this.state.armies.values().forEach(this::targetFor);
    }

    private boolean removeDefeatedArmy(Army army) {
        if (army.strength > 0) {
            return false;
        }
        field.lost(army);
        recordColonyLoss(army, "护卫战败");
        return true;
    }

    private City targetFor(Army army) {
        if (army.targetCityId == 0) {
            return null;
        }
        City target = this.state.cities.get(army.targetCityId);
        Integer enemy = this.state.orderedEnemyByArmy.get(army.id);
        if (target != null && sim.relocating(target.id)) {
            this.state.orderedEnemyByArmy.remove(army.id);
            hold(army);
            return null;
        }
        if (enemy != null && (target == null || target.polityId != enemy
                || this.sim.stance(army.polityId, enemy) != Stance.WAR
                || attackBlocked(army.polityId, enemy) != null)) {
            this.state.orderedEnemyByArmy.remove(army.id);
            hold(army);
            return null;
        }
        if (target != null && (army.reinforcing ? target.polityId == army.polityId
                : army.polityId == target.polityId || contactAllowed(army.polityId, target.polityId))) {
            return target;
        }
        hold(army);
        return null;
    }

    private static void hold(Army army) {
        army.targetCityId = 0;
        army.marching = false;
        army.reinforcing = false;
    }

    boolean canFightInField(int first, int second) {
        return this.sim.stance(first, second) == Stance.WAR && !blocksAttack(first, second);
    }

    boolean contactAllowed(int from, int to) {
        if (canFightInField(from, to)) return true;
        // 只有旧的无主场景允许和平接触，正式对局和玩家国都需已生效的战争。
        return !sim.usesPhysicalFood() && !sim.isPlayerPolity(from) && !sim.isPlayerPolity(to)
                && !blocksAttack(from, to) && sim.stance(from, to) == Stance.PEACE;
    }

    private boolean blocksAttack(int from, int to) {
        if (from == to) {
            return false; // 老军令遇到已被友军占下的城，仍按既有规则并入。
        }
        if (this.state.pendingEliminations.containsKey(from) || this.state.pendingEliminations.containsKey(to)) {
            return true;
        }
        Stance stance = this.sim.stance(from, to);
        if (stance == Stance.TRUCE || stance == Stance.ALLIANCE || stance == Stance.VASSAL
                || this.sim.isInTruce(from, to)) {
            return true;
        }
        Alliance alliance = this.state.diplomacy.allianceOf(from);
        return alliance != null && alliance == this.state.diplomacy.allianceOf(to);
    }

    /**
     * Item 373：急报窗口内、被点名的城城防打折；其余情况一律 1.0 ——
     * 结果与没接急报时逐位一致（同 seed 同天同格可复现）。
     */
    private double strategicAlertFactor(City target, Army army) {
        if (this.state.alertCityId == target.id && this.state.day <= this.state.alertUntilDay
                && this.state.playerPolityId != 0 && army.polityId == this.state.playerPolityId) {
            return SimRules.STRATEGIC_ALERT_DEFENSE_FACTOR;
        }
        return 1.0d;
    }

    /**
     * 一场战斗的结算。攻方是行军部队，守方是城内驻军，隘口提供守备加成。
     * 扰动取自 {@code new Random(SimRules.mix(seed, day, x, z))}，同一天同一格结果固定。
     *
     * <p><b>联盟等级加成（外交第二批）</b>：3 级护甲乘守方 {@code defense}、4 级伤害乘攻方
     * {@code attack}、5 级单位等级按 {@link SimRules#ALLIANCE_UNIT_LEVEL_STRENGTH_BONUS} 折算攻守双方战力；
     * 攻守各按自己所在联盟的等级取，不在任何联盟里走 {@link AllianceBonuses#NONE}（乘 1.0）。
     * 顺序固定为「先算 jitter，再乘联盟加成」，jitter 是 ±{@link SimRules#COMBAT_JITTER} 随机补正，
     * 乘在加成之上不影响同 seed 同天同格的可复现性。</p>
     */
    void resolveBattle(Army army, City target) {
        if (sim.relocating(target.id)) return;
        if (fronts.besieged(target.id) || fronts.engaged(army.id)) return;
        int attackerPolity = army.polityId;
        int defenderPolity = target.polityId;
        if (attackerPolity == defenderPolity) {
            // 城已经是自己的了（战役途中被友军拿下）：军队并入守军，解散
            target.troops += army.strength;
            army.strength = 0;
            return;
        }

        if (fronts.begin(army, null, target, target.x, target.z)) return;
        finishSiege(army, target, 0, 0);
    }

    private void finishSiege(Army army, City target, int priorAttackerLosses, int priorDefenderLosses) {
        int attackerPolity = army.polityId;
        int defenderPolity = target.polityId;
        // 攻守各取自己所在联盟的等级加成；没联盟就是 NONE（乘 1.0，结果与接线前一位不差）
        AllianceBonuses attackerBonuses = allianceBonusesOf(attackerPolity);
        AllianceBonuses defenderBonuses = allianceBonusesOf(defenderPolity);

        Random rng = new Random(SimRules.mix(config.seed(), this.state.day, target.x, target.z));

        double attackJitter = jitter(rng);
        double defendJitter = jitter(rng);

        // 顺序固定：先算随机补正，再乘联盟加成。无联盟加成时对应乘数为 1.0。
        double attack = army.strength * attackJitter * attackerBonuses.attackMultiplier();
        double defense = target.troops * defendJitter * defenderBonuses.defenseMultiplier()
                * SimRules.defenseMultiplier(target.policy)
                * strategicAlertFactor(target, army)
                * (target.pass ? 1.0d + SimRules.PASS_DEFENSE_BONUS : 1.0d);

        Losses losses = casualties(army.strength, target.troops, attack, defense);
        int initialAttack = FrontBattle.addCount(army.strength, priorAttackerLosses);
        int initialDefense = FrontBattle.addCount(target.troops, priorDefenderLosses);
        damageSiege(army, target, losses.attacker(), losses.defender());
        closeSiege(army, target, initialAttack, initialDefense, losses.plus(priorAttackerLosses, priorDefenderLosses));
    }

    private void damageSiege(Army army, City target, int attackerLosses, int defenderLosses) {
        int popBefore = target.population;
        int tierBefore = target.tier;
        // 名册按扣损前的驻军人数识别守军，每个具名阵亡者只扣一次人口。
        this.sim.roster.removeGarrisonCasualties(target, defenderLosses);
        army.strength -= attackerLosses;
        target.troops -= defenderLosses;

        // 攻方记在仍归本国的出发城，守方在城池易主前记在被攻城。
        addArmyLosses(army, attackerLosses);
        this.sim.addManpowerDebt(target.id, defenderLosses);

        if (target.population != popBefore) {
            target.tier = SimRules.tierForPopulation(target.population);
            if (target.tier != tierBefore) {
                this.state.growthQueue.add(new CityGrowth(target.id, popBefore, target.population,
                        tierBefore, target.tier));
            }
        }
    }

    private void closeSiege(Army army, City target, int initialAttack, int initialDefense, Losses losses) {
        int attackerPolity = army.polityId;
        int defenderPolity = target.polityId;
        boolean captured = target.troops <= 0 && army.strength > 0;
        if (captured) {
            captureCity(target, army);
            this.sim.emit(SimEventKind.CITY_CAPTURED, attackerPolity, defenderPolity, target.x, target.z,
                    SimEvent.KEY_CITY_CAPTURED,
                    target.name, this.sim.polityName(attackerPolity), this.sim.polityName(defenderPolity));
        }
        reportSiege(attackerPolity, defenderPolity, target.x, target.z, army.id, losses, captured);

        // item 310：一场仗打完不自动停战 —— 战争按「征服 / 守方投降 / 攻方打不动 / 僵持」多回合推进
        this.sim.settleBattleWar(attackerPolity, defenderPolity, captured,
                losses.attacker(), losses.defender(),
                initialAttack, initialDefense);
    }

    private void reportSiege(int attacker, int defender, int x, int z, int armyId, Losses losses, boolean captured) {
        recordBattle(new Battle(attacker, defender, x, z, losses.attacker(), losses.defender(), captured));
        this.sim.emit(SimEventKind.BATTLE, attacker, defender, x, z,
                SimEvent.KEY_BATTLE, losses.attacker(), losses.defender(), captured ? "1" : "0", armyId);
    }

    void resolveFieldBattle(Army attacker, Army defender, int x, int z) {
        if (fronts.begin(attacker, defender, null, x, z)) return;
        finishField(attacker, defender, x, z, 0, 0);
    }

    private void finishField(Army attacker, Army defender, int x, int z, int priorAttackerLosses, int priorDefenderLosses) {
        Random rng = new Random(SimRules.mix(this.config.seed(), this.state.day, x, z));
        double attack = attacker.strength * jitter(rng) * allianceBonusesOf(attacker.polityId).attackMultiplier();
        double defense = defender.strength * jitter(rng) * allianceBonusesOf(defender.polityId).defenseMultiplier();
        Losses losses = casualties(attacker.strength, defender.strength, attack, defense);
        attacker.strength -= losses.attacker();
        defender.strength -= losses.defender();
        addArmyLosses(attacker, losses.attacker());
        addArmyLosses(defender, losses.defender());
        closeField(attacker, defender, x, z, losses.plus(priorAttackerLosses, priorDefenderLosses));
    }

    private void closeField(Army attacker, Army defender, int x, int z, Losses losses) {
        Army defeated = attacker.strength <= 0 ? attacker : defender.strength <= 0 ? defender : null;
        String report = defeated == null ? null : recordColonyLoss(defeated, "护卫战败");
        reportField(attacker.polityId, defender.polityId, x, z, attacker.id, defender.id, losses, report);
    }

    private void reportField(int attacker, int defender, int x, int z, int armyId, int enemyId, Losses losses, String report) {
        recordBattle(new Battle(attacker, defender, x, z, losses.attacker(), losses.defender(), false));
        if (report != null) {
            this.sim.emitChronicleEvent(SimEventKind.BATTLE, attacker, defender, x, z,
                    SimEvent.KEY_FIELD_BATTLE, report, losses.attacker(), losses.defender(), armyId, enemyId);
        } else {
            this.sim.emit(SimEventKind.BATTLE, attacker, defender, x, z,
                    SimEvent.KEY_FIELD_BATTLE, losses.attacker(), losses.defender(), armyId, enemyId);
        }
    }

    void applyContact(Engagement e, int lostA, int lostB, int totalA, int totalB, boolean ended) {
        Army a = sim.army(e.army());
        if (e.city() > 0) {
            City target = sim.city(e.city());
            int initialAttack = FrontBattle.addCount(a.strength, totalA - lostA);
            int initialDefense = FrontBattle.addCount(target.troops, totalB - lostB);
            damageSiege(a, target, lostA, lostB);
            if (ended) closeSiege(a, target, initialAttack, initialDefense, new Losses(totalA, totalB));
        } else {
            Army b = sim.army(e.enemy());
            a.strength -= lostA;
            b.strength -= lostB;
            addArmyLosses(a, lostA);
            addArmyLosses(b, lostB);
            if (ended) closeField(a, b, e.x(), e.z(), new Losses(totalA, totalB));
        }
        if (ended) finishContact();
    }

    void resolveRemainder(Engagement e, int lostA, int lostB) {
        Army army = sim.army(e.army());
        if (e.city() > 0) finishSiege(army, sim.city(e.city()), lostA, lostB);
        else finishField(army, sim.army(e.enemy()), e.x(), e.z(), lostA, lostB);
        finishContact();
    }

    void breakContact(Engagement e, int attackerPolity, int lostA, int lostB, boolean stalled) {
        if (lostA > 0 || lostB > 0) {
            var losses = new Losses(lostA, lostB);
            if (e.city() > 0) reportSiege(attackerPolity, e.owner(), e.x(), e.z(), e.army(), losses, false);
            else reportField(attackerPolity, e.owner(), e.x(), e.z(), e.army(), e.enemy(), losses, null);
        }
        if (stalled) {
            for (int id : new int[]{e.army(), e.enemy()}) {
                Army unit = sim.army(id);
                if (unit == null) continue;
                if (unit.fieldOrder != null) {
                    try {
                        field.recall(unit.polityId, id);
                        continue;
                    } catch (IllegalArgumentException unavailable) {
                        unit.marching = false;
                        sim.frontierNotice(unit.polityId, unavailable.getMessage());
                        continue;
                    }
                }
                if (unit.settling) { sim.expansion.recall(unit.polityId, id); continue; }
                hold(unit);
                state.orderedEnemyByArmy.remove(id);
                sim.frontierNotice(unit.polityId, "第 " + id + " 军无法接敌，已原地待命。");
            }
        }
    }

    private void finishContact() {
        state.armies.values().removeIf(this::removeDefeatedArmy);
        pruneArmyOrders();
        sim.flushEliminations();
        sim.recomputePolityTroops();
    }

    private void addArmyLosses(Army army, int losses) {
        City home = this.state.cities.get(army.homeCityId);
        if (home != null && home.polityId == army.polityId) {
            this.sim.addManpowerDebt(home.id, losses);
        }
    }

    private static double jitter(Random rng) {
        return 1.0d + (rng.nextDouble() * 2.0d - 1.0d) * SimRules.COMBAT_JITTER;
    }

    private static Losses casualties(int attackers, int defenders, double attack, double defense) {
        if (attack >= defense) {
            double share = attack + defense <= 0.0d ? 1.0d : defense / (attack + defense);
            int losses = SandboxSim.clamp((int) Math.round(attackers * share * 0.5d), 0, attackers);
            return new Losses(losses, defenders);
        }
        double share = attack + defense <= 0.0d ? 0.0d : attack / (attack + defense);
        int losses = SandboxSim.clamp((int) Math.round(defenders * share * 0.5d), 0, defenders);
        return new Losses(attackers, losses);
    }

    private record Losses(int attacker, int defender) {
        Losses plus(int priorAttackerLosses, int priorDefenderLosses) {
            return new Losses(FrontBattle.addCount(attacker, priorAttackerLosses),
                    FrontBattle.addCount(defender, priorDefenderLosses));
        }
    }

    private void recordBattle(Battle battle) {
        this.state.battleQueue.add(battle);
        // 历史只留最近若干场，调试指令抄日志用；不影响队列语义
        this.state.battleTotal++;
        if (this.state.battleHistory.size() >= SandboxSim.BATTLE_HISTORY_LIMIT) {
            this.state.battleHistory.remove(0);
        }
        this.state.battleHistory.add(battle);
    }

    /**
     * 取某王国所在联盟的等级加成；不在任何联盟里返回 {@link AllianceBonuses#NONE}。
     *
     * <p>只认「联盟成员」这一条路：没联盟的王国 {@code allianceOf} 返回 {@code null}，
     * 这里直接落到 {@code NONE}，绝不 NPE。联盟等级升级后下一场战斗立刻生效（不缓存）。</p>
     */
    AllianceBonuses allianceBonusesOf(int polityId) {
        Alliance alliance = this.state.diplomacy.allianceOf(polityId);
        return alliance == null ? AllianceBonuses.NONE : alliance.allianceBonuses();
    }

    /** 城池易主：改归属、搬 cityIds、必要时换首都，攻方余兵并入守军，军队解散。 */
    void captureCity(City city, Army army) {
        if (sim.relocating(city.id)) return;
        int oldPolity = city.polityId;
        int newPolity = army.polityId;

        boolean capitalFell = false;
        Polity oldOwner = this.state.polities.get(oldPolity);
        if (oldOwner != null) {
            oldOwner.cityIds.remove(city.id);
            if (oldOwner.capitalCityId == city.id) {
                capitalFell = true;
                oldOwner.capitalCityId = oldOwner.cityIds.isEmpty()
                        ? 0 : oldOwner.cityIds.iterator().next();
            }
            // item 99：最后一个城也没了 → 登记灭国，出了战斗遍历再统一收拾
            if (oldOwner.cityIds.isEmpty()) {
                this.state.pendingEliminations.put(oldPolity, new int[]{newPolity, city.x, city.z});
            }
        }

        city.polityId = newPolity;
        if (sim.usesPhysicalFood()) sim.civic().transferCity(city, oldPolity);
        city.developmentFocus = DevelopmentFocus.BALANCED;
        city.troops = army.strength;
        Polity newOwner = this.state.polities.get(newPolity);
        if (newOwner != null) {
            newOwner.cityIds.add(city.id);
            if (newOwner.capitalCityId == 0) {
                newOwner.capitalCityId = city.id;
            }
        }
        // 余兵并入守军后军队解散
        army.strength = 0;

        // Item 402：都城陷落级联 —— 旧主剩余每座城掉幸福，并发一条全国事件。
        if (capitalFell) {
            for (int id : oldOwner.cityIds) {
                City rest = this.state.cities.get(id);
                if (rest != null) {
                    rest.happiness = SimRules.clampHappiness(
                            rest.happiness - SimRules.CAPITAL_FALL_HAPPINESS_LOSS);
                }
            }
            this.sim.emitChronicleEvent(SimEventKind.CAPITAL_FALL, oldPolity, newPolity, city.x, city.z,
                    SimEvent.KEY_CAPITAL_FALL, ChronicleText.names(oldOwner.name, city.name), city.name, oldOwner.name,
                    this.sim.polityName(newPolity));
            this.state.royalSuccession.capitalFell(this.sim, oldOwner, city, newPolity);
        }
        if (newOwner != null) {
            this.state.royalSuccession.cityRetaken(this.sim, newOwner, city, oldPolity);
        }
    }

    record PendingAttack(int selfPolityId, int targetPolityId, int targetCityId, long warStartDay) {}

    private record AttackChoice(City source, City target, int strength, int distance) {
        AttackOrderResult result(int armyId, boolean declaredWar, long warStartDay) {
            return new AttackOrderResult(true, "", source.id, source.name, target.id, target.name,
                    armyId, strength, distance, declaredWar, warStartDay);
        }
    }

    private record AttackPlan(AttackChoice choice, String refusal) {
        static AttackPlan refused(String reason) {
            return new AttackPlan(null, reason);
        }
    }

    AttackOrderResult previewPolityAttack(int self, int enemy, int targetCityId, int sourceCityId) {
        AttackPlan plan = planPolityAttack(self, enemy, targetCityId, sourceCityId, true);
        if (plan.refusal() != null) return AttackOrderResult.refused(plan.refusal());
        return plan.choice().result(0, false, -1L);
    }

    AttackOrderResult orderPolityAttack(int self, int enemy, int targetCityId, int sourceCityId) {
        AttackPlan plan = planPolityAttack(self, enemy, targetCityId, sourceCityId, sourceCityId != 0);
        if (plan.refusal() != null) return AttackOrderResult.refused(plan.refusal());
        AttackChoice choice = plan.choice();
        Stance stance = this.sim.stance(self, enemy);
        if (stance == Stance.WAR) {
            this.state.pendingAttacks.remove(self);
            return choice.result(launchOrderedAttack(choice), false, -1L);
        }
        long warStartDay = this.state.diplomacy.warStartDay(self, enemy);
        if (stance == Stance.TENSION && warStartDay < this.state.day) {
            return AttackOrderResult.refused("双方正在备战，等待正式开战后才能安排出兵");
        }
        if (stance != Stance.TENSION) return AttackOrderResult.refused("请先确认宣战，再安排出兵。");
        this.state.pendingAttacks.put(self, new PendingAttack(self, enemy, targetCityId, warStartDay));
        return choice.result(0, false, warStartDay);
    }

    private AttackPlan planPolityAttack(int self, int enemy, int targetCityId, int sourceCityId, boolean requireWar) {
        String blocked = attackBlocked(self, enemy);
        if (blocked != null) {
            return AttackPlan.refused(blocked);
        }
        if (targetCityId != 0 && sim.relocating(targetCityId)) {
            return AttackPlan.refused("目标城正在迁居，不能攻打原址");
        }
        if (targetCityId != 0 && !hasExpectedOwner(targetCityId, enemy)) {
            return AttackPlan.refused("指定城不存在或已易主，请重新选择目标王国的城");
        }
        if (sourceCityId != 0 && sim.relocating(sourceCityId)) {
            return AttackPlan.refused("指定出兵城正在迁居，暂时不能出兵");
        }
        if (sourceCityId != 0 && !hasExpectedOwner(sourceCityId, self)) {
            return AttackPlan.refused("指定出兵城不存在或已易主，请重新选择本国城市");
        }
        if (requireWar) {
            Stance stance = this.sim.stance(self, enemy);
            if (stance == Stance.TENSION) {
                return AttackPlan.refused("双方正在备战，等待正式开战后才能安排出兵");
            }
            if (stance != Stance.WAR) {
                return AttackPlan.refused("双方尚未正式开战，请先宣战。");
            }
        }
        PendingAttack pending = this.state.pendingAttacks.get(self);
        if (pending != null && (pending.targetPolityId() != enemy || pending.targetCityId() != targetCityId)) {
            return AttackPlan.refused("本国已有一条待出兵军令，开战结算后才能再次安排");
        }
        AttackChoice choice = chooseAttack(self, enemy, targetCityId, sourceCityId);
        if (choice == null) {
            if (sourceCityId != 0) {
                City source = this.state.cities.get(sourceCityId);
                if (sim.expansion.newColonyMustMature(source)) {
                    return AttackPlan.refused("指定出兵城刚建立，请等新城站稳后再出兵。");
                }
                if (sim.countArmiesFrom(sourceCityId) >= SimRules.MAX_ARMIES_PER_CITY) {
                    return AttackPlan.refused("指定出兵城的部队都在外，请等部队回城。");
                }
            }
            String unavailable = sourceCityId == 0 ? "暂无可用的出兵方案。" : "指定出兵城兵力不足，请补兵或等部队回城。";
            return AttackPlan.refused(unavailable + "出兵至少 " + SimRules.ATTACK_MIN_STRENGTH
                    + " 人，还要留下守军。" + (targetCityId == 0 ? "自动选城会跳过守城档。" : ""));
        }
        if (this.state.nextArmyId == Integer.MAX_VALUE) {
            return AttackPlan.refused("军队编号已经用尽");
        }
        return new AttackPlan(choice, null);
    }

    void dispatchPendingAttacks() {
        var iterator = this.state.pendingAttacks.values().iterator();
        while (iterator.hasNext()) {
            PendingAttack order = iterator.next();
            int self = order.selfPolityId();
            int enemy = order.targetPolityId();
            if (attackBlocked(self, enemy) != null
                    || order.targetCityId() != 0 && !hasExpectedOwner(order.targetCityId(), enemy)) {
                iterator.remove();
                continue;
            }
            Stance stance = this.sim.stance(self, enemy);
            if (stance == Stance.TENSION && this.state.diplomacy.warStartDay(self, enemy) == order.warStartDay()) {
                continue;
            }
            iterator.remove();
            if (stance == Stance.WAR && this.state.day >= order.warStartDay() && this.state.nextArmyId != Integer.MAX_VALUE) {
                AttackChoice choice = chooseAttack(self, enemy, order.targetCityId(), 0);
                if (choice != null) {
                    launchOrderedAttack(choice);
                }
            }
        }
    }

    void pruneOrders() {
        this.state.pendingAttacks.values().removeIf(order -> !this.state.polities.containsKey(order.selfPolityId())
                || !this.state.polities.containsKey(order.targetPolityId()));
        pruneArmyOrders();
    }

    void withdrawColoniesAtWar(int first, int second) {
        if (!sim.trialFrontier) return;
        for (Army army : state.armies.values()) {
            if (!army.settling || army.strength <= 0 || army.polityId != first && army.polityId != second) continue;
            ColonyExpedition expedition = state.colonyExpeditions.get(army.id);
            if (expedition == null || expedition.returning) continue;
            sim.expansion.withdrawMissionExpedition(army.id);
            sim.frontierNotice(army.polityId, "正式开战，开拓队 #" + army.id + " 正带着居民和随行粮撤往安全城市。");
        }
    }

    List<String> removePolityArmies(int polityId) {
        List<String> losses = new ArrayList<>();
        state.armies.values().removeIf(army -> {
            if (army.polityId != polityId) return false;
            String report = recordColonyLoss(army, "王国覆灭");
            if (report != null) losses.add(report);
            return true;
        });
        return losses;
    }

    private String recordColonyLoss(Army army, String cause) {
        if (!sim.trialFrontier) return null;
        ColonyExpedition expedition = state.colonyExpeditions.remove(army.id);
        if (expedition == null) return null;
        String report = cause + "，开拓队 #" + army.id + " 在（" + army.x + "，" + army.z
                + "）失去 " + expedition.population + " 名队员及 " + expedition.food + " 份随行粮。";
        sim.missions.expeditionFailed(army.id, report);
        sim.frontierNotice(army.polityId, report);
        return report;
    }

    private void pruneArmyOrders() {
        this.state.orderedEnemyByArmy.keySet().retainAll(this.state.armies.keySet());
        this.state.colonyExpeditions.entrySet().removeIf(entry -> {
            int armyId = entry.getKey();
            if (this.state.armies.containsKey(armyId)) return false;
            String report = "开拓队已失去联络，未建立城市";
            if (sim.trialFrontier) {
                ColonyExpedition expedition = entry.getValue();
                report += "，有 " + expedition.population + " 名队员和 " + expedition.food + " 份随行粮下落不明。";
            }
            this.sim.missions.expeditionFailed(armyId, report);
            return true;
        });
    }

    private boolean hasExpectedOwner(int cityId, int polityId) {
        City city = this.state.cities.get(cityId);
        return city != null && city.polityId == polityId && !sim.relocating(city.id);
    }

    private String attackBlocked(int self, int enemy) {
        if (this.state.ending != null) {
            return "本局已经结束";
        }
        if (self == enemy) {
            return "不能攻打本国";
        }
        if (!this.state.polities.containsKey(self) || !this.state.polities.containsKey(enemy)
                || this.state.pendingEliminations.containsKey(self) || this.state.pendingEliminations.containsKey(enemy)) {
            return "本国或目标王国不存在或已失去领地";
        }
        Stance stance = this.sim.stance(self, enemy);
        if (stance == Stance.TRUCE || this.sim.isInTruce(self, enemy)) {
            return "双方仍在停战期，不能出兵";
        }
        if (stance == Stance.VASSAL || this.state.diplomacy.rootPolityOf(this.sim, self)
                == this.state.diplomacy.rootPolityOf(this.sim, enemy)) {
            return "双方属于同一宗主与附庸关系，不能相攻";
        }
        Alliance alliance = this.state.diplomacy.allianceOf(self);
        if (stance == Stance.ALLIANCE || alliance != null && alliance.has(enemy)) {
            return "目标国是盟友，不能出兵";
        }
        return null;
    }

    private AttackChoice chooseAttack(int self, int enemy, int targetCityId, int sourceCityId) {
        Polity attacker = this.state.polities.get(self);
        Polity defender = this.state.polities.get(enemy);
        Set<Integer> sources = sourceCityId == 0 ? attacker.cityIds : Set.of(sourceCityId);
        List<City> targets = (targetCityId == 0 ? defender.cityIds.stream() : java.util.stream.Stream.of(targetCityId))
                .filter(id -> hasExpectedOwner(id, enemy)).map(this.state.cities::get).toList();
        AttackChoice best = null;
        double bestDefense = Double.POSITIVE_INFINITY;
        for (int sourceId : sources) {
            City source = this.state.cities.get(sourceId);
            if (source == null || source.polityId != self || sim.relocating(source.id)
                    || this.sim.expansion.newColonyMustMature(source)) {
                continue;
            }
            // 点名攻打一座城是玩家明令。自动择城沿用守城城策的限制。
            if ((targetCityId == 0 && !SimRules.allowsAutoAttack(source.policy))
                    || this.sim.countArmiesFrom(source.id) >= SimRules.MAX_ARMIES_PER_CITY) {
                continue;
            }
            int available = this.sim.missions.dispatchable(source);
            // 至少留三人，兵多时留约三分之一。
            int strength = available - (int) Math.max(3L, (available + 2L) / 3L);
            if (strength < SimRules.ATTACK_MIN_STRENGTH || best != null && strength < best.strength()) {
                continue;
            }
            for (City target : targets) {
                double defense = this.sim.aiDiplomacy.cityDefense(target);
                int distance = Math.max(Math.abs(source.x - target.x), Math.abs(source.z - target.z));
                if (best == null || strength > best.strength() || defense < bestDefense
                        || defense == bestDefense && distance < best.distance()) {
                    best = new AttackChoice(source, target, strength, distance);
                    bestDefense = defense;
                }
            }
        }
        return best;
    }

    AttackOrderResult orderDetachment(int self, int homeId, int targetId, int troops) {
        City home = sim.city(homeId), target = sim.city(targetId);
        if (home == null || home.polityId != self || target == null) return AttackOrderResult.refused("请核对出发城和目标城。");
        if (sim.relocating(homeId) || sim.relocating(targetId)) {
            return AttackOrderResult.refused("迁居中的城市不能派兵或作为进攻目标。");
        }
        String blocked = attackBlocked(self, target.polityId);
        if (blocked != null) return AttackOrderResult.refused(blocked);
        if (sim.stance(self, target.polityId) != Stance.WAR)
            return AttackOrderResult.refused("还未正式开战。指定人数的军令须等开战后再下，未宣战或派人。");
        if (state.pendingAttacks.containsKey(self) || sim.countArmiesFrom(home.id) >= SimRules.MAX_ARMIES_PER_CITY
                || sim.expansion.newColonyMustMature(home) || state.nextArmyId == Integer.MAX_VALUE)
            return AttackOrderResult.refused("还有军令在执行，或这座城暂时不能出兵。");
        int usable = sim.missions.dispatchable(home);
        int available = usable - Math.max(3, Math.ceilDiv(usable, 3));
        if (troops < SimRules.ATTACK_MIN_STRENGTH || troops > available)
            return AttackOrderResult.refused("出兵至少 " + SimRules.ATTACK_MIN_STRENGTH + " 人，扣除留守后最多可派 " + Math.max(0, available) + " 人。");
        var order = new AttackChoice(home, target, troops, Math.max(Math.abs(home.x - target.x), Math.abs(home.z - target.z)));
        return order.result(launchOrderedAttack(order), false, -1L);
    }

    private int launchOrderedAttack(AttackChoice choice) {
        City source = choice.source();
        Army army = new Army(this.state.nextArmyId++, source.polityId, source.id, source.x, source.z,
                choice.strength(), choice.target().id);
        this.state.armies.put(army.id, army);
        this.state.orderedEnemyByArmy.put(army.id, choice.target().polityId);
        source.troops -= army.strength;
        this.sim.roster.syncDuties(source);
        this.sim.recomputePolityTroops();
        this.state.lastAttackDay.put(source.polityId, this.state.day);
        return army.id;
    }

    public void orderAttack(SandboxSim sim, int cityId, int targetCityId) {
        City from = sim.requireCity(cityId);
        City target = sim.requireCity(targetCityId);
        requireSettledCity(from.id);
        requireSettledCity(target.id);
        if (sim.expansion.newColonyMustMature(from)) {
            throw new IllegalArgumentException("城 #" + cityId + " 仍在开拓安置期，暂时不能出兵");
        }
        if (from.id == target.id) {
            throw new IllegalArgumentException("不能打自己：城 #" + cityId);
        }
        if (from.polityId == target.polityId) {
            throw new IllegalArgumentException("同国不相攻：城 #" + cityId + " 与 #" + targetCityId + " 都属于国 " + from.polityId);
        }
        if (sim.countArmiesFrom(cityId) >= SimRules.MAX_ARMIES_PER_CITY) {
            throw new IllegalArgumentException("城 #" + cityId + " 已经有军队在外了");
        }
        requireAttackAllowed(sim, from.polityId, target.polityId);
        int available = sim.missions.dispatchable(from);
        if (available < SimRules.ATTACK_MIN_STRENGTH) {
            throw new IllegalArgumentException("城 #" + cityId + " 可派兵力只有 " + available
                    + "，少于出兵下限 " + SimRules.ATTACK_MIN_STRENGTH);
        }
        Army army = new Army(sim.state.nextArmyId++, from.polityId, from.id, from.x, from.z, available, targetCityId);
        sim.state.armies.put(army.id, army);
        from.troops -= available;
        sim.state.lastAttackDay.put(from.polityId, sim.state.day);
    }
    public int spawnArmy(SandboxSim sim, int cityId, int strength) {
        City from = sim.requireCity(cityId);
        requireSettledCity(cityId);
        if (strength <= 0) throw new IllegalArgumentException("兵力必须 > 0，收到 " + strength);
        int available = sim.missions.dispatchable(from);
        if (strength > available) {
            throw new IllegalArgumentException("城 #" + cityId + " 只能派出 " + available + " 兵");
        }
        Army army = new Army(sim.state.nextArmyId++, from.polityId, from.id, from.x, from.z, strength, 0);
        sim.state.armies.put(army.id, army);
        from.troops -= strength;
        return army.id;
    }
    public void orderArmy(SandboxSim sim, int armyId, int targetCityId) {
        Army army = sim.army(armyId);
        if (army == null || army.strength <= 0) {
            throw new IllegalArgumentException("军队 #" + armyId + " 不存在");
        }
        if (army.settling) {
            throw new IllegalArgumentException("军队 #" + armyId + " 正在护送开拓队，不能改派为普通军队");
        }
        if (army.fieldOrder != null) {
            throw new IllegalArgumentException("小队 #" + armyId + " 正在执行野外任务，请先下令撤回");
        }
        if (targetCityId == 0) {
            fronts.withdraw(army.id);
            this.state.orderedEnemyByArmy.remove(army.id);
            hold(army);
            return;
        }
        City target = sim.requireCity(targetCityId);
        requireSettledCity(target.id);
        requireAttackAllowed(sim, army.polityId, target.polityId);
        if (army.targetCityId != targetCityId) fronts.withdraw(army.id);
        this.state.orderedEnemyByArmy.remove(army.id);
        army.reinforcing = target.polityId == army.polityId;
        army.targetCityId = targetCityId;
        army.marching = !fronts.engaged(army.id);
    }

    private void requireSettledCity(int cityId) {
        if (sim.relocating(cityId)) throw new IllegalArgumentException("城 #" + cityId + " 正在迁居");
    }

    private void requireAttackAllowed(SandboxSim sim, int from, int to) {
        if (from != to && !contactAllowed(from, to) && sim.stance(from, to) != Stance.WAR)
            throw new IllegalArgumentException("请先确认宣战，正式开战后才能出兵。");
        if (sim.isInTruce(from, to)) {
            throw new IllegalArgumentException("王国 " + from + " 与 " + to + " 还在停战期（第 "
                    + sim.state.diplomacy.truceUntilDay(from, to) + " 天才结束），不能出兵");
        }
        if (blocksAttack(from, to)) {
            throw new IllegalArgumentException("当前关系禁止王国 " + from + " 攻打王国 " + to);
        }
    }
public List<Battle> drainBattles(SandboxSim sim) { if (sim.state.battleQueue.isEmpty()) { return List.of(); } List<Battle> out = new ArrayList<>(sim.state.battleQueue); sim.state.battleQueue.clear(); return out; }
    int countArmiesFrom(SandboxSim sim, int cityId) {
        City city = sim.requireCity(cityId);
        int count = 0;
        for (Army army : sim.state.armies.values()) {
            if (army.homeCityId == cityId && army.polityId == city.polityId) count++;
        }
        return count;
    }
    int replenishTroops(SandboxSim sim, int cityId, int full) {
        if (fronts.besieged(cityId)) return sim.city(cityId).troops;
        int debt = sim.state.manpowerDebt.getOrDefault(cityId, 0);
        int troops = full;
        if (debt > 0) {
            int recovered = Math.max(1, full * SimRules.MANPOWER_RECOVERY_PERCENT / 100);
            int left = Math.max(0, debt - recovered);
            int trained = sim.usesPhysicalFood() ? PhysicalTownProduction.trainReplacements(
                    sim.city(cityId), sim.techFoodThreshold(), full, left) : 0;
            left -= trained;
            if (left == 0) {
                sim.state.manpowerDebt.remove(cityId);
            } else {
                sim.state.manpowerDebt.put(cityId, left);
            }
            int applied = Math.min(debt - trained, full * SimRules.MANPOWER_DEBT_CAP_PERCENT / 100);
            troops = Math.max(full > 0 ? 1 : 0, full - applied);
        }
        return troops;
    }
void settleBattleWar(SandboxSim sim, int attackerPolity, int defenderPolity, boolean captured, int attackerLosses, int defenderLosses, int preAttack, int preDefend) { long key = SimRules.stanceKey(attackerPolity, defenderPolity); if (sim.state.stances.getOrDefault(key, Stance.PEACE) != Stance.WAR) { return; } WarState state = sim.state.warStates.computeIfAbsent(key, ignored -> new WarState(sim.state.day)); if (state.outcome != WarState.Outcome.ONGOING) { return; } state.battles++; if (state.battles == 1) { state.attackerStrength = Math.max(1, preAttack); state.defenderStrength = Math.max(1, preDefend); } state.attackerLosses += Math.max(0, attackerLosses); state.defenderLosses += Math.max(0, defenderLosses); if (captured) { state.citiesTaken++; } if (captured) { sim.endWar(key, state, WarState.Outcome.CONQUEST, attackerPolity, defenderPolity); return; } if ((long) state.defenderLosses * 100L >= (long) state.defenderStrength * SimRules.WAR_SURRENDER_PERCENT) { sim.endWar(key, state, WarState.Outcome.SURRENDER, attackerPolity, defenderPolity); return; } if ((long) state.attackerLosses * 100L >= (long) state.attackerStrength * SimRules.WAR_ATTACKER_BREAK_PERCENT) { sim.endWar(key, state, WarState.Outcome.ATTACKER_BROKEN, defenderPolity, attackerPolity); return; } if (state.battles >= SimRules.WAR_MAX_BATTLES) { sim.endWar(key, state, WarState.Outcome.STALEMATE, 0, 0); } }
}
