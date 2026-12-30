package com.yumo233.worldbox.sim.internal;

import com.yumo233.worldbox.sim.DiplomacyMail;
import com.yumo233.worldbox.sim.MailStatus;
import com.yumo233.worldbox.sim.MailType;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimRules;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 从已办成的外交事务读回两国间的旧恩与旧怨。日号 -1 表示无记录。 */
public final class DiplomaticMemory {
    public static final String KEY_RELIEF = "worldbox.log.diplomacy_relief";
    public static final String KEY_EARLY_BREAK = "worldbox.log.diplomacy_early_break";
    public static final String KEY_BETRAYAL = "worldbox.log.diplomacy_betrayal_memory";

    static final int NEW_PACT_DAYS = 15;
    static final int EARLY_BREAK_DAYS = 30;
    static final int BETRAYAL_DAYS = 45;
    static final int NEW_PACT_BETRAYAL_DAYS = 60;
    static final int HELP_DAYS = 60;
    static final int RELIEF_INTERVAL_DAYS = 10;
    static final int HELP_RENOWN_DISCOUNT = 10;

    public record Aid(long day, int food) {
        private static final Aid NONE = new Aid(-1, 0);
    }

    /** 方向以调用者为准。冷却结束日当天可以重提结盟。 */
    public record Between(Aid aidSent, Aid aidReceived, long freedomGrantedDay, long freedomReceivedDay,
                          long myRuptureDay, long otherRuptureDay, long trustRecoversDay) {
        public boolean distrusts(long day) {
            return day < trustRecoversDay;
        }

        public boolean remembersHelpFromOther(long day) {
            long lastHelp = Math.max(aidReceived.day(), freedomReceivedDay);
            return lastHelp >= 0 && day - lastHelp < HELP_DAYS && day >= lastHelp
                    && lastHelp > Math.max(myRuptureDay, otherRuptureDay);
        }
    }

    public static Between between(SimControl sim, int self, int other) {
        return sim.diplomacy().memory().between(self, other);
    }

    // 存档只有旧信件切片同时保留日期和双方。负编号仅供序列化，永不进入真实信箱／操作。
    // 导出时只用信件切片剩余容量，一对王国同种同向只保存最近一条，过期后自动收口。
    private static final long RECEIPT_ID = -1;
    private static final String RECEIPT_PREFIX = "worldbox:diplomacy:";
    private static final int SAVED_MAIL_LIMIT = 4096; // SimStateRecord 的读档上限
    private static final int MAX_RECEIPTS = 512;

    enum Kind { JOINED, RUPTURE, RELIEF, FREEDOM, PACT_ENDED }

    private record Key(Kind kind, int from, int to) {}
    private record Receipt(Key key, long day, int value) {}

    private final Map<Key, Receipt> receipts = new LinkedHashMap<>();

    void remember(Kind kind, int from, int to, long day, int value) {
        Key key = new Key(kind, from, to);
        Receipt earlier = receipts.get(key);
        if (earlier != null && earlier.day() > day) {
            return;
        }
        if (kind == Kind.RUPTURE && earlier != null) {
            long previousEnd = earlier.day() + earlier.value();
            value = (int) Math.max(value, previousEnd - day);
        }
        receipts.remove(key);
        receipts.put(key, new Receipt(key, day, value));
        if (receipts.size() > MAX_RECEIPTS) {
            receipts.remove(receipts.keySet().iterator().next());
        }
    }

    long joinedDay(int member, int allianceId, long foundedDay) {
        Receipt joined = receipts.get(new Key(Kind.JOINED, member, allianceId));
        return joined == null ? foundedDay : Math.max(foundedDay, joined.day());
    }

    void clear() {
        receipts.clear();
    }

    void expire(long day) {
        receipts.values().removeIf(receipt -> day - receipt.day() >= HELP_DAYS);
    }

    List<DiplomacyMail> forSave(List<DiplomacyMail> mails) {
        int available = Math.min(receipts.size(), Math.max(0, SAVED_MAIL_LIMIT - mails.size()));
        if (available == 0) {
            return mails;
        }
        List<DiplomacyMail> saved = new ArrayList<>(mails);
        int skip = receipts.size() - available;
        for (Receipt receipt : receipts.values()) {
            if (skip-- > 0) {
                continue;
            }
            Key key = receipt.key();
            saved.add(new DiplomacyMail(RECEIPT_ID, key.from(), key.to(), MailType.THREAT, receipt.day(), 0,
                    MailStatus.ACCEPTED, 0, RECEIPT_PREFIX + key.kind().name() + ":" + receipt.value()));
        }
        return saved;
    }

