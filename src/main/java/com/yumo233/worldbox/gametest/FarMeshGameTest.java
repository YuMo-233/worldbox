package com.yumo233.worldbox.gametest;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;

import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.far.FarGeometry;
import com.yumo233.worldbox.far.FarTerrainMap;
import com.yumo233.worldbox.far.FarTerrainRasterizer;
import com.yumo233.worldbox.far.OceanPlane;
import com.yumo233.worldbox.far.SandboxHeightmapFactory;
import com.yumo233.worldbox.far.VoxelBaseColors;
import com.yumo233.worldbox.far.VoxelFarColors;
import com.yumo233.worldbox.far.VoxelTerrainMap;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sandbox.SandboxHeightmap;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sandbox.TerrainPalette;

/**
 * 远景地形网格的自动门禁（G11–G16，编号见 GATES.md）。
 *
 * <p>三件事各自独立验证：</p>
 * <ol>
 *   <li><b>高度图跟真方块是同一块地</b>（G11）：高度图某一格的 {@code surfaceY} 必须等于维度里
 *       那一列最高固体方块的上方一格。这是整个观感的地基 —— 网格和真方块错位，飞近时就会看到
 *       「假地形陷进地里」。</li>
 *   <li><b>体积 / 耗时在预算内</b>（G12）：1024×1024 的高度图压缩后要小于 1 MB、生成加打包小于 3 秒。</li>
 *   <li><b>画出来有东西</b>（G13/G14/G15）：离线光栅器把同一份顶点数组渲成 PNG 存
 *       {@code docs/debug_shots/}，并断言高空图里认得出 ≥4 个颜色族；G16 断言反复进出渲染距离
 *       不会重建网格。</li>
 * </ol>
 *
 * <p>真机截图（游戏里飞近飞远的那两张）不能用自动门禁出：{@code docs/debug_md/common_debug.md} 里的
 * mcadb 截图通道还标着「施工中，尚未合入」。所以 G13/G14 的自动版是离线渲染，真机观感列在
 * GATES.md 的「人工」小节。</p>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class FarMeshGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-gametest");

    /** 高度图比对用的采样点（比例化坐标，任意边长都落在棋盘内部、避开最外一圈镶边）。 */
    private static final double[][] HEIGHT_SAMPLES = {
            {0.0625, 0.0625}, {0.375, 0.125}, {0.625, 0.3125}, {0.875, 0.1875},
            {0.125, 0.5}, {0.4375, 0.625}, {0.75, 0.4375}, {0.5625, 0.8125},
            {0.21875, 0.34375}, {0.53125, 0.96875 - 0.09375}, {0.8125, 0.71875}, {0.3125, 0.4375}
    };

    // ------------------------------------------------------------ G11: 网格高度 == 真方块

    @GameTest(template = "empty", timeoutTicks = 1800)
    public static void far_mesh_height_matches_terrain(GameTestHelper helper) {
        ServerLevel sandbox = sandboxLevel(helper);
        // 世界是跨用例共用的：前面的用例（造城/跳天）会把城市方块留在棋盘上，
        // 高度图只按地形噪声算，不清就会把别人的城墙当成地形对不上。
        CityBuilder.clearAll(sandbox.getServer());
        SandboxParams params = SandboxParams.get();

        long start = System.nanoTime();
        SandboxHeightmap map = SandboxHeightmapFactory.build(sandbox, params.size(), params.seaLevel());
        long generateMillis = (System.nanoTime() - start) / 1_000_000L;
        LOGGER.info("[worldbox-gametest] 高度图生成：{}×{}，耗时 {} ms", map.size(), map.size(), generateMillis);

        int checked = 0;
        int worstDiff = 0;
        StringBuilder detail = new StringBuilder();
        // 沙盘不强制加载区块：比对前先把每个采样点的区块顶上来泵到 FULL。
        // 不泵的话 getChunk 可能拿回一个还没 tick 完的区块，真方块读到的是半成品高度，
        // 和生成器算出来的高度图对不上（批次顺序一变就翻，见 Item 330）。
        for (double[] ratio : HEIGHT_SAMPLES) {
            int sx = (int) (params.size() * ratio[0]);
            int sz = (int) (params.size() * ratio[1]);
            if (!params.containsBlock(sx, sz) || params.isBorderBlock(sx, sz)) {
                continue;
            }
            GameTestSupport.preheatChunks(sandbox, sx, sz, 1);
        }
        for (double[] ratio : HEIGHT_SAMPLES) {
            int x = (int) (params.size() * ratio[0]);
            int z = (int) (params.size() * ratio[1]);
            // 避开最外一圈（那里是镶边的石砖，不是地形）
            if (!params.containsBlock(x, z) || params.isBorderBlock(x, z)) {
                continue;
            }
            int expected = map.surfaceY(x, z);
            int actual = realSurfaceY(sandbox, x, z);
            int diff = Math.abs(expected - actual);
            worstDiff = Math.max(worstDiff, diff);
            checked++;
            detail.append('(').append(x).append(',').append(z).append(") 高度图 ")
                    .append(expected).append(" 真方块 ").append(actual).append("； ");
            helper.assertTrue(diff <= 1,
                    "高度图和真方块对不上：格子 (" + x + "," + z + ") 高度图 " + expected
                            + "，维度里最高固体方块上方是 " + actual + "（差 " + diff + "）");
        }
        LOGGER.info("[worldbox-gametest] 高度图 vs 真方块比对 {} 个点，最大差 {} 格：{}", checked, worstDiff, detail);
        helper.assertTrue(checked >= 8, "只比对了 " + checked + " 个点，至少要 8 个");

        LOGGER.info("[worldbox-gametest] PASS {}", "far_mesh_height_matches_terrain");
        helper.succeed();
    }

    /**
     * 这一列最高固体方块的上方一格（等于站上去的 y），跳过空气、水、树叶、原木和草花这类可替换植被。
     *
     * <p>为什么不直接用 {@code Heightmap.Types.WORLD_SURFACE}：它返回「第一个空气」，树顶会把结果顶高；
     * {@code OCEAN_FLOOR} 又用 {@code blocksMotion}，树叶也算固体。两边都会让比对失真。</p>
     */
    private static int realSurfaceY(ServerLevel level, int x, int z) {
        LevelChunk chunk = level.getChunk(x >> 4, z >> 4);
        if (chunk == null) {
            return level.getMinBuildHeight();
        }
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int y = level.getMaxBuildHeight() - 1; y >= level.getMinBuildHeight(); y--) {
            pos.set(x, y, z);
            BlockState state = level.getBlockState(pos);
            if (state.isAir()) {
                continue;
            }
            if (!state.getFluidState().isEmpty()) {
                continue;
            }
            if (state.is(BlockTags.LEAVES) || state.is(BlockTags.LOGS)) {
                continue;
            }
            if (state.canBeReplaced()) {
                continue;
            }
            return y + 1;
        }
        return level.getMinBuildHeight();
    }

    // ------------------------------------------------------------ G12: 高度图打包体积与耗时

    @GameTest(template = "empty", timeoutTicks = 1800)
    public static void far_mesh_heightmap_packing(GameTestHelper helper) {
        ServerLevel sandbox = sandboxLevel(helper);
        DensityFunction density = sandbox.getChunkSource().randomState().router().finalDensity();
        int cellWidth = cellWidth(sandbox);

        // 工单固定 1024² 作为预算基准，跟配置里的边长无关。
        int budgetSize = 1024;
        long t0 = System.nanoTime();
        SandboxHeightmap map = SandboxHeightmapFactory.build(density, budgetSize, SandboxParams.SEA_LEVEL, cellWidth);
        long generateMillis = (System.nanoTime() - t0) / 1_000_000L;

        long t1 = System.nanoTime();
        byte[] packed = map.encode();
        long packMillis = (System.nanoTime() - t1) / 1_000_000L;
        long totalMillis = generateMillis + packMillis;

        int rawBytes = map.rawByteSize();
        LOGGER.info("[worldbox-gametest] 高度图打包 {}×{}（cellWidth {}）：原始 {} 字节 → 压缩 {} 字节（{}%），"
                        + "生成 {} ms + 打包 {} ms = {} ms",
                map.size(), map.size(), cellWidth, rawBytes, packed.length,
                String.format(Locale.ROOT, "%.1f", 100.0 * packed.length / rawBytes),
                generateMillis, packMillis, totalMillis);

        helper.assertTrue(packed.length < 1024 * 1024,
                "压缩后 " + packed.length + " 字节，超过 1 MB 预算");
        helper.assertTrue(totalMillis < 3000,
                "生成加打包用了 " + totalMillis + " ms，超过 3 秒预算");

        // 解包回来逐格对一遍，确认压缩是有损无损一致的（不是压完就丢了精度）。
        SandboxHeightmap decoded = SandboxHeightmap.decode(packed);
        helper.assertTrue(decoded.size() == map.size(), "解包后边长不一致：" + decoded.size());
        int mismatches = 0;
        for (int i = 0; i < 16; i++) {
            int x = (i * 67) % map.size();
            int z = (i * 131) % map.size();
            if (decoded.topSolidAt(x, z) != map.topSolidAt(x, z) || decoded.colorAt(x, z) != map.colorAt(x, z)) {
                mismatches++;
            }
        }
        helper.assertTrue(mismatches == 0, "解包后 " + mismatches + " 个抽样格子对不上");
        LOGGER.info("[worldbox-gametest] 高度图解包校验：16 个抽样格子全一致");

        LOGGER.info("[worldbox-gametest] PASS {}", "far_mesh_heightmap_packing");
        helper.succeed();
    }

    // ------------------------------------------------------------ G13/G14/G15: 出图 + 颜色族

    @GameTest(template = "empty", timeoutTicks = 2400)
    public static void far_mesh_shots_and_colors(GameTestHelper helper) {
        ServerLevel sandbox = sandboxLevel(helper);
        SandboxParams params = SandboxParams.get();
        int size = params.size();
        float center = size / 2.0f;

        SandboxHeightmap heightmap = SandboxHeightmapFactory.build(sandbox, size, params.seaLevel());
        FarTerrainMap terrain = FarTerrainMap.build(heightmap);
        LOGGER.info("[worldbox-gametest] 远景网格：V={}，{} 块区域，{} 四边形（平顶 {} / 侧壁 {} / 水面 {}），"
                        + "{} 顶点，{} 索引，建网格 {} ms，占用 {} MB",
                terrain.lod(), terrain.regionCount(), terrain.quadCount(), terrain.topQuads(), terrain.wallQuads(),
                terrain.waterQuads(), terrain.vertexCount(), terrain.indexCount(),
                terrain.buildNanos() / 1_000_000L, terrain.estimatedBytes() / 1048576L);

        // 每格一张平顶：平顶数必须正好等于采样格总数（G26）。
        helper.assertTrue(terrain.topQuads() == terrain.cellCount(),
                "平顶 " + terrain.topQuads() + " 个，采样格 " + terrain.cellCount() + " 个，应该一一对应");
        helper.assertTrue(terrain.solid().quadCount() > 0, "浮空岛的岩壁 / 底锥没生成");
        // 盘外是海（G36）：回字形四条边共四个四边形，中间把棋盘挖掉；高度统一比 seaLevel 低半格，颜色统一用原版水色
        FarGeometry ocean = terrain.ocean();
        helper.assertTrue(ocean.quadCount() == 4, "盘外海面应该是回字形的 4 个四边形，实际 " + ocean.quadCount());
        float oceanY = OceanPlane.height(terrain.seaLevel());
        for (int i = 0; i < ocean.vertexCount(); i++) {
            float y = ocean.positions[i * 3 + 1];
            helper.assertTrue(Math.abs(y - oceanY) < 1.0e-4f,
                    "海面第 " + i + " 个顶点 y=" + y + "，应该全是 " + oceanY + "（= seaLevel - 0.5）");
            helper.assertTrue(ocean.colors[i] == VoxelBaseColors.WATER,
                    "海面第 " + i + " 个顶点颜色不是原版水色");
        }
        helper.assertTrue(ocean.hasCells(), "海面没带格心 / 伪随机属性，着色器读不到");
        for (float hash : ocean.cellHashes) {
            helper.assertTrue(hash < 0.0f, "海面的伪随机值应该是负数（永不啃、永不下压）");
        }
        helper.assertTrue(Math.abs(VoxelTerrainMap.WATER_DROP - 0.125f) < 1.0e-6f,
                "棋盘内湖面应该比 seaLevel 低 0.125 格，实际 " + VoxelTerrainMap.WATER_DROP);
        helper.assertTrue(terrain.waterQuads() > 0, "棋盘内的湖面没生成");
        helper.assertTrue(VoxelTerrainMap.WATER_COLOR == VoxelBaseColors.WATER, "湖面和海面颜色不一致");
        helper.assertTrue(terrain.vertexCount() <= 1_000_000,
                "顶点 " + terrain.vertexCount() + " 个，超过 100 万预算");

        Path shots = shotsDir();
        int[] top;
        try {
            // G13：整块棋盘 + 棋盘外纯黑虚空（正交俯视，y=400）
            top = FarTerrainRasterizer.render(terrain,
                    FarTerrainRasterizer.View.orthographic(center, 400f, center, center, 0f, center, size * 0.53f),
                    1024, 1024);
            Path topFile = shots.resolve("far_mesh_high_ortho_y400.png");
            FarTerrainRasterizer.writePng(top, 1024, 1024, topFile);

            // G13 的另一半：从岛下仰视才看得到侧壁和锥形底（俯视永远看不到外侧壁）
            int[] underside = FarTerrainRasterizer.render(terrain,
                    FarTerrainRasterizer.View.perspective(center, -60f, center + size * 1.05f, center, 25f, center, 50f),
                    1280, 720);
            Path undersideFile = shots.resolve("far_mesh_underside.png");
            FarTerrainRasterizer.writePng(underside, 1280, 720, undersideFile);

            // 斜视全景：整块岛漂在黑虚空里
            int[] oblique = FarTerrainRasterizer.render(terrain,
                    FarTerrainRasterizer.View.perspective(center, 400f, center + size * 1.45f, center, 30f, center, 55f),
                    1280, 720);
            Path obliqueFile = shots.resolve("far_mesh_oblique_y400.png");
            FarTerrainRasterizer.writePng(oblique, 1280, 720, obliqueFile);

            // G14：同一个机位从 y=400 一路降下来，网格得始终连续、脚下不成空洞
            for (int eyeY : new int[] { 400, 180, 110, 90 }) {
                int[] frame = FarTerrainRasterizer.render(terrain,
                        FarTerrainRasterizer.View.perspective(center, eyeY, center + 300f, center, 70f, center, 70f),
                        960, 540);
                Path file = shots.resolve("far_mesh_descent_y" + eyeY + ".png");
                FarTerrainRasterizer.writePng(frame, 960, 540, file);
            }
            LOGGER.info("[worldbox-gametest] 截图写到 {}", shots.toAbsolutePath());
        } catch (IOException e) {
            helper.fail("写截图失败：" + e);
            return;
        }

        // G15：高空图里认得出 ≥4 个颜色族。
        // 取色规则出处：far/VoxelBaseColors.java（原版地图取色：海床 / 沙 / 草 / 森林 / 岩石 / 雪）加水面色，
        // 顶点色都乘过一个 0.62~1.61 的光照标量，
        // 所以按颜色方向（归一化后比余弦）认族，不按精确 RGB 认。
        Map<String, Integer> families = FarTerrainRasterizer.countColorFamilies(top, 0.001);
        LOGGER.info("[worldbox-gametest] 高空图颜色族（占比 ≥0.1%）：{}", families);
        helper.assertTrue(families.size() >= 4,
                "高空图只认得出 " + families.size() + " 个颜色族（" + families + "），至少要 4 个");

        int black = 0;
        for (int pixel : top) {
            if ((pixel & 0x00FFFFFF) == 0) {
                black++;
            }
        }
        double blackRatio = (double) black / (double) top.length;
        LOGGER.info("[worldbox-gametest] 高空图里纯黑像素（盘外已经改成海，不该再有大片黑）占 {}%",
                String.format(Locale.ROOT, "%.1f", blackRatio * 100.0));
        helper.assertTrue(blackRatio <= 0.02,
                "盘外该是海，还有 " + String.format(Locale.ROOT, "%.1f", blackRatio * 100.0) + "% 的纯黑像素");
        helper.assertTrue(families.containsKey("WATER"), "高空图里看不到海面（没有 WATER 颜色族）：" + families);

        LOGGER.info("[worldbox-gametest] PASS {}", "far_mesh_shots_and_colors");
        helper.succeed();
    }

    // ------------------------------------------------------------ G16: 剔除不重建网格

    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void far_mesh_build_count_stable(GameTestHelper helper) {
        ServerLevel sandbox = sandboxLevel(helper);
        SandboxParams params = SandboxParams.get();
        SandboxHeightmap heightmap = SandboxHeightmapFactory.build(sandbox, params.size(), params.seaLevel());

        FarTerrainMap.resetBuildCount();
        FarTerrainMap terrain = FarTerrainMap.build(heightmap);
        int quads = terrain.quadCount();
        int verts = terrain.vertexCount();
        helper.assertTrue(FarTerrainMap.buildCount() == 1, "建了 " + FarTerrainMap.buildCount() + " 次网格，应该是 1 次");

        // 模拟「飞出去（区块卸载）→ 飞回来」五十个来回：每帧只该换索引，不该重建顶点。
        int dirtyRounds = 0;
        int dirtyRegions = 0;
        for (int round = 0; round < 50; round++) {
            final int step = round;
            int[] changed = terrain.updateVisibility(chunkId -> (chunkId + step) % 5 != 0);
            if (changed.length > 0) {
                dirtyRounds++;
                dirtyRegions += changed.length;
            }
        }
        // 全部可见再来一次，收尾。
        int[] allVisible = terrain.updateVisibility(chunkId -> true);

        LOGGER.info("[worldbox-gametest] 剔除演练 50 轮：{} 轮有变化（共 {} 块区域换索引，最后一次全可见变脏 {} 块），"
                        + "网格构建次数 {}，四边形 {}，顶点 {}",
                dirtyRounds, dirtyRegions, allVisible.length, FarTerrainMap.buildCount(), terrain.quadCount(), terrain.vertexCount());

        helper.assertTrue(dirtyRounds > 0, "剔除一轮都没生效，区块可见性谓词没接上？");
        helper.assertTrue(FarTerrainMap.buildCount() == 1,
                "反复进出渲染距离重建了 " + FarTerrainMap.buildCount() + " 次网格，应该只有 1 次");
        helper.assertTrue(terrain.quadCount() == quads && terrain.vertexCount() == verts,
                "剔除过程中网格顶点变了（四边形 " + terrain.quadCount() + " / 顶点 " + terrain.vertexCount() + "）");

        LOGGER.info("[worldbox-gametest] PASS {}", "far_mesh_build_count_stable");
        helper.succeed();
    }

    // ------------------------------------------------------------ G37: 颜色跟着运行时活动调色板走

    /**
     * 远景网格的顶点色、以及俯视图的颜色族识别，都必须读 {@link VoxelFarColors} 这份运行时活动调色板，
     * 不能写死 {@link VoxelBaseColors} 的默认值 —— 客户端会把调色板换成方块贴图平均色（Item 291）。
     *
     * <p>做法：先换成一组和默认色板差得很远的颜色再建网格、再出俯视图。俯视图的族识别器也读同一份
     * 活动调色板，两边一旦不同源（例如网格还写死默认色），族就对不上、命中率会塌到接近 0。</p>
     */
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void far_colors_follow_runtime_palette(GameTestHelper helper) {
        ServerLevel sandbox = sandboxLevel(helper);
        SandboxParams params = SandboxParams.get();
        int size = params.size();
        // 六个互相远离、也都远离背景色的方向（0xRRGGBB，和 VoxelBaseColors.rgb 同格式）。
        int[] custom = {0x1010E0, 0xE02010, 0x10E010, 0xF0F010, 0x10E0E0, 0xE010E0};
        int customWater = 0x6070FF;
        try {
            VoxelFarColors.install(custom, customWater);
            SandboxHeightmap heightmap = SandboxHeightmapFactory.build(sandbox, size, params.seaLevel());
            FarTerrainMap terrain = FarTerrainMap.build(heightmap);
            int center = size / 2;
            int[] top = FarTerrainRasterizer.render(terrain,
                    FarTerrainRasterizer.View.orthographic(center, 400f, center, center, 0f, center, size * 0.53f),
                    512, 512);
            Map<String, Integer> families = FarTerrainRasterizer.countColorFamilies(top, 0.001);
            LOGGER.info("[worldbox-gametest] 自定义色板下的俯视图颜色族：{}", families);

            int considered = 0;
            for (int pixel : top) {
                if (pixel != FarTerrainRasterizer.BACKGROUND && (pixel & 0x00FFFFFF) != 0) {
                    considered++;
                }
            }
            int matched = families.values().stream().mapToInt(Integer::intValue).sum();
            double matchedRatio = considered == 0 ? 0.0 : (double) matched / (double) considered;
            LOGGER.info("[worldbox-gametest] 自定义色板命中率：{} / {} = {}（族 {} 个）",
                    matched, considered, String.format(Locale.ROOT, "%.4f", matchedRatio), families.size());

            helper.assertTrue(considered > 0, "俯视图里没有地形像素");
            helper.assertTrue(families.size() >= 4,
                    "自定义色板下俯视图只认得出 " + families.size() + " 个颜色族（" + families + "），至少要 4 个");
            helper.assertTrue(matchedRatio >= 0.90,
                    "自定义色板下俯视图命中率只有 " + String.format(Locale.ROOT, "%.4f", matchedRatio)
                            + "，说明网格顶点色没跟着活动调色板走（" + families + "）");
            helper.assertTrue(families.containsKey("WATER"), "自定义色板下俯视图里看不到海面（没有 WATER 颜色族）：" + families);
        } finally {
            VoxelFarColors.reset();
        }
        // reset 后默认色板必须原样回来，别把测试的临时色漏到别的用例。
        helper.assertTrue(VoxelFarColors.terrain(TerrainPalette.GRASS) == VoxelBaseColors.rgb(VoxelBaseColors.GRASS),
                "VoxelFarColors.reset() 后草色没回到默认色板");

        LOGGER.info("[worldbox-gametest] PASS {}", "far_colors_follow_runtime_palette");
        helper.succeed();
    }

    // ------------------------------------------------------------ 小工具

    private static int cellWidth(ServerLevel sandbox) {
        if (sandbox.getChunkSource().getGenerator() instanceof NoiseBasedChunkGenerator generator) {
            return generator.generatorSettings().value().noiseSettings().getCellWidth();
        }
        return 4;
    }

    /** 截图目录：默认仓库里的 {@code docs/debug_shots/}（已 gitignore），可用 -Dworldbox.shots.dir 覆盖。 */
    private static Path shotsDir() {
        String override = System.getProperty("worldbox.shots.dir");
        if (override != null && !override.isBlank()) {
            return Path.of(override);
        }
        // runGameTestServer 的工作目录是 <项目>/run
        if (Files.isDirectory(Path.of("docs"))) {
            return Path.of("docs", "debug_shots");
        }
        return Path.of("..", "docs", "debug_shots");
    }

    private static ServerLevel sandboxLevel(GameTestHelper helper) {
        ServerLevel level = SandboxLevelFixture.get(helper.getLevel().getServer());
        if (level == null) {
            throw new IllegalStateException("沙盘维度 " + SandboxDimension.ID + " 没注册出来");
        }
        return level;
    }
}
