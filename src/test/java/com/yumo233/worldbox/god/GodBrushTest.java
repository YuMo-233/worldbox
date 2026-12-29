package com.yumo233.worldbox.god;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 服务端收口：不管谁来、发什么数，落到捏地形那一层的一定在 {@code 1..256} / {@code 1..32} 里。
 *
 * <p>这是本工单「别信任客户端」那一条的唯一实现处（{@link GodBrush}），所以断言只能是硬等号，
 * 不许写「大概在范围内」。</p>
 */
class GodBrushTest {

    @AfterEach
    void restoreCustom() {
        GodBrush.resetCustom();
    }

    @Test
    void wheelWalksOnePresetAndStopsAtTheEnds() {
        assertEquals(24, GodBrush.nextRadius(12, true));
        assertEquals(8, GodBrush.nextRadius(12, false));
        assertEquals(48, GodBrush.nextRadius(48, true));
        assertEquals(4, GodBrush.nextRadius(4, false));
        assertEquals(8, GodBrush.nextRadius(0, false));
        assertEquals(24, GodBrush.nextRadius(0, true));
    }

    @Test
    void radiusIsClampedToRange() {
        assertEquals(1, GodBrush.clampRadius(Integer.MIN_VALUE));
        assertEquals(1, GodBrush.clampRadius(-7));
        assertEquals(1, GodBrush.clampRadius(0));
        assertEquals(1, GodBrush.clampRadius(1));
        assertEquals(255, GodBrush.clampRadius(255));
        assertEquals(256, GodBrush.clampRadius(256));
        assertEquals(256, GodBrush.clampRadius(257));
        assertEquals(256, GodBrush.clampRadius(999_999));
        assertEquals(256, GodBrush.clampRadius(Integer.MAX_VALUE));
    }

    @Test
    void amountIsClampedToRange() {
        assertEquals(1, GodBrush.clampAmount(Integer.MIN_VALUE));
        assertEquals(1, GodBrush.clampAmount(0));
        assertEquals(1, GodBrush.clampAmount(1));
        assertEquals(31, GodBrush.clampAmount(31));
        assertEquals(32, GodBrush.clampAmount(32));
        assertEquals(32, GodBrush.clampAmount(33));
        assertEquals(32, GodBrush.clampAmount(999_999));
    }

    @Test
    void constructorClampsToo() {
        GodBrush brush = new GodBrush(99_999, -3);
        assertEquals(256, brush.radius());
        assertEquals(1, brush.amount());
        assertEquals(GodBrush.RADIUS_DEFAULT, GodBrush.DEFAULT.radius());
        assertEquals(GodBrush.AMOUNT_DEFAULT, GodBrush.DEFAULT.amount());
    }

    @Test
    void zeroMeansFollowCustom() {
        assertEquals(GodBrush.DEFAULT, GodBrush.requested(0, 0));
        // 只指定一半：另一半跟着自定义档走
        assertEquals(new GodBrush(24, GodBrush.AMOUNT_DEFAULT), GodBrush.requested(24, 0));
        assertEquals(new GodBrush(GodBrush.RADIUS_DEFAULT, 16), GodBrush.requested(0, 16));
    }

    @Test
    void customIsClampedWhenSet() {
        assertEquals(new GodBrush(48, 16), GodBrush.setCustom(48, 16));
        assertEquals(new GodBrush(48, 16), GodBrush.custom());
        assertEquals(new GodBrush(48, 16), GodBrush.requested(0, 0));

        GodBrush wild = GodBrush.setCustom(50_000, 50_000);
        assertEquals(new GodBrush(256, 32), wild);
        assertEquals(256, GodBrush.custom().radius());
        assertEquals(32, GodBrush.custom().amount());
        // 自定义档本身越界时，跟随它的那一档也只能拿到收口后的值
        assertEquals(new GodBrush(256, 32), GodBrush.requested(0, 0));
    }

    @Test
    void explicitValueBeatsCustom() {
        GodBrush.setCustom(48, 16);
        assertEquals(new GodBrush(8, 2), GodBrush.requested(8, 2));
        assertEquals(new GodBrush(256, 32), GodBrush.requested(9_999, 9_999));
    }

    @Test
    void presetsAreInsideRangeAndCoverDefaults() {
        for (int radius : GodBrush.RADIUS_PRESETS) {
            assertEquals(radius, GodBrush.clampRadius(radius), "半径档越界：" + radius);
            assertTrue(GodBrush.isRadiusPreset(radius));
        }
        for (int amount : GodBrush.AMOUNT_PRESETS) {
            assertEquals(amount, GodBrush.clampAmount(amount), "强度档越界：" + amount);
            assertTrue(GodBrush.isAmountPreset(amount));
        }
        // 默认那一对必须能在面板上点亮，否则进游戏默认档是「没选」的样子
        assertTrue(GodBrush.isRadiusPreset(GodBrush.RADIUS_DEFAULT));
        assertTrue(GodBrush.isAmountPreset(GodBrush.AMOUNT_DEFAULT));
        assertFalse(GodBrush.isRadiusPreset(1_000));
        assertFalse(GodBrush.isAmountPreset(1_000));
        // 档位从小到大的读数（面板按这个顺序排按钮）
        assertEquals("r=4/8/12/24/48 a=1/2/4/8/16", GodBrush.presets());
    }

    @Test
    void describeIsOneLine() {
        assertEquals("r=12 a=4", GodBrush.DEFAULT.describe());
        assertEquals("r=256 a=32", new GodBrush(999, 999).describe());
    }
}
