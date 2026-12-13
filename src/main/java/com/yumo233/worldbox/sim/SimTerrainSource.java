package com.yumo233.worldbox.sim;

/**
 * 建高度图的端口（ADR 0027 第 2 节）。
 *
 * <p>模拟核心建地形时需要一张高度图，原先直接调用
 * {@code far.SandboxHeightmapFactory.build(...)}。按 ADR，sim 不再直接 import
 * {@code SandboxHeightmapFactory} / {@code SandboxHeightmap}，改为定义本端口，由 far 实现。</p>
 *
 * <p>返回 sim 自己的只读类型 {@link SimHeightmap}：端口签名不引用外部包的类，
 * 依赖方向才算真的掉头。实现方在阶段 2 写适配器把 {@code SandboxHeightmap} 包一层即可。</p>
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
    SimHeightmap buildHeightmap(int size, int seaLevel);
}
