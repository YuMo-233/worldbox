package com.yumo233.worldbox.net;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.build.BuildGrowth;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** 建城生长包的观看编号和可跨玩家复用的城市数据。 */
public record BuildGrowthPayload(long viewId, byte[] data) implements CustomPacketPayload {
    public static final Type<BuildGrowthPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID, "build_growth"));

    public static final StreamCodec<RegistryFriendlyByteBuf, BuildGrowthPayload> STREAM_CODEC =
            StreamCodec.of(BuildGrowthPayload::write, BuildGrowthPayload::read);

    private static void write(RegistryFriendlyByteBuf buf, BuildGrowthPayload payload) {
        buf.writeVarLong(payload.viewId);
        buf.writeByteArray(payload.data);
    }

    private static BuildGrowthPayload read(RegistryFriendlyByteBuf buf) {
        return new BuildGrowthPayload(buf.readVarLong(), buf.readByteArray(BuildGrowth.MAX_BYTES));
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
