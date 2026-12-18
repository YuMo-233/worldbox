package com.yumo233.worldbox.sim;

import com.yumo233.worldbox.sim.internal.DiplomacyOffice;
/**
 * 一封信 = 一次外交请求，躺在 {@link DiplomacyOffice} 的信箱里跟着存档走。
 *
 * <p>不做「收件箱 / 发件箱」两份存储：两国各有一份视图，按 {@code from} / {@code to} 过滤同一张表就行。
 * 字段全部可变（{@code status} / {@code counterId} 会随答复改），但除了这两个以外写进去就不再动，
 * 所以存档只需要一条 {@code MailRecord} 往返。</p>
 *
 * <p>纯数据类，不碰 {@code net.minecraft}（模拟核心的约定）。</p>
 */
public final class DiplomacyMail {

    /** 自增 id，从 1 开始，全局唯一，答复时按它定位。 */
    public final long id;

    /** 发信国。 */
    public final int fromPolityId;

    /** 收信国。宣战通牒的收信国就是被打的那一方。 */
    public final int toPolityId;

    public final MailType type;

    /** 发送日（沙盘天数）。 */
    public final long createdDay;

    /**
     * 发送时的服务端 tick 账本值（{@link DiplomacyOffice#tickCount}）。回复窗口按它算
     * （{@link SimRules#REPLY_WINDOW_TICKS}），与游戏速度无关。
     * 不进存档：读档后按读档时刻重记，等于旧信重开一个窗口。
     */
    public final long createdTick;

    public MailStatus status = MailStatus.PENDING;

    /** 反提时指向新的那封信；0 表示没有反提。 */
    public long counterId = 0L;

    /** 玩家 / AI 附的一句话，可以是空串。存盘上限 {@link SimRules#MAX_MAIL_NOTE_CHARS} 个字符。 */
    public String note = "";

    public DiplomacyMail(long id, int fromPolityId, int toPolityId, MailType type, long createdDay,
                         long createdTick) {
        this(id, fromPolityId, toPolityId, type, createdDay, createdTick, MailStatus.PENDING, 0L, "");
    }

    public DiplomacyMail(long id, int fromPolityId, int toPolityId, MailType type, long createdDay,
                         long createdTick, MailStatus status, long counterId, String note) {
        this.id = id;
        this.fromPolityId = fromPolityId;
        this.toPolityId = toPolityId;
        this.type = type;
        this.createdDay = createdDay;
        this.createdTick = createdTick;
        this.status = status == null ? MailStatus.PENDING : status;
        this.counterId = Math.max(0L, counterId);
        this.note = note == null ? "" : note;
    }

    public boolean pending() {
        return status == MailStatus.PENDING;
    }

    /** 这封信是不是 {@code polityId} 发的。 */
    public boolean sentBy(int polityId) {
        return fromPolityId == polityId;
    }

    /** 这封信是不是寄给 {@code polityId} 的。 */
    public boolean addressedTo(int polityId) {
        return toPolityId == polityId;
    }

    /** 一句话摘要，指令回执用。 */
    public String describe() {
        StringBuilder builder = new StringBuilder();
        builder.append('#').append(id)
                .append(' ').append(type.label())
                .append(' ').append(fromPolityId).append("→").append(toPolityId)
                .append(" 第").append(createdDay).append("天")
                .append(' ').append(status.label());
        if (counterId != 0L) {
            builder.append(" 反提#").append(counterId);
        }
        if (!note.isEmpty()) {
            builder.append(" 「").append(note).append('」');
        }
        return builder.toString();
    }

    @Override
    public String toString() {
        return describe();
    }
}