package com.yumo233.worldbox.sim.internal;

import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CivicFood;
import com.yumo233.worldbox.sim.DiplomacyMail;
import com.yumo233.worldbox.sim.MailStatus;
import com.yumo233.worldbox.sim.MailType;
import com.yumo233.worldbox.sim.Polity;
import com.yumo233.worldbox.sim.RealmQuestion;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimRules;

/** 主动开战的意图与决策入口。盟约履行和战场自卫由外交及战斗结算处理。 */
public final class WarCounsel {
    private static final int AUTONOMOUS_ATTACK_COOLDOWN_DAYS = 10;

    private WarCounsel() {}

    public static boolean isHostileOrder(MailType type) {
        return type == MailType.DECLARE_WAR || type == MailType.BETRAY;
    }

    static void consider(SandboxSim sim, Polity a, Polity b) {
        boolean aCanStart = mayInitiate(sim, a, b);
        boolean bCanStart = mayInitiate(sim, b, a);
        if (!aCanStart && !bCanStart) return;

        // 双方同日都有意图时，先看驻军总数，兵力相同再按王国编号。
        boolean aGoesFirst = aCanStart && (!bCanStart || a.totalTroops() > b.totalTroops()
                || a.totalTroops() == b.totalTroops() && a.id < b.id);
        Polity from = aGoesFirst ? a : b;
        Polity to = aGoesFirst ? b : a;
        if (sim.autonomousRealm()) {
            execute(sim, from.id, to.id, MailType.DECLARE_WAR);
        } else {
            request(sim, from.id, to.id, MailType.DECLARE_WAR, "双方接壤，我方有足够兵力攻打对方城池。宣战后将进入备战。");
        }
    }

    private static boolean mayInitiate(SandboxSim sim, Polity from, Polity to) {
        boolean playerFrom = sim.isPlayerPolity(from.id);
        if (!playerFrom && sim.isPlayerPolity(to.id) && !sim.aiCanDeclareWarOnPlayer()) return false;
        Long lastAttack = sim.state.lastAttackDay.get(from.id);
        if (lastAttack != null && sim.day() - lastAttack < attackCooldown(sim)) return false;
        return !recentlySentUltimatum(sim, from.id)
                && sim.diplomacy().declarationProblem(sim, from.id, to.id) == null
                && hasFoodForTomorrow(sim, from)
                && sim.aiDiplomacy.canPressWar(from, to)
                && (!playerFrom || sim.realmDecisions().canPropose(sim.day(), from.id, to.id));
    }

    static int attackCooldown(SandboxSim sim) {
        return sim.autonomousRealm() ? AUTONOMOUS_ATTACK_COOLDOWN_DAYS : SimRules.AI_ATTACK_COOLDOWN_DAYS;
    }

    private static boolean recentlySentUltimatum(SandboxSim sim, int from) {
        if (!sim.autonomousRealm()) return sim.diplomacy().recentlySentUltimatum(from, sim.day());
        return sim.diplomacy().outbox(from).stream().anyMatch(mail -> mail.status == MailStatus.ACCEPTED
                && isHostileOrder(mail.type) && sim.day() - mail.createdDay < attackCooldown(sim));
    }

    static boolean hasFoodForTomorrow(SandboxSim sim, Polity from) {
        if (!sim.usesPhysicalFood()) return true;
        for (int cityId : from.cityIds) {
            City city = sim.city(cityId);
            if (city != null && city.food < CivicFood.dailyNeed(city)) return false;
        }
        return true;
    }

    static DiplomacyOffice.Result request(SandboxSim sim, int from, int to, MailType type) {
        return request(sim, from, to, type, reasonFor(type));
    }

    static DiplomacyOffice.Result requestCounter(SandboxSim sim, DiplomacyMail mail, MailType type) {
        return request(sim, mail.toPolityId, mail.fromPolityId, type,
                "以开战反提外交信 #" + mail.id + "。" + reasonFor(type), mail.id);
    }

    private static String reasonFor(MailType type) {
        return type == MailType.BETRAY ? "背叛将立刻开战，且会损失声望。" : "宣战后将进入备战。";
    }

    private static DiplomacyOffice.Result request(SandboxSim sim, int from, int to, MailType type, String reason) {
        return request(sim, from, to, type, reason, 0);
    }

