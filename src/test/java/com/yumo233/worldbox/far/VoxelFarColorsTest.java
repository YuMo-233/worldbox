package com.yumo233.worldbox.far;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.sandbox.TerrainPalette;

/**
 * 远景活动调色板的字节序与替换语义。
 *
 * <p>重点守两件事：①{@code 0xRRGGBB → 0xAABBGGRR} 的换算不能把红蓝写反；
 * ②没装贴图色时默认值必须逐字节等于 {@link VoxelBaseColors}（历史基线不能动）。</p>
 */
class VoxelFarColorsTest {

    @AfterEach
    void restoreDefaults() {
        VoxelFarColors.reset();
    }

    @Test
    void defaultsMatchBaseColors() {
        assertEquals(VoxelBaseColors.SEABED, VoxelFarColors.packed(VoxelFarColors.terrain(0)), "海底基色默认值");
        assertEquals(VoxelBaseColors.SAND, VoxelFarColors.packed(VoxelFarColors.terrain(1)), "沙地基色默认值");
        assertEquals(VoxelBaseColors.GRASS, VoxelFarColors.packed(VoxelFarColors.terrain(2)), "草地基色默认值");
        assertEquals(VoxelBaseColors.FOREST, VoxelFarColors.packed(VoxelFarColors.terrain(3)), "森林基色默认值");
        assertEquals(VoxelBaseColors.ROCK, VoxelFarColors.packed(VoxelFarColors.terrain(4)), "岩石基色默认值");
        assertEquals(VoxelBaseColors.SNOW, VoxelFarColors.packed(VoxelFarColors.terrain(5)), "雪地基色默认值");
        assertEquals(VoxelBaseColors.WATER, VoxelFarColors.packed(VoxelFarColors.water()), "水面基色默认值");
    }

    @Test
    void packedKeepsChannelOrder() {
        // 0xRRGGBB = (18,52,86) → 0xAABBGGRR = 0xFF563412
        assertEquals(0xFF563412, VoxelFarColors.packed(0x123456), "红蓝不能写反");
        assertEquals(VoxelBaseColors.rgb(VoxelBaseColors.GRASS),
                VoxelFarColors.rgb(VoxelFarColors.packed(VoxelFarColors.terrain(2))), "草地色往返一致");
    }

    @Test
    void installReplacesActivePalette() {
        int[] colors = new int[TerrainPalette.COUNT];
        for (int i = 0; i < colors.length; i++) {
            colors[i] = 0x102030 + i;
        }
        VoxelFarColors.install(colors, 0x0A0B0C);
        assertEquals(0x102030, VoxelFarColors.terrain(0), "第 0 类换成新基色");
        assertEquals(0x102035, VoxelFarColors.terrain(5), "第 5 类换成新基色");
        assertEquals(0x0A0B0C, VoxelFarColors.water(), "水面换成新基色");
        VoxelFarColors.reset();
        assertEquals(VoxelBaseColors.rgb(VoxelBaseColors.GRASS), VoxelFarColors.terrain(2), "reset 回到默认色表");
    }

    @Test
    void installRejectsWrongLength() {
        VoxelFarColors.install(new int[] {0xFFFFFF}, 0x000000);
        assertEquals(VoxelBaseColors.rgb(VoxelBaseColors.GRASS), VoxelFarColors.terrain(2), "长度不足时保持默认");
    }
}
