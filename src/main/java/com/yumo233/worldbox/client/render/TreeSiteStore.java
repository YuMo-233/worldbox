package com.yumo233.worldbox.client.render;

import java.util.BitSet;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

import com.yumo233.worldbox.net.TreeSitesInbox;
import com.yumo233.worldbox.net.TreeSitesPayload;

/**
 * 客户端手里的真实树位置表（Item 332）。
 *
 * <p>网络线程把整表/增量丢进 {@link TreeSitesInbox}，渲染帧开头 {@link #poll()} 合并；
 * 树网格重建时按这张表逐棵摆精灵，所以远景树和 3D 世界里看到的树是同一份坐标。</p>
 */
@OnlyIn(Dist.CLIENT)
public final class TreeSiteStore {
    private static final int CHUNK_SHIFT = 4;
    private static final int CHUNK_SIZE = 1 << CHUNK_SHIFT;
    private static final int CHUNK_MASK = CHUNK_SIZE - 1;
    private static final Long2ObjectOpenHashMap<BitSet> SITES_BY_CHUNK = new Long2ObjectOpenHashMap<>();
    private static int count;
    private static int version;

    private TreeSiteStore() {}

    public static void poll() {
        TreeSitesPayload payload;
        while ((payload = TreeSitesInbox.poll()) != null) {
            if (payload.reset()) {
                SITES_BY_CHUNK.clear();
                count = 0;
            } else {
                BitSet previous = SITES_BY_CHUNK.remove(pack(payload.chunkX(), payload.chunkZ()));
                if (previous != null) {
                    count -= previous.cardinality();
                }
            }
            for (long site : payload.sites()) {
                int x = (int) (site >> 32);
                int z = (int) site;
                // 整表和增量都按站点实际坐标归档，包头区块只决定旧数据的删除范围。
                long chunk = pack(x >> CHUNK_SHIFT, z >> CHUNK_SHIFT);
                BitSet sites = SITES_BY_CHUNK.computeIfAbsent(chunk, key -> new BitSet(CHUNK_SIZE * CHUNK_SIZE));
                int local = ((x & CHUNK_MASK) << CHUNK_SHIFT) | (z & CHUNK_MASK);
                if (!sites.get(local)) {
                    sites.set(local);
                    count++;
                }
            }
            version++;
        }
    }

    public static int version() {
        return version;
    }

    public static int count() {
        return count;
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

    /** 每个区块内按 X、Z 递增，远景每个 8×8 格独立选取第一棵可见树。 */
    public static long[] snapshot() {
        long[] out = new long[count];
        int i = 0;
        var chunks = SITES_BY_CHUNK.long2ObjectEntrySet().fastIterator();
        while (chunks.hasNext()) {
            var chunk = chunks.next();
            long key = chunk.getLongKey();
            int baseX = (int) (key >> 32) << CHUNK_SHIFT;
            int baseZ = (int) key << CHUNK_SHIFT;
            BitSet sites = chunk.getValue();
            for (int local = sites.nextSetBit(0); local >= 0; local = sites.nextSetBit(local + 1)) {
                out[i++] = pack(baseX + (local >> CHUNK_SHIFT), baseZ + (local & CHUNK_MASK));
            }
        }
        return out;
    }

    public static void clear() {
        SITES_BY_CHUNK.clear();
        count = 0;
        version++;
    }

    private static long pack(int x, int z) {
        return ((long) x << 32) | (z & 0xFFFFFFFFL);
    }
}
