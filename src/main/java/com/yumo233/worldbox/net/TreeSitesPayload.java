package com.yumo233.worldbox.net;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.sandbox.SandboxParams;

import io.netty.handler.codec.DecoderException;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** 有序的区块树表整替。首发、重发和增量都包含已扫描的空区块。 */
public record TreeSitesPayload(long boardId, List<ChunkSites> chunks) implements CustomPacketPayload {
    public static final int MAX_CHUNKS = 256;
    private static final int MAX_WORDS = 4;
    private static final int MAX_CHUNK_SIDE = SandboxParams.MAX_SIZE / SandboxParams.CHUNK_SIZE;

    public static final CustomPacketPayload.Type<TreeSitesPayload> TYPE =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID, "tree_sites"));
    public static final StreamCodec<FriendlyByteBuf, TreeSitesPayload> STREAM_CODEC =
            StreamCodec.of(TreeSitesPayload::write, TreeSitesPayload::read);

    /** bits 的下标为 localX * 16 + localZ，创建后只读。 */
    public record ChunkSites(int x, int z, BitSet bits) {
        public static ChunkSites fromSites(int chunkX, int chunkZ, long[] sites) {
            BitSet bits = new BitSet();
            for (long site : sites) {
                int x = (int) (site >> 32), z = (int) site;
                if ((x >> 4) == chunkX && (z >> 4) == chunkZ) {
                    bits.set((x & 15) * 16 + (z & 15));
                }
            }
            return new ChunkSites(chunkX, chunkZ, bits);
        }
    }

    public TreeSitesPayload {
        chunks = List.copyOf(chunks);
        if (chunks.size() > MAX_CHUNKS) {
            throw new IllegalArgumentException("树表批次区块数超限: " + chunks.size());
        }
    }

    private static void write(FriendlyByteBuf buf, TreeSitesPayload payload) {
        buf.writeVarLong(payload.boardId);
        buf.writeVarInt(payload.chunks.size());
        for (ChunkSites chunk : payload.chunks) {
            buf.writeVarInt(chunk.x());
            buf.writeVarInt(chunk.z());
            long[] words = chunk.bits().toLongArray();
            buf.writeByte(words.length);
            for (long word : words) buf.writeLong(word);
        }
    }

    private static TreeSitesPayload read(FriendlyByteBuf buf) {
        long boardId = buf.readVarLong();
        int count = buf.readVarInt();
        if (count < 0 || count > MAX_CHUNKS) {
            throw new DecoderException("树表批次区块数不合法: " + count);
        }
        List<ChunkSites> chunks = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            int x = buf.readVarInt(), z = buf.readVarInt();
            if (x < 0 || x >= MAX_CHUNK_SIDE || z < 0 || z >= MAX_CHUNK_SIDE) {
                throw new DecoderException("树表区块坐标不合法: " + x + ", " + z);
            }
            int length = buf.readUnsignedByte();
            if (length > MAX_WORDS) {
                throw new DecoderException("树表区块位图长度不合法: " + length);
            }
            long[] words = new long[length];
            for (int j = 0; j < length; j++) words[j] = buf.readLong();
            chunks.add(new ChunkSites(x, z, BitSet.valueOf(words)));
        }
        return new TreeSitesPayload(boardId, chunks);
    }

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
