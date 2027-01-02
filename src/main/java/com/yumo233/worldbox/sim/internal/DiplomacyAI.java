package com.yumo233.worldbox.sim.internal;

import java.util.ArrayList;
import java.util.List;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.DiplomacyMail;
import com.yumo233.worldbox.sim.MailStatus;
import com.yumo233.worldbox.sim.MailType;
import com.yumo233.worldbox.sim.Polity;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.Stance;


/** 每逢外交结算日评估结盟、开战与履约。 */
final class DiplomacyAI {

    private final SandboxSim sim;
    private final SimState state;

    DiplomacyAI(SandboxSim sim) {
        this.sim = sim;
        this.state = sim.state;
    }

    void updateAiDiplomacy() {
        List<Polity> all = new ArrayList<>(state.polities.values());
        all.sort(java.util.Comparator.comparingInt(polity -> polity.id));
        var history = state.diplomacy.memory();
        for (int i = 0; i < all.size(); i++) {
            for (int j = i + 1; j < all.size(); j++) {
                Polity a = all.get(i);
                Polity b = all.get(j);
                long key = SimRules.stanceKey(a.id, b.id);
                clearLegacyTension(a, b, key);
                if (a.cityIds.isEmpty() || b.cityIds.isEmpty()
                        || state.diplomacy.rootPolityOf(sim, a.id) == state.diplomacy.rootPolityOf(sim, b.id)) {
                    continue;
                }
                Stance current = sim.stance(a.id, b.id);
                if (current == Stance.WAR || current == Stance.TENSION || current == Stance.ALLIANCE
                        || current == Stance.VASSAL || state.diplomacy.inTruce(a.id, b.id, state.day)) {
                    continue;
                }
                var memoryA = history.between(a.id, b.id);
                var memoryB = history.between(b.id, a.id);
                boolean trustsA = memoryA.remembersHelpFromOther(state.day);
                boolean trustsB = memoryB.remembersHelpFromOther(state.day);
                boolean distrust = memoryA.distrusts(state.day) || memoryB.distrusts(state.day);
                boolean playerA = sim.isPlayerPolity(a.id);
                boolean playerB = sim.isPlayerPolity(b.id);
                if (!distrust) {
                    if (!playerA && !playerB) {
                        if (tryFormAlliance(a, b, trustsA, trustsB)) continue;
                    } else if (playerA != playerB) {
                        Polity player = playerA ? a : b;
                        Polity neighbor = playerA ? b : a;
                        if (sim.autonomousRealm()) {
                            if (alliancePermitted(player, neighbor) && tryFormAlliance(a, b, trustsA, trustsB)) continue;
                        } else {
                            proposeAllianceToPlayer(a, b, trustsA || trustsB);
                        }
                    }
                }
                if (!trustsA && !trustsB && bordersEachOther(a, b)) {
                    WarCounsel.consider(sim, a, b);
                }
            }
        }
        if (!sim.usesPhysicalFood()) state.diplomacy.sendEmergencyRelief(sim, history);
        state.diplomacy.updateVassalIndependence(sim);
    }

    private void clearLegacyTension(Polity a, Polity b, long key) {
        if (state.tensionSince.remove(key) == null) return;
        state.warDelay.remove(key);
        if (sim.stance(a.id, b.id) == Stance.TENSION && state.diplomacy.warStartDay(a.id, b.id) < 0) {
            sim.setStance(a.id, b.id, Stance.PEACE);
        }
    }

