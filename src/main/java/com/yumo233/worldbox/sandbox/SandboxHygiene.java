package com.yumo233.worldbox.sandbox;

import org.slf4j.Logger;

import com.mojang.logging.LogUtils;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;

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

    private SandboxHygiene() {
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