    boolean restoreReceipt(DiplomacyMail mail) {
        if (mail.id != RECEIPT_ID || mail.type != MailType.THREAT || !mail.note.startsWith(RECEIPT_PREFIX)) {
            return false;
        }
        String[] fields = mail.note.substring(RECEIPT_PREFIX.length()).split(":", 2);
        if (fields.length == 2 && mail.status == MailStatus.ACCEPTED
                && mail.fromPolityId > 0 && mail.toPolityId > 0 && mail.createdDay >= 0) {
            try {
                Kind kind = Kind.valueOf(fields[0]);
                int value = Integer.parseInt(fields[1]);
                if (value >= 0) {
                    remember(kind, mail.fromPolityId, mail.toPolityId, mail.createdDay, value);
                }
            } catch (IllegalArgumentException ignored) {
                // 未识别的内部凭据既不参与结算，也不会出现在信箱。
            }
        }
        return true;
    }

    private record Rupture(long day, long recoversDay) {
        private static final Rupture NONE = new Rupture(-1, -1);
    }

    static final class View {
        private final Map<Long, Aid> reliefs = new LinkedHashMap<>();
        private final Map<Long, Long> freedoms = new LinkedHashMap<>();
        private final Map<Long, Rupture> ruptures = new LinkedHashMap<>();

        Between between(int self, int other) {
            long sent = direction(self, other);
            long received = direction(other, self);
            Rupture mine = ruptures.getOrDefault(sent, Rupture.NONE);
            Rupture theirs = ruptures.getOrDefault(received, Rupture.NONE);
            return new Between(reliefs.getOrDefault(sent, Aid.NONE), reliefs.getOrDefault(received, Aid.NONE),
                    freedoms.getOrDefault(sent, -1L), freedoms.getOrDefault(received, -1L),
                    mine.day(), theirs.day(), Math.max(mine.recoversDay(), theirs.recoversDay()));
        }

        private void noteRupture(int from, int to, long day, int cooldownDays) {
            ruptures.merge(direction(from, to), new Rupture(day, day + cooldownDays),
                    (old, next) -> new Rupture(Math.max(old.day(), next.day()),
                            Math.max(old.recoversDay(), next.recoversDay())));
        }
    }

    View view(List<DiplomacyMail> mails) {
        View view = new View();
        Map<Long, Integer> knownOverlords = new LinkedHashMap<>();
        Map<Long, Long> acceptedAllianceOffers = new LinkedHashMap<>();
        for (DiplomacyMail mail : mails) {
            if (mail.status != MailStatus.ACCEPTED || mail.fromPolityId == mail.toPolityId) {
                continue;
            }
            int from = mail.fromPolityId;
            int to = mail.toPolityId;
            long pair = SimRules.stanceKey(from, to);
            switch (mail.type) {
                case ALLIANCE -> acceptedAllianceOffers.put(pair, mail.createdDay);
                case BREAK_ALLIANCE -> {
                    Long offeredDay = acceptedAllianceOffers.remove(pair);
                    // 旧信仅存发信日。两封已成事的信间隔足够短才推定是早退；新记录按实际退盟日生效。
                    if (offeredDay != null && mail.createdDay - offeredDay < NEW_PACT_DAYS
                            && !receipts.containsKey(new Key(Kind.PACT_ENDED, from, to))) {
                        view.noteRupture(from, to, mail.createdDay, EARLY_BREAK_DAYS);
                    }
                }
                case BETRAY -> {
                    acceptedAllianceOffers.remove(pair);
                    knownOverlords.remove(pair);
                    view.noteRupture(from, to, mail.createdDay, BETRAYAL_DAYS);
                }
                case VASSAL -> knownOverlords.put(pair, from);
                case RELEASE_VASSAL -> {
                    Integer overlord = knownOverlords.remove(pair);
                    if (overlord != null) {
                        int formerVassal = overlord == from ? to : from;
                        view.freedoms.merge(direction(overlord, formerVassal), mail.createdDay, Math::max);
                    }
                }
                default -> { }
            }
        }
        for (Receipt receipt : receipts.values()) {
            Key key = receipt.key();
            long direction = direction(key.from(), key.to());
            switch (key.kind()) {
                case RELIEF -> view.reliefs.put(direction, new Aid(receipt.day(), receipt.value()));
                case FREEDOM -> view.freedoms.merge(direction, receipt.day(), Math::max);
                case RUPTURE -> view.noteRupture(key.from(), key.to(), receipt.day(), receipt.value());
                case JOINED, PACT_ENDED -> { }
            }
        }
        return view;
    }

    private static long direction(int from, int to) {
        return ((long) from << 32) | Integer.toUnsignedLong(to);
    }
}