    /**
     * 自主结盟：两个王国接壤，声望都过 {@link SimRules#AI_ALLIANCE_RENOWN_MIN}、
     * 而且两边按 {@link #canPressWar}（item 311：能派出去的兵 vs 目标城实际防御）谁都打不动谁时，
     * 直接进 {@link Stance#ALLIANCE}。
     *
     * <p>拿「谁都打不动谁」当「关系够好」的判据，是因为本模拟里两国的关系只有声望和兵力两个
     * 可观测量（{@code Polity} 没有逐国好感度）。取 TENSION 的反面有两个好处：同一对王国不可能
     * 又想打又结盟；以后调平衡只改 {@link SimRules#AI_WAR_FORCE_RATIO} 一处，两边一起动。</p>
     *
     * <p>写入走 {@link SandboxSim#setStance}，所以 {@code DiplomacyOffice.formAlliance} 与
     * {@code SimEventKind.ALLIANCE_FORMED} 都是现成那条路，不另开一条。</p>
     *
     * @return 结成联盟返回 {@code true}（调用方就不必再看紧张那条路了）
     */
    private boolean tryFormAlliance(Polity a, Polity b, boolean trustsA, boolean trustsB) {
        if (a.renown < allianceRenown(a, trustsA) || b.renown < allianceRenown(b, trustsB)) {
            return false;
        }
        if (a.cityIds.isEmpty() || b.cityIds.isEmpty() || !bordersEachOther(a, b)) {
            return false;
        }
        // 已经在联盟里的国家不自动再拉人：自动合并会把第三国一夜之间塞进别人的盟，那一步留给人自己谈
        if (this.state.diplomacy.allianceOf(a.id) != null || this.state.diplomacy.allianceOf(b.id) != null) {
            return false;
        }
        // item 311：取 TENSION 的反面 —— 任一方按「能派出去的兵 vs 目标城实际防御」打得动对面，
        // 就是紧张 / 宣战那条路的事，不自动结盟
        if (canPressWar(a, b) || canPressWar(b, a)) {
            return false;
        }
        this.sim.setStance(a.id, b.id, Stance.ALLIANCE);
        this.sim.recordAllianceFormed(a.name, b.name, "ai");
        return true;
    }

    private static int allianceRenown(Polity polity, boolean remembersHelp) {
        int threshold = SimRules.doctrineAllianceRenownMin(polity.doctrine);
        return remembersHelp ? Math.max(SimRules.ALLIANCE_RENOWN_MIN,
                threshold - DiplomaticMemory.HELP_RENOWN_DISCOUNT) : threshold;
    }

    private boolean alliancePermitted(Polity player, Polity neighbor) {
        if (player.vassalOf != 0 || neighbor.vassalOf != 0) return false;
        // 旧存档中的玩家决定也有效。待答的信继续由原收件人处理。
        return !blocksAutomaticAlliance(player.id, neighbor.id) && !blocksAutomaticAlliance(neighbor.id, player.id);
    }

    private boolean blocksAutomaticAlliance(int from, int to) {
        for (DiplomacyMail mail : sim.diplomacy().outbox(from)) {
            if (mail.toPolityId != to) continue;
            if (mail.type == MailType.ALLIANCE && mail.pending()) return true;
            if (sim.day() - mail.createdDay >= SimRules.MAIL_EXPIRE_DAYS) continue;
            if (mail.type == MailType.ALLIANCE
                    && (mail.status == MailStatus.REJECTED || mail.status == MailStatus.COUNTERED)) return true;
            if (mail.type == MailType.BREAK_ALLIANCE && mail.status == MailStatus.ACCEPTED) return true;
        }
        return false;
    }

