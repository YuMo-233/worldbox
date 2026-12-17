package com.yumo233.worldbox.advisor;

import java.util.List;

import com.yumo233.worldbox.sim.MailStatus;
import com.yumo233.worldbox.sim.MailType;

/**
 * 单测用的信箱快照。
 *
 * <p>为什么不直接 {@code new DiplomacyViewPayload(...)}：那个 record 实现 {@code CustomPacketPayload}，
 * 单测源集看不到 {@code net.minecraft}，一碰就 {@code NoClassDefFoundError}。纯逻辑层只认
 * {@link MailboxView}，这里给一个同形状的假货。</p>
 */
final class FakeMailbox implements MailboxView {

    record FakeMail(long id, String fromName, String toName, long createdDay, int typeOrdinal,
                    int statusOrdinal, int secondsLeft, String note) implements MailboxView.Mail {}

    record FakeAlliance(String name, int level, List<String> members) implements MailboxView.Alliance {}

    private final int polityId;
    private final long day;
    private final List<FakeMail> inbox;
    private final List<FakeMail> outbox;
    private final List<FakeAlliance> alliances;
    private final List<String> truces;

    FakeMailbox(int polityId, long day, List<FakeMail> inbox, List<FakeMail> outbox,
                List<FakeAlliance> alliances, List<String> truces) {
        this.polityId = polityId;
        this.day = day;
        this.inbox = List.copyOf(inbox);
        this.outbox = List.copyOf(outbox);
        this.alliances = List.copyOf(alliances);
        this.truces = List.copyOf(truces);
    }

    /** 只有收件箱的常规夹具。 */
    static FakeMailbox of(long day, List<FakeMail> inbox) {
        return new FakeMailbox(10, day, inbox, List.of(), List.of(), List.of());
    }

    /** 只有收件箱、指定王国 id 的夹具（0 = 没王国）。 */
    static FakeMailbox of(int polityId, long day, List<FakeMail> inbox) {
        return new FakeMailbox(polityId, day, inbox, List.of(), List.of(), List.of());
    }

    static FakeMail mail(long id, String fromName, int fromPolityId, MailType type, MailStatus status,
                         long createdDay, int secondsLeft) {
        return mail(id, fromName, fromPolityId, type, status, createdDay, secondsLeft, "");
    }

    static FakeMail mail(long id, String fromName, int fromPolityId, MailType type, MailStatus status,
                         long createdDay, int secondsLeft, String note) {
        return new FakeMail(id, fromName, "我的国（10 号）", createdDay, type.ordinal(),
                status.ordinal(), secondsLeft, note);
    }

    @Override
    public int polityId() {
        return polityId;
    }

    @Override
    public long day() {
        return day;
    }

    @Override
    public int pendingInbox() {
        return (int) inbox.stream().filter(mail -> mail.statusOrdinal() == MailStatus.PENDING.ordinal()).count();
    }

    @Override
    public List<FakeMail> inbox() {
        return inbox;
    }

    @Override
    public List<FakeMail> outbox() {
        return outbox;
    }

    @Override
    public List<FakeAlliance> alliances() {
        return alliances;
    }

    @Override
    public List<String> truces() {
        return truces;
    }
}
