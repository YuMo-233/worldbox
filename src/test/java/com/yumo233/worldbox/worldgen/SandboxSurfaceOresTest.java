package com.yumo233.worldbox.worldgen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sandbox.TerrainPalette;
import com.yumo233.worldbox.worldgen.SandboxSurfaceOres.Candidate;
import com.yumo233.worldbox.worldgen.SandboxSurfaceOres.Ore;
import com.yumo233.worldbox.worldgen.SandboxSurfaceOres.Position;

class SandboxSurfaceOresTest {
    private static final long SEED = 44620261210L;

    @Test
    void coordinatesRepeatForTheSameSeedAndChangeForADifferentSeed() {
        List<Candidate> first = candidates(new SandboxBoardTerrain(SEED, 512));
        assertEquals(first, candidates(new SandboxBoardTerrain(SEED, 512)));
        assertNotEquals(first, candidates(new SandboxBoardTerrain(SEED + 1, 512)));
    }

    @Test
    void findsAllThreeOresWithCoalMostCommonAndDiamondRarest() {
        for (long seed : new long[] {0L, SEED, Long.MIN_VALUE}) {
            var counts = new EnumMap<Ore, Integer>(Ore.class);
            for (Candidate candidate : candidates(new SandboxBoardTerrain(seed, SandboxParams.DEFAULT_SIZE))) {
                counts.merge(candidate.ore(), 1, Integer::sum);
            }
            int coal = counts.getOrDefault(Ore.COAL, 0);
            int iron = counts.getOrDefault(Ore.IRON, 0);
            int diamond = counts.getOrDefault(Ore.DIAMOND, 0);
            assertTrue(coal > iron && iron > diamond && diamond > 0, "种子 " + seed + " 的矿簇数 " + counts);
        }
    }

    @Test
    void candidatesStayInCompactClustersOnTheDryInteriorSurface() {
        for (int size : new int[] {128, 129, 511, 512}) {
            var terrain = new SandboxBoardTerrain(SEED, size);
            List<Candidate> found = candidates(terrain);
            assertTrue(!found.isEmpty());
            for (Candidate candidate : found) {
                List<Position> blocks = candidate.blocks();
                int count = blocks.size();
                boolean large = count >= SandboxSurfaceOres.LARGE_MINIMUM;
                if (large) {
                    assertTrue(count <= SandboxSurfaceOres.LARGE_MAXIMUM);
                } else {
                    switch (candidate.ore()) {
                        case COAL -> assertTrue(count == 4 || count == 5);
                        case IRON -> assertTrue(count == 3 || count == 4);
                        case DIAMOND -> assertTrue(count == 2 || count == 3);
                    }
                }
                assertEquals(count, new HashSet<>(blocks).size());
                Position center = blocks.getFirst();
                for (int i = 0; i < count; i++) {
                    Position block = blocks.get(i);
                    assertTrue(block.x() > 0 && block.x() < size - 1);
                    assertTrue(block.z() > 0 && block.z() < size - 1);
                    assertTrue(Math.abs(block.x() - center.x()) <= (large ? 4 : 1));
                    assertTrue(Math.abs(block.z() - center.z()) <= (large ? 4 : 1));
                    if (!large) assertTrue(Math.abs(block.y() - center.y()) <= 1);
                    if (i > 0) {
                        boolean core = i < 5;
                        assertTrue(blocks.subList(0, i).stream().anyMatch(neighbor -> {
                            int horizontal = Math.abs(neighbor.x() - block.x()) + Math.abs(neighbor.z() - block.z());
                            return horizontal == 1 && (core || Math.abs(neighbor.y() - block.y()) <= 1);
                        }));
                    }
                    assertEquals(center.x() / SandboxParams.CHUNK_SIZE, block.x() / SandboxParams.CHUNK_SIZE);
                    assertEquals(center.z() / SandboxParams.CHUNK_SIZE, block.z() / SandboxParams.CHUNK_SIZE);
                    assertTrue(block.y() >= SandboxParams.SEA_LEVEL + 2);
                    assertEquals(terrain.topSolidAt(block.x(), block.z()), block.y());
                    int color = terrain.colorAt(block.x(), block.z(), block.y());
                    assertTrue(color == TerrainPalette.GRASS || color == TerrainPalette.FOREST || color == TerrainPalette.ROCK);
                }
            }
        }
    }