    /**
     * AI↔玩家结盟：AI 不直接改关系，而是往玩家信箱里递一封 {@link MailType#ALLIANCE} 信；
     * 玩家 {@code /worldbox diplo respond &lt;id&gt; accept} 才真的结盟（走 {@code DiplomacyOffice.accept}）。
     *
     * <p>只从“干干净净的和平”里递信：已经有 TENSION / WAR / TRUCE / 联盟 / 附庸关系的都不提。
     * 同一对王国有一封在路上时 {@code sendRequest} 自己会挡；被拒了也不每五天再递一次，
     * 而是等上一封过期（{@link SimRules#MAIL_EXPIRE_DAYS}）才重提，免得拒绝变成刷屏。</p>
     */
    private void proposeAllianceToPlayer(Polity a, Polity b, boolean remembersHelp) {
        boolean playerIsA = this.sim.isPlayerPolity(a.id);
        Polity ai = playerIsA ? b : a;
        Polity playerPolity = playerIsA ? a : b;
        if (ai.renown < allianceRenown(ai, remembersHelp) || ai.cityIds.isEmpty()) {
            return;
        }
        if (this.state.stances.getOrDefault(SimRules.stanceKey(playerPolity.id, ai.id), Stance.PEACE) != Stance.PEACE) {
            return;
        }
        if (this.state.diplomacy.inTruce(playerPolity.id, ai.id, this.state.day)) {
            return;
        }
        long lastOffer = Long.MIN_VALUE;
        for (DiplomacyMail offer : this.state.diplomacy.outbox(ai.id)) {
            if (offer.type == MailType.ALLIANCE && offer.toPolityId == playerPolity.id
                    && offer.createdDay > lastOffer) {
                lastOffer = offer.createdDay;
            }
        }
        if (lastOffer != Long.MIN_VALUE && this.state.day - lastOffer < SimRules.MAIL_EXPIRE_DAYS) {
            return; // 上一封还没过期：被拒了也等它过期再递，不每五天催一次
        }

        if (this.state.diplomacy.allianceOf(ai.id) != null) {
            return; // 已经在联盟里了，别把玩家自动卷进去
        }
        String note = remembersHelp ? "记得贵国从前相助，愿与贵国结盟。" : "";
        this.state.diplomacy.send(this.sim, ai.id, playerPolity.id, MailType.ALLIANCE, note);
    }

