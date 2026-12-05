package com.yumo233.worldbox.net;

import com.yumo233.worldbox.WorldBoxMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 客户端 → 服务端：在这个坐标投一个部落（M6 选点）。
 *
 * <p>服务端才做合法性判定，客户端只带意图。名字可以空（服务端补默认）。</p>
 */
public record PlaceTribePayload(int x, int z, String name) implements CustomPacketPayload {

    public static final CustomPacketPayload.Type<PlaceTribePayload> TYPE =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID, "place_tribe"));

    public static final StreamCodec<RegistryFriendlyByteBuf, PlaceTribePayload> STREAM_CODEC =
            StreamCodec.of(PlaceTribePayload::write, PlaceTribePayload::read);

    private static void write(RegistryFriendlyByteBuf buf, PlaceTribePayload payload) {
        buf.writeVarInt(payload.x);
        buf.writeVarInt(payload.z);
        buf.writeUtf(payload.name == null ? "" : payload.name, 24);
    }

    private static PlaceTribePayload read(RegistryFriendlyByteBuf buf) {
        int x = buf.readVarInt();
        int z = buf.readVarInt();
        if (x < 0 || z < 0 || x > 2048 || z > 2048) {
            throw new io.netty.handler.codec.DecoderException("worldbox 投部落坐标不合法: x=" + x + " z=" + z);
        }
        String name = buf.readUtf(24);
        return new PlaceTribePayload(x, z, name);
    }

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
