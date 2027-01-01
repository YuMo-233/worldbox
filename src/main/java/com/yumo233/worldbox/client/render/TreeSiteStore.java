package com.yumo233.worldbox.client.render;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.function.LongConsumer;

import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

import com.yumo233.worldbox.net.TreeSitesInbox;
import com.yumo233.worldbox.net.TreeSitesPayload;
import com.yumo233.worldbox.sandbox.SurfaceOre;

/**
 * 客户端手里的真实树位置表（Item 332）。
 *
 * <p>渲染和土地检查通过 {@link #poll()} 合并当局的完整区块结果。已扫描区块的
 * 精灵使用这份真实坐标，未知区块的外观由独立预览提供。</p>
 */
@OnlyIn(Dist.CLIENT)
public final class TreeSiteStore {
    private static final int CHUNK_SHIFT = 4;
    private static final int CHUNK_SIZE = 1 << CHUNK_SHIFT;
    private static final int CHUNK_MASK = CHUNK_SIZE - 1;
    private static final Long2ObjectOpenHashMap<BitSet> SITES_BY_CHUNK = new Long2ObjectOpenHashMap<>();
    private static final Long2IntOpenHashMap SCANNED_CHUNKS = new Long2IntOpenHashMap();
    private static int count;
    private static int version;
    private static int resetVersion;
    private static final Long2IntOpenHashMap RENDER_VERSIONS = new Long2IntOpenHashMap();
    private static final Long2ObjectOpenHashMap<List<SurfaceOre.Site>> ORES_BY_CHUNK = new Long2ObjectOpenHashMap<>();
    private static final Long2ObjectOpenHashMap<List<SurfaceOre.Site>> ORES_BY_REGION = new Long2ObjectOpenHashMap<>();
    private static final Long2IntOpenHashMap ORE_VERSIONS = new Long2IntOpenHashMap();
    private static int oreVersion;
    private static int oreResetVersion;
    private static int renderVersion;
    private static long boardId;

    private TreeSiteStore() {}

    public static void poll() {
        long nextBoard = TreeSitesInbox.boardId();
        if (boardId != nextBoard) {
            clear();
            boardId = nextBoard;
        }
        TreeSitesPayload.ChunkSites update;
        while ((update = TreeSitesInbox.poll()) != null) {
            long chunk = pack(update.x(), update.z());
            long region = pack(update.x() >> ForestPreview.REGION_CHUNK_SHIFT,
                    update.z() >> ForestPreview.REGION_CHUNK_SHIFT);
            updateOres(chunk, region, update.ores());
            boolean scanned = SCANNED_CHUNKS.containsKey(chunk);
            BitSet previous = SITES_BY_CHUNK.get(chunk);
            BitSet replacement = update.bits();
            boolean unchanged = previous == null ? replacement.isEmpty() : previous.equals(replacement);
            if (scanned && unchanged) continue;

            SCANNED_CHUNKS.put(chunk, ++version);
            // 首次扫描的空区块也会删掉该区块的预览。
            renderVersion = version;
            RENDER_VERSIONS.put(region, version);
            if (previous != null) count -= previous.cardinality();
            if (replacement.isEmpty()) {
                SITES_BY_CHUNK.remove(chunk);
            } else {
                SITES_BY_CHUNK.put(chunk, replacement);
                count += replacement.cardinality();
            }
        }
    }

    private static void updateOres(long chunk, long region, List<SurfaceOre.Site> ores) {
        if (ores.equals(ORES_BY_CHUNK.getOrDefault(chunk, List.of()))) return;
        if (ores.isEmpty()) ORES_BY_CHUNK.remove(chunk);
        else ORES_BY_CHUNK.put(chunk, ores);
        ORE_VERSIONS.put(region, ++oreVersion);
        ORES_BY_REGION.remove(region);
    }

    public static int oreVersion(int regionX, int regionZ) {
        return Math.max(oreResetVersion, ORE_VERSIONS.get(pack(regionX, regionZ)));
    }

    public static SurfaceOre.Site oreAt(int x, int z) {
        var sites = ORES_BY_CHUNK.get(pack(x >> CHUNK_SHIFT, z >> CHUNK_SHIFT));
        if (sites != null) for (var site : sites) {
            if (site.x() == x && site.z() == z) return site;
        }
        return null;
    }

