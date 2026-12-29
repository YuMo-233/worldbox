package com.yumo233.worldbox.client.ui;

import com.yumo233.worldbox.advisor.CouncilSite;
import com.yumo233.worldbox.sandbox.SandboxHeightmap;
import com.yumo233.worldbox.sandbox.TerrainPalette;
import com.yumo233.worldbox.sim.SiteResources;

/** 北朝上，使用真实地块的半开区间。点选、标记、缩放共用同一块地图。 */
record RealmMap(int size, int x, int z, int span) {
    RealmMap(int size) {
        this(size, 0, 0, size);
    }

    record Layout(int left, int top, int side, int panel) {
        int column() { return left + side + 8; }
        int bottom() { return top + side; }
        int header() { return top - Math.max(0, 216 - side) / 2; }
        int footer() { return header() + Math.max(216, side); }
        boolean contains(double u, double v) {
            return u >= left && u < left + side && v >= top && v < bottom();
        }
    }

    static Layout fit(int width, int height) {
        int panel = Math.clamp(width / 3, 146, 208);
        int side = Math.min(544, Math.min(height - 24, width - panel - 32));
        return new Layout((width - panel - side - 8) / 2, (height - side) / 2, side, panel);
    }

    int cell(double offset, int side) {
        return Math.clamp((int) Math.floor(offset * span / side), 0, span - 1);
    }

    int pixel(int offset, int side) {
        return (int) Math.floor((offset + 0.5) * side / span);
    }

    boolean visible(int px, int pz) {
        return px >= x && px < x + span && pz >= z && pz < z + span;
    }

    RealmMap zoom(double u, double v, int side, boolean in) {
        int next = in ? Math.max(Math.min(size, 64), span / 2) : Math.min(size, span * 2);
        if (next == span) return this;
        RealmMap target = new RealmMap(size, 0, 0, next);
        return new RealmMap(size, Math.clamp(x + cell(u, side) - target.cell(u, side), 0, size - next),
                Math.clamp(z + cell(v, side) - target.cell(v, side), 0, size - next), next);
    }

    RealmMap reveal(int px, int pz) {
        if (visible(px, pz)) return this;
        return new RealmMap(size, Math.clamp(px - span / 2, 0, size - span),
                Math.clamp(pz - span / 2, 0, size - span), span);
    }

    static CouncilSite site(SandboxHeightmap map, int x, int z) {
        var resources = SiteResources.sample(map.size(), map.seaLevel(), x, z, map::topSolidAt, map::colorAt);
        return new CouncilSite(x, z, map.topSolidAt(x, z) < map.seaLevel(), resources);
    }

    /** 原始地貌色按西北坡向明暗，水域从岸到深水逐级变暗。纹理与地貌调色板共用 ABGR。 */
    static int terrain(SandboxHeightmap map, int x, int z) {
        int y = map.topSolidAt(x, z);
        if (y < map.seaLevel()) {
            return TerrainPalette.shade(TerrainPalette.color(TerrainPalette.SEABED),
                    Math.max(1.45f, 2.4f - (map.seaLevel() - y) * 0.12f));
        }
        int d = 2 * y - map.topSolidAt(Math.max(0, x - 1), z) - map.topSolidAt(x, Math.max(0, z - 1));
        int packed = TerrainPalette.color(map.colorAt(x, z));
        return TerrainPalette.shade(packed, 1.03f + Math.clamp(d, -3, 2) * 0.08f);
    }
}
