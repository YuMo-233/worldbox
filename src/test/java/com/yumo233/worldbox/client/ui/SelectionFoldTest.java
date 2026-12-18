package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Item 411：选中面板主次分层（默认收起核心 ≤5 行 + 点开全可见 + 小视口更紧）的纯逻辑。 */
class SelectionFoldTest {

    private static final int ROWS_CITY = 11;
    private static final int ROWS_ARMY = 5;
    private static final int ROWS_EXTRA = 3;

    @Test
    @DisplayName("常态默认收起：城 / 军都只留核心 ≤5 行，折算三行全折")
    void collapsedNormalKeepsAtMostFiveRows() {
        SelectionFold city = SelectionFold.of(ROWS_CITY, ROWS_ARMY, ROWS_EXTRA, false, true);
        assertEquals(5, city.keepCity());
        assertEquals(6, city.hiddenCity());
        assertEquals(3, city.hiddenExtra());
        assertEquals(0, city.hiddenArmy());
        assertEquals(5, city.visibleForCity());
        assertEquals(9, city.badgeCity());

        SelectionFold army = SelectionFold.of(ROWS_CITY, ROWS_ARMY, ROWS_EXTRA, false, true);
        assertEquals(5, army.keepArmy());
        assertEquals(0, army.hiddenArmy());
        assertEquals(5, army.visibleForArmy());
        assertEquals(3, army.badgeArmy());
        assertTrue(city.visibleForCity() <= 5);
        assertTrue(army.visibleForArmy() <= 5);
    }

    @Test
    @DisplayName("点开后全部 19 行不再折叠，按钮写 0")
    void expandedShowsEveryRow() {
        SelectionFold ex = SelectionFold.of(ROWS_CITY, ROWS_ARMY, ROWS_EXTRA, false, false);
        assertEquals(0, ex.hiddenCity());
        assertEquals(0, ex.hiddenArmy());
        assertEquals(0, ex.hiddenExtra());
        assertEquals(0, ex.badgeCity());
        assertEquals(0, ex.badgeArmy());
        assertEquals(14, ex.visibleForCity());
        assertEquals(8, ex.visibleForArmy());
    }

    @Test
    @DisplayName("小视口档沿用更紧的保留数（城 4 / 军 3），收起 / 展开都兜住")
    void smallViewportKeepsTighterLimits() {
        SelectionFold collapsed = SelectionFold.of(ROWS_CITY, ROWS_ARMY, ROWS_EXTRA, true, true);
        assertEquals(4, collapsed.keepCity());
        assertEquals(3, collapsed.keepArmy());
        assertEquals(7, collapsed.hiddenCity());
        assertEquals(2, collapsed.hiddenArmy());
        assertEquals(10, collapsed.badgeCity());
        assertEquals(5, collapsed.badgeArmy());

        SelectionFold expanded = SelectionFold.of(ROWS_CITY, ROWS_ARMY, ROWS_EXTRA, true, false);
        assertEquals(ROWS_CITY, expanded.keepCity());
        assertEquals(ROWS_ARMY, expanded.keepArmy());
        assertEquals(0, expanded.hiddenCity());
        assertEquals(0, expanded.hiddenArmy());
        assertEquals(0, expanded.hiddenExtra());
        assertEquals(0, expanded.badgeCity());
    }

    @Test
    @DisplayName("行数不足保留数时不会折出负数；保留数不超过组内总数")
    void neverFoldsMoreThanPresent() {
        SelectionFold few = SelectionFold.of(2, 1, 0, false, true);
        assertEquals(0, few.hiddenCity());
        assertEquals(0, few.hiddenArmy());
        assertEquals(0, few.hiddenExtra());
        assertEquals(2, few.visibleForCity());
        assertFalse(SelectionFold.folded(1, 2));
        assertTrue(SelectionFold.folded(2, 2));
    }
}
