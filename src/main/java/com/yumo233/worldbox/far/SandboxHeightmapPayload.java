package com.yumo233.worldbox.far;

import com.yumo233.worldbox.WorldBoxMod;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 高度图的一个分片。整张高度图压完还有几百 KB，一次塞进一个包会超过协议上限，
 * 所以按 {@link #MAX_PART_BYTES} 切片，客户端收齐了再拼。
 *
 * @param boardId    本局编号，与真实树表共用
 * @param transferId 这一次传输的编号，客户端靠它分辨「新的一张图」和「上一张的残片」
 * @param partIndex  第几片（从 0 起）
 * @param partCount  一共几片
 * @param totalBytes 拼起来以后一共多少字节
 * @param data       这一片的字节
 */
public record SandboxHeightmapPayload(long boardId, int transferId, int partIndex, int partCount,
                                      int totalBytes, byte[] data) implements CustomPacketPayload {
    /** 单片最大字节数：留足余量，远低于协议的单包上限。 */
    public static final int MAX_PART_BYTES = 128 * 1024;
    /** 整张图最大字节数（防御异常包，正常几百 KB）。 */
    public static final int MAX_TOTAL_BYTES = 64 * 1024 * 1024;
    /** 最多几片。 */
    public static final int MAX_PARTS = 4096;

    public static final CustomPacketPayload.Type<SandboxHeightmapPayload> TYPE =
            new CustomPacketPayload.Type<>(
                    ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID, "sandbox_heightmap"));

    public static final StreamCodec<FriendlyByteBuf, SandboxHeightmapPayload> STREAM_CODEC =
            StreamCodec.of(SandboxHeightmapPayload::write, SandboxHeightmapPayload::read);

    public static void write(FriendlyByteBuf buf, SandboxHeightmapPayload payload) {
        buf.writeVarLong(payload.boardId);
        buf.writeVarInt(payload.transferId);
        buf.writeVarInt(payload.partIndex);
        buf.writeVarInt(payload.partCount);
        buf.writeVarInt(payload.totalBytes);
        buf.writeByteArray(payload.data);
    }

    public static SandboxHeightmapPayload read(FriendlyByteBuf buf) {
        long boardId = buf.readVarLong();
        int transferId = buf.readVarInt();
        int partIndex = buf.readVarInt();
        int partCount = buf.readVarInt();
        int totalBytes = buf.readVarInt();
        if (partCount <= 0 || partCount > MAX_PARTS || partIndex < 0 || partIndex >= partCount
                || totalBytes < 0 || totalBytes > MAX_TOTAL_BYTES) {
            throw new io.netty.handler.codec.DecoderException(
                    "worldbox 高度图分片头不合法: transfer=" + transferId + " part=" + partIndex
                            + "/" + partCount + " total=" + totalBytes);
        }
        byte[] data = buf.readByteArray(MAX_PART_BYTES);
        return new SandboxHeightmapPayload(boardId, transferId, partIndex, partCount, totalBytes, data);
    }

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
