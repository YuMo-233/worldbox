package com.yumo233.worldbox.net;

import com.yumo233.worldbox.WorldBoxMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 客户端 → 服务端的「选中了谁」包（M4）。
 *
 * <p>选中状态存在服务端（{@code SimSyncService}），这样 {@code /worldbox ui status}
 * 和 HUD 面板说的是同一件事，也不用客户端自己维护一份会过期的副本。</p>
 */
public record SimSelectPayload(int kind, int id) implements CustomPacketPayload {

    public static final CustomPacketPayload.Type<SimSelectPayload> TYPE =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID, "sim_select"));

    public static final StreamCodec<RegistryFriendlyByteBuf, SimSelectPayload> STREAM_CODEC =
            StreamCodec.of(SimSelectPayload::write, SimSelectPayload::read);

    private static void write(RegistryFriendlyByteBuf buf, SimSelectPayload payload) {
        buf.writeVarInt(payload.kind);
        buf.writeVarInt(payload.id);
    }

    private static SimSelectPayload read(RegistryFriendlyByteBuf buf) {
        int kind = buf.readVarInt();
        int id = buf.readVarInt();
        if (kind < SimSnapshot.SELECT_NONE || kind > SimSnapshot.SELECT_ARMY || id < 0) {
            throw new io.netty.handler.codec.DecoderException("worldbox 选中包不合法: kind=" + kind + " id=" + id);
        }
        return new SimSelectPayload(kind, id);
    }

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}