package com.yumo233.worldbox.advisor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.sim.MailStatus;
import com.yumo233.worldbox.sim.MailType;

/**
 * 参谋看的信箱摘要（{@link MailDigest}）。
 *
 * <p>这里钉的是「省 token 且不丢事」：只列未回复 + 近 3 天新到的、最多 6 行；
 * 全文最多 12 封；所有句子走语言键（由 {@link MailLabeler#phrase} 拼），不在这里写死文案。</p>
 */
class MailDigestTest {

    private final FakeLabels labels = new FakeLabels();

    @Test
    void digestKeepsOnlyPendingAndRecentMails() {
        FakeMailbox view = view(10L, List.of(
                mail(1L, "甲国（2 号）", 2, MailType.VASSAL, MailStatus.PENDING, 3L, 2),
                mail(2L, "乙国（3 号）", 3, MailType.THREAT, MailStatus.ACCEPTED, 2L, 0),
                mail(3L, "丙国（4 号）", 4, MailType.PEACE, MailStatus.ACCEPTED, 8L, 0),
                mail(4L, "丁国（5 号）", 5, MailType.ALLIANCE, MailStatus.EXPIRED, 1L, 0)),
                List.of());

        String text = MailDigest.digest(view, labels);

        assertTrue(text.contains("甲国（2 号）要求你臣服"), "未回复的必须列：" + text);
        assertFalse(text.contains("乙国（3 号）"), "8 天前又早处理过，不该再占上下文：" + text);
        assertTrue(text.contains("丙国（4 号）"), "近 3 天新到的即使已处理也要让参谋知道：" + text);
        assertFalse(text.contains("丁国（5 号）"), "过期又早的旧信不该进简报：" + text);
        assertTrue(text.contains("信箱：1 封"), "头行要带待答复封数：" + text);
    }

    @Test
    void digestStopsAtSixRowsAndMentionsHowManyWait() {
        List<FakeMailbox.FakeMail> inbox = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            inbox.add(mail(100L + i, "国" + i, i + 1, MailType.THREAT, MailStatus.PENDING, 10L, 5));
        }
        String text = MailDigest.digest(view(10L, inbox, List.of()), labels);

