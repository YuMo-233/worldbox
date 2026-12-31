package com.yumo233.worldbox.client.render;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.LongPredicate;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.client.sprite.SpriteMath;
import com.yumo233.worldbox.net.TreeSitesInbox;
import com.yumo233.worldbox.net.TreeSitesPayload;

class TreeSiteStoreTest {
    private static final long HEIGHTMAP_STAMP = 54;

    @Test void emptyCoverageAndIdenticalReplacementsKeepTheDrawMesh() {
        int initial = TreeSiteStore.geometryVersion();
        TreeSitesInbox.offer(new TreeSitesPayload(false, 1, 1, new long[0]));
        TreeSiteStore.poll();
        assertEquals(initial, TreeSiteStore.geometryVersion());
        assertEquals(true, TreeSiteStore.knowsChunk(1, 1));
        long[] tree = {(18L << 32) | 19L};
        for (int i = 0; i < 2; i++) {
            TreeSitesInbox.offer(new TreeSitesPayload(false, 1, 1, tree));
            TreeSiteStore.poll();
            assertEquals(initial + 1, TreeSiteStore.geometryVersion());
        }
        TreeSitesInbox.offer(new TreeSitesPayload(false, 1, 1, new long[0]));
        TreeSiteStore.poll();
        assertEquals(initial + 2, TreeSiteStore.geometryVersion());
    }

    @BeforeEach
    @AfterEach
    void clearClientTrees() {
        TreeSiteStore.clear();
        TreeSitesInbox.clear();
    }

    @Test
    void drains64EmptyAndMixedReplacementsBeforeOneRebuild() {
        long[] full = new long[16_384];
        for (int i = 0; i < full.length; i++) {
            full[i] = site((i % 128) << 4, (i / 128) << 4);
        }
        for (boolean mixed : new boolean[]{false, true}) {
            Replay replay = new Replay();
            replay.offer(true, 0, 0, full);
            replay.frame();
            long before = treeStamp();
            for (int x = 0; x < 64; x++) {
                if (mixed && x % 2 == 0) {
                    long inserted = site((x << 4) + 1, 1);
                    replay.offer(false, x, 0, inserted, inserted, site((x << 4) + 2, 2));
                } else {
                    replay.offer(false, x, 0);
                }
            }
            assertEquals(before, treeStamp());
            replay.frame();
            assertNotEquals(before, treeStamp());
            assertEquals(mixed ? 16_384 : 16_320, TreeSiteStore.count());
            assertEquals(replay.legacyDots(1, point -> true).keySet(), dots(TreeSiteStore.snapshot(), 1, point -> true).keySet());
            long after = treeStamp();
            replay.frame();
            assertEquals(after, treeStamp());
        }
    }

    @Test
    void keepsDotRepresentativeUntilItsCellChangesAcrossFrames() {
        Replay replay = new Replay();
        long occluded = site(1, 1);
        long firstVisible = site(2, 2);
        long nextVisible = site(3, 3);
        long otherChunk = site(17, 17);
        assertEquals(Long.hashCode(firstVisible), Long.hashCode(otherChunk));
        long cell = site(0, 0);
        LongPredicate visible = point -> point != occluded;
        replay.offer(true, 0, 0, nextVisible, occluded, otherChunk, firstVisible, nextVisible);
        replay.frame();
        Map<Long, Long> first = dots(TreeSiteStore.snapshot(), 1, visible);
        assertEquals(firstVisible, first.get(cell).longValue());
        for (int stride : new int[]{1, 2, 4}) {
            assertEquals(replay.legacyDots(stride, visible).keySet(), dots(TreeSiteStore.snapshot(), stride, visible).keySet());
        }

        replay.offer(false, 1, 1, site(18, 18), otherChunk);
        replay.frame();
        Map<Long, Long> afterUnrelated = dots(TreeSiteStore.snapshot(), 1, visible);
        assertEquals(first.get(cell), afterUnrelated.get(cell));
        replay.offer(false, 2, 2);
        replay.frame();
        assertEquals(afterUnrelated, dots(TreeSiteStore.snapshot(), 1, visible));
        replay.offer(false, 0, 0, firstVisible, nextVisible, occluded, occluded);
        replay.frame();
        assertEquals(afterUnrelated, dots(TreeSiteStore.snapshot(), 1, visible));
        replay.frame();
        assertEquals(afterUnrelated, dots(TreeSiteStore.snapshot(), 1, visible));

        replay.offer(false, 0, 0, occluded, nextVisible);
        replay.frame();
        Map<Long, Long> afterRemoval = dots(TreeSiteStore.snapshot(), 1, visible);
        assertEquals(nextVisible, afterRemoval.get(cell).longValue());
        assertEquals(afterUnrelated.get(site(2, 2)), afterRemoval.get(site(2, 2)));
        assertEquals(replay.legacyDots(1, visible).keySet(), afterRemoval.keySet());
    }

