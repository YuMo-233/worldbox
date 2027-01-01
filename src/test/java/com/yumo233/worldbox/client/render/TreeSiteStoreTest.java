package com.yumo233.worldbox.client.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.far.VoxelSurfaceOverride;
import com.yumo233.worldbox.net.TreeSitesInbox;
import com.yumo233.worldbox.net.TreeSitesPayload;
import com.yumo233.worldbox.net.TreeSitesPayload.ChunkSites;
import com.yumo233.worldbox.sandbox.SandboxHeightmap;
import com.yumo233.worldbox.sandbox.SurfaceOre;
import com.yumo233.worldbox.sandbox.TerrainPalette;

class TreeSiteStoreTest {
    @BeforeEach
    @AfterEach
    void clearClientTrees() {
        TreeSitesInbox.clear();
        TreeSiteStore.clear();
    }

    @Test
    void unknownForestIsDeterministicBoundedAndVisualOnly() {
        SandboxHeightmap map = map(32, 69, TerrainPalette.FOREST, VoxelSurfaceOverride.NONE);
        List<Long> preview = forestAt(map, 0, 0);
        assertEquals(4, preview.size());
        assertEquals(preview, forestAt(map(32, 69, TerrainPalette.FOREST, VoxelSurfaceOverride.NONE), 0, 0));
        Set<Long> cells = new HashSet<>();
        for (long anchor : preview) {
            int x = (int) (anchor >> 32), z = (int) anchor;
            assertTrue(x >= 0 && x < 16 && z >= 0 && z < 16);
            assertTrue(cells.add(site(x >> 3, z >> 3)));
            assertFalse(TreeSiteStore.hasTreeAt(x, z));
        }
        assertFalse(TreeSiteStore.knowsChunk(0, 0));
        assertEquals(0, TreeSiteStore.countIn(0, 0, 15, 15));
    }

    @Test
    void previewSkipsWaterBareGroundAndDisastersAndClipsPartialChunks() {
        assertTrue(forestAt(map(16, 65, TerrainPalette.FOREST, VoxelSurfaceOverride.NONE), 0, 0).isEmpty());
        assertTrue(forestAt(map(16, 69, TerrainPalette.ROCK, VoxelSurfaceOverride.NONE), 0, 0).isEmpty());
        assertTrue(forestAt(map(16, 69, TerrainPalette.FOREST, VoxelSurfaceOverride.COAL), 0, 0).isEmpty());
        assertTrue(forestAt(map(16, 69, TerrainPalette.FOREST, VoxelSurfaceOverride.BLIGHT), 0, 0).isEmpty());
        for (long anchor : forestAt(map(23, 69, TerrainPalette.FOREST, VoxelSurfaceOverride.NONE), 1, 1)) {
            assertTrue((int) (anchor >> 32) >= 16 && (int) (anchor >> 32) < 23);
            assertTrue((int) anchor >= 16 && (int) anchor < 23);
        }
    }

    @Test
    void firstScanAndChopReplaceWithoutBringingBackThePreviewOnResend() {
        SandboxHeightmap map = map(64, 69, TerrainPalette.FOREST, VoxelSurfaceOverride.NONE);
        assertEquals(4, forestAt(map, 0, 0).size());
        assertEquals(4, forestAt(map, 1, 0).size());
        long real = site(5, 11);
        apply(1, chunk(0, 0, real, real), chunk(1, 0));
        assertEquals(List.of(real), forestAt(map, 0, 0));
        assertTrue(forestAt(map, 1, 0).isEmpty());
        assertTrue(TreeSiteStore.knowsChunk(1, 0));
        assertEquals(1, TreeSiteStore.count());

        apply(1, chunk(0, 0));
        int afterChop = TreeSiteStore.renderVersion();
        assertTrue(forestAt(map, 0, 0).isEmpty());
        assertEquals(0, TreeSiteStore.count());
        apply(1, chunk(0, 0), chunk(1, 0));
        assertEquals(afterChop, TreeSiteStore.renderVersion());
        assertTrue(forestAt(map(64, 72, TerrainPalette.FOREST, VoxelSurfaceOverride.NONE), 0, 0).isEmpty());
    }

    @Test
    void invalidatesOnlyTheChangedRegionAndIgnoresIdenticalBatches() {
        apply(1, chunk(0, 0, site(4, 5)), chunk(16, 0, site(256, 1)));
        int region0 = TreeSiteStore.regionVersion(0, 0);
        int region1 = TreeSiteStore.regionVersion(1, 0);
        apply(1, chunk(0, 0, site(4, 5)), chunk(16, 0, site(256, 1)));
        assertEquals(region0, TreeSiteStore.regionVersion(0, 0));
        assertEquals(region1, TreeSiteStore.regionVersion(1, 0));
        apply(1, chunk(0, 0), chunk(1, 0));
        assertTrue(TreeSiteStore.regionVersion(0, 0) > region0);
        assertEquals(region1, TreeSiteStore.regionVersion(1, 0));
    }

