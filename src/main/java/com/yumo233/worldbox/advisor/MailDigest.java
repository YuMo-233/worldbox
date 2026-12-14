package com.yumo233.worldbox.advisor;

import java.util.List;

import com.yumo233.worldbox.sim.MailStatus;
import com.yumo233.worldbox.sim.MailType;

/**
 * 把信箱写成给人看的中文短句（工单 Item 123 §3）。
 *
 * <p>三个产出：{@link #digest} 每轮对话前的<b>简报</b>（只挑「没答复的 + 近 3 天新到的」，省 token）、
 * {@link #full} 读信工具的<b>全文</b>、{@link #headline} 新到信的那<b>一句主动汇报</b>。</p>
 *
 * <p>纯函数：只吃 {@link MailboxView}（服务端算好天数的那份）+ 取词器，不碰
 * {@code net.minecraft}，方便单测。所有句子都过 {@link MailLabeler#phrase} 拼语言键，
 * 所以界面与模型看到的是同一套词（英文客户端跟着变英文）。</p>
 */
public final class MailDigest {

    /** 简报最多几行。 */
    public static final int CONTEXT_LIMIT = 6;
    /** 「新到的」窗口：几天内。 */
    public static final int CONTEXT_WINDOW_DAYS = 3;
    /** 全文每边最多几封。 */
    public static final int FULL_LIMIT = 12;
    /** 简报最长多少字符（上下文总共才 1200 字，信箱不能吃掉大半）。 */
    public static final int MAX_CHARS = 300;
    /** 全文最长多少字符（要装得下两边各 {@value #FULL_LIMIT} 行，别跟行数卡互砍）。 */
    public static final int FULL_MAX_CHARS = 900;

    /** 简报头：「信箱：3 封等你答复」。 */
    public static final String KEY_DIGEST_HEADER = "worldbox.diplomacy.digest.header";
    /** 「剩 2 天」。 */
    public static final String KEY_DAYS_LEFT = "worldbox.diplomacy.days_left";
    /** 「等对方答复」。 */
    public static final String KEY_AWAIT_REPLY = "worldbox.diplomacy.await_reply";
    /** 收件行：「第 3 天 · 甲国（2 号）要求你臣服 · 剩 2 天」。 */
    public static final String KEY_ROW_RECEIVED = "worldbox.diplomacy.row.received";
    /** 寄件行：「第 3 天 · 你寄给「甲国（2 号）」 · 威胁 · 等对方答复」。 */
    public static final String KEY_ROW_SENT = "worldbox.diplomacy.row.sent";

    /** 行尾的附言：「（附言：CTR-NOTE-7139）」。 */
    public static final String KEY_ROW_NOTE = "worldbox.diplomacy.row.note";

    /** 行尾附言最多留这么多个字，再长就带省略号（整段附言另有全文字段兜底）。 */
    private static final int NOTE_SUFFIX_MAX = 40;
    /** 全文抬头：「你的信箱（3 封待答复）」。 */
    public static final String KEY_FULL_HEADER = "worldbox.diplomacy.full.header";
    /** 全文里收件那段的标题。 */
    public static final String KEY_FULL_INBOX = "worldbox.diplomacy.full.inbox";
    /** 全文里寄件那段的标题。 */
    public static final String KEY_FULL_OUTBOX = "worldbox.diplomacy.full.outbox";
    /** 一段里没有信。 */
    public static final String KEY_FULL_EMPTY = "worldbox.diplomacy.full.empty";
    /** 全文里一封一行：「[收到 #7] 第 3 天 …」。 */
    public static final String KEY_FULL_ROW = "worldbox.diplomacy.full.row";
    /** 没有王国时。 */
    public static final String KEY_NO_POLITY = "worldbox.diplomacy.no_polity";
    /** 联盟清单标题。 */
    public static final String KEY_ALLIANCE_TITLE = "worldbox.diplomacy.alliance.title";
    /** 既没联盟也没停战。 */
    public static final String KEY_ALLIANCE_NONE = "worldbox.diplomacy.alliance.none";
    /** 联盟一行：「「铁盟」2 级，成员 甲国、乙国」。 */
    public static final String KEY_ALLIANCE_ROW = "worldbox.diplomacy.alliance.row";
    /** 主动汇报那一句：「甲国（2 号）要求你臣服，5 天内回复」。 */
    public static final String KEY_HEADLINE = "worldbox.diplomacy.headline";
    /** 动词前缀，后面接 {@link MailType} 的小写名。 */
    public static final String KEY_VERB_PREFIX = "worldbox.diplomacy.verb.";

