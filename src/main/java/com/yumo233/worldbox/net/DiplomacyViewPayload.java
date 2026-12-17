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
 * @param alliances    我参加的联盟
 * @param truces       我身上的停战期，每项一句人话（如「与「乙国」停战到第 12 天」）
 * @param pendingInbox 还没答复的信有几封（AI 参谋的主动汇报用这个数比对增量）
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
        VassalView overlord,
        List<VassalView> vassals) implements CustomPacketPayload, MailboxView {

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
            int secondsLeft,
            String note) implements MailboxView.Mail {
    }

    /**
     * 一个联盟的界面视图；{@code members} 是「名字（3 号）」这种人话，不是 id 列表。
     *
     * <p>{@code colorArgb} 就是服务端 {@code Alliance.colorArgb} 的原值 —— 地图联盟图层拿它上色，
     * 不许客户端再自己编一套色板（用户口径：客户端只要服务端真分配的那个色）。</p>
     */
    public record AllianceView(int id, String name, int level, long foundedDay, List<String> members,
                               int colorArgb)
            implements MailboxView.Alliance {
    }

    /**
     * 目标的立场（面板每行中间那两个字的来源）。
     *
     * <p><b>为什么不直接传 {@code sim.Stance} 的序号</b>：{@code Stance} 是按「两国关系」记的，
     * {@code VASSAL} 不分方向，而界面上一句「我是其宗主」和一句「我为其附庸」是相反的两件事；
     * {@code TENSION} 又没有对应文案，漏到界面上就是一个翻译键或者空白。这里按
     * <b>「从我这个王国出发的一句话」</b>重开一套，一种说法一个值，序号从 0 起（同步按序号走）。</p>
     *
     * <p>语言键 {@code worldbox.diplomacy.stance.<key>}，六个键在 {@code zh_cn} / {@code en_us} 里都已存在。</p>
     */
    public enum StanceView {
        NEUTRAL("neutral"),
        WAR("war"),
        TRUCE("truce"),
        ALLIANCE("alliance"),
        MY_VASSAL("my_vassal"),
        MY_SUZERAIN("my_suzerain");

        private static final StanceView[] VALUES = values();

        /** 语言键后半截；也是日志判据认的那个与语言无关的记号。 */
        public final String key;

        StanceView(String key) {
            this.key = key;
        }

        public String langKey() {
            return "worldbox.diplomacy.stance." + key;
        }

        /** 序号 → 立场；越界（旧包 / 未来值）一律当中立，别把整包读炸。 */
        public static StanceView of(int ordinal) {
            return ordinal >= 0 && ordinal < VALUES.length ? VALUES[ordinal] : NEUTRAL;
        }
    }

    /**
     * 可以寄信的对象（写信区那几行，点一下就把编号填进输入框）。
     *
     * <p><b>每行带四个读数</b>（item 216 打回时这里只有国名）：立场 {@link #stance()}、
     * 兵力 {@link #troops()}、城数 {@link #cities()}，以及「它已经是别人的附庸」这层事实
     * （{@link #suzerainPolityId()} 大于 0 且不是我自己）。
     * 立场是<b>服务端从我这一侧算好的</b>，客户端不再自己从快照反推 —— 面板、AI 参谋读同一份。</p>
     */
    public record TargetView(int polityId, String name, StanceView stance, int troops, int cities,
                            int suzerainPolityId, String suzerainName) {

        public TargetView {
            polityId = Math.max(0, polityId);
            name = name == null ? "" : name;
            stance = stance == null ? StanceView.NEUTRAL : stance;
            troops = Math.max(0, troops);
            cities = Math.max(0, cities);
            suzerainPolityId = Math.max(0, suzerainPolityId);
            suzerainName = suzerainName == null ? "" : suzerainName;
        }
    }

    /**
     * 附庸关系的一方（item 208）。面板要「看得见」的就是这几格读数：
     * 国名 / 兵 / 城数 / 距下次上缴几天 / 已经上缴扣掉的兵。
     *
     * <p>{@link #polityId()} 为 0 表示这一方不存在（{@code overlord} 用它表示「我不是附庸」）。
     * {@link #tributeTroops()} 读的是 {@code City.tributeDelta} 的真值，<b>统一取正数</b>：
     * 附庸一侧是「交出去多少」（模拟层里那个数是负的），宗主一侧是「收到多少」。</p>
     */
    public record VassalView(int polityId, String name, int troops, int cities,
                             int daysUntilTribute, int tributeTroops) {

        public static final VassalView NONE = new VassalView(0, "", 0, 0, -1, 0);

        public VassalView {
            polityId = Math.max(0, polityId);
            name = name == null ? "" : name;
            troops = Math.max(0, troops);
            cities = Math.max(0, cities);
            tributeTroops = Math.abs(tributeTroops);
        }

        /** 真有这一方（不是 {@link #NONE}）。 */
        public boolean present() {
            return polityId > 0;
        }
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
    public static final int MEMBER_LIMIT = 16;
    public static final int NAME_LIMIT = 32;
    public static final int NOTE_LIMIT = 64;
    public static final int TEXT_LIMIT = 128;
    /** 面板上最多列几个附庸（行池也就这么几行）。 */
    public static final int VASSAL_LIMIT = 8;
    private static final int LIST_LIMIT = 64;

    public DiplomacyViewPayload {
        message = cut(message, TEXT_LIMIT);
        inbox = cleanMails(inbox);
        outbox = cleanMails(outbox);
        alliances = cleanAlliances(alliances);
        targets = cleanTargets(targets);
        truces = copyStrings(truces);
        polityId = Math.max(0, polityId);
        pendingInbox = Math.max(0, pendingInbox);
        overlord = cleanVassal(overlord);
        vassals = cleanVassals(vassals);
    }

    /** 没有王国 / 还没开局时的空视图。 */
    public static DiplomacyViewPayload empty(String message) {
        return new DiplomacyViewPayload(0, 0L, false, message, List.of(), List.of(), List.of(),
                List.of(), List.of(), 0, VassalView.NONE, List.of());
    }

    /**
     * 兼容构造：没有附庸区块的老调用点（测试 / 早期代码）用这个，两块都给空。
     * 新代码请用 12 参的那个。
     */
    public DiplomacyViewPayload(int polityId, long day, boolean canControl, String message,
                                List<MailView> inbox, List<MailView> outbox,
                                List<AllianceView> alliances, List<TargetView> targets,
                                List<String> truces, int pendingInbox) {
        this(polityId, day, canControl, message, inbox, outbox, alliances, targets, truces,
                pendingInbox, VassalView.NONE, List.of());
    }

    private static MailView clean(MailView mail) {
        return new MailView(mail.id(), mail.fromPolityId(), cut(mail.fromName(), NAME_LIMIT),
                mail.toPolityId(), cut(mail.toName(), NAME_LIMIT), mail.createdDay(),
                mail.typeOrdinal(), mail.statusOrdinal(), Math.max(0, mail.secondsLeft()),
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
                    value.foundedDay(), copyStrings(value.members()), value.colorArgb()));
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
                    value.stance(), value.troops(), value.cities(), value.suzerainPolityId(),
                    cut(value.suzerainName(), NAME_LIMIT)));
            if (out.size() >= TARGET_LIMIT) {
                break;
            }
        }
        return List.copyOf(out);
    }

    private static VassalView cleanVassal(VassalView value) {
        if (value == null || !value.present()) {
            return VassalView.NONE;
        }
        return new VassalView(value.polityId(), cut(value.name(), NAME_LIMIT), value.troops(),
                value.cities(), value.daysUntilTribute(), value.tributeTroops());
    }

    private static List<VassalView> cleanVassals(List<VassalView> values) {
        if (values == null) {
            return List.of();
        }
        List<VassalView> out = new ArrayList<>(Math.min(values.size(), VASSAL_LIMIT));
        for (VassalView value : values) {
            if (value == null || !value.present()) {
                continue;
            }
            out.add(cleanVassal(value));
            if (out.size() >= VASSAL_LIMIT) {
                break;
            }
        }
        return List.copyOf(out);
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
        writeVassal(buf, payload.overlord);
        writeVassals(buf, payload.vassals);
    }

    private static void writeVassal(FriendlyByteBuf buf, VassalView vassal) {
        VassalView view = vassal == null ? VassalView.NONE : vassal;
        buf.writeVarInt(view.polityId());
        buf.writeUtf(view.name(), NAME_LIMIT);
        buf.writeVarInt(view.troops());
        buf.writeVarInt(view.cities());
        buf.writeVarInt(view.daysUntilTribute());
        buf.writeVarInt(view.tributeTroops());
    }

    private static VassalView readVassal(FriendlyByteBuf buf) {
        int polityId = buf.readVarInt();
        String name = buf.readUtf(NAME_LIMIT);
        int troops = buf.readVarInt();
        int cities = buf.readVarInt();
        int daysUntilTribute = buf.readVarInt();
        int tributeTroops = buf.readVarInt();
        return new VassalView(polityId, name, troops, cities, daysUntilTribute, tributeTroops);
    }

    private static void writeVassals(FriendlyByteBuf buf, List<VassalView> vassals) {
        int size = Math.min(vassals.size(), VASSAL_LIMIT);
        buf.writeVarInt(size);
        for (int i = 0; i < size; i++) {
            writeVassal(buf, vassals.get(i));
        }
    }

    private static List<VassalView> readVassals(FriendlyByteBuf buf) {
        int count = readCount(buf, VASSAL_LIMIT);
        List<VassalView> out = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            out.add(readVassal(buf));
        }
        return out;
    }

    private static void writeTargets(FriendlyByteBuf buf, List<TargetView> targets) {
        // 读取侧按 TARGET_LIMIT 抛异常，所以这里也截断，别把整包读炸。
        int size = Math.min(targets.size(), TARGET_LIMIT);
        buf.writeVarInt(size);
        for (int i = 0; i < size; i++) {
            TargetView target = targets.get(i);
            buf.writeVarInt(target.polityId());
            buf.writeUtf(target.name(), NAME_LIMIT);
            buf.writeVarInt(target.stance().ordinal());
            buf.writeVarInt(target.troops());
            buf.writeVarInt(target.cities());
            buf.writeVarInt(target.suzerainPolityId());
            buf.writeUtf(target.suzerainName(), NAME_LIMIT);
        }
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
        VassalView overlord = readVassal(buf);
        List<VassalView> vassals = readVassals(buf);
        return new DiplomacyViewPayload(polityId, day, canControl, message, inbox, outbox,
                alliances, targets, truces, pendingInbox, overlord, vassals);
    }

    private static List<TargetView> readTargets(FriendlyByteBuf buf) {
        int count = readCount(buf, TARGET_LIMIT);
        List<TargetView> out = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            out.add(new TargetView(buf.readVarInt(), buf.readUtf(NAME_LIMIT),
                    StanceView.of(buf.readVarInt()), buf.readVarInt(), buf.readVarInt(),
                    buf.readVarInt(), buf.readUtf(NAME_LIMIT)));
        }
        return out;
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
            buf.writeVarInt(mail.secondsLeft());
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
            buf.writeVarInt(alliance.colorArgb());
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
            int colorArgb = buf.readVarInt();
            List<String> members = readStringList(buf, NAME_LIMIT, MEMBER_LIMIT);
            alliances.add(new AllianceView(id, name, level, foundedDay, members, colorArgb));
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
