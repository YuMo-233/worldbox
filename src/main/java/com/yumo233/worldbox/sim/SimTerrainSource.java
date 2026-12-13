package com.yumo233.worldbox.sim;

import com.yumo233.worldbox.sandbox.SandboxHeightmap;

/**
 * 建高度图的端口（ADR 0027 第 2 节）。
 *
 * <p>模拟核心建地形时需要一张高度图，现在直接调用
 * {@code far.SandboxHeightmapFactory.build(...)}。按 ADR，sim 不再直接 import
 * {@code SandboxHeightmapFactory}，改为定义本端口，由 far 实现。</p>
 *
 * <p>方法对齐现有 {@code SandboxHeightmapFactory.build(level, size, seaLevel)} 的尺寸 / 海平面
 * 两个参数：{@code ServerLevel} 由实现方持有，端口本身不接 {@code net.minecraft} 类型。</p>
 */
public interface SimTerrainSource {

    /**
     * 算一张 {@code size × size} 的高度图。
     *
     * @param size     棋盘边长（方块）
     * @param seaLevel 海平面高度
     * @return 生成好的高度图
     */
    SandboxHeightmap buildHeightmap(int size, int seaLevel);
}
