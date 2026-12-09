package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Item 166 第 7 条（高度采样 A/B）的开关判据。
 *
 * <p>默认口径必须是 {@code renderedTopYAt}（像素精灵贴地的渲染顶面）；旧口径
 * {@code surfaceYAt} 只在 {@code -Dworldbox.territory.height=raw} 时启用，方便同机位 A/B。
 * 默认值在类初始化时定死，所以这里只验没设属性时的默认口径与属性名。
 */
class TerritoryGroundTest {

    @Test
    void defaultHeightSourceIsRenderedTopSurface() {
        assertEquals("renderedTopYAt", TerritoryGround.name(),
                "默认高度源必须是渲染顶面（低处填充格才不会被凸出地形挡掉）");
        assertNotNull(TerritoryGround.height());
    }

    @Test
    void abSwitchUsesTheDocumentedPropertyName() {
        assertEquals("worldbox.territory.height", TerritoryGround.PROPERTY);
        assertTrue(System.getProperty(TerritoryGround.PROPERTY) == null
                        || !TerritoryGround.name().isEmpty(),
                "设了属性时口径名也必须可读（写进重建日志）");
    }
}
