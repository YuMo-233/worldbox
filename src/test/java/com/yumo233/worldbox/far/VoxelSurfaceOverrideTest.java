package com.yumo233.worldbox.far;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.sandbox.SandboxHeightmap;
import com.yumo233.worldbox.sandbox.TerrainPalette;

/**
 * Item 225：远景「地表方块覆盖色」的纯数据门禁（不碰 Minecraft）。
 *
 * <p>三件事：</p>
 * <ol>
 *   <li>纯函数「地表方块状态 → 远景覆盖色」：coal_block 有覆盖色、sculk 有覆盖色且两者不同；
 *       草地/泥土（NONE）无覆盖色；</li>
 *   <li>无灾害时远景取色与改前逐项一致（默认观感不变）；</li>
 *   <li>覆盖色只改地表顶面那一层，不改地形高度、不改侧壁/水面。</li>
 * </ol>
 */
class VoxelSurfaceOverrideTest {

    private static final int SEA = 66;

    // ---------------------------------------------------------------- A.1 纯函数

    /** coal_block → 有覆盖色；sculk → 有覆盖色；两者不同；草地/泥土（NONE）无覆盖色。 */
    @Test
    void pureFunctionMapsSurfaceBlocksToOverrideColors() {
        int coal = VoxelSurfaceOverride.color(VoxelSurfaceOverride.COAL);
        int blight = VoxelSurfaceOverride.color(VoxelSurfaceOverride.BLIGHT);

        assertTrue(VoxelSurfaceOverride.hasOverride(VoxelSurfaceOverride.COAL), "coal_block 必须有覆盖色");
        assertTrue(VoxelSurfaceOverride.hasOverride(VoxelSurfaceOverride.BLIGHT), "sculk 必须有覆盖色");
        assertEquals(VoxelSurfaceOverride.COAL_COLOR, coal, "coal_block 覆盖色应是 COAL_COLOR");
        assertEquals(VoxelSurfaceOverride.BLIGHT_COLOR, blight, "sculk 覆盖色应是 BLIGHT_COLOR");
        assertNotEquals(coal, blight, "焦黑与病斑必须是两个不同的覆盖色");

        // 普通草地 / 泥土：没有覆盖色，返回 NONE，走原调色板。
        assertEquals(VoxelSurfaceOverride.NONE, VoxelSurfaceOverride.color(VoxelSurfaceOverride.NONE),
                "草地/泥土（NONE）不该有覆盖色");
        assertFalse(VoxelSurfaceOverride.hasOverride(VoxelSurfaceOverride.NONE), "NONE 不是覆盖色");
        // 不认识的 id 也当 NONE（防御：别把垃圾 id 当覆盖色）。
        assertEquals(VoxelSurfaceOverride.NONE, VoxelSurfaceOverride.color(99), "不认识的 id 当 NONE");
    }

    /** 覆盖色是「暗」的：长度远低于对应基色，量化后会落到最暗的槽（焦黑→槽 0、病斑→槽 1）。 */
    @Test
    void overrideColorsAreDark() {
        int coalLen = length(VoxelSurfaceOverride.COAL_COLOR);
        int seabedLen = length(VoxelBaseColors.SEABED);
        assertTrue(coalLen < seabedLen * 0.5,
                "焦黑覆盖色长度 " + coalLen + " 应远低于海床基色长度 " + seabedLen + "（才落得到最暗槽）");

        int blightLen = length(VoxelSurfaceOverride.BLIGHT_COLOR);
        int forestLen = length(VoxelBaseColors.FOREST);
        assertTrue(blightLen < forestLen * 0.6,
                "病斑覆盖色长度 " + blightLen + " 应远低于森林基色长度 " + forestLen);
    }

    // ---------------------------------------------------------------- A.2 默认观感不变

    /**
     * 无灾害（覆盖 id 全 NONE）时，远景取色与「不带覆盖段」的旧图逐项一致。
     *
     * <p>做法：造两张一模一样的高度图，一张用 4 参构造（无覆盖段，等价改前），
     * 一张用 5 参构造但覆盖 id 全 NONE。建出来的网格顶点色必须逐字节相等。</p>
     */
    @Test
    void noDisasterKeepsDefaultColors() {
        SandboxHeightmap plain = flat(64, SEA + 6, TerrainPalette.GRASS);
        SandboxHeightmap withNone = flatWithOverrides(64, SEA + 6, TerrainPalette.GRASS, (x, z) -> VoxelSurfaceOverride.NONE);

        VoxelTerrainMap.Built a = VoxelTerrainMap.build(plain);
        VoxelTerrainMap.Built b = VoxelTerrainMap.build(withNone);

        assertArrayEquals(a.solid().colors, b.solid().colors, "无覆盖段 vs 全 NONE 覆盖段，岩壁/侧壁颜色应一致");
        assertEquals(a.regions().length, b.regions().length, "区域数一致");
        for (int i = 0; i < a.regions().length; i++) {
            assertArrayEquals(a.regions()[i].colors, b.regions()[i].colors,
                    "无灾害时区域 " + i + " 的顶点色必须与改前逐项一致");
        }
    }

    // ---------------------------------------------------------------- A.3 只改地表顶面

