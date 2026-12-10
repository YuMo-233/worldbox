package com.yumo233.worldbox.god;

import java.util.ArrayList;
import java.util.List;

/**
 * 三灾「画面上留下了什么」的纯计算内核（Item 217）。
 *
 * <p>三灾原来只有原版粒子（火方块 + 营火烟、居民头顶打喷嚏、地形一升一降），放完看不出
 * 自己改变了什么。这个类只回答一件事：<b>受影响区域里哪些方块要换成什么</b>——火把地表换成
 * 焦黑料、瘟疫把地表和植被换成病斑、地震把建筑方块整片摘掉。</p>
 *
 * <p><b>本类不引用任何 {@code net.minecraft} 类型</b>：它只认一个只读视图 {@link View}
 * （{@code surfaceY} / {@code cover} / {@code buildingYs}），真实世界那一层的适配器在
 * {@link DisasterService}，单测喂假视图（{@code DisasterVisualTest}）。这样「受影响区域有多大、
 * 换了多少格」可以离线数清楚，不用起服务端。</p>
 */
public final class DisasterPaint {

    /** 一格的处置方式。 */
    public enum Action {
        /** 火：地表换成焦黑方块。 */
        SCORCH,
        /** 瘟疫：地表 / 植被换成病斑方块。 */
        BLIGHT,
        /** 地震：建筑方块直接摘掉（不是变废墟）。 */
        REMOVE
    }

    /** 一格动作：{@code y} 就是被处置的那个方块的 y。 */
    public record Cell(int x, int y, int z, Action action) {
    }

    /**
     * 一列地表的分类，由适配层从方块状态归过来（纯逻辑只认这三类）。
     *
     * <p>{@link #NONE} = 这列不算「有地表」：纯水面、悬空、棋盘外 —— 火点不着，瘟疫也染不上。</p>
     */
    public enum Cover {
        NONE,
        /** 土 / 草 / 沙 / 石这类实心地表。 */
        GROUND,
        /** 植被层：草、花、树叶这类长在地表上的东西。 */
        PLANT
    }

    /** 只读地表视图：真世界由 {@link DisasterService} 适配，单测喂假实现。 */
    public interface View {
        /** 棋盘边长（格）。 */
        int size();

        /**
         * 这一列「要处置的那一格」的 y：植被列给植被那一格，实心地表列给地表那一格。
         *
         * <p>整列没有地表（水面 / 悬空）返回 {@code -1}。</p>
         */
        int surfaceY(int x, int z);

        /** 这一列地表的分类。 */
        Cover cover(int x, int z);

        /** 这一列里「建筑方块」的 y，升序；没有建筑返回空数组。 */
        int[] buildingYs(int x, int z);
    }

    /**
     * 一次规划的结果。
     *
     * @param cells    要落的方块动作（已排除棋盘外，且全部落在半径内）
     * @param columns  扫过的列数（= 半径内且棋盘内的列）
     * @param scorched 焦黑格数（{@link Action#SCORCH}）
     * @param blighted 病斑格数（{@link Action#BLIGHT}）
     * @param removed  摘掉的建筑格数（{@link Action#REMOVE}）
     */
    public record Plan(List<Cell> cells, int columns, int scorched, int blighted, int removed) {

        /** 动作总数。 */
        public int total() {
            return this.cells.size();
        }
    }

    private DisasterPaint() {
    }

    /**
     * 火的画面：半径内地表整片换成焦黑方块。
     *
     * <p>点不着的列（纯水面 / 悬空）按 {@link Cover#NONE} 跳过，其余一律把「这一列最高的固体方块」
     * 换成焦黑料 —— 顶着房子的列换成焦黑的就是「房子烧焦了」，和原版「破坏痕迹 = 房子变焦黑」同一口味。</p>
     *
     * @param budget 最多产出多少格（{@code ≤ 0} 表示不限），防止半径 256 时一次算出二十万格
     */
    public static Plan fire(View view, int centerX, int centerZ, int radius, int budget) {
        return paint(view, centerX, centerZ, radius, budget, Action.SCORCH);
    }

