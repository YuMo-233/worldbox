package com.yumo233.worldbox.sim.internal;

import com.yumo233.worldbox.sim.RealmQuestion;
import com.yumo233.worldbox.sim.RealmQuestion.Kind;
import com.yumo233.worldbox.sim.RealmQuestion.Outcome;
import com.yumo233.worldbox.sim.RealmQuestion.Receipt;
import com.yumo233.worldbox.sim.RealmQuestion.Status;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.IntPredicate;

/** 服务端模拟线程持有的一局王国请示及其处理记录。 */
public final class RealmDecisions {

    public static final int QUESTION_DAYS = 5;
    public static final int COOLDOWN_DAYS = 10;
    static final int MAX_PENDING_AND_COOLDOWNS = 8192;
    // 只保留近期回执。更早的编号已经结案，重发时也不会执行。
    static final int MAX_RESOLVED = 1024;

    private final IntPredicate playerOwned;
    private final IntPredicate living;
    private final Map<Long, RealmQuestion> pending = new LinkedHashMap<>();
    private final Map<Long, Long> counteredMails = new LinkedHashMap<>();
    private final LinkedHashMap<Long, Resolved> resolved = new LinkedHashMap<>();
    private final Map<Pair, Long> cooldowns = new LinkedHashMap<>();
    private UUID gameId = RealmQuestion.NO_GAME;
    private long nextId = 1;
    private long generation;

    public RealmDecisions(IntPredicate playerOwned, IntPredicate living) {
        this.playerOwned = Objects.requireNonNull(playerOwned);
        this.living = Objects.requireNonNull(living);
    }

    /** 同一行动双方只留一条待答。拒绝及超时后，两种主动开战方式共用冷却。 */
    public RealmQuestion propose(long day, int ownerPolityId, int fromPolityId, int targetPolityId,
                                 Kind kind, int targetCityId, String targetName, String reason) {
        return propose(day, ownerPolityId, fromPolityId, targetPolityId, kind, targetCityId, targetName, reason, 0);
    }

    RealmQuestion propose(long day, int ownerPolityId, int fromPolityId, int targetPolityId,
                          Kind kind, int targetCityId, String targetName, String reason, long counteredMailId) {
        advance(day);
        if (day < 0 || day > Long.MAX_VALUE - QUESTION_DAYS || nextId == Long.MAX_VALUE
                || ownerPolityId != fromPolityId || !eligible(ownerPolityId, targetPolityId)
                || kind == null || targetCityId < 0 || counteredMailId < 0) return null;

        Pair pair = new Pair(fromPolityId, targetPolityId);
        if (cooldowns.containsKey(pair)) return null;
        int count = 0;
        for (RealmQuestion question : pending.values()) {
            if (question.ownerPolityId() != ownerPolityId) continue;
            if (question.targetPolityId() == targetPolityId) {
                return question.kind() == kind && question.targetCityId() == targetCityId
                        && counteredMail(question) == counteredMailId ? question : null;
            }
            count++;
        }
        if (count >= RealmQuestion.MAX_PER_POLITY
                || pending.size() + cooldowns.size() >= MAX_PENDING_AND_COOLDOWNS) return null;
        if (RealmQuestion.NO_GAME.equals(gameId)) gameId = UUID.randomUUID();
        RealmQuestion question = new RealmQuestion(gameId, nextId++, ownerPolityId, fromPolityId,
                targetPolityId, kind, targetCityId, targetName, reason, day, day + QUESTION_DAYS);
        pending.put(question.id(), question);
        if (counteredMailId > 0) counteredMails.put(question.id(), counteredMailId);
        return question;
    }

    long counteredMail(RealmQuestion question) {
        return gameId.equals(question.gameId()) ? counteredMails.getOrDefault(question.id(), 0L) : 0L;
    }

    /** 外交决策扫描可用此方法跳过已有待答或正在冷却的对象。 */
    public boolean canPropose(long day, int fromPolityId, int targetPolityId) {
        advance(day);
        if (day < 0 || day > Long.MAX_VALUE - QUESTION_DAYS || nextId == Long.MAX_VALUE
                || !eligible(fromPolityId, targetPolityId)
                || cooldowns.containsKey(new Pair(fromPolityId, targetPolityId))
                || pending.size() + cooldowns.size() >= MAX_PENDING_AND_COOLDOWNS) return false;
        List<RealmQuestion> questions = questions(fromPolityId);
        return questions.size() < RealmQuestion.MAX_PER_POLITY
                && questions.stream().noneMatch(q -> q.targetPolityId() == targetPolityId);
    }

    /** 到期日当天起拒绝答复。离线时也按已经过去的模拟日计算冷却。 */
    public void advance(long day) {
        if (day < 0) return;
        cooldowns.values().removeIf(until -> day >= until);
        for (var iterator = pending.values().iterator(); iterator.hasNext();) {
            RealmQuestion question = iterator.next();
            if (day >= question.expiresDay()) {
                iterator.remove();
                remember(question, Status.EXPIRED, "请示已过期。", question.expiresDay(), day);
            } else if (!eligible(question.ownerPolityId(), question.targetPolityId())) {
                iterator.remove();
                remember(question, Status.CHANGED, "请示的王国归属或目标已经变化。", day, day);
            }
        }
    }

