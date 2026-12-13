package com.yumo233.worldbox.sim;

/**
 * 沙盘运行环境的只读投影（ADR 0027 第 2 节端口）：棋盘参数与本局种子。
 *
 * <p>模拟核心需要知道棋盘参数与本局种子，现在直接使用 {@code sandbox.SandboxParams.get()} 的
 * {@code size()} / {@code seaLevel()}，以及 {@code worldgen.SandboxChunkGenerator.effectiveSeed(...)}。
 * 按 ADR，这些收进本端口，由 sandbox 实现（种子一项 ADR 标为可选，同样收在这里）。</p>
 *
 * <p>本端口不含维度键：维度键是 {@code net.minecraft} 的 {@code ResourceKey<Level>}，
 * 而 ADR 0001 定模拟核心纯 Java，ADR 0027 定 {@code SimHost} 是 sim 里唯一触及
 * {@code net.minecraft} 的类。需要维度的地方在 {@code SimHost}，由它直接持有，不走这个端口。</p>
 */
public interface SimEnvironment {

    /** 棋盘边长（方块）。 */
    int size();

    /** 海平面高度。 */
    int seaLevel();

    /** 本局地形种子（对应 {@code worldgen.SandboxChunkGenerator.effectiveSeed}）。 */
    long seed();
}
