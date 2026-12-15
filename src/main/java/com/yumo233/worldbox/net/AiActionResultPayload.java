package com.yumo233.worldbox.net;

import com.yumo233.worldbox.WorldBoxMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 服务端 → 客户端：AI 参谋动作的回执（工单 §4）。
 *
 * <p>成功 / 失败都发，{@link #message()} 直接给模型看（≤ {@value #MAX_MESSAGE_CHARS} 字）：
 * 工具那边把它原样塞进 {@code ApiToolReply}，玩家和模型看到的是同一句人话。</p>
 */
public record AiActionResultPayload(int actionId, boolean ok, String message) implements CustomPacketPayload {

    public static final CustomPacketPayload.Type<AiActionResultPayload> TYPE =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID, "ai_action_result"));

    /** 回执最长多少字符（工具那边还要再截一次）。 */
    public static final int MAX_MESSAGE_CHARS = 300;

    public static final StreamCodec<RegistryFriendlyByteBuf, AiActionResultPayload> STREAM_CODEC =
            StreamCodec.of(AiActionResultPayload::write, AiActionResultPayload::read);

    public AiActionResultPayload {
        actionId = Math.max(0, actionId);
        message = message == null ? "" : message;
    }

    private static void write(RegistryFriendlyByteBuf buf, AiActionResultPayload payload) {
        buf.writeVarInt(payload.actionId);
        buf.writeBoolean(payload.ok);
        buf.writeUtf(payload.message, MAX_MESSAGE_CHARS);
    }

    private static AiActionResultPayload read(RegistryFriendlyByteBuf buf) {
        int actionId = buf.readVarInt();
        boolean ok = buf.readBoolean();
        String message = buf.readUtf(MAX_MESSAGE_CHARS);
        return new AiActionResultPayload(actionId, ok, message);
    }

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