    /** 疆域接壤：任意一对城，距离 &le; 两城疆域半径之和（+ 余量）。 */
    boolean bordersEachOther(Polity a, Polity b) {
        for (int cityA : a.cityIds) {
            City ca = this.state.cities.get(cityA);
            if (ca == null) {
                continue;
            }
            for (int cityB : b.cityIds) {
                City cb = this.state.cities.get(cityB);
                if (cb == null) {
                    continue;
                }
                long reach = (long) ca.territoryRadius() + cb.territoryRadius()
                        + SimRules.AI_BORDER_MARGIN;
                if (SandboxSim.squaredDistance(ca.x, ca.z, cb.x, cb.z) <= reach * reach) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * 这座城现在能派出去的最大兵力（item 311）。守城档不自动出兵、兵不到
     * {@link SimRules#ATTACK_MIN_STRENGTH}、已经有军队在外占满 {@link SimRules#MAX_ARMIES_PER_CITY}
     * 的城都算派不出人，返回 0。
     */
    int dispatchableTroops(City city) {
        if (city == null || sim.relocating(city.id) || sim.expansion.newColonyMustMature(city)) {
            return 0;
        }
        if (!SimRules.allowsAutoAttack(city.policy)) {
            return 0;
        }
        int available = sim.missions.dispatchable(city);
        available -= Math.max(3, Math.ceilDiv(available, 3));
        if (available < SimRules.ATTACK_MIN_STRENGTH) {
            return 0;
        }
        if (this.sim.countArmiesFrom(city.id) >= SimRules.MAX_ARMIES_PER_CITY) {
            return 0;
        }
        return available;
    }

    /**
     * 目标城的实际防御：驻军 × 城策系数 × 守方联盟护甲，口径与
     * {@link SandboxSim#resolveBattle} 里 defense 那几项一致，只是不含 ±{@link SimRules#COMBAT_JITTER}
     * 的随机扰动。0 兵城防御为 0。
     */
    double cityDefense(City city) {
        if (city == null || city.troops <= 0) {
            return 0.0d;
        }
        return city.troops
                * SimRules.defenseMultiplier(city.policy)
                * this.sim.allianceBonusesOf(city.polityId).defenseMultiplier();
    }

    /**
     * item 311：这个王国按「能派出去的兵 vs 目标城实际防御」打不打得动对面。
     *
     * <p>能派出去的兵 = 全王国最强的一支可出征驻军（与 {@link SandboxSim#updateAiArmies} 同口径：守城档、
     * 兵不足 {@link SimRules#ATTACK_MIN_STRENGTH}、已有军队在外的城跳过），再乘攻方联盟伤害加成。
     * 目标城 = 对方任意一座城，实际防御见 {@link #cityDefense}。能压过
     * {@link SimRules#AI_WAR_FORCE_RATIO} 倍就算打得动。</p>
     *
     * <p>另外要求王国总兵力过 {@link SimRules#AI_ATTACK_MIN_TROOPS}，不然宣了战也出不了兵
     * （{@link SandboxSim#updateAiArmies} 第一道门就是它）。</p>
     */
    boolean canPressWar(Polity attacker, Polity defender) {
        if (attacker == null || defender == null) {
            return false;
        }
        if (attacker.totalTroops() < SimRules.AI_ATTACK_MIN_TROOPS) {
            return false;
        }
        int best = 0;
        for (int id : attacker.cityIds) {
            best = Math.max(best, dispatchableTroops(this.state.cities.get(id)));
        }
        if (best <= 0) {
            return false;
        }
        double attack = best * this.sim.allianceBonusesOf(attacker.id).attackMultiplier();
        double ratio = SimRules.AI_WAR_FORCE_RATIO
                * SimRules.difficultyWarForceRatio(this.state.diplomacy.difficulty)
                * SimRules.doctrineWarForceRatio(attacker.doctrine);
        for (int id : defender.cityIds) {
            City target = this.state.cities.get(id);
            if (target == null || sim.relocating(target.id)) {
                continue;
            }
            if (attack >= cityDefense(target) * ratio) {
                return true;
            }
        }
        return false;
    }

    void updateAiArmies(SandboxSim sim) {
        if (sim.ending() != null) return;
        for (Polity polity : sim.state.polities.values()) {
            if (polity.totalTroops() < SimRules.AI_ATTACK_MIN_TROOPS
                    || state.pendingAttacks.containsKey(polity.id)
                    || !WarCounsel.hasFoodForTomorrow(sim, polity)) continue;
            Long lastAttack = state.lastAttackDay.get(polity.id);
            if (lastAttack != null && sim.day() - lastAttack < WarCounsel.attackCooldown(sim)) continue;
            City source = null;
            int strength = 0;
            for (int id : polity.cityIds) {
                City candidate = state.cities.get(id);
                int available = dispatchableTroops(candidate);
                if (available > strength || available > 0 && available == strength && candidate.id < source.id) {
                    source = candidate;
                    strength = available;
                }
            }
            if (source == null) continue;

            City target = null;
            long bestDistance = Long.MAX_VALUE;
            for (Polity other : state.polities.values()) {
                if (other.id == polity.id || sim.stance(polity.id, other.id) != Stance.WAR
                        || sim.isInTruce(polity.id, other.id) || state.pendingEliminations.containsKey(other.id)) continue;
                for (int id : other.cityIds) {
                    City candidate = state.cities.get(id);
                    if (candidate == null || sim.relocating(candidate.id)) continue;
                    long distance = sim.squaredDistance(source.x, source.z, candidate.x, candidate.z);
                    if (target == null || distance < bestDistance || distance == bestDistance && candidate.id < target.id) {
                        bestDistance = distance;
                        target = candidate;
                    }
                }
            }
            if (target != null) sim.army.orderDetachment(polity.id, source.id, target.id, strength);
        }
    }
void recomputePolityTroops(SandboxSim sim) { for (Polity polity : sim.state.polities.values()) { polity.troops = 0; } for (City city : sim.state.cities.values()) { Polity owner = sim.state.polities.get(city.polityId); if (owner != null) { owner.troops += city.troops; } } }
boolean isAtWar(SandboxSim sim, int polityId) { if (polityId == 0) { return false; } for (Polity other : sim.state.polities.values()) { if (other.id == polityId) { continue; } if (sim.stance(polityId, other.id) == Stance.WAR) { return true; } } return false; }
}
