package com.yumo233.worldbox.advisor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.sim.MailStatus;
import com.yumo233.worldbox.sim.MailType;

/**
 * 「有新信才说一句」的节流器（{@link MailWatch}）。
 *
 * <p>钉的是工单那条「每轮最多一句 + 冷却，别刷屏」：涨了才说，冷却期内再涨也不说，
 * 不涨就永远不说。</p>
 */
class MailWatchTest {

    private final MailDigestTest.FakeLabels labels = new MailDigestTest.FakeLabels();

    @Test
    void firstSyncWithPendingMailReportsOnce() {
        MailWatch watch = new MailWatch(1000L);
        String report = watch.onView(view(1), 0L, labels);
        assertNotNull(report, "第一次拿到信箱就该提醒");
        assertEquals(MailDigest.headline(view(1), labels), report);
        assertEquals("甲国（2 号）要求你臣服，5 秒内回复", report);
    }

    @Test
    void noPendingMailMeansNoReport() {
        MailWatch watch = new MailWatch();
        assertNull(watch.onView(view(0), 0L, labels), "没有待答复的信就不出声");
        // 后面涨了才算数（lastPending 已被记成 0）
        assertNull(watch.onView(view(0), 10L, labels));
        assertNotNull(watch.onView(view(1), 20L, labels), "从无到有也是新信");
    }

    @Test
    void growthReportsButSteadyAndShrinkingDoNot() {
        MailWatch watch = new MailWatch();
        assertNotNull(watch.onView(view(1), 0L, labels));
        assertNull(watch.onView(view(1), 10L, labels), "数字没涨就不重复说");
        assertNull(watch.onView(view(0), 20L, labels), "信被答复掉了也不说");
        assertNull(watch.onView(view(1), 30L, labels), "回到旧数字也不算新信");
    }

    @Test
    void cooldownSuppressesRepeatsUntilItExpires() {
        MailWatch watch = new MailWatch(1200L);
        assertNotNull(watch.onView(view(1), 0L, labels), "第一次拿到待答复的信就说");
        assertNull(watch.onView(view(2), 100L, labels), "冷却期内的新信先按住");
        assertNull(watch.onView(view(3), 1100L, labels), "差 100 tick 到期也按住");
        assertNotNull(watch.onView(view(3), 1200L, labels), "冷却到期后把欠的那句补上");
        assertNull(watch.onView(view(3), 1300L, labels), "补过之后同一份视图不再说");
    }

    @Test
    void leavingAndReenteringReportsTheFreshMailboxAgain() {
        MailWatch watch = new MailWatch(1200L);
        assertNotNull(watch.onView(view(2), 0L, labels));
        assertNull(watch.onView(null, 10L, labels), "没了就不说");
        assertNotNull(watch.onView(view(2), 2000L, labels), "回到对局算第一次同步，该重新提醒一次");
        assertNull(watch.onView(FakeMailbox.of(0, 1L, List.of()), 3000L, labels), "没王国就不看信箱");
    }

    @Test
    void zeroCooldownReportsEveryGrowth() {
        MailWatch watch = new MailWatch(0L);
        assertNull(watch.onView(view(0), 0L, labels), "空信箱不出声");
        assertNotNull(watch.onView(view(1), 1L, labels));
        assertNotNull(watch.onView(view(2), 2L, labels));
    }

    /** 造一份有 {@code pending} 封待答复信的视图；第一封是「甲国（2 号）要求你臣服，还剩 5 秒」。 */
    private static FakeMailbox view(int pending) {
        List<FakeMailbox.FakeMail> inbox = new ArrayList<>();
        for (int i = 0; i < pending; i++) {
            inbox.add(FakeMailbox.mail(100L + i, "甲国（2 号）", 2, MailType.VASSAL, MailStatus.PENDING, 25L, 5));
        }
        return FakeMailbox.of(30L, inbox);
    }
}
