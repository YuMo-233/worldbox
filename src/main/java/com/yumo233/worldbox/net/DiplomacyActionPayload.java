package com.yumo233.worldbox.net;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.sim.MailType;
import com.yumo233.worldbox.sim.SimRules;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 外交面板的<b>上行动作包</b>（客户端 → 服务端）。
 *
 * <p>四个动作共用一条包：列信箱、发信、答复、列联盟。用一条包而不是四条，是因为它们
 * 字段高度重叠（都要说明是哪封信 / 什么类型），多开三条只会多三份 codec 要维护。</p>
 *
 * <p><b>服务端不信这里的任何王国字段</b>：发信人 / 答复人一律按 {@code ServerPlayer}
 * 自己的王国重建，{@link #toPolityId()} 只是「发给谁」，{@link #mailId()} 指向的信也必须
 * 是寄给这个王国的（由 {@code DiplomacyOffice.respond} 校验），客户端传什么都不影响归属。</p>
 *
 * @param action            动作：{@code list / send / respond / alliances}
 * @param toPolityId        发给哪个王国（仅 send 用）
 * @param typeOrdinal       信件类型 {@link MailType} 的 ordinal（仅 send 用，-1 = 没指定）
 * @param note              附言（仅 send 用，最长 {@link SimRules#MAX_MAIL_NOTE_CHARS}）
 * @param mailId            要答复哪封信（仅 respond 用）
 * @param option            答复方式：{@code accept / reject / counter}
 * @param counterTypeOrdinal 反提用哪种类型的信（仅 respond + counter 用，-1 = 没指定）
 */
public record DiplomacyActionPayload(
        String action,
        int toPolityId,
        int typeOrdinal,
        String note,
        long mailId,
        String option,
        int counterTypeOrdinal) implements CustomPacketPayload {

    public static final CustomPacketPayload.Type<DiplomacyActionPayload> TYPE =
            new CustomPacketPayload.Type<>(
                    ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID, "diplomacy_action"));

    public static final String ACTION_LIST = "list";
    public static final String ACTION_SEND = "send";
    public static final String ACTION_RESPOND = "respond";
    public static final String ACTION_ALLIANCES = "alliances";

    public static final String OPTION_ACCEPT = "accept";
    public static final String OPTION_REJECT = "reject";
    public static final String OPTION_COUNTER = "counter";

    private static final int ACTION_LIMIT = 16;
    private static final int OPTION_LIMIT = 16;

    public static final StreamCodec<FriendlyByteBuf, DiplomacyActionPayload> STREAM_CODEC =
            StreamCodec.of(DiplomacyActionPayload::write, DiplomacyActionPayload::read);

    public DiplomacyActionPayload {
        action = action == null ? "" : action.trim();
        note = note == null ? "" : note.trim();
        if (note.length() > SimRules.MAX_MAIL_NOTE_CHARS) {
            // 线上字段就是这个上限（writeUtf 超了会抛），在这里截断比让发包炸掉好
            note = note.substring(0, SimRules.MAX_MAIL_NOTE_CHARS);
        }
        option = option == null ? "" : option.trim();
        toPolityId = Math.max(0, toPolityId);
        typeOrdinal = Math.max(-1, typeOrdinal);
        counterTypeOrdinal = Math.max(-1, counterTypeOrdinal);
    }

    public static DiplomacyActionPayload ofList() {
        return new DiplomacyActionPayload(ACTION_LIST, 0, -1, "", 0L, "", -1);
    }

    public static DiplomacyActionPayload ofAlliances() {
        return new DiplomacyActionPayload(ACTION_ALLIANCES, 0, -1, "", 0L, "", -1);
    }

    public static DiplomacyActionPayload ofSend(int toPolityId, MailType type, String note) {
        return new DiplomacyActionPayload(ACTION_SEND, toPolityId,
                type == null ? -1 : type.ordinal(), note, 0L, "", -1);
    }

    public static DiplomacyActionPayload ofRespond(long mailId, String option, MailType counterType, String note) {
        return new DiplomacyActionPayload(ACTION_RESPOND, 0, -1, note, mailId, option,
                counterType == null ? -1 : counterType.ordinal());
    }
    }

    /** send 要用的信件类型；ordinal 越界返回 {@code null}（服务端按「不认识」拒）。 */
    public MailType mailType() {
        return typeAt(typeOrdinal);
    }

    /** respond + counter 要用的反提类型；没指定返回 {@code null}。 */
    public MailType counterType() {
        return typeAt(counterTypeOrdinal);
    }

    /** ordinal → 枚举的安全转换。 */
    public static MailType typeAt(int ordinal) {
        MailType[] all = MailType.values();
        return ordinal >= 0 && ordinal < all.length ? all[ordinal] : null;
    }

    private static void write(FriendlyByteBuf buf, DiplomacyActionPayload payload) {
        buf.writeUtf(payload.action, ACTION_LIMIT);
        buf.writeVarInt(payload.toPolityId);
        buf.writeVarInt(payload.typeOrdinal);
        buf.writeUtf(payload.note, SimRules.MAX_MAIL_NOTE_CHARS);
        buf.writeVarLong(payload.mailId);
        buf.writeUtf(payload.option, OPTION_LIMIT);
        buf.writeVarInt(payload.counterTypeOrdinal);
    }

    private static DiplomacyActionPayload read(FriendlyByteBuf buf) {
        String action = buf.readUtf(ACTION_LIMIT);
        if (action.isEmpty()) {
            throw new io.netty.handler.codec.DecoderException("worldbox 外交动作不合法：action 不能为空");
        }
        int toPolityId = buf.readVarInt();
        int typeOrdinal = buf.readVarInt();
        String note = buf.readUtf(SimRules.MAX_MAIL_NOTE_CHARS);
        long mailId = buf.readVarLong();
        String option = buf.readUtf(OPTION_LIMIT);
        int counterTypeOrdinal = buf.readVarInt();
        return new DiplomacyActionPayload(action, toPolityId, typeOrdinal, note, mailId, option,
                counterTypeOrdinal);
    }

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
