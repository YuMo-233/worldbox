package com.yumo233.worldbox.client;

import com.yumo233.worldbox.far.FarTerrainMap;

/** 渲染线程持有。整张图传完才换入，期间仍画旧图。 */
final class TerrainUpload implements AutoCloseable {
    final FarTerrainMap map;
    final MeshUploader.MeshHandle[] regions;
    MeshUploader.MeshHandle solid;
    MeshUploader.MeshHandle ocean;
    private final MeshUploader uploader;
    private int next;

    TerrainUpload(FarTerrainMap map, MeshUploader uploader) {
        this.map = map;
        this.uploader = uploader;
        regions = new MeshUploader.MeshHandle[map.regionCount()];
    }

    // 单个区域不能中途拆开。每帧至少推进一块，耗时或数量任一达到上限就让出渲染线程。
    boolean advance() {
        long start = System.nanoTime();
        int stop = Math.min(regions.length + 2, next + 4);
        while (next < stop) {
            if (next < regions.length) regions[next] = uploader.upload(map.region(next));
            else if (next == regions.length) solid = uploader.upload(map.solid());
            else ocean = uploader.upload(map.ocean());
            next++;
            if (System.nanoTime() - start >= 2_000_000L) break;
        }
        return next == regions.length + 2;
    }

    @Override public void close() {
        for (var handle : regions) if (handle != null) uploader.close(handle);
        if (solid != null) uploader.close(solid);
        if (ocean != null) uploader.close(ocean);
    }
}
