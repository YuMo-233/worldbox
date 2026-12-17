package com.yumo233.worldbox.gametest;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.far.SandboxBiomeTints;
import com.yumo233.worldbox.far.VoxelBaseColors;
import com.yumo233.worldbox.far.VoxelBiomeTint;
import com.yumo233.worldbox.far.VoxelFarColors;
import com.yumo233.worldbox.sandbox.SandboxHeightmap;
import com.yumo233.worldbox.sandbox.TerrainPalette;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.FoliageColor;
import net.minecraft.world.level.GrassColor;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Item 372 活体部分：{@link VoxelBiomeTint} 的默认草/叶 tint 与渲染乘色必须与原版
 * {@link GrassColor}/{@link FoliageColor} 一致；服务端按 4x4 群系格采到的 tint 必须等于
 * 原版 {@code Biome#getGrassColor}/{@code getFoliageColor} 现算的值；高度图 v3 群系染色段可往返。
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class VoxelBiomeTintGameTest {
    private static final String TEMPLATE = "empty";

    @GameTest(template = TEMPLATE, timeoutTicks = 200)
    public void voxel_biome_tint_matches_vanilla(GameTestHelper helper) {
        // 写死的默认 tint 就是原版值；专用服务端 colormap 未加载时 GrassColor.getDefaultColor()
        // 会返回 0，所以只在非零时才做活体比对，否则跳过该项继续测纯 Java 部分。
        int liveGrass = GrassColor.getDefaultColor() & 0xFFFFFF;
        int liveFoliage = FoliageColor.getDefaultColor() & 0xFFFFFF;
        if (liveGrass != 0 && VoxelBiomeTint.DEFAULT_GRASS_TINT != liveGrass) {
            helper.fail(String.format("默认草 tint 对不上：写死 %06X，原版 %06X",
                    VoxelBiomeTint.DEFAULT_GRASS_TINT, liveGrass));
            return;
        }
        if (liveFoliage != 0 && VoxelBiomeTint.DEFAULT_FOLIAGE_TINT != liveFoliage) {
            helper.fail(String.format("默认叶 tint 对不上：写死 %06X，原版 %06X",
                    VoxelBiomeTint.DEFAULT_FOLIAGE_TINT, liveFoliage));
            return;
        }
        int grassRgb = VoxelBiomeTint.defaultRenderedGrass();
        int foliageRgb = VoxelBiomeTint.defaultRenderedFoliage();
        if (grassRgb != VoxelBiomeTint.shade(VoxelBiomeTint.GRASS_TEXTURE_AVG, VoxelBiomeTint.DEFAULT_GRASS_TINT)
                || grassRgb != 0x476D3E) {
            helper.fail(String.format("默认草渲染色对不上：%06X（期望 476D3E）", grassRgb));
            return;
        }
        if (foliageRgb != VoxelBiomeTint.shade(VoxelBiomeTint.FOLIAGE_TEXTURE_AVG, VoxelBiomeTint.DEFAULT_FOLIAGE_TINT)
                || foliageRgb != 0x29660E) {
            helper.fail(String.format("默认叶渲染色对不上：%06X（期望 29660E）", foliageRgb));
            return;
        }
        if (VoxelBiomeTint.shade(VoxelBiomeTint.GRASS_TEXTURE_AVG, VoxelBiomeTint.DEFAULT_GRASS_TINT) != grassRgb) {
            helper.fail("shade(草贴图均值, 默认 tint) 应等于默认草渲染色");
            return;
        }
        if (VoxelBiomeTint.resolveBase(TerrainPalette.GRASS, VoxelBiomeTint.DEFAULT_GRASS_TINT, VoxelBiomeTint.DEFAULT_FOLIAGE_TINT)
                != VoxelFarColors.terrain(TerrainPalette.GRASS)) {
            helper.fail("无贴图基色时群系分支不该改默认表基色");
            return;
        }
        try {
            int[] terrain = new int[TerrainPalette.COUNT];
            for (int i = 0; i < TerrainPalette.COUNT; i++) {
                terrain[i] = VoxelBaseColors.rgb(VoxelBaseColors.color(i));
            }
            VoxelFarColors.install(terrain, 0x3F76E4,
                    VoxelBiomeTint.GRASS_TEXTURE_AVG, VoxelBiomeTint.FOLIAGE_TEXTURE_AVG);
            int plains = VoxelBiomeTint.resolveBase(TerrainPalette.GRASS, 0x91BD59, VoxelBiomeTint.DEFAULT_FOLIAGE_TINT);
            int expectPlains = VoxelBiomeTint.shade(VoxelBiomeTint.GRASS_TEXTURE_AVG, 0x91BD59);
            if (plains != expectPlains || plains == VoxelBiomeTint.defaultRenderedGrass()) {
                helper.fail(String.format("plains 群系走乘法着色结果不对：%06X（期望 %06X）", plains, expectPlains));
                return;
            }
            int desert = VoxelBiomeTint.resolveBase(TerrainPalette.GRASS, 0xBFB755, VoxelBiomeTint.DEFAULT_FOLIAGE_TINT);
            if (desert == plains) {
                helper.fail("plains 与 desert 群系着色结果不应相同");
                return;
            }
            int forest = VoxelBiomeTint.resolveBase(TerrainPalette.FOREST, VoxelBiomeTint.DEFAULT_GRASS_TINT, 0x48B518);
            int expectForest = VoxelBiomeTint.shade(VoxelBiomeTint.FOLIAGE_TEXTURE_AVG, 0x48B518);
            if (forest != expectForest) {
                helper.fail(String.format("森林档应按叶 tint 着色：%06X（期望 %06X）", forest, expectForest));
                return;
            }
        } finally {
            VoxelFarColors.reset();
        }

        var level = helper.getLevel();
        if (!SandboxBiomeTints.canSample(level)) {
            helper.fail("GameTest 服务端主线程应可采群系 tint");
            return;
        }
        int size = 16;
        short[] tops = new short[size * size];
        byte[] colors = new byte[size * size];
        java.util.Arrays.fill(tops, (short) 70);
        SandboxHeightmap raw = new SandboxHeightmap(size, 64, tops, colors, null);
        SandboxBiomeTints.Sample sample = SandboxBiomeTints.sample(level, raw);
        if (sample == null) {
            helper.fail("服务端主线程采样返回 null");
            return;
        }
        int idx = sample.index()[0] & 0xFF;
        int expectGrass0 = level.getBiome(new BlockPos(0, 70, 0)).value().getGrassColor(0, 0) & 0xFFFFFF;
        int expectFoliage0 = level.getBiome(new BlockPos(0, 70, 0)).value().getFoliageColor() & 0xFFFFFF;
        if (sample.grass()[idx] != expectGrass0) {
            helper.fail(String.format("采样草 tint 对不上原版群系：%06X vs %06X",
                    sample.grass()[idx], expectGrass0));
            return;
        }
        if (sample.foliage()[idx] != expectFoliage0) {
            helper.fail(String.format("采样叶 tint 对不上原版群系：%06X vs %06X",
                    sample.foliage()[idx], expectFoliage0));
            return;
        }
        SandboxHeightmap tinted = raw.withBiomeTint(sample.index(), sample.grass(), sample.foliage());
        SandboxHeightmap round = SandboxHeightmap.decode(tinted.encode());
        if (!round.hasBiomeTint()) {
            helper.fail("高度图 v3 解码后丢了群系染色段");
            return;
        }
        int expectGrass34 = level.getBiome(new BlockPos(0, 70, 4)).value().getGrassColor(0, 4) & 0xFFFFFF;
        if (round.biomeGrassAt(3, 5) != expectGrass34) {
            helper.fail(String.format("v3 往返后 (3,5) 草 tint 对不上：%06X vs %06X",
                    round.biomeGrassAt(3, 5), expectGrass34));
            return;
        }
        if (round.biomeGrassAt(0, 0) != expectGrass0) {
            helper.fail("v3 往返后 (0,0) 草 tint 对不上");
            return;
        }
        helper.succeed();
    }
}
