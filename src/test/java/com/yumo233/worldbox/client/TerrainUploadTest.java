package com.yumo233.worldbox.client;

import com.mojang.blaze3d.vertex.VertexBuffer;
import com.yumo233.worldbox.far.FarGeometry;
import com.yumo233.worldbox.far.FarTerrainMap;
import com.yumo233.worldbox.sandbox.SandboxHeightmap;
import net.minecraft.client.renderer.ShaderInstance;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TerrainUploadTest {
    @Test void spreadsWorkAndReleasesPartialUploads() {
        int cells = 512 * 512;
        var map = FarTerrainMap.build(new SandboxHeightmap(512, 66, new short[cells], new byte[cells]));
        var uploader = new FakeUploader();
        try (var partial = new TerrainUpload(map, uploader)) {
            assertFalse(partial.advance());
            assertTrue(uploader.live >= 1 && uploader.live <= 4);
        }
        assertEquals(0, uploader.live);
        try (var full = new TerrainUpload(map, uploader)) {
            int steps = 0;
            while (!full.advance()) assertTrue(++steps < map.regionCount() + 2);
            assertEquals(map.regionCount() + 2, uploader.live);
            assertNotNull(full.solid);
            assertNotNull(full.ocean);
        }
        assertEquals(0, uploader.live);
    }

    private static final class FakeUploader implements MeshUploader {
        int live;
        record Handle(VertexBuffer vertexBuffer, int quadCount, long lastIndexUploadMillis) implements MeshHandle {}
        public MeshHandle upload(FarGeometry geometry) {
            live++;
            return new Handle(null, geometry.quadCount(), 0);
        }
        public void close(MeshHandle handle) { live--; }
        public void updateIndices(MeshHandle handle, int[] indices) { fail(); }
        public void draw(MeshHandle handle, Matrix4f view, Matrix4f projection, ShaderInstance shader) { fail(); }
    }
}
