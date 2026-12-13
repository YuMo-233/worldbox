package com.yumo233.worldbox.sim;

import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

/**
 * 沙盘运行环境的只读投影（ADR 0027 第 2 节端口）：维度 / 参数 / 种子。
 *
 * <p>模拟核心需要知道沙盘维度、棋盘参数与本局种子，现在直接使用
 * {@code sandbox.SandboxDimension.KEY}、{@code sandbox.SandboxParams.get()} 与
 * {@code worldgen.SandboxChunkGenerator.effectiveSeed(...)}。按 ADR，这些收进本端口，
 * 由 sandbox 实现（种子一项 ADR 标为可选，同样收在这里）。</p>
 */
public interface SimEnvironment {

    /** 沙盘维度键（对应 {@code sandbox.SandboxDimension.KEY}）。 */
    ResourceKey<Level> dimensionKey();

    /** 棋盘边长（方块）。 */
    int size();

    /** 海平面高度。 */
    int seaLevel();

    /** 本局地形种子（对应 {@code worldgen.SandboxChunkGenerator.effectiveSeed}）。 */
    long seed();
}
