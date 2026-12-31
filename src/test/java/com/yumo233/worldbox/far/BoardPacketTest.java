package com.yumo233.worldbox.far;

import static org.junit.jupiter.api.Assertions.*;

import java.util.BitSet;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.net.TreeSitesPayload;
import com.yumo233.worldbox.net.TreeSitesPayload.ChunkSites;

import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;

class BoardPacketTest {
    @Test
    void terrainAndForestKeepTheSameBoardAcrossPacketBoundaries() {
        long board = (1L << 36) + 7;
        byte[] bytes = {1, 2, 3};
        var terrain = new SandboxHeightmapPayload(board, 99, 1, 2, 5, bytes);
        var bits = new BitSet();
        bits.set(0);
        bits.set(255);
        var trees = new TreeSitesPayload(board, List.of(
                new ChunkSites(0, 0, new BitSet()), new ChunkSites(127, 127, bits)));
        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            SandboxHeightmapPayload.STREAM_CODEC.encode(buffer, terrain);
            TreeSitesPayload.STREAM_CODEC.encode(buffer, trees);
            var decoded = SandboxHeightmapPayload.STREAM_CODEC.decode(buffer);
            assertEquals(board, decoded.boardId());
            assertEquals(99, decoded.transferId());
            assertEquals(1, decoded.partIndex());
            assertEquals(2, decoded.partCount());
            assertEquals(5, decoded.totalBytes());
            assertArrayEquals(bytes, decoded.data());
            assertEquals(trees, TreeSitesPayload.STREAM_CODEC.decode(buffer));
            assertFalse(buffer.isReadable());
        } finally {
            buffer.release();
        }
    }
}