    static List<SurfaceOre.Site> oresInRegion(int regionX, int regionZ) {
        long region = pack(regionX, regionZ);
        if (!ORE_VERSIONS.containsKey(region)) return List.of();
        List<SurfaceOre.Site> cached = ORES_BY_REGION.get(region);
        if (cached != null) return cached;

        int chunkSide = 1 << ForestPreview.REGION_CHUNK_SHIFT;
        int baseX = regionX << ForestPreview.REGION_CHUNK_SHIFT;
        int baseZ = regionZ << ForestPreview.REGION_CHUNK_SHIFT;
        List<SurfaceOre.Site> ores = new ArrayList<>();
        for (int dx = 0; dx < chunkSide; dx++) {
            for (int dz = 0; dz < chunkSide; dz++) {
                List<SurfaceOre.Site> chunk = ORES_BY_CHUNK.get(pack(baseX + dx, baseZ + dz));
                if (chunk != null) ores.addAll(chunk);
            }
        }
        List<SurfaceOre.Site> snapshot = List.copyOf(ores);
        ORES_BY_REGION.put(region, snapshot);
        return snapshot;
    }

    static int renderVersion() {
        return renderVersion;
    }

    static int regionVersion(int x, int z) {
        return Math.max(resetVersion, RENDER_VERSIONS.get(pack(x, z)));
    }

    static void forEachTreeInChunk(int chunkX, int chunkZ, LongConsumer consumer) {
        BitSet sites = SITES_BY_CHUNK.get(pack(chunkX, chunkZ));
        if (sites == null) return;
        int baseX = chunkX << CHUNK_SHIFT, baseZ = chunkZ << CHUNK_SHIFT;
        for (int local = sites.nextSetBit(0); local >= 0; local = sites.nextSetBit(local + 1)) {
            consumer.accept(pack(baseX + (local >> CHUNK_SHIFT), baseZ + (local & CHUNK_MASK)));
        }
    }

    public static int version() {
        return version;
    }

    public static int count() {
        return count;
    }

    public static boolean knowsChunk(int chunkX, int chunkZ) {
        return SCANNED_CHUNKS.containsKey(pack(chunkX, chunkZ));
    }

    /** 包含整表重置的版本，供读局部区域的调用者忽略远处区块的更新。 */
    public static int chunkVersion(int chunkX, int chunkZ) {
        return Math.max(resetVersion, SCANNED_CHUNKS.get(pack(chunkX, chunkZ)));
    }

    public static boolean hasTreeAt(int x, int z) {
        BitSet sites = SITES_BY_CHUNK.get(pack(x >> CHUNK_SHIFT, z >> CHUNK_SHIFT));
        return sites != null && sites.get(((x & CHUNK_MASK) << CHUNK_SHIFT) | (z & CHUNK_MASK));
    }

    public static int countIn(int x0, int z0, int x1, int z1) {
        int minX = Math.min(x0, x1);
        int maxX = Math.max(x0, x1);
        int minZ = Math.min(z0, z1);
        int maxZ = Math.max(z0, z1);
        int n = 0;
        var chunks = SITES_BY_CHUNK.long2ObjectEntrySet().fastIterator();
        while (chunks.hasNext()) {
            var chunk = chunks.next();
            long key = chunk.getLongKey();
            int baseX = (int) (key >> 32) << CHUNK_SHIFT;
            int baseZ = (int) key << CHUNK_SHIFT;
            if (baseX > maxX || baseX + CHUNK_MASK < minX || baseZ > maxZ || baseZ + CHUNK_MASK < minZ) {
                continue;
            }
            BitSet sites = chunk.getValue();
            for (int local = sites.nextSetBit(0); local >= 0; local = sites.nextSetBit(local + 1)) {
                int x = baseX + (local >> CHUNK_SHIFT);
                int z = baseZ + (local & CHUNK_MASK);
                if (x >= minX && x <= maxX && z >= minZ && z <= maxZ) {
                    n++;
                }
            }
        }
        return n;
    }

    public static void clear() {
        boardId = 0;
        version++;
        clearSites();
    }

    private static void clearSites() {
        SITES_BY_CHUNK.clear();
        SCANNED_CHUNKS.clear();
        RENDER_VERSIONS.clear();
        ORES_BY_CHUNK.clear();
        ORES_BY_REGION.clear();
        ORE_VERSIONS.clear();
        oreResetVersion = ++oreVersion;
        count = 0;
        resetVersion = version;
        renderVersion = version;
    }

    private static long pack(int x, int z) {
        return ((long) x << 32) | (z & 0xFFFFFFFFL);
    }
}
