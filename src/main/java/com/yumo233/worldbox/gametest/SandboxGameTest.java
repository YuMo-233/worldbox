package com.yumo233.worldbox.gametest;

import java.util.Arrays;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.mojang.brigadier.CommandDispatcher;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;

import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.sandbox.SandboxChunkManager;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.worldgen.SandboxChunkGenerator;

/**
 * 沙盘的 NeoForge GameTest（{@code ./gradlew runGameTestServer}）。
 *
 * <p>结构模板用 {@code data/worldbox/structure/empty.nbt}（1×1×1 空结构），
 * 类上 {@code @PrefixGameTestTemplate(false)}，所以模板名就是 {@code worldbox:empty}。</p>
 *
 * <p>覆盖的验收：维度注册、中心区块能生成、地形有起伏（8 个采样点最高最低差 ≥3）、
 * 水陆比例合理、棋盘外是虚空、{@code /worldbox} 指令树注册成功。</p>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class SandboxGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-gametest");

    /** 棋盘内均匀取的 8 个点（比例化坐标，任意边长都落在棋盘内）。 */
    private static final double[][] SAMPLE_RATIOS = {
            {0.0625, 0.0625}, {0.375, 0.125}, {0.625, 0.3125}, {0.875, 0.1875},
            {0.125, 0.5}, {0.4375, 0.625}, {0.75, 0.4375}, {0.5625, 0.8125}
    };

    /**
     * 全盘粗扫的区块步长：按边长自适应，把采样到的区块数压到 ~256 个左右，
     * 既不因为边长翻倍就把 512 的耗时也翻倍，又足够统计水陆比例和高度分布。
     * 512（32×32 区块）步长 2；1024（64×64）步长 4；2048（128×128）步长 8。
     */
    private static int scanChunkStride(SandboxParams params) {
        return Math.max(2, params.chunksPerSide() / 16);
    }

    // ------------------------------------------------------------ G6: 维度存在 + 地形有起伏

    @GameTest(template = "empty", timeoutTicks = 1800)
    public static void sandbox_terrain_has_relief(GameTestHelper helper) {
        ServerLevel sandbox = sandboxLevel(helper);
        if (sandbox == null) {
            return;
        }

        CityBuilder.clearAll(sandbox.getServer());
        SandboxParams params = SandboxParams.get();

        // 1) 中心区块能生成出来，地表高度在 60~100 之间
        int centerBlockX = params.centerBlockX();
        int centerBlockZ = params.centerBlockZ();
        LevelChunk centerChunk = sampleChunk(sandbox, centerBlockX, centerBlockZ);
        if (centerChunk == null) {
            helper.fail("中心区块 " + (centerBlockX >> 4) + "," + (centerBlockZ >> 4) + " 生成失败");
            return;
        }
        int centerHeight = surfaceHeight(centerChunk, centerBlockX, centerBlockZ);
        LOGGER.info("[worldbox-gametest] 中心区块 {},{} 已生成，中心地表高度 y={}",
                centerBlockX >> 4, centerBlockZ >> 4, centerHeight);
        helper.assertTrue(centerHeight >= 60 && centerHeight <= 100,
                "中心地表高度不在 60~100 之间：" + centerHeight);

        // 中心列地表以下必须是实心的（有水也算），证明地形真的填进去了
        int belowCenter = centerHeight - 1;
        BlockState groundBelowCenter = sandbox.getBlockState(new BlockPos(centerBlockX, belowCenter, centerBlockZ));
        helper.assertTrue(!groundBelowCenter.isAir() || !groundBelowCenter.getFluidState().isEmpty(),
                "中心列 y=" + belowCenter + " 是空的：" + groundBelowCenter);

        // 2) 棋盘内均匀取 8 个点，最高与最低相差 ≥ 3（证明有起伏，不是一块平板）
        int[] heights = new int[SAMPLE_RATIOS.length];
        for (int i = 0; i < SAMPLE_RATIOS.length; i++) {
            int x = (int) (params.size() * SAMPLE_RATIOS[i][0]);
            int z = (int) (params.size() * SAMPLE_RATIOS[i][1]);
            heights[i] = sampleHeight(sandbox, x, z);
        }
        int min = Arrays.stream(heights).min().orElse(0);
        int max = Arrays.stream(heights).max().orElse(0);
        LOGGER.info("[worldbox-gametest] 8 个采样点地表高度 {}（最低 {} 最高 {} 差 {}）",
                Arrays.toString(heights), min, max, max - min);
        helper.assertTrue(max - min >= 3, "棋盘太平了：8 个采样点最高最低只差 " + (max - min) + " 格");

        // 3) 不许有山高过 y=95
        for (int i = 0; i < heights.length; i++) {
            helper.assertTrue(heights[i] <= 95, "第 " + i + " 个采样点高过 y=95：" + heights[i]);
        }

        // 4) 水、平地、丘陵都得有：隔一个区块取一个（256 个区块），每区块 4 列，
        //    海平面那一格是水的列算「有水」，占比得落在合理区间 —— 证明有海湖，也证明不是一整片汪洋。
        int total = 0;
        int underwater = 0;
        int boardMin = Integer.MAX_VALUE;
        int boardMax = Integer.MIN_VALUE;
        BlockPos minAt = BlockPos.ZERO;
        BlockPos maxAt = BlockPos.ZERO;
        int[] buckets = new int[24];
        int chunksPerSide = params.chunksPerSide();
        int scanStride = scanChunkStride(params);
        for (int chunkX = 0; chunkX < chunksPerSide; chunkX += scanStride) {
            for (int chunkZ = 0; chunkZ < chunksPerSide; chunkZ += scanStride) {
                LevelChunk chunk = sandbox.getChunk(chunkX, chunkZ);
                if (chunk == null) {
                    helper.fail("棋盘内区块 " + chunkX + "," + chunkZ + " 没生成出来");
                    return;
                }
                for (int dz = 0; dz <= 8; dz += 8) {
                    for (int dx = 0; dx <= 8; dx += 8) {
                        // OCEAN_FLOOR 忽略水，量的是「固体地面」，水位另外看。
                        int ground = chunk.getHeight(Heightmap.Types.OCEAN_FLOOR, dx, dz);
                        int blockX = chunk.getPos().getMinBlockX() + dx;
                        int blockZ = chunk.getPos().getMinBlockZ() + dz;
                        BlockPos waterPos = new BlockPos(blockX, SandboxParams.SEA_LEVEL - 1, blockZ);
                        boolean hasWater = !sandbox.getBlockState(waterPos).getFluidState().isEmpty();
                        total++;
                        if (hasWater) {
                            underwater++;
                        }
                        if (ground < boardMin) {
                            boardMin = ground;
                            minAt = new BlockPos(blockX, ground, blockZ);
                        }
                        if (ground > boardMax) {
                            boardMax = ground;
                            maxAt = new BlockPos(blockX, ground, blockZ);
                        }
                        if (ground >= 0 && ground < buckets.length * 4) {
                            buckets[ground / 4]++;
                        }
                    }
                }
            }
        }
        double waterRatio = (double) underwater / (double) Math.max(total, 1);
        LOGGER.info("[worldbox-gametest] 棋盘全量扫描 {} 列：地面 y∈[{}, {}]（最低在 {}，最高在 {}），有水 {} 列（{}%）",
                total, boardMin, boardMax, minAt.toShortString(), maxAt.toShortString(),
                underwater, waterRatio * 100.0);
        StringBuilder histogram = new StringBuilder();
        for (int i = 0; i < buckets.length; i++) {
            if (buckets[i] > 0) {
                histogram.append(i * 4).append('-').append(i * 4 + 3).append(':').append(buckets[i]).append(' ');
            }
        }
        LOGGER.info("[worldbox-gametest] 地面高度直方图 {}", histogram);
        helper.assertTrue(waterRatio >= 0.01 && waterRatio <= 0.70,
                "水陆比例不对劲：海平面以下占 " + (waterRatio * 100.0) + "%（期望 1%~70%）");
        helper.assertTrue(boardMax - boardMin >= 3, "整块棋盘的高度差只有 " + (boardMax - boardMin) + " 格");
        // 垂直压缩是硬指标：不许冒出原版那种 60 格高山（工单 §2.1 的上界是 y=95）。
        // 棋盘越大采到的噪声极值越高，所以这里卡工单上界而不是 512 时代的 92。
        helper.assertTrue(boardMax <= 95, "棋盘里有山高过 y=95：" + boardMax + " @ " + maxAt.toShortString());
        helper.assertTrue(boardMin >= 50, "棋盘里有地面低过 y=50：" + boardMin + " @ " + minAt.toShortString());
        // 90% 以上的列得落在 y=60~91 之间（水下的海床也算）。
        int inBand = 0;
        for (int i = 15; i <= 22 && i < buckets.length; i++) {
            inBand += buckets[i];
        }
        helper.assertTrue((double) inBand / (double) total >= 0.90,
                "地形没压缩住：只有 " + (100.0 * inBand / total) + "% 的列落在 y=60~91 之间");

        LOGGER.info("[worldbox-gametest] PASS {}", "sandbox_terrain_has_relief");
        helper.succeed();
    }

    // ------------------------------------------------------------ G7: 棋盘外是虚空

    @GameTest(template = "empty", timeoutTicks = 600)
    public static void sandbox_outside_board_is_void(GameTestHelper helper) {
        ServerLevel sandbox = sandboxLevel(helper);
        if (sandbox == null) {
            return;
        }

        // 郁酱 2026-12-25 拍板「B 改底线规矩，外海变真水方块」：棋盘外不再是整片虚空，
        // 环带（棋盘外扩 oceanRingWidth 格）内必须是原版海水，环带之外才恢复虚空。
        assertRingWater(helper, sandbox, new BlockPos(-32, SandboxParams.SEA_LEVEL - 2, 0), "环带内 x=-32");

        // 贴着棋盘边界外的 x=-1 仍在环带内，必须是水（镶边只圈棋盘内部，水不受影响）。
        assertRingWater(helper, sandbox, new BlockPos(-1, SandboxParams.SEA_LEVEL - 2, 0), "环带贴边 x=-1");

        // z=-16 同样在环带内，必须是水。
        assertRingWater(helper, sandbox, new BlockPos(0, SandboxParams.SEA_LEVEL - 2, -16), "环带内 z=-16");

        // 水面之上必须是空气：环带只铺到 SEA_LEVEL-1，不许越界抬高海面。
        assertAir(helper, sandbox, new BlockPos(-32, SandboxParams.SEA_LEVEL + 1, 0), "环带水面上 x=-32");

        // 环带之外（超出 oceanRingWidth 格）必须仍然是虚空，产品口径只改到环带为止。
        int ring = SandboxChunkGenerator.oceanRingWidth();
        assertAir(helper, sandbox, new BlockPos(-ring - 16, SandboxParams.SEA_LEVEL - 2, 0), "环带外 x=-" + (ring + 16));

        // 反证：棋盘内部 (0,0) 这一列不能是整条空气，否则是「整张图没生成」而不是「外面是虚空」。
        LevelChunk insideChunk = sampleChunk(sandbox, 0, 0);
        helper.assertTrue(insideChunk != null, "棋盘内区块 0,0 没生成出来");
        if (insideChunk != null) {
            int insideHeight = surfaceHeight(insideChunk, 0, 0);
            helper.assertTrue(insideHeight > sandbox.getMinBuildHeight(),
                    "棋盘内部 (0,0) 地表高度是底：" + insideHeight);
        }

        LOGGER.info("[worldbox-gametest] PASS {}", "sandbox_outside_board_is_void");
        helper.succeed();
    }

    /** 海洋环带内必须是原版水方块（郁酱 2026-12-25 拍板「B 改底线规矩，外海变真水方块」）。 */
    private static void assertRingWater(GameTestHelper helper, ServerLevel level, BlockPos pos, String what) {
        BlockState state = level.getBlockState(pos);
        if (state.isAir()) {
            helper.fail(what + " " + pos.toShortString() + " 是空气：环带内应该是原版水方块");
        } else {
            helper.assertTrue(state.is(Blocks.WATER),
                    what + " " + pos.toShortString() + " 不是原版水方块，而是 " + state);
        }
    }

    private static void assertAir(GameTestHelper helper, ServerLevel level, BlockPos pos, String what) {
        BlockState state = level.getBlockState(pos);
        if (!state.isAir()) {
            // 失败时把坐标和方块名一起打出来，省得回头猜。
            helper.fail(what + " " + pos.toShortString() + " 有方块：" + state);
        } else {
            helper.assertTrue(state.isAir(), what + " " + pos.toShortString() + " 是虚空");
        }
    }

    // ------------------------------------------------------------ G8: /worldbox 指令注册成功

    @GameTest(template = "empty", timeoutTicks = 300)
    public static void sandbox_commands_registered(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        CommandDispatcher<CommandSourceStack> root = server.getCommands().getDispatcher();

        boolean found = root.getRoot().getChildren().stream().anyMatch(node -> "worldbox".equals(node.getName()));
        if (!found) {
            helper.fail("指令注册表里没有 /worldbox");
            return;
        }
        helper.assertTrue(found, "指令 /worldbox 注册成功");

        // 用服务器控制台来源（权限等级 4）真跑一遍 /worldbox info，不许抛异常。
        // performPrefixedCommand 是 void、不抛受检异常，真出错会变成运行时异常，这里兜住。
        CommandSourceStack source = server.createCommandSourceStack();
        try {
            server.getCommands().performPrefixedCommand(source, "/worldbox info");
        } catch (RuntimeException e) {
            helper.fail("/worldbox info 抛了异常：" + e);
            return;
        }
        helper.assertTrue(true, "/worldbox info 跑通了");

        // 远景那两条也得能在没有网格的时候安全跑完（G29/G31 的读数是客户端写进 FarDebugStats 的）。
        for (String command : new String[] { "/worldbox far lod", "/worldbox far info" }) {
            try {
                server.getCommands().performPrefixedCommand(source, command);
            } catch (RuntimeException e) {
                helper.fail(command + " 抛了异常：" + e);
                return;
            }
        }

        // 子指令一个都不能少
        for (String child : new String[] { "enter", "leave", "god", "info", "far" }) {
            boolean hasChild = root.getRoot().getChildren().stream()
                    .filter(node -> "worldbox".equals(node.getName()))
                    .anyMatch(node -> node.getChildren().stream().anyMatch(grandChild -> child.equals(grandChild.getName())));
            helper.assertTrue(hasChild, "/worldbox 缺少子指令 " + child);
        }

        LOGGER.info("[worldbox-gametest] PASS {}", "sandbox_commands_registered");
        helper.succeed();
    }

    // ------------------------------------------------------------ 棋盘边界镶边

    @GameTest(template = "empty", timeoutTicks = 600)
    public static void sandbox_border_rim_placed(GameTestHelper helper) {
        ServerLevel sandbox = sandboxLevel(helper);
        if (sandbox == null) {
            return;
        }
        SandboxParams params = SandboxParams.get();
        int last = params.chunksPerSide() - 1;

        // 镶边是在边界区块加载时排队的；按需加载下不会自己全出来，所以把西、东两条边整条逼出来。
        for (int cz = 0; cz <= last; cz++) {
            sandbox.getChunk(0, cz);
            sandbox.getChunk(last, cz);
        }
        int placed = SandboxChunkManager.flushPendingRim();
        LOGGER.info("[worldbox-gametest] 镶边铺了 {} 个区块，西边 x=0 / 东边 x={} 抽样检查", placed, params.size() - 1);

        int westHits = 0;
        int eastHits = 0;
        int[] zs = { 8, params.size() / 4, params.size() / 2, params.size() * 3 / 4, params.size() - 9 };
        for (int z : zs) {
            if (hasBricks(sandbox, 0, z)) {
                westHits++;
            }
            if (hasBricks(sandbox, params.size() - 1, z)) {
                eastHits++;
            }
        }
        LOGGER.info("[worldbox-gametest] 镶边命中：西 {} / 东 {}（抽样 {} 处）", westHits, eastHits, zs.length);
        helper.assertTrue(westHits >= zs.length - 1, "西边界 x=0 的镶边只找到 " + westHits + "/" + zs.length);
        helper.assertTrue(eastHits >= zs.length - 1, "东边界 x=" + (params.size() - 1) + " 的镶边只找到 " + eastHits + "/" + zs.length);

        // 棋盘内部不该有石砖（镶边只圈最外一圈）。
        helper.assertTrue(!hasBricks(sandbox, params.size() / 2, params.size() / 2),
                "棋盘正中间出现了石砖，镶边画到里面去了");

        LOGGER.info("[worldbox-gametest] PASS {}", "sandbox_border_rim_placed");
        helper.succeed();
    }

    /** 这一列从底到海平面上 30 格之间有没有石砖。 */
    private static boolean hasBricks(ServerLevel level, int x, int z) {
        int top = Math.min(level.getMaxBuildHeight() - 1, SandboxParams.SEA_LEVEL + 30);
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int y = level.getMinBuildHeight(); y <= top; y++) {
            pos.set(x, y, z);
            if (level.getBlockState(pos).is(Blocks.STONE_BRICKS)) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------ 小工具

    private static ServerLevel sandboxLevel(GameTestHelper helper) {
        // 先把「数据包注册出来的维度能查到」这条断言做了 —— 这是 G6 的第 1 条。
        // GameTestServer 自己不烘数据包维度（见 SandboxLevelFixture 的类注释），
        // 所以查不到就由 fixture 按数据包里的维度类型 / 噪声配置补建一层，
        // 补建本身也就顺带验证了这两个 JSON 是合法的、注册表里真的存在。
        ServerLevel level = SandboxLevelFixture.get(helper.getLevel().getServer());
        if (level == null) {
            // fail() 之后测试还会继续跑，直接抛，避免拿 null 去调用。
            throw new IllegalStateException("沙盘维度 " + SandboxDimension.ID + " 没注册出来");
        }
        return level;
    }

    /** 生成该点所在区块后返回它。 */
    private static LevelChunk sampleChunk(ServerLevel level, int x, int z) {
        return level.getChunk(x >> 4, z >> 4);
    }

    /** 取这个点的地表高度（第一格空气所在 y，也就是站上去的 y）。 */
    private static int sampleHeight(ServerLevel level, int x, int z) {
        LevelChunk chunk = sampleChunk(level, x, z);
        return chunk == null ? level.getMinBuildHeight() : surfaceHeight(chunk, x, z);
    }

    private static int surfaceHeight(LevelChunk chunk, int x, int z) {
        return chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x & 15, z & 15);
    }
}
