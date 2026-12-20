package com.yumo233.worldbox.worldgen;

import net.minecraft.util.KeyDispatchDataCodec;
import net.minecraft.util.Mth;
import net.minecraft.world.level.levelgen.DensityFunction;

/**
 * 最终密度函数的按列缓存包装。
 *
 * <p>sandbox.json 的密度树是 add(y_clamped_gradient(0..160 → 0..-13.33…), C(x,z))，
 * C 里的三个噪声项 y_scale 全为 0——密度等于「随 y 的梯度 + 每列一个常数」。
 * 原版却对每个方块重采整棵噪声树（384 高的区块约 29.5 万次采样），
 * 实际每列只需要采一次（整区块 768 次）。</p>
 *
 * <p>本包装按列缓存 C(x,z)：一列的第一个方块在 y=0 处求值整棵树（该处梯度恰好为 0，
 * 结果就是 C 本身，没有浮点减法）；同列后续方块只算 Mth.clampedMap(y) + C——
 * 与原版 add 节点相同的两个 double 相加，结果与未包装的树逐位一致。</p>
 *
 * <p>缓存是单条目 ThreadLocal：区块填充的求值顺序是 cellX → cellZ → cellY
 * （NoiseBasedChunkGenerator#doFill），同列方块连续到达，约 256 次命中才 1 次未命中；
 * 无跨线程竞争、无无界增长。键是绝对方块坐标，跨区块不会撞键。</p>
 */
public final class SandboxColumnCacheDensity implements DensityFunction.SimpleFunction {
    /** 必须与 sandbox.json 的 y_clamped_gradient 节点保持一致（initial_density_without_jaggedness / final_density 共用）。 */
    private static final int GRAD_FROM_Y = 0;
    private static final int GRAD_TO_Y = 160;
    private static final double GRAD_FROM_VALUE = 0.0;
    private static final double GRAD_TO_VALUE = -13.333333333333334;

    private static final ThreadLocal<long[]> LAST_KEY = ThreadLocal.withInitial(() -> new long[] { Long.MIN_VALUE, Long.MIN_VALUE });
    private static final ThreadLocal<double[]> LAST_C = ThreadLocal.withInitial(() -> new double[1]);

    private final DensityFunction full;

    public SandboxColumnCacheDensity(DensityFunction full) {
        this.full = full;
    }

    @Override
    public double compute(DensityFunction.FunctionContext context) {
        int blockX = context.blockX();
        int blockZ = context.blockZ();
        long[] key = LAST_KEY.get();
        if (key[0] == (long) blockX && key[1] == (long) blockZ) {
            return gradient(context.blockY()) + LAST_C.get()[0];
        }
        // 本列首次采样：y=0 处梯度恰好为 0，整棵树求值直接得到与高度无关的残差 C(x,z)。
        double c = this.full.compute(new DensityFunction.SinglePointContext(blockX, GRAD_FROM_Y, blockZ));
        key[0] = (long) blockX;
        key[1] = (long) blockZ;
        LAST_C.get()[0] = c;
        return gradient(context.blockY()) + c;
    }

    private static double gradient(int blockY) {
        // 与 DensityFunctions.YClampedGradient#compute 同一调用、同一组参数——逐位一致。
        return Mth.clampedMap((double) blockY, (double) GRAD_FROM_Y, (double) GRAD_TO_Y, GRAD_FROM_VALUE, GRAD_TO_VALUE);
    }

    @Override
    public double minValue() {
        return this.full.minValue() + Math.min(GRAD_FROM_VALUE, GRAD_TO_VALUE) - 1.0;
    }

    @Override
    public double maxValue() {
        return this.full.maxValue() + Math.max(GRAD_FROM_VALUE, GRAD_TO_VALUE) + 1.0;
    }

    @Override
    public DensityFunction mapAll(Visitor visitor) {
        // 与 DensityFunctions.Clamp#mapAll 同形：用映射后的子节点重建；
        // 本节点自身不是 Marker，访问器在这里没有可替换的东西。
        return new SandboxColumnCacheDensity(this.full.mapAll(visitor));
    }

    @Override
    public KeyDispatchDataCodec<? extends DensityFunction> codec() {
        // 只由 SandboxChunkGenerator 以编程方式构造，从不走 JSON 编解码。
        throw new UnsupportedOperationException("SandboxColumnCacheDensity is not JSON-serializable");
    }
}
