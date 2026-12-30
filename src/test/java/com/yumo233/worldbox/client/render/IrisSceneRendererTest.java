package com.yumo233.worldbox.client.render;

import com.yumo233.worldbox.far.FarGeometry;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IrisSceneRendererTest {
    private static final float[] QUAD = {10, 20, 30, 11, 20, 30, 11, 21, 30, 10, 21, 30};
    private static final int[] CORNERS = {0, 1, 2, 3};
    private static final int BROWN = 0xff343e48;
    private static final int RED = 0xff3030d0;
    private static final int HALF_RED = 0x803030d0;
    private static final int CLEAR_RED = 0x003030d0;

    @Test
    void emitsConstructionAndFlagsOnceWithTheirOriginalColorsAndIndices() {
        FarGeometry construction = new FarGeometry(QUAD, new int[] {HALF_RED, HALF_RED, HALF_RED, HALF_RED}, CORNERS);
        float[] flagPositions = {
                10, 20, 28, 11, 20, 28, 11, 21, 28, 10, 21, 28,
                10, 20, 32, 11, 20, 32, 11, 21, 32, 10, 21, 32
        };
        int[] flagColors = {BROWN, BROWN, BROWN, BROWN, RED, RED, RED, RED};
        int[] flagIndices = {0, 1, 2, 3, 5, 6, 7, 4, 999, 999, 999, 999};

        assertEquals(List.of(
                new Sample(10, 20, 30, 208, 48, 48, 128),
                new Sample(11, 20, 30, 208, 48, 48, 128),
                new Sample(11, 21, 30, 208, 48, 48, 128),
                new Sample(10, 21, 30, 208, 48, 48, 128),
                new Sample(10, 20, 28, 72, 62, 52, 255),
                new Sample(11, 20, 28, 72, 62, 52, 255),
                new Sample(11, 21, 28, 72, 62, 52, 255),
                new Sample(10, 21, 28, 72, 62, 52, 255),
                new Sample(11, 20, 32, 208, 48, 48, 255),
                new Sample(11, 21, 32, 208, 48, 48, 255),
                new Sample(10, 21, 32, 208, 48, 48, 255),
                new Sample(10, 20, 32, 208, 48, 48, 255)
        ), emit(construction, flagPositions, flagColors, flagIndices, 8));
    }

    @Test
    void omitsFullyTransparentQuadsWithoutDroppingAnyCornerOfATranslucentQuad() {
        int[] clear = {CLEAR_RED, CLEAR_RED, CLEAR_RED, CLEAR_RED};
        FarGeometry construction = new FarGeometry(QUAD, clear, CORNERS);

        assertEquals(List.of(
                new Sample(10, 20, 30, 208, 48, 48, 0),
                new Sample(11, 20, 30, 208, 48, 48, 0),
                new Sample(11, 21, 30, 208, 48, 48, 128),
                new Sample(10, 21, 30, 208, 48, 48, 0)
        ), emit(construction, QUAD, new int[] {CLEAR_RED, CLEAR_RED, HALF_RED, CLEAR_RED}, CORNERS, 4));
        assertTrue(emit(construction, QUAD, clear, CORNERS, 4).isEmpty());
    }

    private static List<Sample> emit(FarGeometry construction, float[] flagPositions, int[] flagColors,
                                     int[] flagIndices, int flagIndexCount) {
        List<Sample> vertices = new ArrayList<>();
        IrisSceneRenderer.GrowthQuads.emit(construction, flagPositions, flagColors, flagIndices, flagIndexCount,
                (x, y, z, red, green, blue, alpha) -> vertices.add(new Sample(x, y, z, red, green, blue, alpha)));
        return vertices;
    }

    private record Sample(float x, float y, float z, int red, int green, int blue, int alpha) {}
}
