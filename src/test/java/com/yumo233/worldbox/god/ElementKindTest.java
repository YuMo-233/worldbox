package com.yumo233.worldbox.god;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 元素画笔的元素枚举（Item 684）：协议值、别名回落、认不出的回落到默认档。
 */
class ElementKindTest {
    @Test
    @DisplayName("五个元素各有 id / 中文名，跟 god.html 元素行一致")
    void idsAndLabels() {
        assertEquals("water", ElementKind.WATER.id());
        assertEquals("lava", ElementKind.LAVA.id());
        assertEquals("sand", ElementKind.SAND.id());
        assertEquals("ice", ElementKind.ICE.id());
        assertEquals("poison", ElementKind.POISON.id());
        assertEquals("水", ElementKind.WATER.label());
        assertEquals("岩浆", ElementKind.LAVA.label());
        assertEquals("沙", ElementKind.SAND.label());
        assertEquals("冰", ElementKind.ICE.label());
        assertEquals("毒", ElementKind.POISON.label());
    }

    @Test
    @DisplayName("默认档是水（WorldBox 里最常点的第一个元素）")
    void defaultIsWater() {
        assertSame(ElementKind.WATER, ElementKind.DEFAULT);
    }

    @Test
    @DisplayName("fromId：认得出协议值；null / 空 / 认不出回 null")
    void fromIdRules() {
        assertSame(ElementKind.POISON, ElementKind.fromId("poison"));
        assertSame(ElementKind.LAVA, ElementKind.fromId(" LAVA "));
        assertNull(ElementKind.fromId(null));
        assertNull(ElementKind.fromId(""));
        assertNull(ElementKind.fromId("default"));
        assertNull(ElementKind.fromId("fire"));
    }

    @Test
    @DisplayName("requested：缺失 / 认不出一律回落到默认档（水）")
    void requestedFallback() {
        assertSame(ElementKind.WATER, ElementKind.requested(null));
        assertSame(ElementKind.WATER, ElementKind.requested(""));
        assertSame(ElementKind.WATER, ElementKind.requested("not-an-element"));
        assertSame(ElementKind.POISON, ElementKind.requested("poison"));
    }

    @Test
    @DisplayName("枚举顺序稳定：元素行渲染 / 命中框都按 values() 走，不许偷偷加档")
    void valuesAreStable() {
        ElementKind[] kinds = ElementKind.values();
        assertEquals(5, kinds.length);
        assertEquals("water", kinds[0].id());
        assertEquals("lava", kinds[1].id());
        assertEquals("sand", kinds[2].id());
        assertEquals("ice", kinds[3].id());
        assertEquals("poison", kinds[4].id());
        // DEFAULT 是普通静态字段（Java 枚举不支持别名常量），不进 values()，但必须就是水。
        assertSame(kinds[0], ElementKind.DEFAULT);
    }

}