        long rows = text.lines().filter(line -> line.startsWith("第 ")).count();
        assertEquals(MailDigest.CONTEXT_LIMIT, rows, "最多 6 行，别把整只信箱倒给模型：" + text);
        assertTrue(text.contains("信箱：10 封"), "待答复总数仍要说全：" + text);
    }

    @Test
    void digestIsBlankWithoutAKingdomOrMail() {
        assertEquals("", MailDigest.digest(null, labels));
        assertEquals("", MailDigest.digest(FakeMailbox.of(0, 10L, List.of(mail(1L, "甲", 1, MailType.THREAT,
                MailStatus.PENDING, 1L, 3))), labels), "没王国就别塞摘要");
        assertEquals("", MailDigest.digest(view(10L, List.of(), List.of()), labels), "没信就不占上下文");
        assertEquals("", MailDigest.digest(view(10L, List.of(mail(1L, "甲", 1, MailType.THREAT,
                MailStatus.ACCEPTED, 1L, 0)), List.of()), labels), "全是旧的处理过的信也不占上下文");
    }

    @Test
    void headlineNamesTheLatestPendingMail() {
        FakeMailbox view = view(10L, List.of(
                mail(1L, "甲国（2 号）", 2, MailType.DECLARE_WAR, MailStatus.ACCEPTED, 9L, 0),
                mail(2L, "乙国（3 号）", 3, MailType.VASSAL, MailStatus.PENDING, 9L, 0)),
                List.of());

        String headline = MailDigest.headline(view, labels);

        assertEquals("乙国（3 号）要求你臣服，1 秒内回复", headline, "剩 0 秒也要说 1 秒内，见报就得回");
        assertNull(MailDigest.headline(view(10L, List.of(), List.of()), labels));
        assertNull(MailDigest.headline(null, labels));
    }

    @Test
    void fullMailboxListsReceivedAndSent() {
        FakeMailbox view = new FakeMailbox(10, 25L,
                List.of(mail(1L, "甲国（2 号）", 2, MailType.THREAT, MailStatus.PENDING, 22L, 3)),
                List.of(mail(2L, "乙国（3 号）", 3, MailType.PEACE, MailStatus.PENDING, 24L, 5)),
                List.of(), List.of());

        String text = MailDigest.full(view, labels);

        assertTrue(text.contains("收到"), text);
        assertTrue(text.contains("寄出"), text);
        assertTrue(text.contains("[收到 #1]"), text);
        assertTrue(text.contains("[寄出 #2]"), text);
        assertTrue(text.contains("威胁过你") || text.contains("威胁") && text.contains("甲国"), text);
    }

    @Test
    void fullMailboxCapsRowsAndSaysWhenEmpty() {
        List<FakeMailbox.FakeMail> many = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            many.add(mail(i, "国" + i, i + 1, MailType.THREAT, MailStatus.PENDING, 1L, 2));
        }
        String text = MailDigest.full(view(1L, many, many), labels);
        long rows = text.lines().filter(line -> line.startsWith("[")).count();
        assertEquals(MailDigest.FULL_LIMIT * 2L, rows, "收发各最多 12 封：" + text);

        String empty = MailDigest.full(view(1L, List.of(), List.of()), labels);
        assertTrue(empty.contains("（空）"), "空信箱也要明说：" + empty);
        assertEquals("你还没有王国", MailDigest.full(null, labels));
    }

    @Test
    void alliancesTextSaysNoneOrListsMembers() {
        assertEquals("联盟与停战：既没联盟也没停战", MailDigest.alliances(view(1L, List.of(), List.of()), labels));

        FakeMailbox withAllies = new FakeMailbox(1, 30L, List.of(), List.of(),
                List.of(new FakeMailbox.FakeAlliance("北方同盟", 2, List.of("甲国", "乙国"))),
                List.of("与「丙国」停战到第 40 天"));
        String text = MailDigest.alliances(withAllies, labels);
        assertTrue(text.contains("「北方同盟」2 级，成员 甲国、乙国"), text);
        assertTrue(text.contains("与「丙国」停战到第 40 天"), text);
    }

    @Test
    void verbFallsBackOnUnknownOrdinal() {
        assertEquals("给你寄了封信", MailDigest.verb(-1, labels));
        assertEquals("给你寄了封信", MailDigest.verb(MailType.values().length, labels));
        assertEquals("要求你臣服", MailDigest.verb(MailType.VASSAL.ordinal(), labels));
    }

    // ------------------------------------------------------------------ 夹具

    private static FakeMailbox view(long day, List<FakeMailbox.FakeMail> inbox,
                                    List<FakeMailbox.FakeMail> outbox) {
        return new FakeMailbox(10, day, inbox, outbox, List.of(), List.of());
    }

    private static FakeMailbox.FakeMail mail(long id, String fromName, int fromPolityId,
                                             MailType type, MailStatus status, long createdDay,
                                             int secondsLeft) {
        return FakeMailbox.mail(id, fromName, fromPolityId, type, status, createdDay, secondsLeft);
    }

    /** 单测用的「语言文件」：键 → 中文句子，跟真语言文件的参数顺序一致。 */
    static final class FakeLabels implements MailLabeler {

        @Override
        public String kind(int typeOrdinal) {
            MailType[] all = MailType.values();
            return typeOrdinal >= 0 && typeOrdinal < all.length ? all[typeOrdinal].label() : "未知";
        }

        @Override
        public String status(int statusOrdinal) {
            MailStatus[] all = MailStatus.values();
            return statusOrdinal >= 0 && statusOrdinal < all.length ? all[statusOrdinal].label() : "未知";
        }

        @Override
        public String phrase(String key, Object... args) {
            return switch (key) {
                case MailDigest.KEY_DIGEST_HEADER -> "信箱：" + args[0] + " 封等你答复";
                case MailDigest.KEY_SECONDS_LEFT -> "还剩 " + args[0] + " 秒";
                case MailDigest.KEY_AWAIT_REPLY -> "等对方答复";
                case MailDigest.KEY_ROW_RECEIVED -> "第 " + args[0] + " 天 · " + args[1] + args[2] + " · " + args[3];
                case MailDigest.KEY_ROW_SENT -> "第 " + args[0] + " 天 · 你寄给「" + args[1] + "」 · " + args[2] + " · " + args[3];
                case MailDigest.KEY_FULL_HEADER -> "你的信箱（" + args[0] + " 封等你答复）";
                case MailDigest.KEY_FULL_INBOX -> "收到";
                case MailDigest.KEY_FULL_OUTBOX -> "寄出";
                case MailDigest.KEY_FULL_EMPTY -> "（空）";
                case MailDigest.KEY_FULL_ROW -> "[" + args[0] + " #" + args[1] + "] " + args[2];
                case MailDigest.KEY_NO_POLITY -> "你还没有王国";
                case MailDigest.KEY_ALLIANCE_TITLE -> "联盟与停战";
                case MailDigest.KEY_ALLIANCE_NONE -> "既没联盟也没停战";
                case MailDigest.KEY_ALLIANCE_ROW -> "「" + args[0] + "」" + args[1] + " 级，成员 " + args[2];
                case MailDigest.KEY_HEADLINE -> "" + args[0] + args[1] + "，" + args[2] + " 秒内回复";
                case "worldbox.diplomacy.verb.declare_war" -> "向你宣战";
                case "worldbox.diplomacy.verb.peace" -> "求和";
                case "worldbox.diplomacy.verb.alliance" -> "想结盟";
                case "worldbox.diplomacy.verb.break_alliance" -> "想退盟";
                case "worldbox.diplomacy.verb.betray" -> "背叛了你";
                case "worldbox.diplomacy.verb.vassal" -> "要求你臣服";
                case "worldbox.diplomacy.verb.threat" -> "威胁过你";
                default -> "给你寄了封信";
            };
        }
    }
}
