package com.yumo233.worldbox.client.ui;

import static com.yumo233.worldbox.client.ui.LandInspection.Ore.COAL;
import static com.yumo233.worldbox.client.ui.LandInspection.Ore.DIAMOND;
import static com.yumo233.worldbox.client.ui.LandInspection.Ore.IRON;
import static com.yumo233.worldbox.client.ui.LandInspection.Ore.NONE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.OptionalInt;
import java.util.TreeMap;

import com.yumo233.worldbox.client.render.TreeSiteStore;
import com.yumo233.worldbox.client.ui.LandInspection.Cache;
import com.yumo233.worldbox.client.ui.LandInspection.Ore;
import com.yumo233.worldbox.client.ui.LandInspection.Terrain;
import com.yumo233.worldbox.net.TreeSitesInbox;
import com.yumo233.worldbox.net.TreeSitesPayload;
import com.yumo233.worldbox.sandbox.SandboxHeightmap;
import com.yumo233.worldbox.sandbox.TerrainPalette;
import com.yumo233.worldbox.sim.SiteResources;

import net.minecraft.world.level.ChunkPos;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class LandInspectionTest {
    private static final int SIZE = 64;
    private static final int SEA = 66;

    @BeforeEach
    @AfterEach
    void clearTrees() {
        TreeSitesInbox.clear();
        TreeSiteStore.clear();
    }

    @Test
    void keepsOriginalSiteBenefitsIndependentFromLiveCounts() {
        TestSurface surface = new TestSurface();
        Cache<TestChunk> cache = new Cache<>(surface);
        short[] tops = new short[SIZE * SIZE];
        byte[] colors = new byte[SIZE * SIZE];
        Arrays.fill(tops, (short) (SEA + 2));
        Arrays.fill(colors, (byte) TerrainPalette.FOREST);
        tops[8 * SIZE + 11] = SEA - 1;
        colors[8 * SIZE + 7] = TerrainPalette.ROCK;
        SandboxHeightmap map = new SandboxHeightmap(SIZE, SEA, tops, colors);

        var land = cache.sample(map, SIZE, 8, 8);
        assertEquals(Terrain.FOREST, land.terrain());
        SiteResources benefits = land.siteResources().orElseThrow();
        assertEquals(3, benefits.waterDistance());
        assertTrue(benefits.woodlandPercent() > 0);
        assertEquals(1.20, benefits.foodMultiplier());
        assertTrue(land.trees().isEmpty());
        assertTrue(land.iron().isEmpty());

        var water = cache.sample(map, SIZE, 11, 8);
        assertEquals(Terrain.WATER, water.terrain());
        assertEquals(SiteResources.NONE, water.siteResources().orElseThrow());
        for (int x : new int[]{-1, SIZE}) {
            var outside = cache.sample(map, SIZE, x, 8);
            assertEquals(x, outside.x());
            assertEquals(Terrain.OUTSIDE, outside.terrain());
            assertTrue(outside.siteResources().isEmpty());
        }
        assertEquals(Terrain.UNKNOWN, cache.sample(null, 0, 8, 8).terrain());
        assertEquals(0, surface.columnReads);
    }

    @Test
    void cityGroundRequiresATreeOrExposedOreExactlyAtTheClick() {
        var surface = new TestSurface();
        assertFalse(LandInspection.resourceAt(surface, 8, 8));
        var chunk = surface.load(0, 0);
        chunk.set(8, 70, 8, IRON);
        trees(0, 0, site(12, 8));
        assertTrue(LandInspection.resourceAt(surface, 8, 8));
        assertTrue(LandInspection.resourceAt(surface, 12, 8));
        assertFalse(LandInspection.resourceAt(surface, 10, 8));
        chunk.set(8, 71, 8, NONE);
        assertFalse(LandInspection.resourceAt(surface, 8, 8));
    }

    @Test
    void distinguishesTreeCoverageFromConfirmedEmptyAndKeepsLocalVersion() {
        Cache<TestChunk> cache = new Cache<>(new TestSurface());
        SandboxHeightmap map = flatMap(SIZE);
        // (11,11) 的半径内只碰三个区块，对角区块 (1,1) 不相交。
        trees(0, 0, site(11, 11), site(5, 11), site(6, 6));
        trees(1, 0, site(17, 11));
        assertTrue(cache.sample(map, SIZE, 11, 11).trees().isEmpty());

        trees(0, 1);
        var complete = cache.sample(map, SIZE, 11, 11);
        assertEquals(OptionalInt.of(3), complete.trees());
        trees(1, 1, site(16, 16));
        assertSame(complete, cache.sample(map, SIZE, 11, 11));

        trees(0, 0);
        trees(1, 0);
        assertEquals(OptionalInt.of(0), cache.sample(map, SIZE, 11, 11).trees());
        TreeSitesInbox.acceptBoard(2);
        TreeSiteStore.poll();
        assertTrue(cache.sample(map, SIZE, 11, 11).trees().isEmpty());
    }

    @Test
    void updatesStandingStillAfterMiningCoveringAndRevealingOre() {
        TestSurface surface = new TestSurface();
        TestChunk chunk = surface.load(0, 0);
        Cache<TestChunk> cache = new Cache<>(surface);
        SandboxHeightmap map = flatMap(SIZE);
        assertEquals(OptionalInt.of(0), cache.sample(map, SIZE, 8, 8).iron());
        assertEquals(113, surface.columnReads);

        chunk.set(8, 70, 8, IRON);
        chunk.set(9, 70, 8, IRON);
        cache.blockChanged(8, 8);
        cache.blockChanged(9, 8);
        var twoExposed = cache.sample(map, SIZE, 8, 8);
        assertEquals(OptionalInt.of(2), twoExposed.iron());
        assertEquals(226, surface.columnReads);
        cache.blockChanged(12, 13);
        assertSame(twoExposed, cache.sample(map, SIZE, 8, 8));
        assertEquals(226, surface.columnReads);

        chunk.set(8, 71, 8, NONE);
        cache.blockChanged(8, 8);
        assertEquals(OptionalInt.of(1), cache.sample(map, SIZE, 8, 8).iron());
        chunk.remove(8, 71, 8);
        cache.blockChanged(8, 8);
        assertEquals(OptionalInt.of(2), cache.sample(map, SIZE, 8, 8).iron());

        chunk.set(8, 69, 8, DIAMOND);
        cache.blockChanged(8, 8);
        assertEquals(OptionalInt.of(0), cache.sample(map, SIZE, 8, 8).diamond());
        chunk.remove(8, 70, 8);
        chunk.set(9, 70, 8, COAL);
        cache.blockChanged(8, 8);
        cache.blockChanged(9, 8);
        var afterMining = cache.sample(map, SIZE, 8, 8);
        assertEquals(OptionalInt.of(0), afterMining.iron());
        assertEquals(OptionalInt.of(1), afterMining.coal());
        assertEquals(OptionalInt.of(1), afterMining.diamond());
    }

    @Test
    void requiresOnlyOverlappingChunksAndHandlesReplacementAndSilentUnload() {
        TestSurface surface = new TestSurface();
        surface.load(0, 0);
        surface.load(1, 0).set(17, 73, 11, COAL);
        Cache<TestChunk> cache = new Cache<>(surface);
        SandboxHeightmap map = flatMap(19);
        var partial = cache.sample(map, 19, 11, 11);
        assertTrue(partial.coal().isEmpty());
        assertTrue(partial.iron().isEmpty());
        assertTrue(partial.diamond().isEmpty());
        assertFalse(partial.siteResources().isEmpty());
        assertEquals(0, surface.columnReads);

        TestChunk southernChunk = surface.load(0, 1);
        assertEquals(OptionalInt.of(1), cache.sample(map, 19, 11, 11).coal());
        assertEquals(113, surface.columnReads);
        southernChunk.set(11, 73, 17, IRON);
        cache.chunkChanged(0, 1);
        assertEquals(OptionalInt.of(1), cache.sample(map, 19, 11, 11).iron());
        surface.chunks.remove(key(0, 1));
        assertTrue(cache.sample(map, 19, 11, 11).iron().isEmpty());
        surface.load(0, 1);
        assertEquals(OptionalInt.of(0), cache.sample(map, 19, 11, 11).iron());

        TestChunk edgeChunk = surface.load(1, 1);
        edgeChunk.set(19, 74, 18, DIAMOND);
        edgeChunk.set(18, 74, 18, IRON);
        var edge = cache.sample(map, 19, 18, 18);
        assertEquals(OptionalInt.of(1), edge.iron());
        assertEquals(OptionalInt.of(0), edge.diamond());
    }

    private static SandboxHeightmap flatMap(int size) {
        short[] tops = new short[size * size];
        byte[] colors = new byte[size * size];
        Arrays.fill(tops, (short) (SEA + 2));
        Arrays.fill(colors, (byte) TerrainPalette.GRASS);
        return new SandboxHeightmap(size, SEA, tops, colors);
    }

    private static long site(int x, int z) {
        return ((long) x << 32) | (z & 0xFFFFFFFFL);
    }

    private static void trees(int chunkX, int chunkZ, long... sites) {
        TreeSitesInbox.offer(new TreeSitesPayload(1, List.of(TreeSitesPayload.ChunkSites.fromSites(chunkX, chunkZ, sites))));
        TreeSiteStore.poll();
    }

    private static long key(int x, int z) {
        return ChunkPos.asLong(x, z);
    }

    private static final class TestSurface implements LandInspection.Surface<TestChunk> {
        private final Map<Long, TestChunk> chunks = new HashMap<>();
        private int columnReads;

        TestChunk load(int chunkX, int chunkZ) {
            TestChunk chunk = new TestChunk();
            chunks.put(key(chunkX, chunkZ), chunk);
            return chunk;
        }

        @Override
        public TestChunk loadedChunk(int chunkX, int chunkZ) {
            return chunks.get(key(chunkX, chunkZ));
        }

        @Override
        public Ore surfaceOre(TestChunk chunk, int x, int z) {
            columnReads++;
            var column = chunk.columns.get(key(x, z));
            return column == null || column.isEmpty() ? NONE : column.lastEntry().getValue();
        }
    }

    private static final class TestChunk {
        private final Map<Long, NavigableMap<Integer, Ore>> columns = new HashMap<>();

        void set(int x, int y, int z, Ore block) {
            columns.computeIfAbsent(key(x, z), ignored -> new TreeMap<>()).put(y, block);
        }

        void remove(int x, int y, int z) {
            columns.get(key(x, z)).remove(y);
        }
    }
}
