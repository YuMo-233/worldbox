package com.yumo233.worldbox.net;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.sim.RealmQuestion;
import com.yumo233.worldbox.sim.RealmQuestion.Receipt;

import io.netty.handler.codec.DecoderException;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** 指定连接的私有视图。最近结案和本次按钮答复各自携带。 */
public record RealmQuestionViewPayload(UUID viewerId, UUID scope, UUID memoryId, int round,
                                       UUID gameId, int ownerPolityId, List<RealmQuestion> questions,
                                       Receipt latest, Receipt reply) implements CustomPacketPayload {
    public static final Type<RealmQuestionViewPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID, "realm_question_view"));
    public static final StreamCodec<FriendlyByteBuf, RealmQuestionViewPayload> STREAM_CODEC =
            StreamCodec.of(RealmQuestionViewPayload::write, RealmQuestionViewPayload::read);

    public RealmQuestionViewPayload {
        questions = List.copyOf(questions);
    }

    @Override
    public Type<RealmQuestionViewPayload> type() { return TYPE; }

    static RealmQuestionViewPayload closed(UUID viewerId) {
        return new RealmQuestionViewPayload(viewerId, RealmQuestion.NO_GAME, RealmQuestion.NO_GAME, 0,
                RealmQuestion.NO_GAME, 0, List.of(), null, null);
    }

    private static void write(FriendlyByteBuf buf, RealmQuestionViewPayload payload) {
        buf.writeUUID(payload.viewerId);
        buf.writeUUID(payload.scope);
        buf.writeUUID(payload.memoryId);
        buf.writeVarInt(payload.round);
        buf.writeUUID(payload.gameId);
        buf.writeVarInt(payload.ownerPolityId);
        buf.writeVarInt(payload.questions.size());
        for (RealmQuestion q : payload.questions) {
            buf.writeVarLong(q.id());
            buf.writeVarInt(q.fromPolityId());
            buf.writeVarInt(q.targetPolityId());
            buf.writeEnum(q.kind());
            buf.writeVarInt(q.targetCityId());
            buf.writeUtf(q.targetName(), RealmQuestion.MAX_NAME);
            buf.writeUtf(q.reason(), RealmQuestion.MAX_TEXT);
            buf.writeVarLong(q.createdDay());
            buf.writeVarLong(q.expiresDay());
        }
        writeReceipt(buf, payload.latest);
        writeReceipt(buf, payload.reply);
    }

    private static RealmQuestionViewPayload read(FriendlyByteBuf buf) {
        UUID viewer = buf.readUUID();
        UUID scope = buf.readUUID();
        UUID memoryId = buf.readUUID();
        int round = buf.readVarInt();
        UUID gameId = buf.readUUID();
        int owner = buf.readVarInt();
        int count = buf.readVarInt();
        boolean closed = RealmQuestion.NO_GAME.equals(scope);
        if (round < 0 || count < 0 || count > RealmQuestion.MAX_PER_POLITY
                || (closed ? owner != 0 : owner <= 0) || (closed && count != 0)) {
            throw new DecoderException("无效的王国请示视图");
        }
        List<RealmQuestion> questions = new ArrayList<>(count);
        Set<Long> ids = new HashSet<>();
        try {
            for (int i = 0; i < count; i++) {
                RealmQuestion question = new RealmQuestion(gameId, buf.readVarLong(), owner,
                        buf.readVarInt(), buf.readVarInt(), readEnum(buf, RealmQuestion.Kind.values()),
                        buf.readVarInt(), buf.readUtf(RealmQuestion.MAX_NAME), buf.readUtf(RealmQuestion.MAX_TEXT),
                        buf.readVarLong(), buf.readVarLong());
                if (question.fromPolityId() != owner || !ids.add(question.id())) {
                    throw new DecoderException("无效的王国请示身份");
                }
                questions.add(question);
            }
            Receipt latest = readReceipt(buf);
            Receipt reply = readReceipt(buf);
            if (closed && (latest != null || reply != null)) throw new DecoderException("已关闭的王国请示视图");
            return new RealmQuestionViewPayload(viewer, scope, memoryId, round, gameId, owner, questions, latest, reply);
        } catch (IllegalArgumentException invalid) {
            throw new DecoderException("无效的王国请示", invalid);
        }
    }

    private static void writeReceipt(FriendlyByteBuf buf, Receipt receipt) {
        buf.writeBoolean(receipt != null);
        if (receipt != null) {
            buf.writeVarLong(receipt.questionId());
            buf.writeEnum(receipt.status());
            buf.writeUtf(receipt.message(), RealmQuestion.MAX_TEXT);
        }
    }

    private static Receipt readReceipt(FriendlyByteBuf buf) {
        if (!buf.readBoolean()) return null;
        return new Receipt(buf.readVarLong(), readEnum(buf, RealmQuestion.Status.values()),
                buf.readUtf(RealmQuestion.MAX_TEXT));
    }

    private static <E extends Enum<E>> E readEnum(FriendlyByteBuf buf, E[] values) {
        int id = buf.readVarInt();
        if (id < 0 || id >= values.length) throw new DecoderException("无效的王国请示枚举");
        return values[id];
    }
}
