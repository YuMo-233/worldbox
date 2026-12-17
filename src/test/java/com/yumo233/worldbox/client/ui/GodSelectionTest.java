package com.yumo233.worldbox.client.ui;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Item 363：三处形态共用的选中能力只有一份事实源。 */
@DisplayName("上帝面板：三处共用的选中态")
class GodSelectionTest {

    @AfterEach
    void reset() {
        GodSelection.clear();
    }

    @Test
    @DisplayName("初始为空；选中后按协议值判定命中，别的能力不算")
    void selectAndMatch() {
        assertEquals("", GodSelection.selected());
        assertTrue(GodSelection.select("blaze.fire"));
        assertTrue(GodSelection.isSelected("blaze.fire"));
        assertFalse(GodSelection.isSelected("sculpt.raise"));
        assertFalse(GodSelection.isSelected(""));
        assertFalse(GodSelection.isSelected(null));
        assertEquals("blaze.fire", GodSelection.selected());
    }

    @Test
    @DisplayName("重复选同一个返回 false（不重排）；换一个返回 true 并覆盖旧值")
    void repeatedSelectDoesNotChange() {
        assertTrue(GodSelection.select("sculpt.raise"));
        assertFalse(GodSelection.select("sculpt.raise"));
        assertTrue(GodSelection.select("blaze.fire"));
        assertEquals("blaze.fire", GodSelection.selected());
        assertFalse(GodSelection.isSelected("sculpt.raise"));
    }

    @Test
    @DisplayName("select(null) 等同清空；clear() 之后谁都不算选中")
    void nullClears() {
        GodSelection.select("blaze.fire");
        assertTrue(GodSelection.select(null));
        assertEquals("", GodSelection.selected());
        GodSelection.select("blaze.fire");
        GodSelection.clear();
        assertFalse(GodSelection.isSelected("blaze.fire"));
    }
}
