package com.yumo233.worldbox.advisor;


/**
 * 参谋的「有新信就说一句」节流器。
 *
 * <p>判断只看一个数：待答复的信有几封（{@link MailboxView#pendingInbox()}）。
 * 涨了就说一句，同一句在冷却期内不重复说 —— 别刷屏。</p>
 *
 * <p>纯 Java（tick 也当外部输入），单测直接喂数字。</p>
 */
public final class MailWatch {

    /** 60 秒最多一次（20 tick/秒）。 */
    public static final long COOLDOWN_TICKS = 1200L;

    private final long cooldownTicks;

    private int lastPending = -1;
    /** 上次真的说出口时，待答复有几封。冷却期里涨上去的，到期后靠它补说。 */
    private int reportedPending = -1;
    private long lastReportTick = Long.MIN_VALUE;

    public MailWatch() {
        this(COOLDOWN_TICKS);
    }

    public MailWatch(long cooldownTicks) {
        this.cooldownTicks = Math.max(0L, cooldownTicks);
    }

    /**
     * 收到一份新视图时调用。
     *
     * @return 要主动说给玩家的一句；不该说返回 {@code null}
     */
    public String onView(MailboxView view, long tick, MailLabeler labels) {
        if (view == null || view.polityId() <= 0) {
            lastPending = -1;
            reportedPending = -1;
            return null;
        }
        int pending = view.pendingInbox();
        lastPending = pending;
        // 「有没有新信」看的是「比上次说出口时多没多」，不是「比上一份视图多没多」：
        // 冷却期里涨上去的，冷却到期后的第一份视图补说（否则那几封就永远没人提）。
        boolean owesReport = pending > 0 && (reportedPending < 0 || pending > reportedPending);
        if (!owesReport) {
            return null;
        }
        if (lastReportTick != Long.MIN_VALUE && tick - lastReportTick < cooldownTicks) {
            return null;
        }
        String headline = MailDigest.headline(view, labels);
        if (headline == null) {
            return null;
        }
        lastReportTick = tick;
        reportedPending = pending;
        return headline;
    }

    public void reset() {
        lastPending = -1;
        reportedPending = -1;
        lastReportTick = Long.MIN_VALUE;
    }

    /** 上一份视图里待答复的封数（没收到过是 -1）。 */
    public int lastPending() {
        return lastPending;
    }
}