    private MailDigest() {}

    /** 每轮对话前注入的简报；没有值得说的信就返回空串（不浪费 token）。 */
    public static String digest(MailboxView view, MailLabeler labels) {
        if (view == null || view.polityId() <= 0) {
            return "";
        }
        StringBuilder out = new StringBuilder();
        int lines = 0;
        for (MailboxView.Mail mail : view.inbox()) {
            if (!relevant(mail, view.day())) {
                continue;
            }
            if (out.isEmpty()) {
                out.append(labels.phrase(KEY_DIGEST_HEADER, view.pendingInbox())).append('\n');
            }
            out.append(line(mail, labels)).append('\n');
            if (++lines >= CONTEXT_LIMIT || out.length() >= MAX_CHARS) {
                break;
            }
        }
        return cut(out.toString(), MAX_CHARS);
    }

    /** 读信工具的全文：收件 + 发件 + 联盟 + 停战。 */
    public static String full(MailboxView view, MailLabeler labels) {
        if (view == null || view.polityId() <= 0) {
            return labels.phrase(KEY_NO_POLITY);
        }
        StringBuilder out = new StringBuilder();
        out.append(labels.phrase(KEY_FULL_HEADER, view.pendingInbox()));
        out.append('\n').append(labels.phrase(KEY_FULL_INBOX)).append('：');
        appendMails(out, view.inbox(), labels, labels.phrase(KEY_FULL_INBOX));
        out.append('\n').append(labels.phrase(KEY_FULL_OUTBOX)).append('：');
        appendMails(out, view.outbox(), labels, labels.phrase(KEY_FULL_OUTBOX));
        out.append('\n').append(alliances(view, labels));
        return cut(out.toString(), FULL_MAX_CHARS);
    }

    private static void appendMails(StringBuilder out, List<? extends MailboxView.Mail> mails,
                                    MailLabeler labels, String tag) {
        if (mails.isEmpty()) {
            out.append(labels.phrase(KEY_FULL_EMPTY));
            return;
        }
        for (int i = 0; i < Math.min(mails.size(), FULL_LIMIT); i++) {
            out.append('\n')
                    .append(labels.phrase(KEY_FULL_ROW, tag, mails.get(i).id(), line(mails.get(i), labels)));
        }
    }

    /** 联盟与停战清单（list_alliances 工具的返回）。 */
    public static String alliances(MailboxView view, MailLabeler labels) {
        if (view == null || view.polityId() <= 0) {
            return labels.phrase(KEY_NO_POLITY);
        }
        StringBuilder out = new StringBuilder(labels.phrase(KEY_ALLIANCE_TITLE)).append('：');
        if (view.alliances().isEmpty() && view.truces().isEmpty()) {
            out.append(labels.phrase(KEY_ALLIANCE_NONE));
            return out.toString();
        }
        for (MailboxView.Alliance alliance : view.alliances()) {
            out.append('\n').append(labels.phrase(KEY_ALLIANCE_ROW, alliance.name(), alliance.level(),
                    String.join("、", alliance.members())));
        }
        for (String truce : view.truces()) {
            out.append('\n').append(truce);
        }
        return cut(out.toString(), MAX_CHARS);
    }