    /** authenticatedOwner 必须来自游戏服务端当前连接的王国归属。 */
    public Receipt reply(UUID requestGame, int requestedOwner, int authenticatedOwner, long id,
                         boolean accept, long day, Function<RealmQuestion, Outcome> confirm) {
        advance(day);
        if (day < 0 || authenticatedOwner <= 0 || authenticatedOwner != requestedOwner
                || !playerOwned.test(authenticatedOwner) || !living.test(authenticatedOwner)
                || !gameId.equals(requestGame)) return stale(id);
        Resolved previous = resolved.get(id);
        if (previous != null && previous.ownerPolityId() == authenticatedOwner) return previous.receipt();
        RealmQuestion question = pending.get(id);
        if (question == null || question.ownerPolityId() != authenticatedOwner) return stale(id);

        Outcome outcome = accept ? Objects.requireNonNull(confirm.apply(question)) : null;
        pending.remove(id);
        return outcome == null
                ? remember(question, Status.REJECTED, "已拒绝请示。", day, day)
                : remember(question, outcome.status(), outcome.message(), day, day);
    }

    public List<RealmQuestion> questions(int ownerPolityId) {
        return pending.values().stream().filter(q -> q.ownerPolityId() == ownerPolityId).toList();
    }

    public Receipt latestReceipt(int ownerPolityId) {
        Receipt latest = null;
        for (Resolved entry : resolved.values()) {
            if (entry.ownerPolityId() == ownerPolityId) latest = entry.receipt();
        }
        return latest;
    }

    public UUID gameId() {
        return gameId;
    }

    /** 区分同一个模拟对象中重新加载的状态，用于淘汰旧连接视图。 */
    public long generation() {
        return generation;
    }

    public Snapshot snapshot() {
        if (RealmQuestion.NO_GAME.equals(gameId)) return Snapshot.EMPTY;
        List<Cooldown> savedCooldowns = new ArrayList<>(cooldowns.size());
        cooldowns.forEach((pair, until) -> savedCooldowns.add(new Cooldown(pair.from(), pair.target(), until)));
        return new Snapshot(gameId, nextId, List.copyOf(pending.values()),
                List.copyOf(resolved.values()), savedCooldowns, counteredMails);
    }

    public void restore(Snapshot snapshot) {
        reset();
        gameId = snapshot.gameId();
        nextId = snapshot.nextId();
        for (RealmQuestion question : snapshot.pending()) pending.put(question.id(), question);
        counteredMails.putAll(snapshot.counteredMails());
        for (Resolved entry : snapshot.resolved()) resolved.put(entry.receipt().questionId(), entry);
        for (Cooldown entry : snapshot.cooldowns()) {
            cooldowns.put(new Pair(entry.fromPolityId(), entry.targetPolityId()), entry.untilDay());
        }
    }

    public void reset() {
        generation++;
        pending.clear();
        counteredMails.clear();
        resolved.clear();
        cooldowns.clear();
        gameId = RealmQuestion.NO_GAME;
        nextId = 1;
    }

    private boolean eligible(int owner, int target) {
        return owner > 0 && target > 0 && owner != target
                && playerOwned.test(owner) && living.test(owner) && living.test(target);
    }

    private Receipt remember(RealmQuestion question, Status status, String message, long since, long now) {
        counteredMails.remove(question.id());
        if (status == Status.REJECTED || status == Status.EXPIRED) {
            long until = since + Math.min(COOLDOWN_DAYS, Long.MAX_VALUE - since);
            if (until > now) cooldowns.put(new Pair(question.fromPolityId(), question.targetPolityId()), until);
        }
        Receipt receipt = new Receipt(question.id(), status, message);
        resolved.put(question.id(), new Resolved(question.ownerPolityId(), receipt));
        if (resolved.size() > MAX_RESOLVED) resolved.pollFirstEntry();
        return receipt;
    }

    private static Receipt stale(long id) {
        return new Receipt(id, Status.STALE, "请示已失效或不属于你的王国。");
    }

    private record Pair(int from, int target) {}

    public record Resolved(int ownerPolityId, Receipt receipt) {}

    public record Cooldown(int fromPolityId, int targetPolityId, long untilDay) {}

    public record Snapshot(UUID gameId, long nextId, List<RealmQuestion> pending,
                           List<Resolved> resolved, List<Cooldown> cooldowns, Map<Long, Long> counteredMails) {
        public static final Snapshot EMPTY = new Snapshot(RealmQuestion.NO_GAME, 1, List.of(), List.of(), List.of());

        public Snapshot(UUID gameId, long nextId, List<RealmQuestion> pending,
                        List<Resolved> resolved, List<Cooldown> cooldowns) {
            this(gameId, nextId, pending, resolved, cooldowns, Map.of());
        }

        public Snapshot {
            Objects.requireNonNull(gameId);
            pending = List.copyOf(pending);
            resolved = List.copyOf(resolved);
            cooldowns = List.copyOf(cooldowns);
            counteredMails = Map.copyOf(counteredMails);
        }
    }
}
