package com.yumo233.worldbox.sandbox;

import org.slf4j.Logger;

import com.mojang.logging.LogUtils;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.status.ChunkStatus;

import com.yumo233.worldbox.worldgen.SandboxChunkGenerator;

import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * 沙盘边界卫生：把棋盘外一圈漏出来的流体/方块清回空气。
 *
 * <p><b>为什么要它</b>：{@code CityBuilder} 只往棋盘内写方块（规划层越界 0 格），但贴边的城市
 * 施工会扰动棋盘边缘的海水/岩浆 —— 流体顺着边缝流到棋盘外（x=-1 / z=-1 那一圈）。这不是城市
 * 「写出去」的（越界确实是 0），而是自然流体被施工惊动后的溢流。M3 的 {@code city_border}
 * 门禁只扫「棋盘外有没有方块」，所以这种溢流会让门禁红。</p>
 *
 * <p>这里不动 M1–M5 的代码与断言：开局/投部落铺完城后扫一遍贴边 4 格，把非空气方块清回空气。
 * 没加载的区块本来就是虚空（{@code SandboxChunkGenerator} 对棋盘外不生成），不碰。</p>
 */
public final class SandboxHygiene {

    private static final Logger LOGGER = LogUtils.getLogger();

    /** 贴边清多远（棋盘外 4 格，足够接住所有溢流）。 */
    public static final int OUTSIDE_BAND = 4;

    /** 周期清扫每 tick 推进的列数：整个外圈分很多 tick 扫完，不占满一帧。 */
    public static final int COLUMNS_PER_TICK = 64;

    /** 单 tick 最多清掉的方块数（超量保护：整片外泄也不会一帧清爆）。 */
    public static final int MAX_CLEARS_PER_TICK = 256;

    /** 周期清扫游标：指向外圈列序号，扫完一轮从头再来。 */
    private static int cursor;
    private static MinecraftServer boundServer;
    private static long totalCleared;

    private SandboxHygiene() {
    }

