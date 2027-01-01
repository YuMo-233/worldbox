package com.yumo233.worldbox.sim.internal;

import java.util.ArrayList;
import java.util.List;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.DiplomacyMail;
import com.yumo233.worldbox.sim.MailType;
import com.yumo233.worldbox.sim.Polity;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.Stance;
import com.yumo233.worldbox.sim.Army;

/**
 * 外交 AI（ADR 0028 S8e）：每 {@link SimRules#AI_DIPLOMACY_PERIOD} 天看一次世界局势，做结盟/宣战决策。
 */
final class DiplomacyAI {

    private final SandboxSim sim;
    private final SimState state;
    private final SimConfig config;

    DiplomacyAI(SandboxSim sim) {
        this.sim = sim;
        this.state = sim.state;
        this.config = sim.config;
    }

    /**
     * AI 外交：每 {@link SimRules#AI_DIPLOMACY_PERIOD} 天看一次世界局势，对每一对王国做两件事：
     * <ul>
     *   <li>都不是玩家：疆域接壤 + {@link #canPressWar}（item 311：能派出去的兵打得过对方的
     *       目标城实际防御）→ 进 TENSION，并抽一个 3..14 天的宣战倒计时；倒计时到点时按最新
     *       城防再核一遍，还打得动才变 WAR；反过来「接壤 + 两边谁都打不动谁 + 双方声望都过
     *       {@link SimRules#AI_ALLIANCE_RENOWN_MIN}」→ 直接结盟。</li>
     *   <li>有一方是玩家：AI 声望够就往玩家信箱里递一封结盟信（{@link MailType#ALLIANCE}），
     *       玩家答复「接受」才真的结盟。</li>
     * </ul>
     */
    void updateAiDiplomacy() {
        List<Polity> all = new ArrayList<>(this.state.polities.values());
        var history = this.state.diplomacy.memory();
        for (int i = 0; i < all.size(); i++) {
            for (int j = i + 1; j < all.size(); j++) {
                Polity a = all.get(i);
                Polity b = all.get(j);
                long key = SimRules.stanceKey(a.id, b.id);
                Stance cur = this.state.stances.getOrDefault(key, Stance.PEACE);
                if ((a.vassalOf != 0 || b.vassalOf != 0)
                        && this.state.diplomacy.rootPolityOf(this.sim, a.id)
                            == this.state.diplomacy.rootPolityOf(this.sim, b.id)) {
                    if (cur == Stance.TENSION && this.state.tensionSince.containsKey(key)
                            && this.state.diplomacy.warStartDay(a.id, b.id) < 0) {
                        this.sim.setStance(a.id, b.id, Stance.PEACE);
                    }
                    continue;
                }
                boolean playerA = this.sim.isPlayerPolity(a.id);
                boolean playerB = this.sim.isPlayerPolity(b.id);
                // 两名君主各自决定结盟、宣战。现有战争和定时停战由外交结算照常推进。
                if (playerA && playerB) continue;
                var memoryA = history.between(a.id, b.id);
                var memoryB = history.between(b.id, a.id);
                boolean trustsA = !playerA && memoryA.remembersHelpFromOther(this.state.day);
                boolean trustsB = !playerB && memoryB.remembersHelpFromOther(this.state.day);
                boolean distrust = memoryA.distrusts(this.state.day)
                        || memoryB.distrusts(this.state.day);
                boolean playerPair = playerA || playerB;
                if (playerPair) {
                    if (!distrust) {
                        proposeAllianceToPlayer(a, b, trustsA || trustsB);
                    }
                    if (!this.state.aiCanDeclareWarOnPlayer) {
                        continue; // 开关关：恢复 ADR 0020 v1，AI 不向玩家宣战
                    }
                }
                if (cur == Stance.WAR || cur == Stance.ALLIANCE || cur == Stance.VASSAL) {
                    continue;
                }
                if (cur == Stance.TENSION) {
                    if (this.state.diplomacy.inTruce(a.id, b.id, this.state.day)) {
                        continue; // item 99：停战期不能推进到宣战
                    }
                    Long since = this.state.tensionSince.get(key);
                    int delay = this.state.warDelay.getOrDefault(key, SimRules.AI_WAR_DELAY_MIN);
                    if (since != null && this.state.diplomacy.warStartDay(a.id, b.id) < 0
                            && this.state.day - since >= delay) {
                        if (trustsA || trustsB || !canPressWar(a, b) && !canPressWar(b, a)) {
                            // item 311：备战期间对方城防涨上来（升墙 / 改守城档）或自己派不出兵了 → 退回和平
                            this.state.stances.remove(key);
                            this.state.tensionSince.remove(key);
                            this.state.warDelay.remove(key);
                            continue;
                        }
                        this.sim.enterWar(a.id, b.id);
                        this.state.tensionSince.remove(key);
                        this.state.warDelay.remove(key);
                        // 宣战当天不动手：两边都得先集结，出兵冷却从宣战日重新算
                        this.state.lastAttackDay.put(a.id, this.state.day);
                        this.state.lastAttackDay.put(b.id, this.state.day);
                    }
                    continue;
                }
                // PEACE / TRUCE：看要不要紧张（item 99：停战期不能发起）
                if (this.state.diplomacy.inTruce(a.id, b.id, this.state.day)) {
                    continue;
                }
                if (!playerPair && !distrust && tryFormAlliance(a, b, trustsA, trustsB)) {
                    continue; // 关系够好就直接结盟，不再往紧张那条路上走
                }
                if (a.cityIds.isEmpty() || b.cityIds.isEmpty()) {
                    continue;
                }
                if (!bordersEachOther(a, b)) {
                    continue;
                }
                // item 311：不再拿两国总兵力比定紧张，改看「能派出去的兵 vs 目标城实际防御」
                if (trustsA || trustsB || !canPressWar(a, b) && !canPressWar(b, a)) {
                    continue;
                }
                this.state.stances.put(key, Stance.TENSION);
                this.state.tensionSince.put(key, this.state.day);
                long h = SimRules.mix(config.seed(), this.state.day, a.id, b.id);
                int delay = SimRules.AI_WAR_DELAY_MIN
                        + (int) Math.floorMod(h, SimRules.AI_WAR_DELAY_RANGE);
                this.state.warDelay.put(key, delay);
            }
        }
        this.state.diplomacy.sendEmergencyRelief(this.sim, history);
        this.state.diplomacy.updateVassalIndependence(this.sim);
    }

