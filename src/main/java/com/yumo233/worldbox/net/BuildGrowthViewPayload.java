package com.yumo233.worldbox.net;

import com.yumo233.worldbox.WorldBoxMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** 客户端开始观看（正编号）或关闭（0）建筑覆盖层。 */
public record BuildGrowthViewPayload(long viewId) implements CustomPacketPayload {
    public static final Type<BuildGrowthViewPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID, "build_growth_view"));

    public static final StreamCodec<RegistryFriendlyByteBuf, BuildGrowthViewPayload> STREAM_CODEC =
            StreamCodec.of((buf, payload) -> buf.writeVarLong(payload.viewId),
                    buf -> new BuildGrowthViewPayload(buf.readVarLong()));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
