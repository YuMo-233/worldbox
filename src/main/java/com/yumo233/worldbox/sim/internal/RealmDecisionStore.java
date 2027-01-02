package com.yumo233.worldbox.sim.internal;

import com.yumo233.worldbox.sim.RealmQuestion;
import com.yumo233.worldbox.sim.RealmQuestion.Kind;
import com.yumo233.worldbox.sim.RealmQuestion.Receipt;
import com.yumo233.worldbox.sim.RealmQuestion.Status;
import com.yumo233.worldbox.sim.internal.RealmDecisions.Cooldown;
import com.yumo233.worldbox.sim.internal.RealmDecisions.Resolved;
import com.yumo233.worldbox.sim.internal.RealmDecisions.Snapshot;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** 模拟存档末尾的王国请示块。 */
public final class RealmDecisionStore {
    private static final int VERSIONED_PENDING_COUNT = -1;
    private static final int COUNTER_MAIL_VERSION = 1;

    private RealmDecisionStore() {}

    public static void write(DataOutputStream out, Snapshot value) throws IOException {
        out.writeLong(value.gameId().getMostSignificantBits());
        out.writeLong(value.gameId().getLeastSignificantBits());
        out.writeLong(value.nextId());
        boolean hasCounteredMails = !value.counteredMails().isEmpty();
        if (hasCounteredMails) {
            out.writeInt(VERSIONED_PENDING_COUNT);
            out.writeByte(COUNTER_MAIL_VERSION);
        }
        out.writeInt(value.pending().size());
        for (RealmQuestion question : value.pending()) {
            out.writeLong(question.id());
            out.writeInt(question.ownerPolityId());
            out.writeInt(question.fromPolityId());
            out.writeInt(question.targetPolityId());
            out.writeByte(question.kind().ordinal());
            out.writeInt(question.targetCityId());
            out.writeUTF(question.targetName());
            out.writeUTF(question.reason());
            out.writeLong(question.createdDay());
            out.writeLong(question.expiresDay());
            if (hasCounteredMails) out.writeLong(value.counteredMails().getOrDefault(question.id(), 0L));
        }
        out.writeInt(value.resolved().size());
        for (Resolved entry : value.resolved()) {
            out.writeInt(entry.ownerPolityId());
            out.writeLong(entry.receipt().questionId());
            out.writeByte(entry.receipt().status().ordinal());
            out.writeUTF(entry.receipt().message());
        }
        out.writeInt(value.cooldowns().size());
        for (Cooldown entry : value.cooldowns()) {
            out.writeInt(entry.fromPolityId());
            out.writeInt(entry.targetPolityId());
            out.writeLong(entry.untilDay());
        }
    }

    public static Snapshot read(DataInputStream in) throws IOException {
        try {
            return readSnapshot(in);
        } catch (IllegalArgumentException invalid) {
            throw new IOException("无效的王国请示存档", invalid);
        }
    }

    private static Snapshot readSnapshot(DataInputStream in) throws IOException {
        UUID gameId = new UUID(in.readLong(), in.readLong());
        long nextId = in.readLong();
        require(nextId > 0);
        int pendingCount = in.readInt();
        boolean hasCounteredMails = pendingCount == VERSIONED_PENDING_COUNT;
        if (hasCounteredMails) {
            require(in.readUnsignedByte() == COUNTER_MAIL_VERSION);
            pendingCount = in.readInt();
        }
        require(pendingCount >= 0 && pendingCount <= RealmDecisions.MAX_PENDING_AND_COOLDOWNS);
        List<RealmQuestion> pending = new ArrayList<>(pendingCount);
        Map<Long, Long> counteredMails = new HashMap<>();
        Set<Long> ids = new HashSet<>();
        Set<Pair> pairs = new HashSet<>();
        Map<Integer, Integer> ownerCounts = new HashMap<>();
        for (int i = 0; i < pendingCount; i++) {
            RealmQuestion question = new RealmQuestion(gameId, in.readLong(), in.readInt(), in.readInt(),
                    in.readInt(), readEnum(in, Kind.values()), in.readInt(), readText(in, RealmQuestion.MAX_NAME),
                    readText(in, RealmQuestion.MAX_TEXT), in.readLong(), in.readLong());
            require(question.ownerPolityId() == question.fromPolityId() && question.id() < nextId
                    && ids.add(question.id()) && pairs.add(new Pair(question.fromPolityId(), question.targetPolityId()))
                    && ownerCounts.merge(question.ownerPolityId(), 1, Integer::sum) <= RealmQuestion.MAX_PER_POLITY);
            pending.add(question);
            if (hasCounteredMails) {
                long mailId = in.readLong();
                require(mailId >= 0);
                if (mailId > 0) counteredMails.put(question.id(), mailId);
            }
        }
        int receiptCount = boundedCount(in, RealmDecisions.MAX_RESOLVED);
        List<Resolved> resolved = new ArrayList<>(receiptCount);
        for (int i = 0; i < receiptCount; i++) {
            int owner = in.readInt();
            Receipt receipt = new Receipt(in.readLong(), readEnum(in, Status.values()),
                    readText(in, RealmQuestion.MAX_TEXT));
            require(owner > 0 && receipt.questionId() < nextId && ids.add(receipt.questionId())
                    && receipt.status() != Status.STALE);
            resolved.add(new Resolved(owner, receipt));
        }
        int cooldownCount = boundedCount(in, RealmDecisions.MAX_PENDING_AND_COOLDOWNS - pendingCount);
        List<Cooldown> cooldowns = new ArrayList<>(cooldownCount);
        for (int i = 0; i < cooldownCount; i++) {
            Cooldown entry = new Cooldown(in.readInt(), in.readInt(), in.readLong());
            require(entry.fromPolityId() > 0 && entry.targetPolityId() > 0
                    && entry.fromPolityId() != entry.targetPolityId() && entry.untilDay() > 0
                    && pairs.add(new Pair(entry.fromPolityId(), entry.targetPolityId())));
            cooldowns.add(entry);
        }
        if (RealmQuestion.NO_GAME.equals(gameId)) {
            require(nextId == 1 && pending.isEmpty() && resolved.isEmpty() && cooldowns.isEmpty());
            return Snapshot.EMPTY;
        }
        return new Snapshot(gameId, nextId, pending, resolved, cooldowns, counteredMails);
    }

    private static <E extends Enum<E>> E readEnum(DataInputStream in, E[] values) throws IOException {
        int id = in.readUnsignedByte();
        require(id < values.length);
        return values[id];
    }

    private static int boundedCount(DataInputStream in, int max) throws IOException {
        int count = in.readInt();
        require(count >= 0 && count <= max);
        return count;
    }

    private static String readText(DataInputStream in, int limit) throws IOException {
        String text = in.readUTF();
        require(text.length() <= limit);
        return text;
    }

    private static void require(boolean valid) throws IOException {
        if (!valid) throw new IOException("无效的王国请示存档");
    }

    private record Pair(int from, int target) {}
}
