package com.yumo233.worldbox.client.pixel;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.client.render.CreatureDotSource;

/**
 * 野兽色点的几何口径（item 296 §4）。
 *
 * <p>要点：只有<b>真画得出来</b>的点才算「画出来的标记」——相机背后的（{@code clip.w} 太小）
 * 和画布外的（{@code |ndc| > 1}）都跳过；羊 / 狼计数与几何同一口径。</p>
 */
class CreaturePixelLayerBuildTest {

    private static final Matrix4f IDENTITY = new Matrix4f();

    /** 透视投影：相机朝 -Z 看，z>0 的点在背后。 */
    private static Matrix4f perspective() {
        return new Matrix4f().perspective((float) Math.toRadians(70.0), 1.0f, 0.1f, 1000.0f);
    }

    @Test
    void 只数真画出来的点() {
        List<CreatureDotSource.Dot> dots = List.of(
                new CreatureDotSource.Dot(0.0f, 0.0f, -10.0f, 0xFFEDEDED, false),  // 正前方：一只羊
                new CreatureDotSource.Dot(0.0f, 0.0f, 100.0f, 0xFF6E6E6E, true),    // 相机背后：一只狼
                new CreatureDotSource.Dot(1000.0f, 0.0f, -10.0f, 0xFFEDEDED, false) // 画布外：一只羊
        );
        CreaturePixelLayer.Built built = CreaturePixelLayer.build(dots, IDENTITY, perspective(), 640, 360);

        assertEquals(1, built.geometry().quadCount(), "只有正前方那一个点画得出来");
        assertEquals(1, built.sheep(), "画出来的羊点只有一个（背后 / 画布外的都不算）");
        assertEquals(0, built.wolf(), "狼在相机背后，不算画出来的标记");
        assertEquals(4 * 3, built.geometry().positions.length, "顶点数组要裁到接受的那几个");
        assertEquals(4, built.geometry().colors.length, "颜色数组同样裁一刀");
    }

    @Test
    void coloredWildlifeRetainsRedAndBlueAndIsNotCountedAsSheep() {
        var dot = new CreatureDotSource.Dot(0, 0, -10, 0xff9f6343, false);
        var built = CreaturePixelLayer.build(List.of(dot), IDENTITY, perspective(), 640, 360);
        assertEquals(1, built.geometry().quadCount());
        assertEquals(0, built.sheep());
        assertEquals(0, built.wolf());
        for (int color : built.geometry().colors) assertEquals(0xff43639f, color);
    }

    @Test
    void 全都画不出来时几何为空() {
        List<CreatureDotSource.Dot> dots = List.of(
                new CreatureDotSource.Dot(0.0f, 0.0f, 100.0f, 0xFFEDEDED, false)
        );
        CreaturePixelLayer.Built built = CreaturePixelLayer.build(dots, IDENTITY, perspective(), 640, 360);

        assertEquals(0, built.geometry().quadCount());
        assertEquals(0, built.sheep());
        assertEquals(0, built.wolf());
        assertEquals(0, built.geometry().positions.length);
    }
}