    /**
     * 主动汇报那一句：挑最新一封还没答复的信。
     *
     * <p>形如「甲国（2 号）要求你臣服，5 天内回复」。没有待答复的信返回 {@code null}。</p>
     */
    public static String headline(MailboxView view, MailLabeler labels) {
        if (view == null) {
            return null;
        }
        for (MailboxView.Mail mail : view.inbox()) {
            if (mail.statusOrdinal() != MailStatus.PENDING.ordinal()) {
                continue;
            }
            return labels.phrase(KEY_HEADLINE, mail.fromName(), verb(mail.typeOrdinal(), labels),
                    Math.max(1, mail.daysLeft()));
        }
        return null;
    }

    /** 「第 3 天 · 甲国（2 号）要求你臣服 · 剩 2 天」。 */
    public static String line(MailboxView.Mail mail, MailLabeler labels) {
        boolean pending = mail.statusOrdinal() == MailStatus.PENDING.ordinal();
        String tail = pending
                ? labels.phrase(KEY_DAYS_LEFT, Math.max(0, mail.daysLeft()))
                : labels.status(mail.statusOrdinal());
        return labels.phrase(KEY_ROW_RECEIVED, mail.createdDay(), mail.fromName(),
        return labels.phrase(KEY_ROW_RECEIVED, mail.createdDay(), mail.fromName(),
                verb(mail.typeOrdinal(), labels), tail) + noteSuffix(mail.note(), labels);

    /**
     * 「寄出去的」那一侧的行：「第 3 天 · 你寄给「甲国（2 号）」 · 威胁 · 等对方答复」。
     *
     * <p>跟 {@link #line} 的区别只在动词：这一行是「我做了什么」，动词用事项名本身。</p>
     */
    public static String outline(MailboxView.Mail mail, MailLabeler labels) {
        boolean pending = mail.statusOrdinal() == MailStatus.PENDING.ordinal();
        String tail = pending ? labels.phrase(KEY_AWAIT_REPLY) : labels.status(mail.statusOrdinal());
        return labels.phrase(KEY_ROW_SENT, mail.createdDay(), mail.toName(),
        return labels.phrase(KEY_ROW_SENT, mail.createdDay(), mail.toName(),
                labels.kind(mail.typeOrdinal()), tail) + noteSuffix(mail.note(), labels);

    /** 值得进简报的信：还没答复的，或者近 3 天新到的。 */
    public static boolean relevant(MailboxView.Mail mail, long day) {
        return mail.statusOrdinal() == MailStatus.PENDING.ordinal()
                || day - mail.createdDay() <= CONTEXT_WINDOW_DAYS;
    }

    /** 每类信「对方对我做了什么」的动词短语。 */
    public static String verb(int typeOrdinal, MailLabeler labels) {
        MailType[] all = MailType.values();
        if (typeOrdinal < 0 || typeOrdinal >= all.length) {
            return labels.phrase(KEY_VERB_PREFIX + "unknown");
        }
        return labels.phrase(KEY_VERB_PREFIX + all[typeOrdinal].name().toLowerCase(java.util.Locale.ROOT));
    }

    /**
     * 行尾的附言那一截；没写附言返回空字串（行就跟以前一模一样）。
     *
     * <p>为什么单开一截、不塞进 {@link #KEY_ROW_RECEIVED} / {@link #KEY_ROW_SENT}：那两条文案
     * 已经是固定的 4 占位符格式，动格式会连带动到所有按旧格式读的行。</p>
     */
    private static String noteSuffix(String note, MailLabeler labels) {
        if (note == null || note.isBlank()) {
            return "";
        }
        return labels.phrase(KEY_ROW_NOTE, cut(note, NOTE_SUFFIX_MAX));
    }

    private static String cut(String text, int max) {
        if (text == null || text.length() <= max) {
            return text == null ? "" : text;
        }
        return text.substring(0, max - 1) + "…";
    }
}
