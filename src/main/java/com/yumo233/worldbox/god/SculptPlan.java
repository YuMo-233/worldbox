package com.yumo233.worldbox.god;

import java.util.ArrayList;
import java.util.List;

/**
 * 上帝工具「捏地形」的纯计算内核：给一个圆心、半径、模式和量，算出每一列地表要变成多高。
 *
 * <p>本类<b>不引用任何 {@code net.minecraft} 类型</b>，单测可以拿任意高度数组喂进来。真正的
 * 放方块、发高度图、记账都在 {@link SculptService}。</p>
 *
 * <p>规则（工单 §2.1）：</p>
 * <ul>
 *   <li>作用范围是一个圆：{@code dx² + dz² <= radius²}，中心列算在内。</li>
 *   <li>{@code raise} / {@code lower}：在原来地表高度上加减 {@code amount}。</li>
 *   <li>{@code flatten}：整片压到<b>中心列当前高度</b>（再夹进允许区间）。</li>
 *   <li>新高度一律夹在 {@code [minTop, maxTop]}（默认 40..95，见 {@code Config}）。</li>
 *   <li>棋盘外的列、以及「有城的列」（由调用方给出的 {@link Forbidden} 判定）一律不动，
 *       计入 {@code skipped}。</li>
 * </ul>
 *
 * <p>坐标口径：{@code top} 是「这一列最高的固体方块 y」，和 {@code SandboxHeightmap#topSolidAt}
 * 一致；方块层面的 {@code oldTop + 1} 才是第一格空气。</p>
 */
public final class SculptPlan {

    /** 单次指令最多落多少格方块，超了 {@link SculptService} 按时间预算分帧。 */
    public static final int MAX_BLOCKS_PER_CALL = 20000;

    private SculptPlan() {}

    /** 三种手法。 */
    public enum Mode {
        RAISE("raise"),
        LOWER("lower"),
        FLATTEN("flatten");

        private final String id;

        Mode(String id) {
            this.id = id;
        }

        public String id() {
            return this.id;
        }

        /** 指令里的大小写不敏感解析，认不出来返回 {@code null}。 */
        public static Mode parse(String text) {
            if (text == null) {
                return null;
            }
            for (Mode mode : values()) {
                if (mode.id.equalsIgnoreCase(text)) {
                    return mode;
                }
            }
            return null;
        }
    }

    /** 一列的前后高度。{@code oldTop} 可能等于 {@code newTop}（夹到边上时）。 */
    public record Column(int x, int z, int oldTop, int newTop) {
        public boolean changed() {
            return this.oldTop != this.newTop;
        }
    }

    /**
     * 一次捏地形的结果。
     *
     * @param columns  作用到的列（已排除棋盘外 / 有城的列）
     * @param clamped  被允许区间夹住的列数
     * @param skipped  因为棋盘外或有城而跳过的列数
     */
    public record Result(int size, int centerX, int centerZ, int radius, Mode mode, int amount,
                         int minTop, int maxTop, List<Column> columns, int clamped, int skipped) {

        /** 实际会改高度的列数（夹完高度没变的列不算）。 */
        public int changedColumns() {
            int n = 0;
            for (Column column : this.columns) {
                if (column.changed()) {
                    n++;
                }
            }
            return n;
        }
    }

    /** 读当前地表高度（最高固体方块 y）。 */
    @FunctionalInterface
    public interface Heights {
        int topSolidAt(int x, int z);
    }

    /** 这一列要不要保护（有城 / 别的禁区）。 */
    @FunctionalInterface
    public interface Forbidden {
        boolean test(int x, int z);
    }

    /** 什么都不保护。 */
    public static final Forbidden NOTHING_FORBIDDEN = (x, z) -> false;

    /**
     * 算一次捏地形。
     *
     * @param size      棋盘边长（格），盘外不动
     * @param centerX   圆心 x
     * @param centerZ   圆心 z
     * @param radius    半径 1..256
     * @param mode      手法
     * @param amount    升降量 1..32（flatten 忽略）
     * @param minTop    允许的最低地表 y
     * @param maxTop    允许的最高地表 y
     * @param heights   当前地表高度（一般来自高度图）
     * @param forbidden 禁改列判定
     */
    public static Result plan(int size, int centerX, int centerZ, int radius, Mode mode, int amount,
                              int minTop, int maxTop, Heights heights, Forbidden forbidden) {
        if (size <= 0) {
            throw new IllegalArgumentException("棋盘边长必须为正：" + size);
        }
        if (radius <= 0) {
            throw new IllegalArgumentException("半径必须为正：" + radius);
        }
        if (minTop > maxTop) {
            throw new IllegalArgumentException("允许区间反了：[" + minTop + ", " + maxTop + "]");
        }
        Forbidden guard = forbidden == null ? NOTHING_FORBIDDEN : forbidden;

        int centerTop = clamp(heights.topSolidAt(centerX, centerZ), minTop, maxTop);
        int radiusSq = radius * radius;
        List<Column> columns = new ArrayList<>();
        int clamped = 0;
        int skipped = 0;

        for (int dz = -radius; dz <= radius; dz++) {
            int z = centerZ + dz;
            for (int dx = -radius; dx <= radius; dx++) {
                if (dx * dx + dz * dz > radiusSq) {
                    continue;
                }
                int x = centerX + dx;
                if (x < 0 || z < 0 || x >= size || z >= size) {
                    skipped++;
                    continue;
                }
                if (guard.test(x, z)) {
                    skipped++;
                    continue;
                }
                int oldTop = heights.topSolidAt(x, z);
                int target = switch (mode) {
                    case RAISE -> (long) oldTop + amount > Integer.MAX_VALUE
                            ? Integer.MAX_VALUE : oldTop + amount;
                    case LOWER -> oldTop - amount;
                    case FLATTEN -> centerTop;
                };
                int newTop = clamp(target, minTop, maxTop);
                if (newTop != target) {
                    clamped++;
                }
                columns.add(new Column(x, z, oldTop, newTop));
            }
        }
        return new Result(size, centerX, centerZ, radius, mode, amount, minTop, maxTop,
                List.copyOf(columns), clamped, skipped);
    }

    /** 把结果套到一份高度数组上（行优先，{@code z * size + x}）。测试和纯逻辑校验用。 */
    public static int[] apply(int[] tops, int size, Result result) {
        int[] copy = tops.clone();
        for (Column column : result.columns()) {
            copy[column.z() * size + column.x()] = column.newTop();
        }
        return copy;
    }

    /** {@link #apply} 的逆运算：把每一列还原成 {@code oldTop}。 */
    public static int[] undo(int[] tops, int size, Result result) {
        int[] copy = tops.clone();
        for (Column column : result.columns()) {
            copy[column.z() * size + column.x()] = column.oldTop();
        }
        return copy;
    }

    static int clamp(int value, int min, int max) {
        if (value < min) {
            return min;
        }
        return Math.min(value, max);
    }
}