    /**
     * 周期外泄清理（Item 434）：TNT 乱炸或施工扰动后，棋盘外漏出的岩浆/水不能一直攒着。
     * 每 tick 只推进一小段（{@link #COLUMNS_PER_TICK} 列、最多清 {@link #MAX_CLEARS_PER_TICK} 格），
     * 一轮扫完整个外圈后从头再来 —— 既有周期性兜底，也有超量时的性能下限保护。
     */
    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        if (boundServer != server) {
            boundServer = server;
            cursor = 0;
        }
        ServerLevel sandbox = server.getLevel(SandboxDimension.KEY);
        if (sandbox == null) {
            return;
        }
        sweepStep(sandbox);
    }

    /** 扫一小段外圈列（测试/调试也可直接调它推进一轮）。 */
    private static void sweepStep(ServerLevel sandbox) {
        int size = SandboxParams.get().size();
        int total = bandColumnCount(size);
        if (total <= 0) {
            return;
        }
        int columns = 0;
        int cleared = 0;
        while (columns < COLUMNS_PER_TICK && cleared < MAX_CLEARS_PER_TICK) {
            if (cursor >= total) {
                cursor = 0;
            }
            int[] column = bandColumn(size, cursor);
            cursor++;
            columns++;
            cleared += clearColumn(sandbox, column[0], column[1], MAX_CLEARS_PER_TICK - cleared);
        }
        totalCleared += cleared;
    }

    /** 外圈一共有多少列（棋盘外 {@link #OUTSIDE_BAND} 格宽的一圈）。 */
    static int bandColumnCount(int size) {
        int b = OUTSIDE_BAND;
        return 4 * b * size + 4 * b * b;
    }

    /**
     * 第 {@code index} 列在外圈的哪个坐标：先上下两条横带（各 b 行、宽 size+2b），
     * 再左右两条竖带（中间 size 行、每行 2b 列）。
     */
    static int[] bandColumn(int size, int index) {
        int b = OUTSIDE_BAND;
        int span = size + 2 * b;
        int horizontal = 2 * b * span;
        if (index < horizontal) {
            int row = index / span;
            int col = index % span;
            int z = row < b ? row - b : size + (row - b);
            return new int[] { col - b, z };
        }
        int k = index - horizontal;
        int perRow = 2 * b;
        int z = k / perRow;
        int rem = k % perRow;
        int x = rem < b ? rem - b : size + (rem - b);
        return new int[] { x, z };
    }

    /**
     * 这一格是不是棋盘外海洋环带本身的合法地形（水面以下的原版水 + 最底一层基岩）。
     *
     * <p>郁酱 2026-12-25 拍板「B 改底线规矩，外海变真水方块」之后，棋盘外那一圈不是虚空而是真海，
     * 清扫必须留着它，只清漏出来的杂块（岩浆、被施工/爆炸推出去的实体方块、水面之上的溢流）。</p>
     */
    private static boolean isRingOceanTerrain(net.minecraft.world.level.block.state.BlockState state,
                                              int x, int y, int z) {
        if (y >= SandboxParams.SEA_LEVEL) {
            return false;
        }
        if (!SandboxChunkGenerator.inOceanBand(x, z)) {
            return false;
        }
        return state.is(net.minecraft.world.level.block.Blocks.WATER)
                || state.is(net.minecraft.world.level.block.Blocks.BEDROCK);
    }

    /** 清一列（最多 {@code max} 格）；没加载的区块不碰，空 section 直接跳过。 */
    private static int clearColumn(ServerLevel level, int x, int z, int max) {
        if (max <= 0) {
            return 0;
        }
        ChunkAccess chunk = level.getChunk(x >> 4, z >> 4, ChunkStatus.FULL, false);
        if (chunk == null) {
            return 0;
        }
        int minY = level.getMinBuildHeight();
        int maxY = level.getMaxBuildHeight();
        LevelChunkSection[] sections = chunk.getSections();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int cleared = 0;
        for (int i = 0; i < sections.length && cleared < max; i++) {
            LevelChunkSection section = sections[i];
            if (section == null || section.hasOnlyAir()) {
                continue;
            }
            int baseY = minY + (i << 4);
            for (int dy = 0; dy < 16 && cleared < max; dy++) {
                int y = baseY + dy;
                if (y < minY || y >= maxY) {
                    continue;
                }
                pos.set(x, y, z);
                if (isRingOceanTerrain(level.getBlockState(pos), x, y, z)) {
                    // 环带海水是地形本身，不是漏出来的东西（郁酱 2026-12-25 拍板：外海变真水方块）。
                    continue;
                }
                if (!level.getBlockState(pos).isAir()) {
                    level.setBlock(pos, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), 3);
                    cleared++;
                }
            }
        }
        return cleared;
    }

    /**
     * 清掉棋盘外一圈漏出来的方块，返回清掉的格子数。
     *
     * @return 清掉的方块数（0 表示本来干净）
     */
    public static int clearOutsideBand(MinecraftServer server) {
        ServerLevel sandbox = server.getLevel(SandboxDimension.KEY);
        if (sandbox == null) {
            return 0;
        }
        int size = SandboxParams.get().size();
        int minY = sandbox.getMinBuildHeight();
        int maxY = sandbox.getMaxBuildHeight();
        int cleared = 0;
        String firstSample = "";
        int from = -OUTSIDE_BAND;
        int to = size + OUTSIDE_BAND;
        for (int x = from; x < to; x++) {
            for (int z = from; z < to; z++) {
                // 棋盘内部一律不动，只清贴边外圈。
                if (x >= 0 && x < size && z >= 0 && z < size) {
                    continue;
                }
                // 没加载的区块本来就是虚空，别为了清它去加载。
                ChunkAccess chunk = sandbox.getChunk(x >> 4, z >> 4, ChunkStatus.FULL, false);
                if (chunk == null) {
                    continue;
                }
                for (int y = minY; y < maxY; y++) {
                    BlockPos pos = new BlockPos(x, y, z);
                    net.minecraft.world.level.block.state.BlockState state = sandbox.getBlockState(pos);
                    if (isRingOceanTerrain(state, x, y, z)) {
                        // 环带海水是地形本身，不是漏出来的东西（郁酱 2026-12-25 拍板：外海变真水方块）。
                        continue;
                    }
                    if (!state.isAir()) {
                        if (firstSample.isEmpty()) {
                            firstSample = "首个 (" + x + "," + y + "," + z + ")=" + state;
                        }
                        sandbox.setBlock(pos, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), 3);
                        cleared++;
                    }
                }
            }
        }
        if (cleared > 0) {
            LOGGER.info("[worldbox] 清掉棋盘外漏出的 {} 个方块（贴边 {} 格）{}", cleared, OUTSIDE_BAND, firstSample);
        }
        return cleared;
    }
}
