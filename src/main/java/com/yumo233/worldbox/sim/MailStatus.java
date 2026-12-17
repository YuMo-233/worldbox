package com.yumo233.worldbox.sim;

/**
 * 外交信件的处理状态。顺序固定（存档按 {@link #ordinal()} 写一个字节），只能往后加。
 *
 * <p>{@link #COUNTERED} 表示这封信没被直接答复，而是被「反提」了：收信方新发了一封信，
 * 旧信的 {@code counterId} 指向新的那封，旧信本身就此结案。</p>
 */
public enum MailStatus {
    /** 还没答复。 */
    PENDING,
    /** 收信方接受，效果已经落地。 */
    ACCEPTED,
    /** 收信方拒绝。 */
    REJECTED,
    /** 收信方反提了另一封信。 */
    COUNTERED,
    /** 超过 {@link SimRules#REPLY_WINDOW_TICKS} 个服务端 tick（90 秒 @20tps）没答复，自动作废。 */
    EXPIRED;

    public String label() {
        return switch (this) {
            case PENDING -> "待答复";
            case ACCEPTED -> "已接受";
            case REJECTED -> "已拒绝";
            case COUNTERED -> "已反提";
            case EXPIRED -> "已过期";
        };
    }
}