    /**
     * AI↔AI 结盟：两个非玩家王国、接壤、声望都过 {@link SimRules#AI_ALLIANCE_RENOWN_MIN}、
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
        if (city == null || sim.relocating(city.id)) {
            return 0;
        }
        if (!SimRules.allowsAutoAttack(city.policy)) {
            return 0;
        }
        int available = this.sim.missions.dispatchable(city);
        if (available < SimRules.ATTACK_MIN_STRENGTH) {
            return 0;
        }
        if (this.sim.countArmiesFrom(city.id) >= SimRules.MAX_ARMIES_PER_CITY) {
            return 0;
        }
        return available;
    }

    /**
     * 目标城的实际防御（item 311）：驻军 × 城墙加成 × 城策系数 × 守方联盟护甲，口径与
     * {@link SandboxSim#resolveBattle} 里 defense 那几项一致，只是不含 ±{@link SimRules#COMBAT_JITTER}
     * 的随机扰动。0 兵城防御为 0。
     */
    double cityDefense(City city) {
        if (city == null || city.troops <= 0) {
            return 0.0d;
        }
        return city.troops
                * (1.0d + SimRules.WALL_DEFENSE_BONUS * city.walls)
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
        for (Polity polity : sim.state.polities.values()) {
            if (sim.isPlayerPolity(polity.id) || polity.totalTroops() < SimRules.AI_ATTACK_MIN_TROOPS) continue;
            Long lastAttack = sim.state.lastAttackDay.get(polity.id);
            if (lastAttack != null && sim.state.day - lastAttack < SimRules.AI_ATTACK_COOLDOWN_DAYS) continue;
            City source = null;
            int strength = 0;
            for (int id : polity.cityIds) {
                City candidate = sim.state.cities.get(id);
                int available = dispatchableTroops(candidate);
                if (available > strength && !sim.expansion.newColonyMustMature(candidate)) {
                    source = candidate;
                    strength = available;
                }
            }
            if (source == null) continue;
            City target = null;
            long bestDistance = Long.MAX_VALUE;
            for (Polity other : sim.state.polities.values()) {
                if (other.id == polity.id || sim.stance(polity.id, other.id) != Stance.WAR) continue;
                for (int id : other.cityIds) {
                    City candidate = sim.state.cities.get(id);
                    if (candidate == null || sim.relocating(candidate.id)) continue;
                    long distance = sim.squaredDistance(source.x, source.z, candidate.x, candidate.z);
                    if (distance < bestDistance) {
                        bestDistance = distance;
                        target = candidate;
                    }
                }
            }
            if (target == null) continue;
            Army army = new Army(sim.state.nextArmyId++, source.polityId, source.id, source.x, source.z, strength, target.id);
            sim.state.armies.put(army.id, army);
            source.troops -= strength;
            sim.state.lastAttackDay.put(polity.id, sim.state.day);
        }
    }
void recomputePolityTroops(SandboxSim sim) { for (Polity polity : sim.state.polities.values()) { polity.troops = 0; } for (City city : sim.state.cities.values()) { Polity owner = sim.state.polities.get(city.polityId); if (owner != null) { owner.troops += city.troops; } } }
boolean isAtWar(SandboxSim sim, int polityId) { if (polityId == 0) { return false; } for (Polity other : sim.state.polities.values()) { if (other.id == polityId) { continue; } if (sim.stance(polityId, other.id) == Stance.WAR) { return true; } } return false; }
}
