package com.yumo233.worldbox.client.render;

import java.util.HashSet;
import java.util.Set;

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
    private static final Set<Long> SITES = new HashSet<>();
    private static int version;

    private TreeSiteStore() {}

    public static void poll() {
        TreeSitesPayload payload;
        while ((payload = TreeSitesInbox.poll()) != null) {
            if (payload.reset()) {
                SITES.clear();
            } else {
                // 区块整替：先删掉该区块的旧站点（树被砍掉 / 重扫变空时同步删），再写入新结果
                int cx = payload.chunkX();
                int cz = payload.chunkZ();
                SITES.removeIf(site -> (int) (site >> 32) >> 4 == cx && (int) (long) site >> 4 == cz);
            }
            for (long site : payload.sites()) {
                SITES.add(site);
            }
            version++;
        }
    }

    public static int version() {
        return version;
    }

    public static int count() {
        return SITES.size();
    }

    public static int countIn(int x0, int z0, int x1, int z1) {
        int minX = Math.min(x0, x1);
        int maxX = Math.max(x0, x1);
        int minZ = Math.min(z0, z1);
        int maxZ = Math.max(z0, z1);
        int n = 0;
        for (long site : SITES) {
            int x = (int) (site >> 32);
            int z = (int) site;
            if (x >= minX && x <= maxX && z >= minZ && z <= maxZ) {
                n++;
            }
        }
        return n;
    }

    public static long[] snapshot() {
        long[] out = new long[SITES.size()];
        int i = 0;
        for (long site : SITES) {
            out[i++] = site;
        }
        return out;
    }

    public static void clear() {
        SITES.clear();
        version++;
    }
}
