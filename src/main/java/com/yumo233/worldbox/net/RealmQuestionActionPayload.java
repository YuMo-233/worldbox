package com.yumo233.worldbox.net;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.sim.RealmQuestion;

import io.netty.handler.codec.DecoderException;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.UUID;

/** 客户端请求答复一条请示。真正的王国归属由服务端连接确定。 */
public record RealmQuestionActionPayload(UUID scope, UUID gameId, int ownerPolityId, long questionId,
                                         boolean accept) implements CustomPacketPayload {
    public static final Type<RealmQuestionActionPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID, "realm_question_action"));
    public static final StreamCodec<FriendlyByteBuf, RealmQuestionActionPayload> STREAM_CODEC =
            StreamCodec.of(RealmQuestionActionPayload::write, RealmQuestionActionPayload::read);

    @Override
    public Type<RealmQuestionActionPayload> type() { return TYPE; }

    private static void write(FriendlyByteBuf buf, RealmQuestionActionPayload payload) {
        buf.writeUUID(payload.scope);
        buf.writeUUID(payload.gameId);
        buf.writeVarInt(payload.ownerPolityId);
        buf.writeVarLong(payload.questionId);
        buf.writeBoolean(payload.accept);
    }

    private static RealmQuestionActionPayload read(FriendlyByteBuf buf) {
        UUID scope = buf.readUUID();
        UUID gameId = buf.readUUID();
        int owner = buf.readVarInt();
        long id = buf.readVarLong();
        if (owner <= 0 || id <= 0 || RealmQuestion.NO_GAME.equals(scope) || RealmQuestion.NO_GAME.equals(gameId)) {
            throw new DecoderException("无效的王国请示答复");
        }
        return new RealmQuestionActionPayload(scope, gameId, owner, id, buf.readBoolean());
    }
}
