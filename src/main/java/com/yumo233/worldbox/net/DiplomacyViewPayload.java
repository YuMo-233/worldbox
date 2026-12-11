package com.yumo233.worldbox.net;

import java.util.ArrayList;
import java.util.List;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.advisor.MailboxView;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 外交面板的<b>状态包</b>（服务端 → 客户端）。
 *
 * <p>{@code SimSnapshot} 里没有信箱，所以面板和 AI 参谋的「信箱摘要」都靠这一份包。
 * 服务端每 {@code DiplomacyService.PUSH_INTERVAL_TICKS} tick 推一次，动作回执时再单独推一份。</p>
 *
 * <p>天数、剩余时限都按<b>服务端的第几天</b>算好再发，客户端不做日期算术 —— 客户端快照里的
 * 天数可能落后一两 tick，自己算会让「剩 1 天」时有时无。</p>
 *
 * @param polityId     收包人自己的王国 id（没有王国是 0）
 * @param day          服务端的第几天
 * @param canControl   收包人是不是房主/上帝（只影响界面上的提示文案）
 * @param message      最近一次动作的回执（没有就是空串）
 * @param inbox        别人寄给我的信，新的在前
 * @param outbox       我寄出去的信，新的在前
 * @param alliances    全服的联盟（一个王国同时只属于一个联盟，列「我的」永远只有一行）
 * @param truces       我身上的停战期，每项一句人话（如「与「乙国」停战到第 12 天」）
 * @param pendingInbox 还没答复的信有几封（AI 参谋的主动汇报用这个数比对增量）
 * @param vassals      我是宗主的那些政体（名字 + 兵力 + 城数）
 * @param suzerain     我的宗主；独立时为 {@code null}
 */
