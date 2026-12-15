package com.yumo233.worldbox.net;

import com.yumo233.worldbox.WorldBoxMod;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 服务端 → 客户端：真实树干的位置表（Item 332）。
 *
 * <p>远景精灵层不再自己拿调色板撒树，而是照这份表画；表里的每一项都是服务端扫描
 * 已加载区块得到的<b>真实树干列</b>（{@code x << 32 | z}）。首次进沙盘发
 * {@code reset=true} 的整表；之后按<b>区块整替</b>发送：一个区块扫完就发该区块的完整结果
 * （包括空结果），客户端先删掉该区块旧站点再写入新站点，树被砍掉也能同步删。</p>
 */
public record TreeSitesPayload(boolean reset, int chunkX, int chunkZ, long[] sites) implements CustomPacketPayload {

    /** 一张棋盘最多 4096 个区块；就算每区块多棵也远小于这个上限。 */
    public static final int MAX_SITES = 65536;

    public static final CustomPacketPayload.Type<TreeSitesPayload> TYPE =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID, "tree_sites"));

    public static final StreamCodec<FriendlyByteBuf, TreeSitesPayload> STREAM_CODEC =
            StreamCodec.of(TreeSitesPayload::write, TreeSitesPayload::read);

    private static void write(FriendlyByteBuf buf, TreeSitesPayload payload) {
        buf.writeBoolean(payload.reset);
        buf.writeVarInt(payload.chunkX);
        buf.writeVarInt(payload.chunkZ);
        buf.writeVarInt(payload.sites.length);
        for (long site : payload.sites) {
            buf.writeLong(site);
        }
    }

    private static TreeSitesPayload read(FriendlyByteBuf buf) {
        boolean reset = buf.readBoolean();
        int chunkX = buf.readVarInt();
        int chunkZ = buf.readVarInt();
        int count = buf.readVarInt();
        if (count < 0 || count > MAX_SITES) {
            throw new io.netty.handler.codec.DecoderException("worldbox 树位置表长度不合法: " + count);
        }
        long[] sites = new long[count];
        for (int i = 0; i < count; i++) {
            sites[i] = buf.readLong();
        }
        return new TreeSitesPayload(reset, chunkX, chunkZ, sites);
    }

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
