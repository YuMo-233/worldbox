package com.yumo233.worldbox.far;

import com.yumo233.worldbox.sandbox.SandboxHeightmap;

import org.junit.jupiter.api.Test;

import java.util.Random;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HeightmapCompressionTest {
    @Test
    void firstRequestAndSevenReentriesShareOneEncodingAndKeepLegacyFormat() {
        var cache = new HeightmapCompression();
        var map = new SandboxHeightmap(1, 66, new short[] {72}, new byte[] {3});
        var first = cache.select(map).encode();
        for (int request = 1; request < 8; request++) {
            assertSame(first, cache.select(map).encode());
        }
        assertArrayEquals(map.encode(), first.bytes());
        assertFalse(SandboxHeightmap.decode(first.bytes()).hasSurfaceOverride());
    }

    @Test
    void duplicateTransfersRequireIdenticalCompressedBytes() {
        var cache = new HeightmapCompression();
        var firstMap = new SandboxHeightmap(1, 66, new short[] {72}, new byte[] {3});
        var first = cache.select(firstMap).encode();
        assertTrue(first.samePayload(first));
        assertFalse(first.samePayload(null));

        var rebuiltMap = new SandboxHeightmap(1, 66, new short[] {72}, new byte[] {3});
        var rebuilt = cache.select(rebuiltMap).encode();
        assertNotSame(first, rebuilt);
        assertTrue(rebuilt.samePayload(first));

        byte[] changedBytes = first.bytes().clone();
        changedBytes[changedBytes.length - 1] ^= 1;
        var changed = new HeightmapCompression.Encoded(1, 66, first.rawBytes(), changedBytes);
        assertFalse(changed.samePayload(first));
    }

    @Test
    void sameVersionCanBeEncodedOnWorkerOrRequestThreadAndSplitForEachPlayer() throws Exception {
        int size = 256;
        byte[] colors = new byte[size * size];
        var random = new Random(773);
        random.nextBytes(colors);
        short[] tops = new short[size * size];
        for (int i = 0; i < tops.length; i++) {
            tops[i] = (short) random.nextInt(256);
        }
        var map = new SandboxHeightmap(size, 66, tops, colors, new byte[size * size]);
        var cache = new HeightmapCompression();
        var version = cache.select(map);
        var worker = Executors.newSingleThreadExecutor();
        try {
            var pending = worker.submit(version::encode);
            var request = cache.select(map).encode();
            assertSame(request, pending.get(5, TimeUnit.SECONDS));
            assertArrayEquals(map.encode(), request.bytes());

            int limit = SandboxHeightmapPayload.MAX_PART_BYTES;
            int count = request.partCount(limit);
            assertTrue(count > 1);
            for (int transfer : new int[] {1, 2}) {
                var assembly = new SandboxHeightmapAssembly();
                for (int index = 0; index < count; index++) {
                    byte[] whole = assembly.accept(transfer, index, count, request.bytes().length,
                            request.part(index, limit));
                    if (index + 1 == count) {
                        assertArrayEquals(request.bytes(), whole);
                    } else {
                        assertNull(whole);
                    }
                }
            }
        } finally {
            worker.shutdownNow();
        }
    }

    @Test
    void lateOldSnapshotCannotReplaceRefreshedTerrainOrSurviveReset() {
        var cache = new HeightmapCompression();
        short[] tops = {72};
        byte[] colors = {3};
        byte[] overrides = {0};
        byte[] biome = {0};
        int[] grass = {0x112233, 0x445566};
        int[] foliage = {0x778899, 0xAABBCC};
        var map = new SandboxHeightmap(1, 66, tops, colors, overrides, biome, grass, foliage);
        var old = cache.select(map);

        // 增量刷新重用数组。即使旧后台任务到现在才压，也只能读到自己的快照。
        cache.clear();
        tops[0] = 77;
        colors[0] = 6;
        overrides[0] = 1;
        biome[0] = 1;
        grass[1] = 0x335577;
        var updated = cache.select(map);
        assertNotSame(old, updated);
        var current = updated.encode();
        var late = SandboxHeightmap.decode(old.encode().bytes());
        assertEquals(72, late.topSolidAt(0, 0));
        assertEquals(3, late.colorAt(0, 0));
        assertEquals(0, late.overrideAt(0, 0));
        assertEquals(0x112233, late.biomeGrassAt(0, 0));
        assertFalse(cache.isCurrent(old));
        assertTrue(cache.isCurrent(updated));
        assertSame(current, cache.select(map).encode());
        assertArrayEquals(map.encode(), current.bytes());
        assertEquals(1, SandboxHeightmap.decode(current.bytes()).overrideAt(0, 0));

        cache.clear();
        assertFalse(cache.isCurrent(updated));
        var newWorld = new SandboxHeightmap(1, 66, new short[] {80}, new byte[] {2});
        var newVersion = cache.select(newWorld);
        assertNotSame(current, newVersion.encode());
        assertEquals(80, SandboxHeightmap.decode(newVersion.encode().bytes()).topSolidAt(0, 0));

        var resized = new SandboxHeightmap(2, 64, new short[4], new byte[4]);
        var larger = cache.select(resized).encode();
        assertFalse(cache.isCurrent(newVersion));
        assertEquals(2, SandboxHeightmap.decode(larger.bytes()).size());
        assertEquals(64, SandboxHeightmap.decode(larger.bytes()).seaLevel());
    }

    @Test
    void refreshedBroadcastCompletesPendingSculptTreesOnceAndReusesNewEncoding() {
        var cache = new HeightmapCompression();
        var original = new SandboxHeightmap(1, 66, new short[] {72}, new byte[] {3});
        var updated = new SandboxHeightmap(1, 66, new short[] {78}, new byte[] {3});
        cache.requestResend();
        assertTrue(cache.takePreparation());
        assertFalse(cache.takePreparation());
        var sculpt = cache.select(original);

        cache.clear();
        assertEquals(72, SandboxHeightmap.decode(sculpt.encode().bytes()).topSolidAt(0, 0));
        assertFalse(cache.takeResend(sculpt));
        cache.retryPreparation();
        assertTrue(cache.takePreparation());

        var refreshed = cache.select(updated);
        var prepared = refreshed.encode();
        assertTrue(cache.takeResend(refreshed));
        assertEquals(78, SandboxHeightmap.decode(prepared.bytes()).topSolidAt(0, 0));
        assertSame(prepared, cache.select(updated).encode());
        assertFalse(cache.takeResend(refreshed));
        cache.retryPreparation();
        assertFalse(cache.takePreparation());
    }

    @Test
    void switchingRoundsDropsPendingSculptAndItsLateResult() {
        var cache = new HeightmapCompression();
        var original = new SandboxHeightmap(1, 66, new short[] {72}, new byte[] {3});
        var nextRound = new SandboxHeightmap(1, 66, new short[] {83}, new byte[] {5});
        cache.requestResend();
        assertTrue(cache.takePreparation());
        var old = cache.select(original);

        cache.reset();
        var current = cache.select(nextRound);
        assertEquals(72, SandboxHeightmap.decode(old.encode().bytes()).topSolidAt(0, 0));
        assertFalse(cache.takeResend(old));
        assertFalse(cache.takeResend(current));
        cache.retryPreparation();
        assertFalse(cache.takePreparation());

        cache.requestResend();
        assertTrue(cache.takePreparation());
        assertFalse(cache.takeResend(old));
        assertTrue(cache.takeResend(current));
        assertEquals(83, SandboxHeightmap.decode(current.encode().bytes()).topSolidAt(0, 0));
    }
}
