package com.yumo233.worldbox.client.render;

import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import com.yumo233.worldbox.client.FarVoxelFormat;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static com.mojang.blaze3d.vertex.VertexFormatElement.Type.*;
import static com.mojang.blaze3d.vertex.VertexFormatElement.Usage.GENERIC;
import static org.junit.jupiter.api.Assertions.*;

class VertexLayoutTest {
    @Test
    void keepsUploadAndShaderLayoutsWhenOtherElementsRegisterFirst() {
        // 先占用共享注册表，覆盖原先借用异型元素以及同尺寸异型元素的情况。
        List<VertexFormatElement> occupied = List.of(
                registerOtherElement(SHORT, 2), registerOtherElement(USHORT, 3),
                registerOtherElement(FLOAT, 2), registerOtherElement(BYTE, 4),
                registerOtherElement(BYTE, 3), registerOtherElement(FLOAT, 4));
        Set<Integer> usedIds = new HashSet<>();
        occupied.forEach(element -> usedIds.add(element.id()));

        VertexFormat sprite = SpriteFormat.FORMAT;
        assertEquals(36, SpriteFormat.STRIDE);
        assertEquals(SpriteFormat.FLOATS * Float.BYTES, sprite.getVertexSize());
        assertEquals(List.of("Position", "UV0", "Anchor"), sprite.getElementAttributeNames());
        assertEquals(0, sprite.getOffset(VertexFormatElement.POSITION));
        assertEquals(12, sprite.getOffset(VertexFormatElement.UV0));
        VertexFormatElement anchor = assertGenericFloat(sprite, 2, 20, 4, usedIds);

        VertexFormat resident = SpriteFormat.RESIDENT_FORMAT;
        assertEquals(68, resident.getVertexSize());
        assertEquals(SpriteFormat.RESIDENT_FLOATS * Float.BYTES, resident.getVertexSize());
        assertEquals(List.of("Position", "UV0", "Anchor", "PathTurn", "PathEnd"),
                resident.getElementAttributeNames());
        assertEquals(0, resident.getOffset(VertexFormatElement.POSITION));
        assertEquals(12, resident.getOffset(VertexFormatElement.UV0));
        assertSame(anchor, resident.getElements().get(2));
        assertEquals(20, resident.getOffset(anchor));
        assertGenericFloat(resident, 3, 36, 4, usedIds);
        assertGenericFloat(resident, 4, 52, 4, usedIds);

        VertexFormat dot = DotFormat.FORMAT;
        assertEquals(20, DotFormat.STRIDE);
        assertEquals(List.of("Position", "Color", "Anchor"), dot.getElementAttributeNames());
        assertEquals(0, dot.getOffset(VertexFormatElement.POSITION));
        assertEquals(12, dot.getOffset(VertexFormatElement.COLOR));
        assertGenericFloat(dot, 2, 16, 1, usedIds);

        VertexFormat voxel = FarVoxelFormat.FORMAT;
        assertEquals(28, FarVoxelFormat.STRIDE);
        assertEquals(List.of("Position", "Color", "CellCenter", "CellHash"), voxel.getElementAttributeNames());
        assertEquals(0, voxel.getOffset(VertexFormatElement.POSITION));
        assertEquals(12, voxel.getOffset(VertexFormatElement.COLOR));
        assertGenericFloat(voxel, 2, 16, 2, usedIds);
        assertGenericFloat(voxel, 3, 24, 1, usedIds);

        occupied.forEach(element -> assertSame(element, VertexFormatElement.byId(element.id())));
    }

    private static VertexFormatElement registerOtherElement(VertexFormatElement.Type type, int count) {
        return VertexFormatElement.register(VertexFormatElement.findNextId(), 0, type, GENERIC, count);
    }

    private static VertexFormatElement assertGenericFloat(VertexFormat format, int attribute, int offset,
                                                         int count, Set<Integer> usedIds) {
        VertexFormatElement element = format.getElements().get(attribute);
        assertEquals(offset, format.getOffset(element));
        assertEquals(0, element.index());
        assertEquals(GENERIC, element.usage());
        assertEquals(FLOAT, element.type());
        assertEquals(count, element.count());
        assertEquals(count * Float.BYTES, element.byteSize());
        assertSame(element, VertexFormatElement.byId(element.id()));
        assertTrue(usedIds.add(element.id()), () -> "顶点属性复用了注册 ID " + element.id());
        return element;
    }
}