    @Test
    void replacesOresAtTrueHeightWithoutInvalidatingForestOrOtherRegions() {
        var coal = new SurfaceOre.Site(4, 77, 5, SurfaceOre.COAL);
        var copper = new SurfaceOre.Site(256, 42, 1, SurfaceOre.COPPER);
        var emerald = new SurfaceOre.Site(4, 76, 5, SurfaceOre.EMERALD);
        var forest = chunk(0, 0, site(5, 6)).bits();
        apply(1, new ChunkSites(0, 0, forest, List.of(coal)),
                new ChunkSites(16, 0, new BitSet(), List.of(copper)));
        int forestRevision = TreeSiteStore.regionVersion(0, 0);
        int oreRevision = TreeSiteStore.oreVersion(0, 0);
        int otherRegion = TreeSiteStore.oreVersion(1, 0);
        assertEquals(List.of(coal), TreeSiteStore.oresInRegion(0, 0));
        assertEquals(List.of(copper), TreeSiteStore.oresInRegion(1, 0));
        assertEquals(copper, TreeSiteStore.oreAt(256, 1));
        assertNull(TreeSiteStore.oreAt(255, 1));
        assertEquals(coal, TreeSiteStore.oreAt(4, 5));
        var cached = TreeSiteStore.oresInRegion(0, 0);
        apply(1, new ChunkSites(0, 0, forest, List.of(coal)));
        assertEquals(oreRevision, TreeSiteStore.oreVersion(0, 0));
        assertSame(cached, TreeSiteStore.oresInRegion(0, 0));

        apply(1, new ChunkSites(0, 0, forest));
        assertEquals(List.of(), TreeSiteStore.oresInRegion(0, 0));
        assertNull(TreeSiteStore.oreAt(4, 5));
        assertTrue(TreeSiteStore.oreVersion(0, 0) > oreRevision);
        apply(1, new ChunkSites(0, 0, forest, List.of(emerald)));
        assertEquals(List.of(emerald), TreeSiteStore.oresInRegion(0, 0));
        assertEquals(emerald, TreeSiteStore.oreAt(4, 5));
        assertEquals(forestRevision, TreeSiteStore.regionVersion(0, 0));
        assertEquals(otherRegion, TreeSiteStore.oreVersion(1, 0));

        int revisionBeforeReset = TreeSiteStore.oreVersion(1, 0);
        assertTrue(TreeSitesInbox.acceptBoard(2));
        TreeSitesInbox.offer(new TreeSitesPayload(1, List.of(new ChunkSites(0, 0, forest, List.of(coal)))));
        TreeSiteStore.poll();
        assertEquals(List.of(), TreeSiteStore.oresInRegion(0, 0));
        assertEquals(List.of(), TreeSiteStore.oresInRegion(1, 0));
        assertTrue(TreeSiteStore.oreVersion(1, 0) > revisionBeforeReset);
    }

    @Test
    void dropsOldBoardUpdatesEvenIfNewHeightmapArrivesBeforeItsTreeTable() {
        SandboxHeightmap map = map(32, 69, TerrainPalette.FOREST, VoxelSurfaceOverride.NONE);
        long oldTree = site(4, 5), newTree = site(7, 2);
        apply(7, chunk(0, 0, oldTree), chunk(1, 0));
        TreeSitesInbox.offer(new TreeSitesPayload(7, List.of(chunk(1, 0, site(21, 6)))));
        assertTrue(TreeSitesInbox.acceptBoard(8));
        assertFalse(TreeSitesInbox.acceptBoard(7));
        TreeSitesInbox.offer(new TreeSitesPayload(7, List.of(chunk(0, 0, oldTree))));
        TreeSiteStore.poll();
        assertEquals(0, TreeSiteStore.count());
        assertFalse(TreeSiteStore.knowsChunk(1, 0));
        assertEquals(4, forestAt(map, 1, 0).size());
        apply(8, chunk(0, 0, newTree));
        assertEquals(List.of(newTree), forestAt(map, 0, 0));

        TreeSitesInbox.offer(new TreeSitesPayload(8, List.of(chunk(0, 0, oldTree))));
        clearClientTrees();
        apply(1, chunk(0, 0));
        assertTrue(TreeSiteStore.knowsChunk(0, 0));
        assertTrue(forestAt(map, 0, 0).isEmpty());
    }

    @Test
    void keepsChunkOrderAndValidatesCoordinatesOnSignedBoundaries() {
        long low = site(Integer.MIN_VALUE, Integer.MIN_VALUE);
        long high = site(Integer.MAX_VALUE, Integer.MAX_VALUE);
        long first = site(-16, -16), second = site(-1, -1);
        apply(1, chunk(Integer.MIN_VALUE >> 4, Integer.MIN_VALUE >> 4, low),
                chunk(Integer.MAX_VALUE >> 4, Integer.MAX_VALUE >> 4, high),
                chunk(-1, -1, second, first, second, site(0, 0)));
        List<Long> ordered = new ArrayList<>();
        TreeSiteStore.forEachTreeInChunk(-1, -1, ordered::add);
        assertEquals(List.of(first, second), ordered);
        assertEquals(2, TreeSiteStore.countIn(-1, -1, -16, -16));
        assertEquals(4, TreeSiteStore.countIn(Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE));
        assertEquals(0, TreeSiteStore.countIn(0, 0, 0, 0));
    }

    private static SandboxHeightmap map(int size, int top, int color, int override) {
        short[] tops = new short[size * size];
        byte[] colors = new byte[size * size];
        byte[] overrides = new byte[size * size];
        Arrays.fill(tops, (short) top);
        Arrays.fill(colors, (byte) color);
        Arrays.fill(overrides, (byte) override);
        return new SandboxHeightmap(size, 66, tops, colors, overrides);
    }

    private static List<Long> forestAt(SandboxHeightmap map, int chunkX, int chunkZ) {
        List<Long> result = new ArrayList<>();
        ForestPreview.forChunk(map, chunkX, chunkZ, result::add, result::add);
        return result;
    }

    private static void apply(long board, ChunkSites... chunks) {
        TreeSitesInbox.offer(new TreeSitesPayload(board, List.of(chunks)));
        TreeSiteStore.poll();
    }

    private static ChunkSites chunk(int chunkX, int chunkZ, long... sites) {
        return ChunkSites.fromSites(chunkX, chunkZ, sites);
    }

    private static long site(int x, int z) {
        return ((long) x << 32) | (z & 0xFFFFFFFFL);
    }
}