    private static DiplomacyOffice.Result request(SandboxSim sim, int from, int to, MailType type, String reason,
                                                   long counteredMailId) {
        if (!sim.isPlayerPolity(from)) return execute(sim, from, to, type);
        String problem = type == MailType.BETRAY ? sim.diplomacy().betrayalProblem(sim, from, to)
                : sim.diplomacy().declarationProblem(sim, from, to);
        if (problem != null) return DiplomacyOffice.Result.fail(problem);
        RealmQuestion.Kind kind = type == MailType.BETRAY
                ? RealmQuestion.Kind.BETRAYAL : RealmQuestion.Kind.DECLARE_WAR;
        RealmQuestion question = sim.realmDecisions().propose(sim.day(), from, from, to, kind, 0,
                sim.polity(to).name, reason, counteredMailId);
        return question != null
                ? DiplomacyOffice.Result.ok("请在政务请示中手动确认对「" + question.targetName() + "」的开战请求。")
                : DiplomacyOffice.Result.fail("已有同一目标的请示，或目前仍在请示冷却期。请查看政务请示。");
    }

    /** 由请示台账核对当局、归属和未决状态后调用，再按当前外交关系复核。 */
    public static SimControl.MailResult resolveQuestion(SimControl ctl, RealmQuestion question) {
        SandboxSim sim = (SandboxSim) ctl;
        if (question.ownerPolityId() != question.fromPolityId() || !sim.isPlayerPolity(question.fromPolityId())) {
            return new SimControl.MailResult(false, "王国归属已变化，请示失效。");
        }
        Polity from = sim.polity(question.fromPolityId());
        Polity to = sim.polity(question.targetPolityId());
        if (from == null || to == null || from.cityIds.isEmpty() || to.cityIds.isEmpty()) {
            return new SimControl.MailResult(false, "一方已失去王国或全部城池，请示失效。");
        }
        if (question.targetCityId() > 0) {
            var city = sim.city(question.targetCityId());
            if (city == null || city.polityId != to.id) {
                return new SimControl.MailResult(false, "目标城的归属已变化，请示失效。");
            }
        }
        MailType type = switch (question.kind()) {
            case DECLARE_WAR -> MailType.DECLARE_WAR;
            case BETRAYAL -> MailType.BETRAY;
        };
        long counteredMailId = sim.realmDecisions().counteredMail(question);
        if (counteredMailId > 0) {
            DiplomacyMail mail = sim.diplomacy().mail(counteredMailId);
            if (mail == null || !mail.pending() || mail.fromPolityId != to.id || mail.toPolityId != from.id) {
                return new SimControl.MailResult(false, "原外交信已结案或失效，请示已撤下。");
            }
            return executeApprovedCounter(sim, counteredMailId, from.id, type, "");
        }
        var result = execute(sim, from.id, to.id, type);
        return new SimControl.MailResult(result.ok(), result.message());
    }

    /** 玩家在地图上主动宣战。owner 由服务端按当前玩家身份确定。 */
    public static SimControl.MailResult declareFromMap(SimControl ctl, int owner, int target) {
        SandboxSim sim = (SandboxSim) ctl;
        if (!sim.isPlayerPolity(owner)) {
            return new SimControl.MailResult(false, "只有玩家王国可以从地图宣战。");
        }
        var result = sim.diplomacy().executeMapDeclaration(sim, owner, target);
        return new SimControl.MailResult(result.ok(), result.message());
    }

    /** 仅供服务端已核销的军师确认单执行。仍按现时外交关系核验。 */
    public static SimControl.MailResult executeApprovedOrder(SimControl ctl, int from, int to, MailType type) {
        var result = execute((SandboxSim) ctl, from, to, type);
        return new SimControl.MailResult(result.ok(), result.message());
    }

    /** 仅供服务端已核销的军师确认单执行反提。仍检查信件归属与答复状态。 */
    public static SimControl.MailResult executeApprovedCounter(SimControl ctl, long mailId, int responder,
                                                               MailType type, String note) {
        if (!isHostileOrder(type)) return new SimControl.MailResult(false, "没有这种开战反提。");
        SandboxSim sim = (SandboxSim) ctl;
        var result = sim.diplomacy().respond(sim, mailId, responder, MailStatus.COUNTERED, type, note, true);
        return new SimControl.MailResult(result.ok(), result.message());
    }

    static DiplomacyOffice.Result execute(SandboxSim sim, int from, int to, MailType type) {
        if (type == MailType.DECLARE_WAR) return sim.diplomacy().executeDeclaration(sim, from, to);
        if (type == MailType.BETRAY) return sim.diplomacy().executeBetrayal(sim, from, to);
        return DiplomacyOffice.Result.fail("没有这种开战命令。");
    }
}