    @Test
    void keepsSignedChunkBoundariesAndUsesSiteCoordinatesForAdditions() {
        Replay replay = new Replay();
        long min = site(Integer.MIN_VALUE, Integer.MIN_VALUE);
        long max = site(Integer.MAX_VALUE, Integer.MAX_VALUE);
        long left = site(-17, -17);
        long first = site(-16, -16);
        long edge = site(-1, -1);
        long zero = site(0, 0);
        long right = site(15, 15);
        long next = site(16, 16);
        replay.offer(true, 0, 0, min, max, left, first, edge, zero, right, next, next);
        replay.frame();
        assertEquals(2, TreeSiteStore.countIn(-1, -1, -16, -16));
        assertEquals(2, TreeSiteStore.countIn(15, 15, 0, 0));
        assertEquals(8, TreeSiteStore.countIn(Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MAX_VALUE));
        assertEquals(1, TreeSiteStore.countIn(Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE));
        LongPredicate insideBoard = point -> x(point) >= 0 && z(point) >= 0 && x(point) < 16 && z(point) < 16;
        Map<Long, Long> visible = dots(TreeSiteStore.snapshot(), 1, insideBoard);

        // 旧逻辑只删包头区块，但会接收包体中的每一个坐标，包括其他区块的重复点。
        replay.offer(false, -1, -1, next, site(-15, -16), next);
        replay.frame();
        assertEquals(1, TreeSiteStore.countIn(-16, -16, -1, -1));
        assertEquals(visible, dots(TreeSiteStore.snapshot(), 1, insideBoard));
        replay.offer(false, 1, 1);
        replay.frame();
        assertEquals(0, TreeSiteStore.countIn(16, 16, 16, 16));
        replay.offer(false, Integer.MIN_VALUE >> 4, Integer.MIN_VALUE >> 4);
        replay.frame();
        assertEquals(0, TreeSiteStore.countIn(Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE));
    }

    @Test
    void replaysResetInOrderAndDropsQueuedOldWorldUpdates() {
        Replay replay = new Replay();
        replay.offer(true, 0, 0, site(1, 1));
        replay.frame();
        replay.offer(false, 0, 0, site(4, 4));
        replay.offer(true, 0, 0);
        replay.offer(false, 0, 0, site(5, 5), site(5, 5));
        replay.offer(false, 1, 0, site(16, 0));
        replay.frame();
        assertEquals(2, TreeSiteStore.count());
        assertEquals(0, TreeSiteStore.countIn(4, 4, 4, 4));

        replay.offer(true, 0, 0, site(99, 99));
        replay.offer(false, 0, 0, site(8, 8));
        int beforeUnload = TreeSiteStore.version();
        replay.unload();
        replay.frame();
        assertEquals(beforeUnload + 1, TreeSiteStore.version());
        assertEquals(0, TreeSiteStore.count());
        replay.offer(true, 0, 0, site(0, 0));
        replay.offer(false, -1, 0, site(-1, 0));
        replay.frame();
        assertEquals(2, TreeSiteStore.count());
    }

    private static Map<Long, Long> dots(long[] sites, int stride, LongPredicate visible) {
        Map<Long, Long> dots = new HashMap<>();
        for (long point : sites) {
            int cellX = x(point) >> 3;
            int cellZ = z(point) >> 3;
            if (visible.test(point) && SpriteMath.dotCellKeeps(cellX, cellZ, stride)) {
                dots.putIfAbsent(site(cellX, cellZ), point);
            }
        }
        return dots;
    }

    private static long treeStamp() {
        return SpriteMath.mix64(HEIGHTMAP_STAMP * 31 + TreeSiteStore.version());
    }

    private static long site(int x, int z) {
        return ((long) x << 32) | (z & 0xFFFFFFFFL);
    }

    private static int x(long site) {
        return (int) (site >> 32);
    }

    private static int z(long site) {
        return (int) site;
    }

    private static final class Replay {
        private final Set<Long> legacy = new HashSet<>();
        private final List<TreeSitesPayload> pending = new ArrayList<>();
        private int version = TreeSiteStore.version();

        void offer(boolean reset, int chunkX, int chunkZ, long... sites) {
            TreeSitesPayload payload = new TreeSitesPayload(reset, chunkX, chunkZ, sites);
            pending.add(payload);
            TreeSitesInbox.offer(payload);
        }

        void frame() {
            for (TreeSitesPayload payload : pending) {
                if (payload.reset()) {
                    legacy.clear();
                } else {
                    legacy.removeIf(point -> (x(point) >> 4) == payload.chunkX() && (z(point) >> 4) == payload.chunkZ());
                }
                for (long point : payload.sites()) {
                    legacy.add(point);
                }
                version++;
            }
            pending.clear();
            TreeSiteStore.poll();
            long[] actual = TreeSiteStore.snapshot();
            Arrays.sort(actual);
            assertArrayEquals(legacy.stream().mapToLong(Long::longValue).sorted().toArray(), actual);
            assertEquals(legacy.size(), TreeSiteStore.count());
            assertEquals(version, TreeSiteStore.version());
        }

        void unload() {
            TreeSiteStore.clear();
            TreeSitesInbox.clear();
            legacy.clear();
            pending.clear();
            version++;
        }

        Map<Long, Long> legacyDots(int stride, LongPredicate visible) {
            return dots(legacy.stream().mapToLong(Long::longValue).toArray(), stride, visible);
        }
    }
}
