package com.yumo233.worldbox.far;

import com.yumo233.worldbox.sandbox.SandboxHeightmap;
import com.yumo233.worldbox.sim.SimHeightmap;
import com.yumo233.worldbox.sim.SimTerrainSource;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * {@link SimTerrainSource} 的 far 侧实现（ADR 0027 第 2 节 far 行）。
 *
 * <p>模拟核心建地形要一张高度图，原先直接 import {@link SandboxHeightmapFactory}。按 ADR 改成
 * 依赖掉头：sim 只声明端口与只读投影 {@link SimHeightmap}，由本类把
 * {@code SandboxHeightmapFactory.baseMap(level, size, seaLevel)} 的产物包一层交回去。</p>
 *
 * <p>端口签名不接 {@code net.minecraft} 类型，所以 {@link ServerLevel} 由本类持有——
 * 一份实例对应一个世界。</p>
 */
public final class HeightmapTerrainSource implements SimTerrainSource {

    private final ServerLevel level;

    public HeightmapTerrainSource(ServerLevel level) {
        this.level = level;
    }

    @Override
    public SimHeightmap buildHeightmap(int size, int seaLevel) {
        return new HeightmapView(this.level, SandboxHeightmapFactory.baseMap(this.level, size, seaLevel));
    }

    /** 转发基础地表数据，草场查询优先使用已载入区块的地表方块。 */
    static final class HeightmapView implements SimHeightmap {

        private final ServerLevel level;
        private final SandboxHeightmap map;

        HeightmapView(ServerLevel level, SandboxHeightmap map) {
            this.level = level;
            this.map = map;
        }

        @Override
        public int size() {
            return this.map.size();
        }

        @Override
        public int seaLevel() {
            return this.map.seaLevel();
        }

        @Override
        public int cellCount() {
            return this.map.cellCount();
        }

        @Override
        public int topSolidAt(int x, int z) {
            return this.map.topSolidAt(x, z);
        }

        @Override
        public int surfaceY(int x, int z) {
            return this.map.surfaceY(x, z);
        }

        @Override
        public int colorAt(int x, int z) {
            return this.map.colorAt(x, z);
        }

        @Override
        public boolean hasGrassSurface(int x, int z) {
            var chunk = this.level.getChunkSource().getChunkNow(x >> 4, z >> 4);
            if (chunk == null || chunk.getPersistedStatus() != ChunkStatus.FULL) {
                return SimHeightmap.super.hasGrassSurface(x, z);
            }
            int y = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
            return chunk.getBlockState(new BlockPos(x, y, z)).is(Blocks.GRASS_BLOCK);
        }

        @Override
        public int overrideAt(int x, int z) {
            return this.map.overrideAt(x, z);
        }

        @Override
        public boolean hasSurfaceOverride() {
            return this.map.hasSurfaceOverride();
        }
    }
}
