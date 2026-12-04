package com.yumo233.worldbox.net;

import com.yumo233.worldbox.WorldBoxMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 服务端 → 客户端的模拟快照包（M4）。
 *
 * <p>整份 {@link SimSnapshot} 在服务端编成一段字节，塞进一个包发下去 —— 不切片：
 * 500 座城的快照也就几十 KB，远小于 {@link SimSnapshot#MAX_BYTES}，切片是给高度图那种
 * 几 MB 大件准备的，这里没必要。</p>
 */
public record SimSnapshotPayload(byte[] data) implements CustomPacketPayload {

    public static final CustomPacketPayload.Type<SimSnapshotPayload> TYPE =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID, "sim_snapshot"));

    public static final StreamCodec<RegistryFriendlyByteBuf, SimSnapshotPayload> STREAM_CODEC =
            StreamCodec.of(SimSnapshotPayload::write, SimSnapshotPayload::read);

    private static void write(RegistryFriendlyByteBuf buf, SimSnapshotPayload payload) {
        buf.writeByteArray(payload.data);
    }

    private static SimSnapshotPayload read(RegistryFriendlyByteBuf buf) {
        byte[] data = buf.readByteArray(SimSnapshot.MAX_BYTES);
        return new SimSnapshotPayload(data);
    }

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}