public record DiplomacyViewPayload(
        int polityId,
        long day,
        boolean canControl,
        String message,
        List<MailView> inbox,
        List<MailView> outbox,
        List<AllianceView> alliances,
        List<TargetView> targets,
        List<String> truces,
        int pendingInbox,
        List<VassalView> vassals,
        SuzerainView suzerain) implements CustomPacketPayload, MailboxView {

    /** 一封信的界面视图。 */
    public record MailView(
            long id,
            int fromPolityId,
            String fromName,
            int toPolityId,
            String toName,
            long createdDay,
            int typeOrdinal,
            int statusOrdinal,
            int daysLeft,
            String note) implements MailboxView.Mail {
    }

    /** 一个联盟的界面视图；{@code members} 是「名字（3 号）」这种人话，不是 id 列表。 */
    public record AllianceView(int id, String name, int level, long foundedDay, List<String> members)
            implements MailboxView.Alliance {
    }

    /**
     * 可以寄信的对象（写信区那几行，点一下就把编号填进输入框）。
     *
     * <p>{@code stanceOrdinal} 是 {@code DiplomacyPanelModel.StanceLabel} 的序号：中立 / 宣战 /
     * 停战 / 盟友 / 我是其宗主 / 我为其附庸。{@code blockedByPolityId} 非 0 表示「已被这个国附庸」，
     * 不能再对它提附庸要求 —— 玩家在面板上就能看见，不必等寄出去被服务端拒。</p>
     */
    public record TargetView(int polityId, String name, int stanceOrdinal, int troops, int cities,
                             int blockedByPolityId, String blockedByName) {
    }

    /** 「我的附庸」栏一行。 */
    public record VassalView(int polityId, String name, int troops, int cities) {
    }

    /** 「我的宗主」栏；独立时整份包里 {@code suzerain == null}。 */
    public record SuzerainView(int polityId, String name) {
    }

    public static final CustomPacketPayload.Type<DiplomacyViewPayload> TYPE =
            new CustomPacketPayload.Type<>(
                    ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID, "diplomacy_view"));

    public static final StreamCodec<FriendlyByteBuf, DiplomacyViewPayload> STREAM_CODEC =
            StreamCodec.of(DiplomacyViewPayload::write, DiplomacyViewPayload::read);

    /** 每边最多带几封（更多也看不过来，AI 摘要更用不上）。 */
    public static final int MAIL_LIMIT = 24;
    public static final int ALLIANCE_LIMIT = 8;
    /** 写信对象最多列几个（面板上写不下更多）。 */
    public static final int TARGET_LIMIT = 8;
    public static final int TRUCE_LIMIT = 8;
    /** 附庸栏最多列几个（与 {@code DiplomacyPanelModel.VASSAL_LIMIT} 同口径）。 */
    public static final int VASSAL_LIMIT = 8;
    public static final int MEMBER_LIMIT = 16;
    public static final int NAME_LIMIT = 32;
    public static final int NOTE_LIMIT = 64;
    public static final int TEXT_LIMIT = 128;
    private static final int LIST_LIMIT = 64;

    public DiplomacyViewPayload {
        message = cut(message, TEXT_LIMIT);
        inbox = cleanMails(inbox);
        outbox = cleanMails(outbox);
        alliances = cleanAlliances(alliances);
        targets = cleanTargets(targets);
        truces = copyStrings(truces);
        vassals = cleanVassals(vassals);
        suzerain = cleanSuzerain(suzerain);
        polityId = Math.max(0, polityId);
        pendingInbox = Math.max(0, pendingInbox);
    }

    /** 没有王国 / 还没开局时的空视图。 */
    public static DiplomacyViewPayload empty(String message) {
        return new DiplomacyViewPayload(0, 0L, false, message, List.of(), List.of(), List.of(),
                List.of(), List.of(), 0, List.of(), null);
    }

    private static MailView clean(MailView mail) {
        return new MailView(mail.id(), mail.fromPolityId(), cut(mail.fromName(), NAME_LIMIT),
                mail.toPolityId(), cut(mail.toName(), NAME_LIMIT), mail.createdDay(),
                mail.typeOrdinal(), mail.statusOrdinal(), Math.max(0, mail.daysLeft()),
                cut(mail.note(), NOTE_LIMIT));
    }

    private static List<MailView> cleanMails(List<MailView> values) {
        if (values == null) {
            return List.of();
        }
        List<MailView> out = new ArrayList<>(Math.min(values.size(), MAIL_LIMIT));
        for (MailView value : values) {
            out.add(clean(value));
            if (out.size() >= MAIL_LIMIT) {
                break;
            }
        }
        return List.copyOf(out);
    }

    private static List<AllianceView> cleanAlliances(List<AllianceView> values) {
        if (values == null) {
            return List.of();
        }
        List<AllianceView> out = new ArrayList<>(Math.min(values.size(), ALLIANCE_LIMIT));
        for (AllianceView value : values) {
            out.add(new AllianceView(value.id(), cut(value.name(), NAME_LIMIT), value.level(),
                    value.foundedDay(), copyStrings(value.members())));
            if (out.size() >= ALLIANCE_LIMIT) {
                break;
            }
        }
        return List.copyOf(out);
    }

    private static List<TargetView> cleanTargets(List<TargetView> values) {
        if (values == null) {
            return List.of();
        }
        List<TargetView> out = new ArrayList<>(Math.min(values.size(), TARGET_LIMIT));
        for (TargetView value : values) {
            out.add(new TargetView(Math.max(0, value.polityId()), cut(value.name(), NAME_LIMIT),
                    value.stanceOrdinal(), Math.max(0, value.troops()), Math.max(0, value.cities()),
                    Math.max(0, value.blockedByPolityId()), cut(value.blockedByName(), NAME_LIMIT)));
            if (out.size() >= TARGET_LIMIT) {
                break;
            }
        }
        return List.copyOf(out);
    }

    private static List<VassalView> cleanVassals(List<VassalView> values) {
        if (values == null) {
            return List.of();
        }
        List<VassalView> out = new ArrayList<>(Math.min(values.size(), VASSAL_LIMIT));
        for (VassalView value : values) {
            out.add(new VassalView(Math.max(0, value.polityId()), cut(value.name(), NAME_LIMIT),
                    Math.max(0, value.troops()), Math.max(0, value.cities())));
            if (out.size() >= VASSAL_LIMIT) {
                break;
            }
        }
        return List.copyOf(out);
    }

    private static SuzerainView cleanSuzerain(SuzerainView value) {
        if (value == null || value.polityId() <= 0) {
            return null;
        }
        return new SuzerainView(value.polityId(), cut(value.name(), NAME_LIMIT));
    }

    private static List<String> copyStrings(List<String> values) {
        if (values == null) {
            return List.of();
        }
        List<String> out = new ArrayList<>(values.size());
        for (String value : values) {
            out.add(cut(value, TEXT_LIMIT));
        }
        return List.copyOf(out);
    }

    /** 按字符截断（notify 文案长一点也只是难看，不能因为超长把整包编码炸掉）。 */
    private static String cut(String value, int max) {
        if (value == null) {
            return "";
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    private static void write(FriendlyByteBuf buf, DiplomacyViewPayload payload) {
        buf.writeVarInt(payload.polityId);
        buf.writeVarLong(payload.day);
        buf.writeBoolean(payload.canControl);
        buf.writeUtf(payload.message, TEXT_LIMIT);
        buf.writeVarInt(payload.pendingInbox);
        writeMails(buf, payload.inbox);
        writeMails(buf, payload.outbox);
        writeAlliances(buf, payload.alliances);
        writeTargets(buf, payload.targets);
        writeStringList(buf, payload.truces, TEXT_LIMIT, TRUCE_LIMIT);
        writeVassals(buf, payload.vassals);
        writeSuzerain(buf, payload.suzerain);
    }

    private static void writeTargets(FriendlyByteBuf buf, List<TargetView> targets) {
        // 读取侧按 TARGET_LIMIT 抛异常，所以这里也截断，别把整包读炸。
        int size = Math.min(targets.size(), TARGET_LIMIT);
        buf.writeVarInt(size);
        for (int i = 0; i < size; i++) {
            TargetView target = targets.get(i);
            buf.writeVarInt(target.polityId());
            buf.writeUtf(target.name(), NAME_LIMIT);
            buf.writeVarInt(target.stanceOrdinal());
            buf.writeVarInt(target.troops());
            buf.writeVarInt(target.cities());
            buf.writeVarInt(target.blockedByPolityId());
            buf.writeUtf(target.blockedByName(), NAME_LIMIT);
        }
    }

    private static void writeVassals(FriendlyByteBuf buf, List<VassalView> vassals) {
        int size = Math.min(vassals.size(), VASSAL_LIMIT);
        buf.writeVarInt(size);
        for (int i = 0; i < size; i++) {
            VassalView vassal = vassals.get(i);
            buf.writeVarInt(vassal.polityId());
            buf.writeUtf(vassal.name(), NAME_LIMIT);
            buf.writeVarInt(vassal.troops());
            buf.writeVarInt(vassal.cities());
        }
    }

    private static void writeSuzerain(FriendlyByteBuf buf, SuzerainView suzerain) {
        // 独立国没有宗主：写一个 false，别写 0 号王国（读侧还得再判一次）。
        if (suzerain == null) {
            buf.writeBoolean(false);
            return;
        }
        buf.writeBoolean(true);
        buf.writeVarInt(suzerain.polityId());
        buf.writeUtf(suzerain.name(), NAME_LIMIT);
    }

    private static DiplomacyViewPayload read(FriendlyByteBuf buf) {
        int polityId = buf.readVarInt();
        long day = buf.readVarLong();
        boolean canControl = buf.readBoolean();
        String message = buf.readUtf(TEXT_LIMIT);
        int pendingInbox = buf.readVarInt();
        List<MailView> inbox = readMails(buf);
        List<MailView> outbox = readMails(buf);
        List<AllianceView> alliances = readAlliances(buf);
        List<TargetView> targets = readTargets(buf);
        List<String> truces = readStringList(buf, TEXT_LIMIT, TRUCE_LIMIT);
        List<VassalView> vassals = readVassals(buf);
        SuzerainView suzerain = readSuzerain(buf);
        return new DiplomacyViewPayload(polityId, day, canControl, message, inbox, outbox,
                alliances, targets, truces, pendingInbox, vassals, suzerain);
    }

    private static List<TargetView> readTargets(FriendlyByteBuf buf) {
        int count = readCount(buf, TARGET_LIMIT);
        List<TargetView> out = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            out.add(new TargetView(buf.readVarInt(), buf.readUtf(NAME_LIMIT), buf.readVarInt(),
                    buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readUtf(NAME_LIMIT)));
        }
        return out;
    }

    private static List<VassalView> readVassals(FriendlyByteBuf buf) {
        int count = readCount(buf, VASSAL_LIMIT);
        List<VassalView> out = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            out.add(new VassalView(buf.readVarInt(), buf.readUtf(NAME_LIMIT), buf.readVarInt(),
                    buf.readVarInt()));
        }
        return out;
    }

    private static SuzerainView readSuzerain(FriendlyByteBuf buf) {
        if (!buf.readBoolean()) {
            return null;
        }
        return new SuzerainView(buf.readVarInt(), buf.readUtf(NAME_LIMIT));
    }

    private static void writeMails(FriendlyByteBuf buf, List<MailView> mails) {
        buf.writeVarInt(mails.size());
        for (MailView mail : mails) {
            buf.writeVarLong(mail.id());
            buf.writeVarInt(mail.fromPolityId());
            buf.writeUtf(mail.fromName(), NAME_LIMIT);
            buf.writeVarInt(mail.toPolityId());
            buf.writeUtf(mail.toName(), NAME_LIMIT);
            buf.writeVarLong(mail.createdDay());
            buf.writeVarInt(mail.typeOrdinal());
            buf.writeVarInt(mail.statusOrdinal());
            buf.writeVarInt(mail.daysLeft());
            buf.writeUtf(mail.note(), NOTE_LIMIT);
        }
    }

    private static List<MailView> readMails(FriendlyByteBuf buf) {
        int count = readCount(buf, MAIL_LIMIT);
        List<MailView> mails = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            mails.add(new MailView(
                    buf.readVarLong(),
                    buf.readVarInt(),
                    buf.readUtf(NAME_LIMIT),
                    buf.readVarInt(),
                    buf.readUtf(NAME_LIMIT),
                    buf.readVarLong(),
                    buf.readVarInt(),
                    buf.readVarInt(),
                    buf.readVarInt(),
                    buf.readUtf(NOTE_LIMIT)));
        }
        return mails;
    }

    private static void writeAlliances(FriendlyByteBuf buf, List<AllianceView> alliances) {
        buf.writeVarInt(alliances.size());
        for (AllianceView alliance : alliances) {
            buf.writeVarInt(alliance.id());
            buf.writeUtf(alliance.name(), NAME_LIMIT);
            buf.writeVarInt(alliance.level());
            buf.writeVarLong(alliance.foundedDay());
            writeStringList(buf, alliance.members(), NAME_LIMIT, MEMBER_LIMIT);
        }
    }

    private static List<AllianceView> readAlliances(FriendlyByteBuf buf) {
        int count = readCount(buf, ALLIANCE_LIMIT);
        List<AllianceView> alliances = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            int id = buf.readVarInt();
            String name = buf.readUtf(NAME_LIMIT);
            int level = buf.readVarInt();
            long foundedDay = buf.readVarLong();
            List<String> members = readStringList(buf, NAME_LIMIT, MEMBER_LIMIT);
            alliances.add(new AllianceView(id, name, level, foundedDay, members));
        }
        return alliances;
    }

    private static void writeStringList(FriendlyByteBuf buf, List<String> values, int lengthLimit, int countLimit) {
        int size = Math.min(values.size(), countLimit);
        buf.writeVarInt(size);
        for (int i = 0; i < size; i++) {
            buf.writeUtf(values.get(i), lengthLimit);
        }
    }

    private static List<String> readStringList(FriendlyByteBuf buf, int lengthLimit, int countLimit) {
        int count = readCount(buf, countLimit);
        List<String> values = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            values.add(buf.readUtf(lengthLimit));
        }
        return values;
    }

    private static int readCount(FriendlyByteBuf buf, int limit) {
        int count = buf.readVarInt();
        if (count < 0 || count > limit) {
            throw new io.netty.handler.codec.DecoderException(
                    "worldbox 外交界面状态不合法: 列表长度 " + count);
        }
        return count;
    }

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
