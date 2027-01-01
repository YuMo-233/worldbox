package com.yumo233.worldbox.client.render;

import org.joml.Vector3f;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static com.yumo233.worldbox.client.render.ResidentPresentation.*;

class ResidentPresentationTest {
    @Test void onlyOverviewWithAssetsUsesSprites() {
        for (boolean ready : new boolean[]{false, true}) {
            assertEquals(ENTITIES, choose(true, false, ready));
            assertEquals(HIDDEN, choose(false, true, ready));
        }
        assertEquals(ENTITIES, choose(true, true, false));
        assertEquals(SPRITES, choose(true, true, true));
    }

    @Test void mapProjectionMatchesPickingAtEveryYawAndTilt() {
        for (float yaw : new float[]{0, 0.7f, 1.57f, 3.14f, 4.72f}) {
            float c = (float) Math.cos(yaw), s = (float) Math.sin(yaw);
            for (float tilt : new float[]{1, 1.2f, 2}) {
                var matrix = mapView(240, 221, 120, c, s, tilt, 31);
                float right = 52, up = 17 * tilt + 31;
                var p = matrix.transformPosition(new Vector3f(240 - c * right - s * up, 70, 120 - s * right + c * up));
                assertEquals(right, p.x, 0.0001);
                assertEquals(17, p.y, 0.0001);
                assertEquals(-151, p.z, 0.0001);
            }
        }
    }

    @Test void onlyTrackedWorldEntitiesCanAppearInCloseUp() {
        for (boolean ready : new boolean[]{false, true}) {
            var near = choose(true, false, ready);
            assertFalse(near.drawsEntity(false, false), "名册已有但实体尚未到达");
            assertTrue(near.drawsEntity(true, false));
            assertFalse(near.drawsEntity(true, true), "上一局遗留实体");
            assertFalse(choose(false, false, ready).drawsEntity(true, false));
        }
        assertFalse(choose(true, true, false).drawsEntity(false, false), "精灵未就绪也不能补画");
        assertFalse(choose(true, true, true).drawsEntity(true, false), "俯瞰只显示精灵");
    }

    @Test void screenPixelFloorIsBounded() {
        assertEquals(5, minHeight(0.3f));
        assertEquals(8, minHeight(2));
        assertEquals(16, minHeight(20));
    }
}
