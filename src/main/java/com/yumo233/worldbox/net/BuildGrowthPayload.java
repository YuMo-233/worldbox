package com.yumo233.worldbox.net;

import com.yumo233.worldbox.WorldBoxMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** 建城生长快照的包体：服务端 → 客户端，纯字节（内容由 {@code build.BuildGrowth} 编解码）。 */
public record BuildGrowthPayload(byte[] data) implements CustomPacketPayload {
    public static final Type<BuildGrowthPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID, "build_growth"));

    public static final StreamCodec<RegistryFriendlyByteBuf, BuildGrowthPayload> STREAM_CODEC =
            StreamCodec.of(BuildGrowthPayload::write, BuildGrowthPayload::read);

    private static void write(RegistryFriendlyByteBuf buf, BuildGrowthPayload payload) {
        buf.writeByteArray(payload.data);
    }

    private static BuildGrowthPayload read(RegistryFriendlyByteBuf buf) {
        return new BuildGrowthPayload(buf.readByteArray(1 << 20));
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
