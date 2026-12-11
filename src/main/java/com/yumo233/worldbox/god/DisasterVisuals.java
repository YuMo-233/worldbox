package com.yumo233.worldbox.god;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 三灾的<b>画面表现</b>本体（Item 217）：把受影响区域的地表 / 植被 / 建筑换成看得见的方块。
 *
 * <p>三灾原来只有原版粒子（火方块 + 营火烟、居民头顶打喷嚏、地形一升一降），放完看不出自己
 * 改变了什么。这里补的是<b>方块替换</b>：受影响区域里成片换料，近景与真机一眼看得出
 * 「这一片烧过 / 这一片病了 / 这一片的房子没了」。</p>
 *
 * <p>本类是纯 Java：世界抽象成 {@link Grid}（读一列的地表、读某一格是什么、写一格），
 * 单测用假网格直接跑（{@code DisasterVisualTest}），不起服务端；套到 {@code ServerLevel}
 * 上的适配在 {@link DisasterService} 里。</p>
 *
 * <ul>
 *   <li><b>火</b>：半径内地表换成烧黑方块（{@link DisasterTile#BURNT}），水面 / 悬空列跳过；</li>
 *   <li><b>瘟疫</b>：半径内地表换病斑（{@link DisasterTile#BLIGHT}），地表之上的植被换枯死
 *       （{@link DisasterTile#DEAD_PLANT}）；</li>
 *   <li><b>地震</b>：半径内<b>建筑方块直接移除</b>（{@link DisasterTile#AIR}，不是变废墟），
 *       地形升降不在这里（那是调用方按列搬方块的事）。</li>
 * </ul>
 */
public final class DisasterVisuals {

    /** 扫描上界：地表往上多少格还算「这一列的建筑」（最高的房子 + 余量）。 */
    public static final int MAX_ABOVE_SURFACE = 48;

    /** 植被层只看地表之上这几格（草 / 花 / 小树苗最多两格高，别按建筑那样扫 48 格）。 */
    public static final int PLANT_SCAN_HEIGHT = 4;

    /** 一格的抽象种类。具体映射到哪个 MC 方块由适配器决定。 */
    public enum DisasterTile {
        /** 空气。 */
        AIR,
        /** 地表：草 / 土 / 石 / 沙这类实心地面。 */
        GROUND,
        /** 植被：草、花、树叶这类长在地表上的东西。 */
        PLANT,
        /** 建筑：墙、屋顶、地基、家具这类「人盖的」方块。 */
        BUILDING,
        /** 烧黑的地表（火放完的痕迹）。 */
        BURNT,
        /** 病斑地表（瘟疫放完的痕迹）。 */
        BLIGHT,
        /** 枯死的植被。 */
        DEAD_PLANT,
        /** 液体：火遇水停、瘟疫染不上。 */
        LIQUID,
    }

    /**
     * 世界抽象：只回答三件事 —— 这一列地表在哪、这一格是什么、改这一格。
     *
     * <p>{@link #surfaceY} 与 {@link #tileAt} 的口径都由适配器保证（真世界那层用方块状态判，
     * 单测那层用假数组判），本类只按它们做决定。</p>
     */
    public interface Grid {
        /** 棋盘边长。 */
        int size();

        /** 这一列最高实心格的 y（地表）；整列没有地表（纯水 / 悬空）返回 {@code -1}。 */
        int surfaceY(int x, int z);

        /** 这一列地表那一格的种类：{@link DisasterTile#GROUND} 或 {@link DisasterTile#LIQUID}。 */
        DisasterTile surfaceTile(int x, int z);

        /** 地表之上第 {@code y} 格是什么（只看地表以上，调用方保证 {@code y > surfaceY}）。 */
        DisasterTile aboveTile(int x, int z, int y);

        /** 改一格：{@code y} 按上面的口径。 */
        void set(int x, int z, int y, DisasterTile tile);
    }

    /**
     * 一次改写的读数。
     *
     * @param columns      半径内的列数
     * @param burnt        换成烧黑方块的地表格数
     * @param blighted     换成病斑方块的地表格数
     * @param plantsKilled 换成枯死的植被格数
     * @param cleared      移除的建筑方块格数
     */
    public record Result(int columns, int burnt, int blighted, int plantsKilled, int cleared) {
        /** 这次一共改了多少格方块。 */
        public int changed() {
            return this.burnt + this.blighted + this.plantsKilled + this.cleared;
        }

        public String text() {
            return String.format(Locale.ROOT, "列=%d 烧黑=%d 病斑=%d 枯死=%d 移除建筑=%d",
                    this.columns, this.burnt, this.blighted, this.plantsKilled, this.cleared);
        }
    }

    private DisasterVisuals() {}

    /** 参数自检：调用方给错就当场上报，别静默什么都不改。 */
    private static void require(Grid grid, int radius) {
        if (grid == null) {
            throw new IllegalArgumentException("网格不能为空");
        }
        if (radius <= 0) {
            throw new IllegalArgumentException("半径必须为正：" + radius);
        }
    }

    // ---------------------------------------------------------------- 火

    /**
     * 火烧过的痕迹：半径内每一列的地表换成烧黑方块。
     *
     * <p>只换<b>地表那一格</b>：够成片，又不至于把地形整个抹掉。液体列与整列空气的列跳过
     * （原地没东西可烧）。</p>
     */
    public static Result burn(Grid grid, int centerX, int centerZ, int radius, int budget) {
        require(grid, radius);
        int burnt = 0;
        int columns = 0;
        for (int[] column : columns(grid, centerX, centerZ, radius, budget)) {
            columns++;
            int y = grid.surfaceY(column[0], column[1]);
            if (y < 0 || grid.surfaceTile(column[0], column[1]) != DisasterTile.GROUND) {
                continue;
            }
            grid.set(column[0], column[1], y, DisasterTile.BURNT);
            burnt++;
        }
        return new Result(columns, burnt, 0, 0, 0);
    }

    // ---------------------------------------------------------------- 瘟疫

    /**
     * 瘟疫过的痕迹：半径内地表换病斑、地表之上的植被换枯死。
     *
     * <p>两层都动才有「整片枯萎」的样子：只染地表像脏土，只动植被在草地上又看不出来。</p>
     */
    public static Result blight(Grid grid, int centerX, int centerZ, int radius, int budget) {
        require(grid, radius);
        int blighted = 0;
        int killed = 0;
        int columns = 0;
        for (int[] column : columns(grid, centerX, centerZ, radius, budget)) {
            columns++;
            int x = column[0];
            int z = column[1];
            int y = grid.surfaceY(x, z);
            if (y < 0) {
                continue;
            }
            if (grid.surfaceTile(x, z) == DisasterTile.GROUND) {
                grid.set(x, z, y, DisasterTile.BLIGHT);
                blighted++;
            }
            for (int above = y + 1; above <= y + PLANT_SCAN_HEIGHT; above++) {
                if (grid.aboveTile(x, z, above) == DisasterTile.PLANT) {
                    grid.set(x, z, above, DisasterTile.DEAD_PLANT);
                    killed++;
                }
            }
        }
        return new Result(columns, 0, blighted, killed, 0);
    }

    // ---------------------------------------------------------------- 地震

    /**
     * 地震把建筑方块<b>直接移除</b>（变空气，不是变废墟）：半径内每一列，地表以上的建筑全清掉。
     *
     * <p>不按「城」削平，只按「这一格是不是建筑」判。地形升降不在这里。</p>
     */
    public static Result quake(Grid grid, int centerX, int centerZ, int radius, int budget) {
        require(grid, radius);
        int cleared = 0;
        int columns = 0;
        for (int[] column : columns(grid, centerX, centerZ, radius, budget)) {
            columns++;
            int x = column[0];
            int z = column[1];
            int surface = grid.surfaceY(x, z);
            if (surface < 0) {
                continue;
            }
            for (int above = surface + 1; above <= surface + MAX_ABOVE_SURFACE; above++) {
                if (grid.aboveTile(x, z, above) == DisasterTile.BUILDING) {
                    grid.set(x, z, above, DisasterTile.AIR);
                    cleared++;
                }
            }
        }
        return new Result(columns, 0, 0, 0, cleared);
    }

    // ---------------------------------------------------------------- 读数

    /** 半径内还剩多少格 {@code tile}（对照断言、日志用；不写方块）。 */
    public static int count(Grid grid, int centerX, int centerZ, int radius, DisasterTile tile) {
        if (grid == null) {
            return 0;
        }
        int count = 0;
        for (int[] column : columns(grid, centerX, centerZ, radius, 0)) {
            int x = column[0];
            int z = column[1];
            int surface = grid.surfaceY(x, z);
            if (surface >= 0 && grid.surfaceTile(x, z) == tile) {
                count++;
            }
            for (int above = surface + 1; above <= surface + MAX_ABOVE_SURFACE; above++) {
                if (grid.aboveTile(x, z, above) == tile) {
                    count++;
                }
            }
        }
        return count;
    }

    // ---------------------------------------------------------------- 内部

    /**
     * 半径内的列（圆形，含边界）：{@code dx² + dz² ≤ r²}，且落在棋盘内。
     *
     * <p>给了 {@code budget} 就<b>按到圆心的距离从近到远</b>切，剩下的外圈一律不算——这样「半径 256
     * 的大灾」只吃得起中央一圈，不会为了把整个圆盘染完把服务端卡死；{@code budget ≤ 0} 不限。</p>
     */
    public static List<int[]> columns(Grid grid, int centerX, int centerZ, int radius, int budget) {
        List<int[]> all = new ArrayList<>();
        int size = grid.size();
        int limit = radius * radius;
        for (int z = centerZ - radius; z <= centerZ + radius; z++) {
            if (z < 0 || z >= size) {
                continue;
            }
            for (int x = centerX - radius; x <= centerX + radius; x++) {
                if (x < 0 || x >= size) {
                    continue;
                }
                int dx = x - centerX;
                int dz = z - centerZ;
                int d2 = dx * dx + dz * dz;
                if (d2 > limit) {
                    continue;
                }
                all.add(new int[]{x, z, d2});
            }
        }
        if (budget > 0 && all.size() > budget) {
            all.sort((a, b) -> Integer.compare(a[2], b[2]));
            List<int[]> kept = new ArrayList<>(budget);
            for (int[] column : all) {
                kept.add(new int[]{column[0], column[1]});
                if (kept.size() >= budget) {
                    break;
                }
            }
            return kept;
        }
        List<int[]> result = new ArrayList<>(all.size());
        for (int[] column : all) {
            result.add(new int[]{column[0], column[1]});
        }
        return result;
    }
}
