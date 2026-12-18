package com.yumo233.worldbox.sim.internal;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import com.yumo233.worldbox.sim.Alliance;
import com.yumo233.worldbox.sim.AllianceBonuses;
import com.yumo233.worldbox.sim.Army;
import com.yumo233.worldbox.sim.Battle;
import com.yumo233.worldbox.sim.City;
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

    ArmyService(SandboxSim sim) {
        this.sim = sim;
        this.state = sim.state;
        this.config = sim.config;
    }

    void updateArmies() {
        if (this.state.armies.isEmpty()) {
            return;
        }
        // 先收集要删的 id，避免遍历中改 map（确定性：按 id 升序删）
        List<Integer> dead = null;
        for (Army army : this.state.armies.values()) {
            if (army.strength <= 0) {
                if (dead == null) {
                    dead = new ArrayList<>();
                }
                dead.add(army.id);
                continue;
            }
            if (army.targetCityId == 0) {
                continue; // 原地待命
            }
            City target = this.state.cities.get(army.targetCityId);
            if (target == null) {
                army.targetCityId = 0;
                army.marching = false;
                continue;
            }
            if (army.x == target.x && army.z == target.z) {
                army.marching = false;
                resolveBattle(army, target);
                if (army.strength <= 0) {
                    if (dead == null) {
                        dead = new ArrayList<>();
                    }
                    dead.add(army.id);
                }
                continue;
            }
            // 行军：Chebyshev 距离，一天最多走 marchSpeed 格（斜着也算一格）。
            // 一天只打一仗：到城下就结算并停下，剩下的步子留到明天（接敌天数 ≈ 城距 / 速度）。
            for (int step = 0; step < this.state.marchSpeed && army.strength > 0; step++) {
                army.marching = true;
                army.x += Integer.signum(target.x - army.x);
                army.z += Integer.signum(target.z - army.z);
                if (army.x == target.x && army.z == target.z) {
                    army.marching = false;
                    resolveBattle(army, target);
                    break;
                }
            }
            if (army.strength <= 0) {
                if (dead == null) {
                    dead = new ArrayList<>();
                }
                dead.add(army.id);
            }
        }
        if (dead != null) {
            for (int id : dead) {
                this.state.armies.remove(id);
            }
        }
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
     * 一场战斗的结算。攻方 = 军队，守方 = 城的驻军（城墙加成 30%/道）。
     * 扰动取自 {@code new Random(SimRules.mix(seed, day, x, z))}，同一天同一格结果固定。
     *
     * <p><b>联盟等级加成（外交第二批）</b>：3 级护甲乘守方 {@code defense}、4 级伤害乘攻方
     * {@code attack}、5 级单位等级按 {@link SimRules#ALLIANCE_UNIT_LEVEL_STRENGTH_BONUS} 折算攻守双方战力；
     * 攻守各按自己所在联盟的等级取，不在任何联盟里走 {@link AllianceBonuses#NONE}（乘 1.0）。
     * 顺序固定为「先算 jitter，再乘联盟加成」，jitter 是 ±{@link SimRules#COMBAT_JITTER} 随机补正，
     * 乘在加成之上不影响同 seed 同天同格的可复现性。</p>
     */
    void resolveBattle(Army army, City target) {
        int attackerPolity = army.polityId;
        int defenderPolity = target.polityId;
        if (attackerPolity == defenderPolity) {
            // 城已经是自己的了（战役途中被友军拿下）：军队并入守军，解散
            target.troops += army.strength;
            army.strength = 0;
            return;
        }

        // 攻守各取自己所在联盟的等级加成；没联盟就是 NONE（乘 1.0，结果与接线前一位不差）
        AllianceBonuses attackerBonuses = allianceBonusesOf(attackerPolity);
        AllianceBonuses defenderBonuses = allianceBonusesOf(defenderPolity);

        Random rng = new Random(SimRules.mix(config.seed(), this.state.day, target.x, target.z));

        double attackJitter = 1.0d + (rng.nextDouble() * 2.0d - 1.0d) * SimRules.COMBAT_JITTER;
        double defendJitter = 1.0d + (rng.nextDouble() * 2.0d - 1.0d) * SimRules.COMBAT_JITTER;

        // 顺序固定：先 jitter、再乘联盟加成；NONE 时两个乘数都是 1.0，等价于旧公式
        double attack = army.strength * attackJitter * attackerBonuses.attackMultiplier();
        double defense = target.troops * (1.0d + SimRules.WALL_DEFENSE_BONUS * target.walls)
                * defendJitter * defenderBonuses.defenseMultiplier()
                * SimRules.defenseMultiplier(target.policy)
                * strategicAlertFactor(target, army)
                * (target.pass ? 1.0d + SimRules.PASS_DEFENSE_BONUS : 1.0d);

        int attackerLosses;
        int defenderLosses;
        if (attack >= defense) {
            // 攻方占优：守方损失按攻守比例放大，攻方按比例减少
            double share = attack + defense <= 0.0d ? 1.0d : defense / (attack + defense);
            attackerLosses = (int) Math.round(army.strength * share * 0.5d);
            defenderLosses = target.troops;
        } else {
            double share = attack + defense <= 0.0d ? 0.0d : attack / (attack + defense);
            attackerLosses = army.strength;
            defenderLosses = (int) Math.round(target.troops * share * 0.5d);
        }
        // 至少掉 1 兵、至多掉光
        attackerLosses = SandboxSim.clamp(attackerLosses, 0, army.strength);
        defenderLosses = SandboxSim.clamp(defenderLosses, 0, target.troops);

        army.strength -= attackerLosses;
        target.troops -= defenderLosses;

        // item 310：阵亡的兵不再「第二天按人口白捡回来」——记成欠账，每天只补一小部分。
        // 攻方记在出发城，守方记在被攻的城；城池易主前记，跟着城一起走。
        this.sim.addManpowerDebt(army.homeCityId, attackerLosses);
        this.sim.addManpowerDebt(target.id, defenderLosses);

        // 守城兵是从百姓里抽的：阵亡的兵带走一批人口（契约 §6 要求「败方人口减少」）。
        // 人口掉了 tier/walls 要立刻跟着重算，不然不变量 4（tier 与人口映射恒定）会短暂破掉。
        if (defenderLosses > 0) {
            int popBefore = target.population;
            int tierBefore = target.tier;
            int civilianLoss = Math.max(1, defenderLosses * SimRules.CIVILIAN_LOSS_PER_SOLDIER);
            this.sim.removeResidents(target.id, civilianLoss, "战死");
            target.tier = SimRules.tierForPopulation(target.population);
            target.walls = SimRules.wallsForTier(target.tier);
            if (target.tier != tierBefore) {
                this.state.growthQueue.add(new CityGrowth(target.id, popBefore, target.population,
                        tierBefore, target.tier));
            }
        }

        boolean captured = target.troops <= 0 && army.strength > 0;
        if (captured) {
            captureCity(target, army);
            this.sim.emit(SimEventKind.CITY_CAPTURED, attackerPolity, defenderPolity, target.x, target.z,
                    SimEvent.KEY_CITY_CAPTURED,
                    target.name, this.sim.polityName(attackerPolity), this.sim.polityName(defenderPolity));
        }
        Battle battle = new Battle(attackerPolity, defenderPolity, target.x, target.z,
                attackerLosses, defenderLosses, captured);
        this.state.battleQueue.add(battle);
        // item 104：发一条战斗事件，客户端拿它在战场上撒 10 秒血迹（破城再补一簇火）
        this.sim.emit(SimEventKind.BATTLE, attackerPolity, defenderPolity, target.x, target.z,
                SimEvent.KEY_BATTLE, attackerLosses, defenderLosses, captured ? "1" : "0");
        // 历史只留最近若干场，调试指令抄日志用；不影响队列语义
        this.state.battleTotal++;
        if (this.state.battleHistory.size() >= SandboxSim.BATTLE_HISTORY_LIMIT) {
            this.state.battleHistory.remove(0);
        }
        this.state.battleHistory.add(battle);

        // item 310：一场仗打完不自动停战 —— 战争按「征服 / 守方投降 / 攻方打不动 / 僵持」多回合推进
        this.sim.settleBattleWar(attackerPolity, defenderPolity, captured,
                attackerLosses, defenderLosses,
                army.strength + attackerLosses, target.troops + defenderLosses);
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
            this.sim.emit(SimEventKind.CAPITAL_FALL, oldPolity, newPolity, city.x, city.z,
                    SimEvent.KEY_CAPITAL_FALL, city.name, oldOwner.name,
                    this.sim.polityName(newPolity));
        }
    }

public void orderAttack(SandboxSim sim, int cityId, int targetCityId) { City from = sim.requireCity(cityId); City target = sim.requireCity(targetCityId); if (from.id == target.id) { throw new IllegalArgumentException("不能打自己：城 #" + cityId); } if (from.polityId == target.polityId) { throw new IllegalArgumentException("同国不相攻：城 #" + cityId + " 与 #" + targetCityId + " 都属于国 " + from.polityId); } if (sim.countArmiesFrom(cityId) >= SimRules.MAX_ARMIES_PER_CITY) { throw new IllegalArgumentException("城 #" + cityId + " 已经有军队在外了"); } if (sim.isInTruce(from.polityId, target.polityId)) { throw new IllegalArgumentException("王国 " + from.polityId + " 与 " + target.polityId + " 还在停战期（第 " + sim.state.diplomacy.truceUntilDay(from.polityId, target.polityId) + " 天才结束），不能出兵"); } if (from.troops < SimRules.ATTACK_MIN_STRENGTH) { throw new IllegalArgumentException("城 #" + cityId + " 驻军只有 " + from.troops + "，少于出兵下限 " + SimRules.ATTACK_MIN_STRENGTH); } Army army = new Army(sim.state.nextArmyId++, from.polityId, from.id, from.x, from.z, from.troops, targetCityId); sim.state.armies.put(army.id, army); from.troops = 0; sim.state.lastAttackDay.put(from.polityId, sim.state.day); }
public int spawnArmy(SandboxSim sim, int cityId, int strength) { City from = sim.requireCity(cityId); if (strength <= 0) { throw new IllegalArgumentException("兵力必须 > 0，收到 " + strength); } if (strength > from.troops) { throw new IllegalArgumentException("城 #" + cityId + " 只有 " + from.troops + " 兵，抽不出 " + strength); } Army army = new Army(sim.state.nextArmyId++, from.polityId, from.id, from.x, from.z, strength, 0); sim.state.armies.put(army.id, army); from.troops -= strength; return army.id; }
public void orderArmy(SandboxSim sim, int armyId, int targetCityId) { Army army = sim.army(armyId); if (army == null) { throw new IllegalArgumentException("军队 #" + armyId + " 不存在"); } if (targetCityId == 0) { army.targetCityId = 0; army.marching = false; return; } City target = sim.requireCity(targetCityId); if (target.polityId == army.polityId) { throw new IllegalArgumentException("同国不相攻：军队 #" + armyId + " 属于国 " + army.polityId + "，城 #" + targetCityId + " 也是自己的"); } if (sim.isInTruce(army.polityId, target.polityId)) { throw new IllegalArgumentException("王国 " + army.polityId + " 与 " + target.polityId + " 还在停战期（第 " + sim.state.diplomacy.truceUntilDay(army.polityId, target.polityId) + " 天才结束），不能出兵"); } army.targetCityId = targetCityId; army.marching = true; }
public List<Battle> drainBattles(SandboxSim sim) { if (sim.state.battleQueue.isEmpty()) { return List.of(); } List<Battle> out = new ArrayList<>(sim.state.battleQueue); sim.state.battleQueue.clear(); return out; }
int countArmiesFrom(SandboxSim sim, int cityId) { int n = 0; for (Army army : sim.state.armies.values()) { if (army.homeCityId == cityId) { n++; } } return n; }
int replenishTroops(SandboxSim sim, int cityId, int full) { int debt = sim.state.manpowerDebt.getOrDefault(cityId, 0); if (debt <= 0) { return full; } int recovered = Math.max(1, full * SimRules.MANPOWER_RECOVERY_PERCENT / 100); int left = Math.max(0, debt - recovered); if (left == 0) { sim.state.manpowerDebt.remove(cityId); } else { sim.state.manpowerDebt.put(cityId, left); } int applied = Math.min(debt, full * SimRules.MANPOWER_DEBT_CAP_PERCENT / 100); int troops = full - applied; return full > 0 ? Math.max(1, troops) : Math.max(0, troops); }
void settleBattleWar(SandboxSim sim, int attackerPolity, int defenderPolity, boolean captured, int attackerLosses, int defenderLosses, int preAttack, int preDefend) { long key = SimRules.stanceKey(attackerPolity, defenderPolity); if (sim.state.stances.getOrDefault(key, Stance.PEACE) != Stance.WAR) { return; } WarState state = sim.state.warStates.computeIfAbsent(key, ignored -> new WarState(sim.state.day)); if (state.outcome != WarState.Outcome.ONGOING) { return; } state.battles++; if (state.battles == 1) { state.attackerStrength = Math.max(1, preAttack); state.defenderStrength = Math.max(1, preDefend); } state.attackerLosses += Math.max(0, attackerLosses); state.defenderLosses += Math.max(0, defenderLosses); if (captured) { state.citiesTaken++; } if (captured) { sim.endWar(key, state, WarState.Outcome.CONQUEST, attackerPolity, defenderPolity); return; } if ((long) state.defenderLosses * 100L >= (long) state.defenderStrength * SimRules.WAR_SURRENDER_PERCENT) { sim.endWar(key, state, WarState.Outcome.SURRENDER, attackerPolity, defenderPolity); return; } if ((long) state.attackerLosses * 100L >= (long) state.attackerStrength * SimRules.WAR_ATTACKER_BREAK_PERCENT) { sim.endWar(key, state, WarState.Outcome.ATTACKER_BROKEN, defenderPolity, attackerPolity); return; } if (state.battles >= SimRules.WAR_MAX_BATTLES) { sim.endWar(key, state, WarState.Outcome.STALEMATE, 0, 0); } }
}
