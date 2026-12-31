package com.yumo233.worldbox.client;

import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FarTerrainFrustumTest {
    @Test
    void usesTranslatedViewAndTheFarProjection() {
        var frustum = new FarTerrainFrustum();
        var view = new Matrix4f().translation(-1000.0f, -100.0f, 0.0f);
        var projection = new Matrix4f().perspective((float) (Math.PI / 2.0), 1.0f, 1.0f, 2048.0f);
        frustum.set(view, projection, 0.0f, 0.0f);

        assertTrue(frustum.isVisible(990.0f, 95.0f, -805.0f, 1010.0f, 105.0f, -800.0f));
        assertFalse(frustum.isVisible(0.0f, 95.0f, -805.0f, 100.0f, 105.0f, -800.0f));
        assertFalse(frustum.isVisible(990.0f, 95.0f, 10.0f, 1010.0f, 105.0f, 20.0f));
    }

    @Test
    void includesShaderDisplacementAtFrustumEdges() {
        var frustum = new FarTerrainFrustum();
        var view = new Matrix4f();
        var projection = new Matrix4f().ortho(-1.0f, 1.0f, -1.0f, 1.0f, 0.1f, 10.0f);
        frustum.set(view, projection, 0.0f, 0.0f);
        assertFalse(frustum.isVisible(1.02f, 0.0f, -2.0f, 1.04f, 0.1f, -1.0f));
        assertTrue(frustum.isVisible(0.0f, 1.10f, -2.0f, 0.1f, 1.20f, -1.0f));
        assertFalse(frustum.isVisible(0.0f, 1.20f, -2.0f, 0.1f, 1.30f, -1.0f));

        frustum.set(view, projection, 0.05f, 0.0f);
        assertTrue(frustum.isVisible(1.02f, 0.0f, -2.0f, 1.04f, 0.1f, -1.0f));
        assertFalse(frustum.isVisible(1.07f, 0.0f, -2.0f, 1.10f, 0.1f, -1.0f));
    }
}
