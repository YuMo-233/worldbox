package com.yumo233.worldbox.net;

import com.yumo233.worldbox.WorldBoxMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 客户端 → 服务端：玩家圈定了一片地（Item 403 Phase 5）。
 *
 * <p>坐标已归一（{@code x0 <= x1}、{@code z0 <= z1}），拖拽框选与 {@code /worldbox area}
 * 两条路径都经 {@code WorldInfoSource.setArea} 发这个包；服务端写进史官事件并解锁圈地成就。</p>
 */
public record AreaSelectPayload(int x0, int z0, int x1, int z1) implements CustomPacketPayload {

    public static final CustomPacketPayload.Type<AreaSelectPayload> TYPE =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID, "area_select"));

    public static final StreamCodec<RegistryFriendlyByteBuf, AreaSelectPayload> STREAM_CODEC =
            StreamCodec.of(AreaSelectPayload::write, AreaSelectPayload::read);

    private static void write(RegistryFriendlyByteBuf buf, AreaSelectPayload payload) {
        buf.writeVarInt(payload.x0);
        buf.writeVarInt(payload.z0);
        buf.writeVarInt(payload.x1);
        buf.writeVarInt(payload.z1);
    }

    private static AreaSelectPayload read(RegistryFriendlyByteBuf buf) {
        return new AreaSelectPayload(buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readVarInt());
    }

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