    /**
     * 覆盖色只改地表顶面那一层：地形高度（顶点 Y）一格不动，侧壁/水面颜色也不变，
     * 只有被覆盖的那几格顶面颜色变了。
     */
    @Test
    void overrideOnlyTouchesSurfaceTopFace() {
        // 平地：每格只有一张顶面、没有侧壁。把左半边 (x < 32) 标成焦黑。
        SandboxHeightmap plain = flat(64, SEA + 6, TerrainPalette.GRASS);
        SandboxHeightmap burnt = flatWithOverrides(64, SEA + 6, TerrainPalette.GRASS,
                (x, z) -> x < 32 ? VoxelSurfaceOverride.COAL : VoxelSurfaceOverride.NONE);

        VoxelTerrainMap.Built base = VoxelTerrainMap.build(plain);
        VoxelTerrainMap.Built over = VoxelTerrainMap.build(burnt);

        // 1) 地形高度一格不动：所有顶点位置完全相同。
        assertArrayEquals(base.solid().positions, over.solid().positions, "覆盖色不该改地形高度（岩壁几何）");
        for (int i = 0; i < base.regions().length; i++) {
            assertArrayEquals(base.regions()[i].positions, over.regions()[i].positions,
                    "覆盖色不该改地形高度（区域 " + i + " 顶点位置）");
        }

        // 2) 四边形数不变（没多画、没少画）。
        assertEquals(base.quadCount(), over.quadCount(), "覆盖色不该改变几何面数");

        // 3) 只有被覆盖的格顶面颜色变了，其余格颜色不变。
        int changed = 0;
        int unchanged = 0;
        for (int i = 0; i < base.regions().length; i++) {
            int[] before = base.regions()[i].colors;
            int[] after = over.regions()[i].colors;
            assertEquals(before.length, after.length, "顶点数一致");
            for (int v = 0; v < before.length; v++) {
                if (before[v] != after[v]) {
                    changed++;
                } else {
                    unchanged++;
                }
            }
        }
        assertTrue(changed > 0, "被焦黑覆盖的格顶面颜色应该变了");
        assertTrue(unchanged > 0, "没覆盖的格顶面颜色不该变（证明只动了受灾区）");
    }

    /** 焦黑覆盖色确实落到了顶面顶点上（不是被 VoxelStyle 的受光窗口夹回普通基色）。 */
    @Test
    void coalTopFaceUsesDarkOverrideColor() {
        SandboxHeightmap burnt = flatWithOverrides(64, SEA + 6, TerrainPalette.GRASS,
                (x, z) -> VoxelSurfaceOverride.COAL);
        VoxelTerrainMap.Built over = VoxelTerrainMap.build(burnt);

        // 找一个顶面顶点色：它应该很暗（长度远低于草地基色）。
        int grassLen = length(VoxelBaseColors.GRASS);
        int sample = over.regions()[0].colors[0];
        assertTrue(length(sample) < grassLen * 0.6,
                "焦黑顶面顶点色长度 " + length(sample) + " 应远低于草地基色长度 " + grassLen
                        + "（否则量化落不到暗槽）");
    }

    // ---------------------------------------------------------------- 格式往返

    /** 覆盖 id 段随高度图一起编码/解码，往返一致；版本 1 的旧字节流解出来覆盖 id 全 NONE。 */
    @Test
    void overrideSegmentRoundTrips() {
        SandboxHeightmap map = flatWithOverrides(16, SEA + 6, TerrainPalette.GRASS,
                (x, z) -> (x + z) % 3 == 0 ? VoxelSurfaceOverride.COAL
                        : (x + z) % 3 == 1 ? VoxelSurfaceOverride.BLIGHT : VoxelSurfaceOverride.NONE);
        SandboxHeightmap back = SandboxHeightmap.decode(map.encode());
        assertTrue(back.hasSurfaceOverride(), "版本 2 解出来应带覆盖段");
        for (int z = 0; z < 16; z++) {
            for (int x = 0; x < 16; x++) {
                assertEquals(map.overrideAt(x, z), back.overrideAt(x, z), "覆盖 id 往返不一致 @(" + x + "," + z + ")");
            }
        }

        // 版本 1（无覆盖段）的旧图：解出来覆盖 id 全 NONE。
        SandboxHeightmap legacy = flat(16, SEA + 6, TerrainPalette.GRASS);
        SandboxHeightmap legacyBack = SandboxHeightmap.decode(legacy.encode());
        assertFalse(legacyBack.hasSurfaceOverride(), "版本 1 旧图不该有覆盖段");
        assertEquals(VoxelSurfaceOverride.NONE, legacyBack.overrideAt(0, 0), "版本 1 旧图覆盖 id 应为 NONE");
    }

    // ---------------------------------------------------------------- 工具

    /** 纯色平地（无覆盖段）。 */
    private static SandboxHeightmap flat(int size, int height, int color) {
        short[] top = new short[size * size];
        byte[] colors = new byte[size * size];
        for (int i = 0; i < top.length; i++) {
            top[i] = (short) (height - 1);
            colors[i] = (byte) color;
        }
        return new SandboxHeightmap(size, SEA, top, colors);
    }

    /** 纯色平地 + 覆盖 id（5 参构造，带覆盖段）。 */
    private static SandboxHeightmap flatWithOverrides(int size, int height, int color,
                                                      java.util.function.IntBinaryOperator override) {
        short[] top = new short[size * size];
        byte[] colors = new byte[size * size];
        byte[] overrides = new byte[size * size];
        for (int z = 0; z < size; z++) {
            for (int x = 0; x < size; x++) {
                int i = z * size + x;
                top[i] = (short) (height - 1);
                colors[i] = (byte) color;
                overrides[i] = (byte) override.applyAsInt(x, z);
            }
        }
        return new SandboxHeightmap(size, SEA, top, colors, overrides);
    }

    /** 打包色 0xAABBGGRR 的 RGB 长度。 */
    private static int length(int packed) {
        int r = packed & 0xFF;
        int g = (packed >> 8) & 0xFF;
        int b = (packed >> 16) & 0xFF;
        return (int) Math.round(Math.sqrt((double) r * r + (double) g * g + (double) b * b));
    }
}
