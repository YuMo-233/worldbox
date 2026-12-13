package com.yumo233.worldbox.far;

import com.yumo233.worldbox.sandbox.SandboxHeightmap;
import com.yumo233.worldbox.sim.SimHeightmap;
import com.yumo233.worldbox.sim.SimTerrainSource;

import net.minecraft.server.level.ServerLevel;

/**
 * {@link SimTerrainSource} 的 far 侧实现（ADR 0027 第 2 节 far 行）。
 *
 * <p>模拟核心建地形要一张高度图，原先直接 import {@link SandboxHeightmapFactory}。按 ADR 改成
 * 依赖掉头：sim 只声明端口与只读投影 {@link SimHeightmap}，由本类把
 * {@code SandboxHeightmapFactory.build(level, size, seaLevel)} 的产物包一层交回去。</p>
 *
 * <p>端口签名不接 {@code net.minecraft} 类型，所以 {@link ServerLevel} 由本类持有——
 * 一份实例对应一个世界，跟 {@code SandboxHeightmapFactory.build} 的取图口径一致。</p>
 */
public final class HeightmapTerrainSource implements SimTerrainSource {

    private final ServerLevel level;

    public HeightmapTerrainSource(ServerLevel level) {
        this.level = level;
    }

    @Override
    public SimHeightmap buildHeightmap(int size, int seaLevel) {
        return new HeightmapView(SandboxHeightmapFactory.build(this.level, size, seaLevel));
    }

    /**
     * 把 {@link SandboxHeightmap} 包成 sim 的只读投影。
     *
     * <p>只做转发，不加任何语义：{@link SandboxHeightmap} 是最终类、带编解码与压缩，
     * sim 那边只需要读的八个口。</p>
     */
    static final class HeightmapView implements SimHeightmap {

        private final SandboxHeightmap map;

        HeightmapView(SandboxHeightmap map) {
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
        public int overrideAt(int x, int z) {
            return this.map.overrideAt(x, z);
        }

        @Override
        public boolean hasSurfaceOverride() {
            return this.map.hasSurfaceOverride();
        }
    }
}