    @Test
    void generatesBothPoorAndRichVeinsOfEachOre() {
        var capacities = new EnumMap<Ore, HashSet<Integer>>(Ore.class);
        int largeCount = 0;
        int total = 0;
        for (long seed : new long[] {0L, SEED, Long.MIN_VALUE}) {
            for (Candidate candidate : candidates(new SandboxBoardTerrain(seed, SandboxParams.DEFAULT_SIZE))) {
                capacities.computeIfAbsent(candidate.ore(), ignored -> new HashSet<>()).add(candidate.blocks().size());
                if (candidate.blocks().size() >= SandboxSurfaceOres.LARGE_MINIMUM) largeCount++;
                total++;
            }
        }
        for (Ore ore : Ore.values()) {
            var sizes = capacities.get(ore);
            assertEquals(2, sizes.stream().filter(count -> count < SandboxSurfaceOres.LARGE_MINIMUM).count(), ore.name());
            assertTrue(sizes.stream().anyMatch(count -> count >= SandboxSurfaceOres.LARGE_MINIMUM), ore.name());
        }
        assertTrue(largeCount > 0 && largeCount < total / 4);
    }

    @Test
    void decorationCanBlockExtensionsWithoutLosingTheOriginalCore() {
        var terrain = new SandboxBoardTerrain(SEED, SandboxParams.DEFAULT_SIZE);
        Candidate large = candidates(terrain).stream().filter(c -> c.blocks().size() >= SandboxSurfaceOres.LARGE_MINIMUM)
                .findFirst().orElseThrow();
        List<Position> core = large.blocks().subList(0, 5);
        Position origin = core.getFirst();
        int chunkX = origin.x() / SandboxParams.CHUNK_SIZE;
        int chunkZ = origin.z() / SandboxParams.CHUNK_SIZE;
        Candidate remaining = SandboxSurfaceOres.candidateInChunk(terrain, chunkX, chunkZ, core::contains).orElseThrow();
        assertEquals(large.ore(), remaining.ore());
        assertEquals(large.blocks().getFirst(), remaining.blocks().getFirst());
        assertTrue(core.containsAll(remaining.blocks()));
        assertTrue(SandboxSurfaceOres.candidateInChunk(terrain, chunkX, chunkZ, pos -> !pos.equals(origin)).isEmpty());
    }

    @Test
    void skipsChunkCoordinatesOutsideTheBoard() {
        var terrain = new SandboxBoardTerrain(SEED, 129);
        assertTrue(SandboxSurfaceOres.candidateInChunk(terrain, -1, 0).isEmpty());
        assertTrue(SandboxSurfaceOres.candidateInChunk(terrain, 0, -1).isEmpty());
        assertTrue(SandboxSurfaceOres.candidateInChunk(terrain, 9, 0).isEmpty());
        assertTrue(SandboxSurfaceOres.candidateInChunk(terrain, 0, Integer.MAX_VALUE).isEmpty());
    }

    private static List<Candidate> candidates(SandboxBoardTerrain terrain) {
        List<Candidate> found = new ArrayList<>();
        int lastChunk = (terrain.size() - 1) / SandboxParams.CHUNK_SIZE;
        for (int chunkZ = 0; chunkZ <= lastChunk; chunkZ++) {
            for (int chunkX = 0; chunkX <= lastChunk; chunkX++) {
                SandboxSurfaceOres.candidateInChunk(terrain, chunkX, chunkZ).ifPresent(found::add);
            }
        }
        return found;
    }
}