    /**
     * 瘟疫的画面：半径内地表与植被换成病斑方块。
     *
     * <p>植被列换的是植被那一格（草 / 花 / 树叶），地表列换的是地表那一格 —— 两层都染上，
     * 远看才是「一片病斑」而不是几个斑点。</p>
     */
    public static Plan plague(View view, int centerX, int centerZ, int radius, int budget) {
        return paint(view, centerX, centerZ, radius, budget, Action.BLIGHT);
    }

    /**
     * 地震的画面：半径内的建筑方块整片摘掉，地形升降不在这里（见 {@code DisasterService} 的震列逻辑）。
     *
     * <p>「建筑方块」由适配层按城市材质族判定（墙 / 屋顶 / 门 / 窗 / 栅栏 / 台阶 / 宫殿），
     * 并且只认「高于这一列地面的那一段」—— 地坪与地基属于地形，不摘。</p>
     */
    public static Plan quake(View view, int centerX, int centerZ, int radius, int budget) {
        if (view == null) {
            throw new IllegalArgumentException("视图不能为空");
        }
        if (radius <= 0) {
            throw new IllegalArgumentException("半径必须为正：" + radius);
        }
        int radiusSq = radius * radius;
        int size = view.size();
        List<Cell> cells = new ArrayList<>();
        int columns = 0;
        int removed = 0;
        boolean capped = false;

        for (int dz = -radius; dz <= radius && !capped; dz++) {
            int z = centerZ + dz;
            if (z < 0 || z >= size) {
                continue;
            }
            for (int dx = -radius; dx <= radius; dx++) {
                if (dx * dx + dz * dz > radiusSq) {
                    continue;
                }
                int x = centerX + dx;
                if (x < 0 || x >= size) {
                    continue;
                }
                columns++;
                if (view.surfaceY(x, z) < 0) {
                    continue;
                }
                for (int y : view.buildingYs(x, z)) {
                    if (budget > 0 && cells.size() >= budget) {
                        capped = true;
                        break;
                    }
                    cells.add(new Cell(x, y, z, Action.REMOVE));
                    removed++;
                }
            }
        }
        return new Plan(List.copyOf(cells), columns, 0, 0, removed);
    }

    /** 火与瘟疫共用的一遍：半径内每一列把「要处置的那一格」换成对应处置。 */
    private static Plan paint(View view, int centerX, int centerZ, int radius, int budget, Action action) {
        if (view == null) {
            throw new IllegalArgumentException("视图不能为空");
        }
        if (radius <= 0) {
            throw new IllegalArgumentException("半径必须为正：" + radius);
        }
        int radiusSq = radius * radius;
        int size = view.size();
        List<Cell> cells = new ArrayList<>();
        int columns = 0;
        int count = 0;
        boolean capped = false;

        for (int dz = -radius; dz <= radius && !capped; dz++) {
            int z = centerZ + dz;
            if (z < 0 || z >= size) {
                continue;
            }
            for (int dx = -radius; dx <= radius; dx++) {
                if (dx * dx + dz * dz > radiusSq) {
                    continue;
                }
                int x = centerX + dx;
                if (x < 0 || x >= size) {
                    continue;
                }
                columns++;
                if (view.cover(x, z) == Cover.NONE) {
                    continue;
                }
                int surface = view.surfaceY(x, z);
                if (surface < 0) {
                    continue;
                }
                if (budget > 0 && cells.size() >= budget) {
                    capped = true;
                    break;
                }
                cells.add(new Cell(x, surface, z, action));
                count++;
            }
        }
        int scorched = action == Action.SCORCH ? count : 0;
        int blighted = action == Action.BLIGHT ? count : 0;
        return new Plan(List.copyOf(cells), columns, scorched, blighted, 0);
    }
}
